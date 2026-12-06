$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

if (-not $env:JAVA_HOME) {
    $jdk17 = "C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"
    if (Test-Path $jdk17) {
        $env:JAVA_HOME = $jdk17
    }
}

Write-Host "[1/3] Building MicaReel distributable app..."
& .\gradlew.bat :desktopApp:createDistributable --no-daemon
if ($LASTEXITCODE -ne 0) {
    throw "Gradle createDistributable failed with exit code $LASTEXITCODE"
}

Write-Host "[2/3] Bundling native libmpv (FFmpeg + D3D11) playback runtime..."
& powershell -ExecutionPolicy Bypass -File "$PSScriptRoot\bundle_libmpv.ps1"

$iscc = Get-Command "iscc.exe" -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source
if (-not $iscc) {
    $candidates = @(
        "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe",
        "${env:ProgramFiles}\Inno Setup 6\ISCC.exe",
        "${env:LocalAppData}\Programs\Inno Setup 6\ISCC.exe"
    )
    $iscc = $candidates | Where-Object { Test-Path $_ } | Select-Object -First 1
}

if (-not $iscc) {
    Write-Warning "Inno Setup (ISCC.exe) not found."
    Write-Host "Install it once with: winget install JRSoftware.InnoSetup"
    Write-Host "Portable app already built at: $root\desktopApp\build\compose\binaries\main\app\MicaReel\MicaReel.exe"
    exit 0
}

Write-Host "[2/2] Packaging one-click Postman-style installer EXE..."
& $iscc "$PSScriptRoot\MicaReelSetup.iss"
if ($LASTEXITCODE -ne 0) {
    throw "Inno Setup failed with exit code $LASTEXITCODE"
}

$outExe = "$root\desktopApp\build\compose\binaries\main\MicaReel-Setup-1.0.0.exe"
Write-Host "Done! One-click installer ready at:"
Write-Host "  $outExe"
