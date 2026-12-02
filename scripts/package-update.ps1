param(
    [Parameter(Mandatory)] [string] $BuiltApk,
    [Parameter(Mandatory)] [string] $PreviousApk,
    [Parameter(Mandatory)] [string] $SigningLineage,
    [Parameter(Mandatory)] [string] $OutputApk,
    [string] $SigningKey = (Join-Path $env:USERPROFILE '.android/debug.keystore')
)

$ErrorActionPreference = 'Stop'
$expectedSigner = '3dae4d4bc648c31792c61e9e463ab7f9b7ff02de76e326f43fefd232191dbd31'
$firstSigner = '710bb0b6e118d0b4e397e8c252cc1315980d2c373ed66a2e22cfdd14ff113d09'
$buildTools = Join-Path $env:ANDROID_HOME 'build-tools/34.0.0'
$apksigner = Join-Path $buildTools 'apksigner.bat'
$aapt = Join-Path $buildTools 'aapt.exe'
$outputPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputApk)
if (Test-Path -LiteralPath $outputPath) { throw "Output already exists: $outputPath" }

function Read-Package($apk) {
    $badging = & $aapt dump badging $apk
    if ($LASTEXITCODE -ne 0) { throw "Could not read package info: $apk" }
    $match = [regex]::Match(($badging -join "`n"), "(?m)^package: name='app\.vulora' versionCode='(\d+)'")
    if (!$match.Success) { throw "Unexpected application ID: $apk" }
    return [int]$match.Groups[1].Value
}

$previousVersion = Read-Package $PreviousApk
$nextVersion = Read-Package $BuiltApk
if ($nextVersion -le $previousVersion) { throw 'The version code must increase.' }

$tempApk = Join-Path (Split-Path -Parent $outputPath) ("vulora-signing-" + [guid]::NewGuid() + ".apk")
try {
    & $apksigner sign --ks $SigningKey --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android `
        --lineage $SigningLineage --rotation-min-sdk-version 28 --v1-signing-enabled false --v2-signing-enabled false `
        --v3-signing-enabled true --v4-signing-enabled false --out $tempApk $BuiltApk
    if ($LASTEXITCODE -ne 0) { throw 'APK signing failed.' }

    $signature = & $apksigner verify --print-certs $tempApk
    if ($LASTEXITCODE -ne 0 -or !($signature -match "certificate SHA-256 digest: $expectedSigner$")) {
        throw 'The APK does not have the signing certificate used by current installations.'
    }
    $lineage = & $apksigner lineage --in $tempApk --print-certs
    if ($LASTEXITCODE -ne 0 -or !($lineage -match "certificate SHA-256 digest: $firstSigner$")) {
        throw 'The signed APK is missing the certificate for upgrading the first release.'
    }
    Move-Item -LiteralPath $tempApk -Destination $outputPath
    Get-FileHash -LiteralPath $outputPath -Algorithm SHA256
} finally {
    if (Test-Path -LiteralPath $tempApk) { Remove-Item -LiteralPath $tempApk }
}
