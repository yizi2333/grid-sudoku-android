param(
    [string]$Sdk = $env:ANDROID_HOME,
    [switch]$ReuseBuild
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
if (-not $Sdk) { $Sdk = Join-Path $project '.tooling\android-sdk' }
$tools = Join-Path $Sdk 'build-tools\36.0.0'
$signer = Join-Path $tools 'apksigner.bat'
$zipalign = Join-Path $tools 'zipalign.exe'
$keytool = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\keytool.exe' } else { 'keytool.exe' }
$signingDir = Join-Path $project '.tooling\signing'
$store = Join-Path $signingDir 'grid-sudoku.p12'
$storedPassword = Join-Path $signingDir 'password.dpapi'
$outputDir = Join-Path $project 'dist'
$unsigned = Join-Path $project 'app\build\outputs\apk\release\app-release-unsigned.apk'

if (-not (Test-Path -LiteralPath $signer)) { throw "Missing Android Build Tools 36.0.0 at $tools" }
if (-not $ReuseBuild) {
    $env:ANDROID_HOME = $Sdk
    Push-Location $project
    try {
        & '.\gradlew.bat' --no-daemon :app:assembleRelease
        if ($LASTEXITCODE) { throw 'Gradle build failed' }
    } finally {
        Pop-Location
    }
}

$metadata = Get-Content -LiteralPath (Join-Path (Split-Path -Parent $unsigned) 'output-metadata.json') -Raw | ConvertFrom-Json
$version = $metadata.elements[0].versionName
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Invalid release version' }
$apkName = "GridSudoku-$version.apk"
$apk = Join-Path $outputDir $apkName
New-Item -ItemType Directory -Force -Path $signingDir, $outputDir | Out-Null
if (-not (Test-Path -LiteralPath $storedPassword)) {
    if (Test-Path -LiteralPath $store) { throw 'The existing signing key is missing its password file' }
    $bytes = [byte[]]::new(24)
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $securePassword = ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force
    $securePassword | ConvertFrom-SecureString | Set-Content -LiteralPath $storedPassword -Encoding ascii
} else {
    $securePassword = Get-Content -LiteralPath $storedPassword | ConvertTo-SecureString
}
$credential = [PSCredential]::new('grid-sudoku', $securePassword)
$env:GRID_SUDOKU_KEY_PASS = $credential.GetNetworkCredential().Password
try {
    if (-not (Test-Path -LiteralPath $store)) {
        $keyArgs = @('-genkeypair', '-storetype', 'PKCS12', '-keystore', $store, '-alias', 'grid-sudoku',
            '-storepass:env', 'GRID_SUDOKU_KEY_PASS', '-keyalg', 'RSA', '-keysize', '3072', '-validity', '10950',
            '-dname', 'CN=Grid Sudoku Local Release')
        & $keytool @keyArgs
        if ($LASTEXITCODE) { throw 'Unable to create release signing key' }
    }
    & $zipalign -c -P 16 4 $unsigned
    if ($LASTEXITCODE) { throw 'Unsigned APK is not zip-aligned' }
    & $signer sign --ks $store --ks-key-alias grid-sudoku --ks-pass env:GRID_SUDOKU_KEY_PASS --v4-signing-enabled false --out $apk $unsigned
    if ($LASTEXITCODE) { throw 'APK signing failed' }
    & $signer verify --verbose --print-certs $apk
    if ($LASTEXITCODE) { throw 'APK signature verification failed' }
} finally {
    Remove-Item Env:GRID_SUDOKU_KEY_PASS -ErrorAction SilentlyContinue
}
$hash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
$checksumFile = Join-Path $outputDir 'SHA256SUMS.txt'
$checksums = if (Test-Path -LiteralPath $checksumFile) {
    Get-Content -LiteralPath $checksumFile | Where-Object { -not $_.EndsWith("  $apkName") }
}
(@($checksums | Where-Object { $_ }) + "$hash  $apkName") | Set-Content -LiteralPath $checksumFile -Encoding ascii
Write-Output "APK: $apk"
Write-Output "SHA-256: $hash"
