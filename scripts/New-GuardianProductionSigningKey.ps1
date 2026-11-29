[CmdletBinding()]
param(
  [string]$OutputDirectory,
  [switch]$ConfigureGitHubSecrets,
  [switch]$ForceReplaceExistingGitHubSecrets
)
$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest

if ([string]::IsNullOrWhiteSpace($OutputDirectory)) {
  $repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
  . (Join-Path $repositoryRoot 'server/license-api/windows/Guardian-Paths.ps1')
  $OutputDirectory = (Get-GuardianPaths -RepositoryRoot $repositoryRoot).Secrets
}

function Find-Keytool {
  $cmd = Get-Command keytool -ErrorAction SilentlyContinue
  if ($cmd) { return $cmd.Source }
  foreach ($root in @($env:JAVA_HOME, (Join-Path $env:ProgramFiles "Eclipse Adoptium"), (Join-Path $env:ProgramFiles "Java")) | Where-Object { $_ }) {
    $found = Get-ChildItem -Path $root -Filter keytool.exe -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($found) { return $found.FullName }
  }
  throw "JDK keytool not found. Install JDK 17 or add keytool to PATH."
}
function Set-GitHubSecretFromMemory([string]$Name, [string]$Value) {
  $psi = New-Object System.Diagnostics.ProcessStartInfo
  $psi.FileName = "gh"; $psi.Arguments = "secret set $Name"; $psi.UseShellExecute = $false
  $psi.RedirectStandardInput = $true; $psi.RedirectStandardOutput = $true; $psi.RedirectStandardError = $true
  $process = New-Object System.Diagnostics.Process; $process.StartInfo = $psi
  if (-not $process.Start()) { throw "Could not start GitHub CLI for $Name." }
  $process.StandardInput.Write($Value); $process.StandardInput.Close()
  $stdout = $process.StandardOutput.ReadToEnd(); $stderr = $process.StandardError.ReadToEnd(); $process.WaitForExit()
  if ($process.ExitCode -ne 0) { throw "GitHub secret upload failed for $Name. $stderr" }
  Write-Host "GitHub Actions secret configured: $Name"
}
if ($ConfigureGitHubSecrets) {
  $repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
  if (-not (Get-Command Get-GuardianPaths -ErrorAction SilentlyContinue)) {
    . (Join-Path $repositoryRoot 'server/license-api/windows/Guardian-Paths.ps1')
  }
  $expectedSecretsDirectory = [IO.Path]::GetFullPath((Get-GuardianPaths -RepositoryRoot $repositoryRoot).Secrets)
  $actualOutputDirectory = [IO.Path]::GetFullPath($OutputDirectory)
  if (-not $actualOutputDirectory.Equals($expectedSecretsDirectory, [StringComparison]::OrdinalIgnoreCase)) {
    throw "GitHub registration requires the canonical Guardian secrets directory: $expectedSecretsDirectory"
  }
  if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { throw "GitHub CLI (gh) is required." }
  $repository = (& gh repo view --json nameWithOwner --jq .nameWithOwner 2>$null).Trim()
  if ($LASTEXITCODE -ne 0 -or $repository -ne "justinhblee-prog/guardian") { throw "GitHub CLI must be authenticated in the justinhblee-prog/guardian repository directory. Detected: $repository" }
  $requiredSecretNames = @(
    "GUARDIAN_RELEASE_KEYSTORE_BASE64",
    "GUARDIAN_RELEASE_STORE_PASSWORD",
    "GUARDIAN_RELEASE_KEY_ALIAS",
    "GUARDIAN_RELEASE_KEY_PASSWORD"
  )
  $existingSecretJson = & gh secret list --json name 2>$null
  if ($LASTEXITCODE -ne 0) { throw "Could not inspect existing Guardian Actions secret names; refusing to change production signing secrets." }
  $existingSecretNames = @($existingSecretJson | ConvertFrom-Json | ForEach-Object { $_.name })
  $existingSigningSecrets = @($existingSecretNames | Where-Object { $requiredSecretNames -contains $_ })
  if ($existingSigningSecrets.Count -gt 0 -and -not $ForceReplaceExistingGitHubSecrets) {
    throw ("Existing production signing secrets already exist: " + ($existingSigningSecrets -join ", ") + ". Refusing to overwrite a potentially active production key. Use -ForceReplaceExistingGitHubSecrets only after proving the local certificate matches the currently deployed signing certificate.")
  }
  $metadataPath = Join-Path $OutputDirectory "owner-protected-secrets.json"
  $keystorePath = Join-Path $OutputDirectory "guardian-release.jks"
  $storePasswordPath = Join-Path $OutputDirectory "guardian-release-store-password.dpapi"
  $keyPasswordPath = Join-Path $OutputDirectory "guardian-release-key-password.dpapi"
  if (-not (Test-Path $metadataPath) -or -not (Test-Path $keystorePath) -or -not (Test-Path $storePasswordPath) -or -not (Test-Path $keyPasswordPath)) { throw "Owner key files not found or incomplete. Generate first without -ConfigureGitHubSecrets." }
  $metadata = Get-Content -Raw $metadataPath | ConvertFrom-Json
  if ($metadata.alias -ne "guardian-release") { throw "Stored key alias does not match the production release configuration." }
  $storeSecure = ConvertTo-SecureString $metadata.storePassword
  $keySecure = ConvertTo-SecureString $metadata.keyPassword
  $storePtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($storeSecure)
  $keyPtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($keySecure)
  try {
    $storePassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($storePtr)
    $keyPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($keyPtr)
    $env:GUARDIAN_OWNER_STORE_PASSWORD = $storePassword
    $keytool = Find-Keytool
    & $keytool -list -keystore $keystorePath -storetype JKS -storepass:env GUARDIAN_OWNER_STORE_PASSWORD -alias $metadata.alias *> $null
    if ($LASTEXITCODE -ne 0) {
      Remove-Item Env:GUARDIAN_OWNER_STORE_PASSWORD -ErrorAction SilentlyContinue
      throw "Owner keystore/store password/alias validation failed. No GitHub secrets were changed."
    }
    $requestPath = Join-Path $env:TEMP ("guardian-signing-preflight-" + [Guid]::NewGuid().ToString("N") + ".csr")
    $env:GUARDIAN_OWNER_KEY_PASSWORD = $keyPassword
    try {
      & $keytool -certreq -rfc -keystore $keystorePath -storetype JKS -storepass:env GUARDIAN_OWNER_STORE_PASSWORD -keypass:env GUARDIAN_OWNER_KEY_PASSWORD -alias $metadata.alias -file $requestPath *> $null
      if ($LASTEXITCODE -ne 0 -or -not (Test-Path $requestPath)) { throw "Owner private-key password validation failed. No GitHub secrets were changed." }
    } finally {
      Remove-Item Env:GUARDIAN_OWNER_STORE_PASSWORD,Env:GUARDIAN_OWNER_KEY_PASSWORD -ErrorAction SilentlyContinue
      Remove-Item $requestPath -Force -ErrorAction SilentlyContinue
    }
    $keystoreBase64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($keystorePath))
    Set-GitHubSecretFromMemory "GUARDIAN_RELEASE_KEYSTORE_BASE64" $keystoreBase64
    Set-GitHubSecretFromMemory "GUARDIAN_RELEASE_STORE_PASSWORD" $storePassword
    Set-GitHubSecretFromMemory "GUARDIAN_RELEASE_KEY_ALIAS" $metadata.alias
    Set-GitHubSecretFromMemory "GUARDIAN_RELEASE_KEY_PASSWORD" $keyPassword
  } finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($storePtr); [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($keyPtr)
    $storePassword = $null; $keyPassword = $null; $keystoreBase64 = $null
  }
  return
}
$managedKeyFiles = @(
  "guardian-release.jks",
  "guardian-release-certificate.der",
  "owner-protected-secrets.json",
  "guardian-release-store-password.dpapi",
  "guardian-release-key-password.dpapi"
) | ForEach-Object { Join-Path $OutputDirectory $_ }
$existingManagedFiles = @($managedKeyFiles | Where-Object { Test-Path $_ })
if ($existingManagedFiles.Count -gt 0) {
  throw "Existing Guardian release key material was found. Refusing to overwrite or rotate an existing key."
}
if (-not (Test-Path $OutputDirectory)) { New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null }
$identity = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
& icacls.exe $OutputDirectory /inheritance:r /grant:r ($identity + ':(OI)(CI)F') '*S-1-5-18:(OI)(CI)F' | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Could not restrict signing key directory ACL." }
$keytool = Find-Keytool
$keystorePath = Join-Path $OutputDirectory "guardian-release.jks"
$certificatePath = Join-Path $OutputDirectory "guardian-release-certificate.der"
$metadataPath = Join-Path $OutputDirectory "owner-protected-secrets.json"
$storePasswordPath = Join-Path $OutputDirectory "guardian-release-store-password.dpapi"
$keyPasswordPath = Join-Path $OutputDirectory "guardian-release-key-password.dpapi"
$alias = "guardian-release"
$storeSecure = Read-Host "Create a strong unique keystore password (minimum 20 characters)" -AsSecureString
$keySecure = Read-Host "Enter the private-key password (minimum 20 characters)" -AsSecureString
$storePtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($storeSecure)
$keyPtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($keySecure)
try {
  $storePassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($storePtr)
  $keyPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($keyPtr)
  if ($storePassword.Length -lt 20 -or $keyPassword.Length -lt 20) { throw "Passwords must each contain at least 20 characters." }
  if ([string]::Equals($storePassword, $keyPassword, [StringComparison]::Ordinal)) { throw "Keystore and private-key passwords must be different." }
  $env:GUARDIAN_KEYSTORE_PASSWORD = $storePassword; $env:GUARDIAN_PRIVATE_KEY_PASSWORD = $keyPassword
  $genArgs = @("-genkeypair","-noprompt","-v","-keystore",$keystorePath,"-storetype","JKS","-storepass:env","GUARDIAN_KEYSTORE_PASSWORD","-keypass:env","GUARDIAN_PRIVATE_KEY_PASSWORD","-alias",$alias,"-keyalg","RSA","-keysize","3072","-sigalg","SHA256withRSA","-validity","10000","-dname","CN=Guardian Production Signing, OU=Android, O=Guardian, C=KR")
  & $keytool @genArgs
  if ($LASTEXITCODE -ne 0 -or -not (Test-Path $keystorePath)) { throw "keytool failed to create production keystore." }
  $exportArgs = @("-exportcert","-keystore",$keystorePath,"-storetype","JKS","-storepass:env","GUARDIAN_KEYSTORE_PASSWORD","-alias",$alias,"-file",$certificatePath)
  & $keytool @exportArgs
  if ($LASTEXITCODE -ne 0 -or -not (Test-Path $certificatePath)) { throw "Could not export public signing certificate." }
  $generationRequestPath = Join-Path $env:TEMP ("guardian-signing-generation-" + [Guid]::NewGuid().ToString("N") + ".csr")
  try {
    $validateArgs = @("-certreq","-rfc","-keystore",$keystorePath,"-storetype","JKS","-storepass:env","GUARDIAN_KEYSTORE_PASSWORD","-keypass:env","GUARDIAN_PRIVATE_KEY_PASSWORD","-alias",$alias,"-file",$generationRequestPath)
    & $keytool @validateArgs *> $null
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $generationRequestPath)) { throw "Generated private key/password validation failed." }
  } finally {
    Remove-Item $generationRequestPath -Force -ErrorAction SilentlyContinue
  }
  $storeDpapi = ConvertTo-SecureString -String $storePassword -AsPlainText -Force | ConvertFrom-SecureString
  $keyDpapi = ConvertTo-SecureString -String $keyPassword -AsPlainText -Force | ConvertFrom-SecureString
  Set-Content -NoNewline -Encoding ascii -Path $storePasswordPath -Value $storeDpapi
  Set-Content -NoNewline -Encoding ascii -Path $keyPasswordPath -Value $keyDpapi
  $metadata = [ordered]@{ alias=$alias; storePassword=$storeDpapi; keyPassword=$keyDpapi; createdUtc=[DateTime]::UtcNow.ToString("o") }
  $metadata | ConvertTo-Json | Set-Content -Encoding UTF8 -Path $metadataPath
  $fingerprint = (& $keytool -printcert -file $certificatePath 2>&1 | Select-String "SHA256:" | Select-Object -First 1).ToString().Trim()
  Write-Host "Production signing key created locally; private key remains on this Windows account."
  Write-Host "Keystore: $keystorePath"; Write-Host "Public certificate: $certificatePath"; Write-Host "Certificate fingerprint: $fingerprint"
  Write-Host "DPAPI password files are compatible with Guardian's existing Windows release setup and protected for this Windows user."
  Write-Host "After backup, run this script with -ConfigureGitHubSecrets from the Guardian repository root."
} catch {
  # This invocation began only after proving that no managed key material existed.
  # Remove partial output so a failed first-time generation can be retried safely.
  foreach ($partialPath in @($keystorePath, $certificatePath, $metadataPath, $storePasswordPath, $keyPasswordPath)) {
    Remove-Item -LiteralPath $partialPath -Force -ErrorAction SilentlyContinue
  }
  throw
} finally {
  Remove-Item Env:GUARDIAN_KEYSTORE_PASSWORD -ErrorAction SilentlyContinue
  Remove-Item Env:GUARDIAN_PRIVATE_KEY_PASSWORD -ErrorAction SilentlyContinue
  [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($storePtr); [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($keyPtr)
  $storePassword = $null; $keyPassword = $null
}
