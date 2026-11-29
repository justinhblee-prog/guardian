[CmdletBinding()]
param(
  [string]$OutputDirectory,
  [switch]$ConfigureGitHubSecrets,
  [string]$RestoreEncryptedBackup
)
$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest

$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
. (Join-Path $repositoryRoot 'server/license-api/windows/Guardian-Paths.ps1')
$paths = Get-GuardianPaths -RepositoryRoot $repositoryRoot
if ([string]::IsNullOrWhiteSpace($OutputDirectory)) { $OutputDirectory = $paths.Secrets }
$OutputDirectory = [IO.Path]::GetFullPath($OutputDirectory)

function Convert-SecureStringToPlainText([Security.SecureString]$Value) {
  $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Value)
  try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
  finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}
function ConvertTo-DpapiText([string]$Value) {
  $secure = ConvertTo-SecureString -String $Value -AsPlainText -Force
  return ConvertFrom-SecureString -SecureString $secure
}
function ConvertFrom-DpapiText([string]$Value) {
  $secure = ConvertTo-SecureString -String $Value
  return Convert-SecureStringToPlainText $secure
}
function Protect-OutputDirectory {
  if (-not (Test-Path $OutputDirectory)) { New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null }
  $identity = [Security.Principal.WindowsIdentity]::GetCurrent().Name
  & icacls.exe $OutputDirectory /inheritance:r /grant:r ($identity + ':(OI)(CI)F') '*S-1-5-18:(OI)(CI)F' | Out-Null
  if ($LASTEXITCODE -ne 0) { throw "Could not restrict filter signing key directory ACL." }
}
function Get-ManagedPaths {
  @{
    Private = Join-Path $OutputDirectory 'guardian-filter-signing-private-key.dpapi'
    Backup = Join-Path $OutputDirectory 'guardian-filter-signing-private-key.encrypted.json'
    Public = Join-Path $OutputDirectory 'guardian-filter-manifest-public-key.x509.b64'
    Metadata = Join-Path $OutputDirectory 'guardian-filter-manifest-key-metadata.json'
  }
}
function Assert-NoExistingKeyFiles($Files) {
  $existing = @($Files.Values | Where-Object { Test-Path $_ })
  if ($existing.Count -gt 0) {
    throw ("Existing Guardian filter-manifest signing material was found. Refusing to overwrite or rotate it: " + ($existing -join ', '))
  }
}
function Get-PublicKeyDetails([string]$PrivatePem) {
  $rsa = [Security.Cryptography.RSA]::Create()
  try {
    $rsa.ImportFromPem($PrivatePem)
    $bits = $rsa.KeySize
    if ($bits -lt 2048 -or $bits -gt 4096) { throw 'Filter manifest signing key must be RSA 2048-4096 bits.' }
    $publicBytes = $rsa.ExportSubjectPublicKeyInfo()
    $publicKey = [Convert]::ToBase64String($publicBytes)
    $fingerprint = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($publicBytes)).ToLowerInvariant()
    return [pscustomobject]@{ Rsa = $rsa; PublicBytes = $publicBytes; PublicKey = $publicKey; Fingerprint = $fingerprint; Bits = $bits }
  } catch {
    $rsa.Dispose()
    throw
  }
}
function Save-KeyFiles([string]$PrivatePem, [string]$PublicKey, [string]$Fingerprint, [int]$Bits, [string]$BackupJson) {
  $files = Get-ManagedPaths
  Assert-NoExistingKeyFiles $files
  Protect-OutputDirectory
  [IO.File]::WriteAllText($files.Private, (ConvertTo-DpapiText $PrivatePem), [Text.Encoding]::ASCII)
  [IO.File]::WriteAllText($files.Public, ($PublicKey + [Environment]::NewLine), [Text.Encoding]::ASCII)
  [IO.File]::WriteAllText($files.Backup, ($BackupJson + [Environment]::NewLine), [Text.UTF8Encoding]::new($false))
  $metadata = [ordered]@{
    algorithm = 'RSA-SHA256'
    keySizeBits = $Bits
    alias = 'guardian-filter-manifest'
    publicKeyX509Base64 = $PublicKey
    publicKeySha256 = $Fingerprint
    createdAtUtc = [DateTime]::UtcNow.ToString('o')
    privateKeyFile = [IO.Path]::GetFileName($files.Private)
    encryptedBackupFile = [IO.Path]::GetFileName($files.Backup)
    publicKeyFile = [IO.Path]::GetFileName($files.Public)
    privateKeyProtection = 'Windows DPAPI current-user'
    portableBackupProtection = 'AES-256-GCM, PBKDF2-HMAC-SHA256, 600000 iterations'
  }
  [IO.File]::WriteAllText($files.Metadata, (($metadata | ConvertTo-Json -Depth 4) + [Environment]::NewLine), [Text.UTF8Encoding]::new($false))
}
function Set-GitHubSecretFromMemory([string]$Name, [string]$Value) {
  $psi = New-Object System.Diagnostics.ProcessStartInfo
  $psi.FileName = 'gh'
  $psi.Arguments = "secret set $Name"
  $psi.UseShellExecute = $false
  $psi.RedirectStandardInput = $true
  $psi.RedirectStandardOutput = $true
  $psi.RedirectStandardError = $true
  $process = New-Object System.Diagnostics.Process
  $process.StartInfo = $psi
  if (-not $process.Start()) { throw "Could not start GitHub CLI for $Name." }
  $process.StandardInput.Write($Value)
  $process.StandardInput.Close()
  $stdout = $process.StandardOutput.ReadToEnd()
  $stderr = $process.StandardError.ReadToEnd()
  $process.WaitForExit()
  if ($process.ExitCode -ne 0) { throw "GitHub secret upload failed for $Name. $stderr" }
  Write-Host "GitHub Actions secret configured: $Name"
}
function Configure-GitHub {
  $files = Get-ManagedPaths
  foreach ($file in $files.Values) {
    if (-not (Test-Path $file)) { throw "Owner filter signing key files are incomplete: $file" }
  }
  $expectedSecretsDirectory = [IO.Path]::GetFullPath($paths.Secrets)
  if (-not $OutputDirectory.Equals($expectedSecretsDirectory, [StringComparison]::OrdinalIgnoreCase)) {
    throw "GitHub registration requires the canonical Guardian secrets directory: $expectedSecretsDirectory"
  }
  if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { throw 'GitHub CLI (gh) is required.' }
  $repository = (& gh repo view --json nameWithOwner --jq .nameWithOwner 2>$null).Trim()
  if ($LASTEXITCODE -ne 0 -or $repository -ne 'justinhblee-prog/guardian') {
    throw "GitHub CLI must be authenticated in justinhblee-prog/guardian. Detected: $repository"
  }
  $secretJson = & gh secret list --json name 2>$null
  if ($LASTEXITCODE -ne 0) { throw 'Could not inspect existing Actions secret names; refusing to change filter signing configuration.' }
  $secretNames = @($secretJson | ConvertFrom-Json | ForEach-Object { $_.name })
  $variableJson = & gh variable list --json name 2>$null
  if ($LASTEXITCODE -ne 0) { throw 'Could not inspect existing Actions variable names; refusing to change filter signing configuration.' }
  $variableNames = @($variableJson | ConvertFrom-Json | ForEach-Object { $_.name })
  if ($secretNames -contains 'GUARDIAN_FILTER_SIGNING_PRIVATE_KEY' -or
      $variableNames -contains 'GUARDIAN_MANIFEST_PUBLIC_KEY' -or
      $variableNames -contains 'GUARDIAN_MANIFEST_BASE_URL') {
    throw 'Existing filter manifest signing secret or public variables already exist. Refusing to overwrite a potentially active signing key.'
  }

  $privatePem = ConvertFrom-DpapiText (Get-Content -Raw $files.Private)
  $details = Get-PublicKeyDetails $privatePem
  try {
    $metadata = Get-Content -Raw $files.Metadata | ConvertFrom-Json
    $publicKey = (Get-Content -Raw $files.Public).Trim()
    if ($metadata.publicKeySha256 -ne $details.Fingerprint -or
        $metadata.publicKeyX509Base64 -ne $details.PublicKey -or
        $publicKey -ne $details.PublicKey) {
      throw 'Local private key, public key and metadata do not match. No GitHub settings were changed.'
    }
    $secretCreated = $false
    $publicVariableCreated = $false
    $urlVariableCreated = $false
    try {
      Set-GitHubSecretFromMemory 'GUARDIAN_FILTER_SIGNING_PRIVATE_KEY' $privatePem
      $secretCreated = $true
      & gh variable set GUARDIAN_MANIFEST_PUBLIC_KEY --body $details.PublicKey
      if ($LASTEXITCODE -ne 0) { throw 'Could not register GUARDIAN_MANIFEST_PUBLIC_KEY.' }
      $publicVariableCreated = $true
      $baseUrl = 'https://raw.githubusercontent.com/justinhblee-prog/guardian/guardian-filter-data/'
      & gh variable set GUARDIAN_MANIFEST_BASE_URL --body $baseUrl
      if ($LASTEXITCODE -ne 0) { throw 'Could not register GUARDIAN_MANIFEST_BASE_URL.' }
      $urlVariableCreated = $true
    } catch {
      if ($urlVariableCreated) { & gh variable delete GUARDIAN_MANIFEST_BASE_URL 2>$null | Out-Null }
      if ($publicVariableCreated) { & gh variable delete GUARDIAN_MANIFEST_PUBLIC_KEY 2>$null | Out-Null }
      if ($secretCreated) { & gh secret delete GUARDIAN_FILTER_SIGNING_PRIVATE_KEY 2>$null | Out-Null }
      throw
    }
    Write-Host 'Filter manifest signing key registered with GitHub Actions.'
    Write-Host "Pinned public-key SHA-256: $($details.Fingerprint)"
    Write-Host "Manifest origin: $baseUrl"
  } finally {
    $details.Rsa.Dispose()
    $privatePem = $null
  }
}
function New-OwnerKey {
  $files = Get-ManagedPaths
  Assert-NoExistingKeyFiles $files
  Protect-OutputDirectory
  $backupSecure = Read-Host 'Create a strong unique portable-backup passphrase (minimum 20 characters)' -AsSecureString
  $backupConfirmSecure = Read-Host 'Confirm the portable-backup passphrase' -AsSecureString
  $backupPassword = Convert-SecureStringToPlainText $backupSecure
  $backupConfirm = Convert-SecureStringToPlainText $backupConfirmSecure
  if ($backupPassword.Length -lt 20) { throw 'Portable-backup passphrase must contain at least 20 characters.' }
  if (-not [string]::Equals($backupPassword, $backupConfirm, [StringComparison]::Ordinal)) {
    throw 'Portable-backup passphrases do not match.'
  }

  $rsa = [Security.Cryptography.RSA]::Create(3072)
  try {
    $privatePem = $rsa.ExportPkcs8PrivateKeyPem()
    $publicBytes = $rsa.ExportSubjectPublicKeyInfo()
    $publicKey = [Convert]::ToBase64String($publicBytes)
    $fingerprint = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($publicBytes)).ToLowerInvariant()
    $passwordBytes = [Text.Encoding]::UTF8.GetBytes($backupPassword)
    $salt = [Security.Cryptography.RandomNumberGenerator]::GetBytes(16)
    $nonce = [Security.Cryptography.RandomNumberGenerator]::GetBytes(12)
    $derivedKey = [Security.Cryptography.Rfc2898DeriveBytes]::Pbkdf2(
      $passwordBytes, $salt, 600000, [Security.Cryptography.HashAlgorithmName]::SHA256, 32
    )
    $plainBytes = [Text.Encoding]::UTF8.GetBytes($privatePem)
    $ciphertext = New-Object byte[] $plainBytes.Length
    $tag = New-Object byte[] 16
    $aes = [Security.Cryptography.AesGcm]::new($derivedKey, 16)
    try { $aes.Encrypt($nonce, $plainBytes, $ciphertext, $tag) }
    finally { $aes.Dispose() }
    $backup = [ordered]@{
      backupVersion = 1
      algorithm = 'RSA-SHA256'
      keySizeBits = 3072
      publicKeyX509Base64 = $publicKey
      publicKeySha256 = $fingerprint
      kdf = 'PBKDF2-HMAC-SHA256'
      iterations = 600000
      encryption = 'AES-256-GCM'
      saltBase64 = [Convert]::ToBase64String($salt)
      nonceBase64 = [Convert]::ToBase64String($nonce)
      tagBase64 = [Convert]::ToBase64String($tag)
      ciphertextBase64 = [Convert]::ToBase64String($ciphertext)
    }
    Save-KeyFiles $privatePem $publicKey $fingerprint 3072 (($backup | ConvertTo-Json -Depth 4))
    Write-Host 'Owner-controlled filter manifest signing key generated.'
    Write-Host "Public-key SHA-256: $fingerprint"
    Write-Host "Public key file: $($files.Public)"
    Write-Host "Encrypted portable backup: $($files.Backup)"
    Write-Host 'The private key is stored locally using current-user DPAPI; only the encrypted backup is portable.'
    $privatePem = $null
  } finally {
    $rsa.Dispose()
    $backupPassword = $null
    $backupConfirm = $null
    $passwordBytes = $null
    $encrypted = $null
  }
}
function Restore-OwnerKey([string]$BackupPath) {
  $files = Get-ManagedPaths
  Assert-NoExistingKeyFiles $files
  $backup = Get-Content -Raw $BackupPath | ConvertFrom-Json
  if ($backup.backupVersion -ne 1 -or $backup.algorithm -ne 'RSA-SHA256' -or
      $backup.kdf -ne 'PBKDF2-HMAC-SHA256' -or $backup.encryption -ne 'AES-256-GCM' -or
      $backup.iterations -ne 600000 -or $backup.keySizeBits -lt 2048 -or $backup.keySizeBits -gt 4096) {
    throw 'Encrypted filter signing backup metadata is invalid or unsupported.'
  }
  $backupSecure = Read-Host 'Enter the portable-backup passphrase' -AsSecureString
  $password = Convert-SecureStringToPlainText $backupSecure
  $passwordBytes = [Text.Encoding]::UTF8.GetBytes($password)
  $salt = [Convert]::FromBase64String($backup.saltBase64)
  $nonce = [Convert]::FromBase64String($backup.nonceBase64)
  $tag = [Convert]::FromBase64String($backup.tagBase64)
  $ciphertext = [Convert]::FromBase64String($backup.ciphertextBase64)
  if ($salt.Length -ne 16 -or $nonce.Length -ne 12 -or $tag.Length -ne 16 -or $ciphertext.Length -lt 100 -or $ciphertext.Length -gt 32768) {
    throw 'Encrypted filter signing backup payload has invalid dimensions.'
  }
  $derivedKey = [Security.Cryptography.Rfc2898DeriveBytes]::Pbkdf2(
    $passwordBytes, $salt, 600000, [Security.Cryptography.HashAlgorithmName]::SHA256, 32
  )
  $plainBytes = New-Object byte[] $ciphertext.Length
  $aes = [Security.Cryptography.AesGcm]::new($derivedKey, 16)
  try {
    $aes.Decrypt($nonce, $ciphertext, $tag, $plainBytes)
  } catch {
    throw 'Could not decrypt the portable backup. Check the passphrase and backup integrity.'
  } finally {
    $aes.Dispose()
  }
  $privatePem = [Text.Encoding]::UTF8.GetString($plainBytes)
  $rsa = [Security.Cryptography.RSA]::Create()
  try {
    $rsa.ImportFromPem($privatePem)
    if ($rsa.KeySize -ne $backup.keySizeBits) { throw 'Restored filter signing key size does not match backup metadata.' }
    $publicBytes = $rsa.ExportSubjectPublicKeyInfo()
    $publicKey = [Convert]::ToBase64String($publicBytes)
    $fingerprint = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($publicBytes)).ToLowerInvariant()
    if ($publicKey -ne $backup.publicKeyX509Base64 -or $fingerprint -ne $backup.publicKeySha256) {
      throw 'Restored filter signing key does not match the backup public-key fingerprint.'
    }
    $backupJson = Get-Content -Raw $BackupPath
    Save-KeyFiles $privatePem $publicKey $fingerprint $rsa.KeySize $backupJson
    Write-Host 'Encrypted filter manifest signing key restored to the current Windows user DPAPI store.'
    Write-Host "Restored public-key SHA-256: $fingerprint"
  } finally {
    $rsa.Dispose()
    $password = $null
    $passwordBytes = $null
    $derivedKey = $null
    $plainBytes = $null
    $privatePem = $null
  }
}

if ($RestoreEncryptedBackup) {
  Restore-OwnerKey $RestoreEncryptedBackup
} else {
  New-OwnerKey
}
if ($ConfigureGitHubSecrets) { Configure-GitHub }
