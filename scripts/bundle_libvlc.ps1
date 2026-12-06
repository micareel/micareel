$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$outDir = Join-Path $root "desktopApp\build\vlc-runtime"

if ((Test-Path (Join-Path $outDir "libvlc.dll")) -and (Test-Path (Join-Path $outDir "plugins"))) {
    Write-Host "Bundled libvlc runtime already present at $outDir"
    exit 0
}

New-Item -ItemType Directory -Path $outDir -Force | Out-Null

# If VLC is already installed locally on the build machine, reuse its DLLs/plugins directly
$localVlc = @(
    "C:\Program Files\VideoLAN\VLC",
    "C:\Program Files (x86)\VideoLAN\VLC"
) | Where-Object { Test-Path (Join-Path $_ "libvlc.dll") } | Select-Object -First 1

if ($localVlc) {
    Write-Host "Copying libvlc runtime from $localVlc..."
    Copy-Item (Join-Path $localVlc "libvlc.dll") $outDir -Force
    Copy-Item (Join-Path $localVlc "libvlccore.dll") $outDir -Force
    Copy-Item (Join-Path $localVlc "plugins") (Join-Path $outDir "plugins") -Recurse -Force
    Write-Host "Bundled libvlc runtime ready at $outDir"
    exit 0
}

# Otherwise download official VideoLAN 64-bit portable archive (for CI / clean machines)
$vlcVersion = "3.0.21"
$zipUrl = "https://get.videolan.org/vlc/$vlcVersion/win64/vlc-$vlcVersion-win64.zip"
$tempDir = Join-Path $root "desktopApp\build\vlc-temp"
$zipPath = Join-Path $tempDir "vlc-win64.zip"
New-Item -ItemType Directory -Path $tempDir -Force | Out-Null

Write-Host "Downloading portable libvlc ($vlcVersion)..."
Invoke-WebRequest -Uri $zipUrl -OutFile $zipPath -UseBasicParsing
Expand-Archive -Path $zipPath -DestinationPath $tempDir -Force

$extractedRoot = Get-ChildItem -Path $tempDir -Directory | Where-Object { Test-Path (Join-Path $_.FullName "libvlc.dll") } | Select-Object -First 1
if (-not $extractedRoot) {
    throw "Failed to locate libvlc.dll in downloaded VLC archive"
}

Copy-Item (Join-Path $extractedRoot.FullName "libvlc.dll") $outDir -Force
Copy-Item (Join-Path $extractedRoot.FullName "libvlccore.dll") $outDir -Force
Copy-Item (Join-Path $extractedRoot.FullName "plugins") (Join-Path $outDir "plugins") -Recurse -Force

Remove-Item -Path $tempDir -Recurse -Force -ErrorAction SilentlyContinue
Write-Host "Bundled libvlc runtime ready at $outDir"
