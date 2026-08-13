# Final APK build script - handles R.java generation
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
$PkgName = "com.dsh.mobile"

Write-Host "=== Building DSH Mobile APK ===" -ForegroundColor Cyan

# Clean
Remove-Item -Recurse -Force $OutputDir -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$OutputDir\classes", "$OutputDir\obj", "$OutputDir\gen" | Out-Null

# Step 1: Generate R.java with aapt2
Write-Host "[1/6] Generating R.java..." -ForegroundColor Yellow
$manifest = "$AppSrc\AndroidManifest.xml"
$resDir = "$AppSrc\res"

& "$BuildTools\aapt2.exe" compile -o "$OutputDir\obj\res.zip" --dir $resDir 2>&1
if ($LASTEXITCODE -ne 0) { Write-Host "  Warning: aapt2 compile incomplete" -ForegroundColor Yellow }

& "$BuildTools\aapt2.exe" link -o "$OutputDir\obj\app-unsigned.apk" -I "$Platform\android.jar" --manifest $manifest --java "$OutputDir\gen" --auto-add-overlay 2>&1
if ($LASTEXITCODE -ne 0) { 
    Write-Host "  aapt2 link failed, trying without R.java generation..." -ForegroundColor Yellow
    & "$BuildTools\aapt2.exe" link -o "$OutputDir\obj\app-unsigned.apk" -I "$Platform\android.jar" --manifest $manifest --auto-add-overlay 2>&1
    if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }
}

# Step 2: Compile Java sources
Write-Host "[2/6] Compiling Java sources..." -ForegroundColor Yellow
$srcFiles = Get-ChildItem "$AppSrc\java" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
$genFiles = Get-ChildItem "$OutputDir\gen" -Recurse -Filter "*.java" -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }
$allSrc = $srcFiles + $genFiles
& "$JavaHome\bin\javac.exe" -d "$OutputDir\classes" -cp "$Platform\android.jar" -encoding UTF-8 -source 8 -target 8 $allSrc 2>&1
if ($LASTEXITCODE -ne 0) { throw "javac compilation failed" }
Write-Host "  Java compilation OK" -ForegroundColor Green

# Step 3: Convert to DEX
Write-Host "[3/6] Converting to DEX..." -ForegroundColor Yellow
$classFiles = Get-ChildItem "$OutputDir\classes" -Recurse -Filter "*.class" | ForEach-Object { $_.FullName }
& "$BuildTools\d8.bat" --lib "$Platform\android.jar" --output "$OutputDir\obj" --min-api 24 $classFiles 2>&1
if ($LASTEXITCODE -ne 0) { throw "d8 conversion failed" }
Write-Host "  DEX conversion OK" -ForegroundColor Green

# Step 4: Add classes.dex to APK
Write-Host "[4/6] Adding classes.dex..." -ForegroundColor Yellow
$dexPath = "$OutputDir\obj\classes.dex"
if (Test-Path $dexPath) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::Open("$OutputDir\obj\app-unsigned.apk", 'Update')
    $null = $zip.CreateEntryFromFile($dexPath, "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal)
    $zip.Dispose()
    Write-Host "  Added classes.dex" -ForegroundColor Green
} else {
    throw "classes.dex not found"
}

# Step 5: Align
Write-Host "[5/6] Aligning..." -ForegroundColor Yellow
& "$BuildTools\zipalign.exe" -f -v 4 "$OutputDir\obj\app-unsigned.apk" "$OutputDir\app-debug-unsigned.apk" 2>&1 | Out-Null
Write-Host "  Aligned" -ForegroundColor Green

# Step 6: Sign
Write-Host "[6/6] Signing..." -ForegroundColor Yellow
$keystorePath = "$env:USERPROFILE\.android\debug.keystore"
if (-not (Test-Path $keystorePath)) {
    New-Item -ItemType Directory -Force -Path "$env:USERPROFILE\.android" | Out-Null
    & "$JavaHome\bin\keytool.exe" -genkey -v -keystore $keystorePath -alias androiddebugkey -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US" 2>&1
}
& "$BuildTools\apksigner.bat" sign --ks $keystorePath --ks-pass pass:android --ks-key-alias androiddebugkey --key-pass pass:android "$OutputDir\app-debug-unsigned.apk" 2>&1
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
Copy-Item "$OutputDir\app-debug-unsigned.apk" "$OutputDir\app-debug.apk" -Force

Write-Host ""
Write-Host "=== Build Complete ===" -ForegroundColor Green
$apkSize = (Get-Item "$OutputDir\app-debug.apk").Length / 1KB
Write-Host "APK: $OutputDir\app-debug.apk ($([math]::Round($apkSize)) KB)" -ForegroundColor Green
return "$OutputDir\app-debug.apk"