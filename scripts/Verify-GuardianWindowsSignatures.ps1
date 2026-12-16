[CmdletBinding()]
param(
    [string]$Root = (Split-Path -Parent $PSScriptRoot),
    [string[]]$Paths = @(),
    [switch]$RequireSigned
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

if ([string]::IsNullOrWhiteSpace($Root)) {
    throw 'Repository root was not provided.'
}
$rootFull = [IO.Path]::GetFullPath($Root)

if ($Paths.Count -eq 0) {
    $autoPaths = @(
        (Join-Path $rootFull 'dist/GuardianAdBlock/GuardianAdBlock.exe'),
        (Join-Path $rootFull 'dist/GuardianDnsProxy/GuardianDnsProxy.exe')
    )
    $installerDirectory = Join-Path $rootFull 'dist/installer'
    if (Test-Path -LiteralPath $installerDirectory -PathType Container) {
        $installer = Get-ChildItem -LiteralPath $installerDirectory -Filter 'Guardian-AdBlock-Windows-Setup-*.exe' -File |
            Sort-Object -Property Name |
            Select-Object -First 1
        if ($null -ne $installer) {
            $autoPaths += $installer.FullName
        }
    }
    $Paths = $autoPaths
}

$signedBuildExpected = $RequireSigned.IsPresent -or -not [string]::IsNullOrWhiteSpace($env:GUARDIAN_SIGNING_CERT_BASE64)
$missing = @()
$failed = @()
$verifiedCount = 0
$unsignedCount = 0

foreach ($candidate in $Paths) {
    $file = if ([IO.Path]::IsPathRooted($candidate)) {
        $candidate
    } else {
        Join-Path $rootFull $candidate
    }
    $file = [IO.Path]::GetFullPath($file)
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) {
        $missing += $file
        continue
    }

    $signature = Get-AuthenticodeSignature -FilePath $file
    if ($signature.Status -eq 'Valid') {
        $subject = if ($null -ne $signature.SignerCertificate) { $signature.SignerCertificate.Subject } else { 'unknown signer' }
        Write-Host "SIGNED   $file => Valid ($subject)"
        $verifiedCount++
    } elseif ($signature.Status -eq 'NotSigned') {
        if ($signedBuildExpected) {
            Write-Host "UNSIGNED $file => NotSigned"
            $failed += "$file : NotSigned (a valid Authenticode signature is required)"
        } else {
            Write-Warning "UNSIGNED $file => NotSigned (development build; SmartScreen may warn)"
            $unsignedCount++
        }
    } else {
        Write-Host "INVALID  $file => $($signature.Status): $($signature.StatusMessage)"
        $failed += "$file : $($signature.Status)"
    }
}

if ($missing.Count -gt 0) {
    throw ('Guardian Windows build artifact(s) not found: ' + ($missing -join ', ') + '. Build them with scripts/build_windows.ps1 first.')
}
if ($failed.Count -gt 0) {
    throw ('Guardian Windows signature verification failed: ' + ($failed -join '; '))
}

Write-Host "Windows signature verification complete: $verifiedCount signed, $unsignedCount unsigned development artifact(s)."
