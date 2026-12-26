# ArcSkin one-click release build script
# Usage: powershell -ExecutionPolicy Bypass -File .\build.ps1
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not $env:JAVA_HOME -and (Test-Path 'D:\AndroidDev\jdk25')) {
    $env:JAVA_HOME = 'D:\AndroidDev\jdk25'
}
if ($env:JAVA_HOME) {
    $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
}

Write-Host '== 1) Regenerate skin PNG assets ==' -ForegroundColor Cyan
python "$root\tools\generate_skin.py" "$root\app\src\main\assets\arcskin"
if ($LASTEXITCODE -ne 0) { throw "Skin generator failed with exit code $LASTEXITCODE" }

Write-Host '== 2) Assemble release APK ==' -ForegroundColor Cyan
Push-Location $root
try {
    & "$root\gradlew.bat" :app:assembleRelease --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed with exit code $LASTEXITCODE" }
} finally {
    Pop-Location
}

$apk = Join-Path $root 'app\build\outputs\apk\release\app-release.apk'
if (-not (Test-Path $apk)) { throw "Release APK not found: $apk" }

Write-Host '== 3) Copy to dist/ ==' -ForegroundColor Cyan
$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Force -Path $dist | Out-Null
$out = Join-Path $dist 'ArcSkin-v2.4.1.apk'
Copy-Item $apk $out -Force
Get-Item $out | ForEach-Object { "   {0}  {1:N2} MB" -f $_.Name, ($_.Length / 1MB) }

Write-Host '== 4) Verify APK signature ==' -ForegroundColor Cyan
$sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { 'D:\AndroidDev\sdk' }
$bt = Get-ChildItem (Join-Path $sdkRoot 'build-tools') -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1 -ExpandProperty FullName
if ($bt -and (Test-Path (Join-Path $bt 'apksigner.bat'))) {
    & (Join-Path $bt 'apksigner.bat') verify $out
    if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed' }
    "   Signature OK"
} else {
    Write-Host '   (apksigner not found; skipped verify)' -ForegroundColor Yellow
}
Get-FileHash $out -Algorithm SHA256 | ForEach-Object { "   SHA256: $($_.Hash)" }
