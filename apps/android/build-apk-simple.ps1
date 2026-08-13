# Simple APK build using aapt (not aapt2)
param(
    [string]$SdkRoot = "C:\Users\a\Android\Sdk",
    [string]$JavaHome = "I:\jdk17"
)

$ErrorActionPreference = "Stop"
$BuildTools = "$SdkRoot\build-tools\33.0.0"
$Platform = "$SdkRoot\platforms\android-33"
$AppDir = $PSScriptRoot
$AppSrc = "$AppDir\app\src\main"
$OutputDir = "$AppDir\build\apk"
$env:JAVA_HOME = $JavaHome
$env:PATH = "$JavaHome\bin;$env:PATH"

Write-Host "=== Building DSH Mobile APK (Simple Mode) ===" -ForegroundColor Cyan

# Clean
Remove-Item -Recurse -Force $OutputDir -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$OutputDir\classes" | Out-Null
New-Item -ItemType Directory -Force -Path "$OutputDir\obj" | Out-Null

# Step 1: Compile Java sources
Write-Host "[1/3] Compiling Java sources..." -ForegroundColor Yellow
$srcFiles = Get-ChildItem "$AppSrc\java" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
$javacOutput = & "$JavaHome\bin\javac.exe" -d "$OutputDir\classes" -cp "$Platform\android.jar" -source 8 -target 8 $srcFiles 2>&1
$javacExit = $LASTEXITCODE
$javacOutput | ForEach-Object { Write-Host $_ }
if ($javacExit -ne 0) { throw "javac compilation failed" }
Write-Host "  Java compilation OK" -ForegroundColor Green

# Step 2: Convert to DEX
Write-Host "[2/3] Converting to DEX..." -ForegroundColor Yellow
$classFiles = Get-ChildItem "$OutputDir\classes" -Recurse -Filter "*.class" | ForEach-Object { $_.FullName }
& "$BuildTools\d8.bat" --lib "$Platform\android.jar" --output "$OutputDir\obj" --min-api 24 $classFiles 2>&1
if ($LASTEXITCODE -ne 0) { throw "d8 conversion failed" }
Write-Host "  DEX conversion OK" -ForegroundColor Green

# Step 3: Package APK with aapt
Write-Host "[3/3] Packaging APK..." -ForegroundColor Yellow
$resDirs = "$AppSrc\res"
$manifest = "$AppSrc\AndroidManifest.xml"
$assetsDir = "$AppSrc\assets"
if (-not (Test-Path $assetsDir)) { New-Item -ItemType Directory -Force -Path $assetsDir | Out-Null }
$dexPath = "$OutputDir\obj\classes.dex"

# Create APK with aapt
& "$BuildTools\aapt.exe" package -f -M $manifest -S $resDirs -I "$Platform\android.jar" -F "$OutputDir\obj\app-unsigned.apk" $assetsDir 2>&1
if ($LASTEXITCODE -ne 0) { throw "aapt package failed" }

# Add classes.dex to APK
Add-Type -AssemblyName System.IO.Compression.FileSystem
if (Test-Path $dexPath) {
    $zip = [System.IO.Compression.ZipFile]::Open("$OutputDir\obj\app-unsigned.apk", 'Update')
    $null = $zip.CreateEntryFromFile($dexPath, "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal)
    $zip.Dispose()
    Write-Host "  Added classes.dex" -ForegroundColor Green
}

# Align
& "$BuildTools\zipalign.exe" -f -v 4 "$OutputDir\obj\app-unsigned.apk" "$OutputDir\app-debug-unsigned.apk" 2>&1

# Generate debug keystore
$keystorePath = "$env:USERPROFILE\.android\debug.keystore"
if (-not (Test-Path $keystorePath)) {
    New-Item -ItemType Directory -Force -Path "$env:USERPROFILE\.android" | Out-Null
    & "$JavaHome\bin\keytool.exe" -genkey -v -keystore $keystorePath -alias androiddebugkey -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US" 2>&1
}

# Sign
& "$BuildTools\apksigner.bat" sign --ks $keystorePath --ks-pass pass:android --ks-key-alias androiddebugkey --key-pass pass:android "$OutputDir\app-debug-unsigned.apk" 2>&1
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

# Rename
Copy-Item "$OutputDir\app-debug-unsigned.apk" "$OutputDir\app-debug.apk" -Force

Write-Host ""
Write-Host "=== Build Complete ===" -ForegroundColor Green
$apkSize = (Get-Item "$OutputDir\app-debug.apk").Length / 1KB
Write-Host "APK: $OutputDir\app-debug.apk ($([math]::Round($apkSize)) KB)" -ForegroundColor Green
return "$OutputDir\app-debug.apk"