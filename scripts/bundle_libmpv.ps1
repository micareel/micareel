$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$outDir = Join-Path $root "desktopApp\build\mpv-runtime"
$targetDll = Join-Path $outDir "libmpv-2.dll"

if (Test-Path $targetDll) {
    Write-Host "Bundled libmpv runtime already present at $outDir"
    exit 0
}

New-Item -ItemType Directory -Path $outDir -Force | Out-Null

# Check if already downloaded into AppData by MicaReel
$appDataDll = Join-Path $env:APPDATA "MicaReel\mpv\libmpv-2.dll"
if (Test-Path $appDataDll) {
    Write-Host "Copying libmpv-2.dll from $appDataDll..."
    Copy-Item $appDataDll $targetDll -Force
    exit 0
}

$headers = @{
    "Accept" = "application/vnd.github+json"
    "User-Agent" = "MicaReel-Build"
}

$assetUrl = $null
foreach ($apiUrl in @(
    "https://api.github.com/repos/zhongfly/mpv-winbuild/releases/latest",
    "https://api.github.com/repos/mpv-player/mpv/releases/latest"
)) {
    try {
        $release = Invoke-RestMethod -Uri $apiUrl -Headers $headers
        $asset = $release.assets | Where-Object {
            $_.name -like "mpv-dev-x86_64-*" -and $_.name -notlike "*-v3-*" -and $_.name -like "*.7z"
        } | Select-Object -First 1
        if (-not $asset) {
            $asset = $release.assets | Where-Object {
                $_.name -like "mpv-dev-x86_64*.7z"
            } | Select-Object -First 1
        }
        if ($asset) {
            $assetUrl = $asset.browser_download_url
            break
        }
    } catch {
        continue
    }
}

if (-not $assetUrl) {
    throw "Failed to locate Windows libmpv release archive"
}

$tempDir = Join-Path $root "desktopApp\build\mpv-temp"
$archivePath = Join-Path $tempDir "libmpv.7z"
New-Item -ItemType Directory -Path $tempDir -Force | Out-Null

Write-Host "Downloading libmpv archive from $assetUrl..."
Invoke-WebRequest -Uri $assetUrl -OutFile $archivePath -UseBasicParsing

$sevenZip = Get-Command "7z.exe" -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source
if (-not $sevenZip) {
    $sevenZip = @(
        "C:\Program Files\7-Zip\7z.exe",
        "C:\Program Files (x86)\7-Zip\7z.exe"
    ) | Where-Object { Test-Path $_ } | Select-Object -First 1
}

if (-not $sevenZip) {
    Write-Warning "7z.exe not found; MicaReel will auto-download libmpv-2.dll on first playback."
    Remove-Item -Path $tempDir -Recurse -Force -ErrorAction SilentlyContinue
    exit 0
}

& $sevenZip e $archivePath "-o$outDir" "*.dll" -r -y | Out-Null
Remove-Item -Path $tempDir -Recurse -Force -ErrorAction SilentlyContinue

if (-not (Test-Path $targetDll)) {
    throw "Failed to extract libmpv-2.dll"
}

Write-Host "Bundled libmpv runtime ready at $outDir"
