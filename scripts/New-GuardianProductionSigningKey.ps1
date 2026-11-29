[CmdletBinding()]
param(
  [string]$OutputDirectory = (Join-Path $env:LOCALAPPDATA "Guardian\ProductionSigning"),
  [switch]$ConfigureGitHubSecrets
)
$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest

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
  if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { throw "GitHub CLI (gh) is required." }
  $repository = (& gh repo view --json nameWithOwner --jq .nameWithOwner 2>$null).Trim()
  if ($LASTEXITCODE -ne 0 -or $repository -ne "justinhblee-prog/guardian") { throw "GitHub CLI must be authenticated in the justinhblee-prog/guardian repository directory. Detected: $repository" }
  $metadataPath = Join-Path $OutputDirectory "owner-protected-secrets.json"
  $keystorePath = Join-Path $OutputDirectory "guardian-release.jks"
  if (-not (Test-Path $metadataPath) -or -not (Test-Path $keystorePath)) { throw "Owner key files not found. Generate first without -ConfigureGitHubSecrets." }
  $metadata = Get-Content -Raw $metadataPath | ConvertFrom-Json
  $storeSecure = ConvertTo-SecureString $metadata.storePassword
  $keySecure = ConvertTo-SecureString $metadata.keyPassword
  $storePtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($storeSecure)
  $keyPtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($keySecure)
  try {
    $storePassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($storePtr)
    $keyPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($keyPtr)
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
if (Test-Path $OutputDirectory) {
  if ((Get-ChildItem -Force $OutputDirectory | Measure-Object).Count -gt 0) { throw "Output directory is not empty. Refusing to overwrite or rotate an existing key." }
} else { New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null }
$keytool = Find-Keytool
$keystorePath = Join-Path $OutputDirectory "guardian-release.jks"
$certificatePath = Join-Path $OutputDirectory "guardian-release-certificate.der"
$metadataPath = Join-Path $OutputDirectory "owner-protected-secrets.json"
$alias = "guardian-production"
$storeSecure = Read-Host "Create a strong unique keystore password (minimum 20 characters)" -AsSecureString
$keySecure = Read-Host "Enter the private-key password (minimum 20 characters)" -AsSecureString
$storePtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($storeSecure)
$keyPtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($keySecure)
try {
  $storePassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($storePtr)
  $keyPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($keyPtr)
  if ($storePassword.Length -lt 20 -or $keyPassword.Length -lt 20) { throw "Passwords must each contain at least 20 characters." }
  $env:GUARDIAN_KEYSTORE_PASSWORD = $storePassword; $env:GUARDIAN_PRIVATE_KEY_PASSWORD = $keyPassword
  $genArgs = @("-genkeypair","-noprompt","-v","-keystore",$keystorePath,"-storetype","JKS","-storepass:env","GUARDIAN_KEYSTORE_PASSWORD","-keypass:env","GUARDIAN_PRIVATE_KEY_PASSWORD","-alias",$alias,"-keyalg","RSA","-keysize","3072","-sigalg","SHA256withRSA","-validity","10000","-dname","CN=Guardian Production Signing, OU=Android, O=Guardian, C=KR")
  & $keytool @genArgs
  if ($LASTEXITCODE -ne 0 -or -not (Test-Path $keystorePath)) { throw "keytool failed to create production keystore." }
  $exportArgs = @("-exportcert","-keystore",$keystorePath,"-storetype","JKS","-storepass:env","GUARDIAN_KEYSTORE_PASSWORD","-alias",$alias,"-file",$certificatePath)
  & $keytool @exportArgs
  if ($LASTEXITCODE -ne 0 -or -not (Test-Path $certificatePath)) { throw "Could not export public signing certificate." }
  $metadata = [ordered]@{ alias=$alias; storePassword=(ConvertFrom-SecureString $storeSecure); keyPassword=(ConvertFrom-SecureString $keySecure); createdUtc=[DateTime]::UtcNow.ToString("o") }
  $metadata | ConvertTo-Json | Set-Content -Encoding UTF8 -Path $metadataPath
  $acl = Get-Acl $OutputDirectory; $acl.SetAccessRuleProtection($true, $false)
  $identity = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
  $rule = New-Object System.Security.AccessControl.FileSystemAccessRule($identity, "FullControl", "ContainerInherit,ObjectInherit", "None", "Allow")
  $acl.SetAccessRule($rule); Set-Acl -Path $OutputDirectory -AclObject $acl
  $fingerprint = (& $keytool -printcert -file $certificatePath 2>&1 | Select-String "SHA256:" | Select-Object -First 1).ToString().Trim()
  Write-Host "Production signing key created locally; private key remains on this Windows account."
  Write-Host "Keystore: $keystorePath"; Write-Host "Public certificate: $certificatePath"; Write-Host "Certificate fingerprint: $fingerprint"
  Write-Host "Password metadata is DPAPI-protected for this Windows user. Back up keystore and passwords offline in encrypted storage."
  Write-Host "After backup, run this script with -ConfigureGitHubSecrets from the Guardian repository root."
} finally {
  Remove-Item Env:GUARDIAN_KEYSTORE_PASSWORD -ErrorAction SilentlyContinue
  Remove-Item Env:GUARDIAN_PRIVATE_KEY_PASSWORD -ErrorAction SilentlyContinue
  [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($storePtr); [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($keyPtr)
  $storePassword = $null; $keyPassword = $null
}
