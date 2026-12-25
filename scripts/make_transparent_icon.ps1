Add-Type -AssemblyName System.Drawing

$ErrorActionPreference = "Stop"

$candidates = @(
    "desktopApp\src\jvmMain\resources\micareel_icon.png",
    "desktopApp\src\desktop-icons\icon-linux.png",
    "docs\favicon.png"
)

$sourcePath = $candidates | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $sourcePath) {
    throw "Source icon PNG not found! Checked: $($candidates -join ', ')"
}

Write-Host "Reading source icon: $sourcePath"
$rawBytes = [System.IO.File]::ReadAllBytes((Resolve-Path $sourcePath))
$msIn = New-Object System.IO.MemoryStream(,$rawBytes)
$srcImg = [System.Drawing.Bitmap]::FromStream($msIn)

# Copy into 32bpp ARGB bitmap
$work = New-Object System.Drawing.Bitmap($srcImg.Width, $srcImg.Height, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$g = [System.Drawing.Graphics]::FromImage($work)
$g.DrawImage($srcImg, 0, 0, $srcImg.Width, $srcImg.Height)
$g.Dispose()
$srcImg.Dispose()
$msIn.Dispose()

# Remove black/near-black background with smooth edge feathering
$low = 18.0
$high = 48.0
for ($y = 0; $y -lt $work.Height; $y++) {
    for ($x = 0; $x -lt $work.Width; $x++) {
        $c = $work.GetPixel($x, $y)
        if ($c.A -eq 0) { continue }
        $lum = [double][Math]::Max($c.R, [Math]::Max($c.G, $c.B))
        if ($lum -le $low) {
            $work.SetPixel($x, $y, [System.Drawing.Color]::FromArgb(0, 0, 0, 0))
        } elseif ($lum -lt $high) {
            $t = ($lum - $low) / ($high - $low)
            $newA = [int][Math]::Round($t * $c.A)
            if ($newA -le 0) {
                $work.SetPixel($x, $y, [System.Drawing.Color]::FromArgb(0, 0, 0, 0))
            } else {
                # Lightly un-premultiply edge so no dark fringe shows on bright wallpapers
                $r = [int][Math]::Min(255, [Math]::Round($c.R / [Math]::Max($t, 0.25)))
                $gr = [int][Math]::Min(255, [Math]::Round($c.G / [Math]::Max($t, 0.25)))
                $b = [int][Math]::Min(255, [Math]::Round($c.B / [Math]::Max($t, 0.25)))
                $work.SetPixel($x, $y, [System.Drawing.Color]::FromArgb($newA, $r, $gr, $b))
            }
        }
    }
}

# Find bounding box of visible logo pixels so it fills the icon nicely without black padding
$minX = $work.Width; $minY = $work.Height; $maxX = -1; $maxY = -1
for ($y = 0; $y -lt $work.Height; $y++) {
    for ($x = 0; $x -lt $work.Width; $x++) {
        if ($work.GetPixel($x, $y).A -gt 20) {
            if ($x -lt $minX) { $minX = $x }
            if ($y -lt $minY) { $minY = $y }
            if ($x -gt $maxX) { $maxX = $x }
            if ($y -gt $maxY) { $maxY = $y }
        }
    }
}

if ($maxX -lt $minX -or $maxY -lt $minY) {
    throw "Logo bounding box is empty after removing black background."
}

$cropW = $maxX - $minX + 1
$cropH = $maxY - $minY + 1
$cropSide = [Math]::Max($cropW, $cropH)

function New-IconBitmap([int]$size) {
    $bmp = New-Object System.Drawing.Bitmap($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $gr = [System.Drawing.Graphics]::FromImage($bmp)
    $gr.Clear([System.Drawing.Color]::Transparent)
    $gr.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $gr.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
    $gr.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $gr.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality

    # Leave ~10% clean padding around logo
    $targetSpan = $size * 0.84
    $scale = $targetSpan / $cropSide
    $drawW = $cropW * $scale
    $drawH = $cropH * $scale
    $destX = ($size - $drawW) / 2.0
    $destY = ($size - $drawH) / 2.0

    $srcRect = New-Object System.Drawing.Rectangle($minX, $minY, $cropW, $cropH)
    $destRect = New-Object System.Drawing.RectangleF($destX, $destY, $drawW, $drawH)
    $gr.DrawImage($work, $destRect, $srcRect, [System.Drawing.GraphicsUnit]::Pixel)
    $gr.Dispose()
    return $bmp
}

function Get-PngBytes([System.Drawing.Bitmap]$bmp) {
    $ms = New-Object System.IO.MemoryStream
    $bmp.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
    $bytes = $ms.ToArray()
    $ms.Dispose()
    return ,$bytes
}

# Save 512x512 transparent PNGs
$png512 = New-IconBitmap 512
$png512Bytes = Get-PngBytes $png512
$png512.Dispose()

$pngTargets = @(
    "desktopApp\src\jvmMain\resources\micareel_icon.png",
    "desktopApp\src\desktop-icons\icon-linux.png",
    "docs\favicon.png"
)
foreach ($t in $pngTargets) {
    $dir = Split-Path $t -Parent
    if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Path $dir -Force | Out-Null }
    [System.IO.File]::WriteAllBytes($t, $png512Bytes)
    Write-Host "Updated PNG: $t"
}

# Build multi-size transparent PNG-in-ICO (16, 32, 48, 64, 256)
$sizes = @(16, 32, 48, 64, 256)
$pngBlobs = @()
foreach ($s in $sizes) {
    $bmp = New-IconBitmap $s
    $pngBlobs += ,(Get-PngBytes $bmp)
    $bmp.Dispose()
}

$icoPath = "desktopApp\src\desktop-icons\icon-windows.ico"
$icoDir = Split-Path $icoPath -Parent
if ($icoDir -and -not (Test-Path $icoDir)) { New-Item -ItemType Directory -Path $icoDir -Force | Out-Null }

$fs = [System.IO.File]::Create((Join-Path (Get-Location) $icoPath))
$bw = New-Object System.IO.BinaryWriter($fs)
# ICONDIR header
$bw.Write([UInt16]0)            # reserved
$bw.Write([UInt16]1)            # type = 1 (icon)
$bw.Write([UInt16]$sizes.Count) # count

$offset = 6 + (16 * $sizes.Count)
for ($i = 0; $i -lt $sizes.Count; $i++) {
    $s = $sizes[$i]
    $dim = if ($s -ge 256) { [byte]0 } else { [byte]$s }
    $blob = $pngBlobs[$i]
    $bw.Write($dim)                 # width
    $bw.Write($dim)                 # height
    $bw.Write([byte]0)              # color count
    $bw.Write([byte]0)              # reserved
    $bw.Write([UInt16]1)            # planes
    $bw.Write([UInt16]32)           # bit count
    $bw.Write([UInt32]$blob.Length) # bytes in res
    $bw.Write([UInt32]$offset)      # offset
    $offset += $blob.Length
}
foreach ($blob in $pngBlobs) {
    $bw.Write($blob)
}
$bw.Flush()
$bw.Dispose()
$fs.Dispose()
$work.Dispose()

Write-Host "Updated transparent ICO: $icoPath"
Write-Host "Done! Rebuild or push to see the transparent icon on Desktop."
