# Direct APK build script using Android SDK tools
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

Write-Host "=== Building DSH Mobile APK ===" -ForegroundColor Cyan

# Clean
Remove-Item -Recurse -Force $OutputDir -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$OutputDir\obj" | Out-Null
New-Item -ItemType Directory -Force -Path "$OutputDir\classes" | Out-Null

# Step 1: Compile resources with aapt2
Write-Host "[1/5] Compiling resources..." -ForegroundColor Yellow
$resDirs = Get-ChildItem "$AppSrc\res" -Directory
foreach ($resDir in $resDirs) {
    $files = Get-ChildItem $resDir.FullName -File -Recurse -Filter "*.xml"
    foreach ($file in $files) {
        $relPath = $file.FullName.Substring($AppSrc.Length + 1)
        $outFile = "$OutputDir\obj\" + ($relPath -replace '\\', '.') + ".flat"
        $outDir = Split-Path $outFile -Parent
        New-Item -ItemType Directory -Force -Path $outDir | Out-Null
        & "$BuildTools\aapt2.exe" compile -o "$OutputDir\obj\resources.zip" "$($file.FullName)" 2>&1
        if ($LASTEXITCODE -ne 0 -and $LASTEXITCODE -ne $null) { 
            Write-Host "  Warning: $($file.Name) compile issue" -ForegroundColor Yellow
        }
    }
}

# Step 2: Link resources into APK
Write-Host "[2/5] Linking resources..." -ForegroundColor Yellow
$resZip = "$OutputDir\obj\resources.zip"
if (Test-Path $resZip) {
    & "$BuildTools\aapt2.exe" link -o "$OutputDir\obj\unaligned.apk" `
        -I "$Platform\android.jar" `
        --manifest "$AppSrc\AndroidManifest.xml" `
        -R "$resZip" `
        --auto-add-overlay 2>&1
    if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }
} else {
    & "$BuildTools\aapt2.exe" link -o "$OutputDir\obj\unaligned.apk" `
        -I "$Platform\android.jar" `
        --manifest "$AppSrc\AndroidManifest.xml" `
        --auto-add-overlay 2>&1
    if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }
}

# Step 3: Compile Java sources
Write-Host "[3/5] Compiling Java sources..." -ForegroundColor Yellow
$srcFiles = Get-ChildItem "$AppSrc\java" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
& "$JavaHome\bin\javac.exe" -d "$OutputDir\classes" `
    -cp "$Platform\android.jar" `
    -source 8 -target 8 `
    $srcFiles 2>&1
if ($LASTEXITCODE -ne 0) { throw "javac compilation failed" }

# Step 4: Convert to DEX
Write-Host "[4/5] Converting to DEX..." -ForegroundColor Yellow
$classFiles = Get-ChildItem "$OutputDir\classes" -Recurse -Filter "*.class" | ForEach-Object { $_.FullName }
& "$BuildTools\d8.bat" --lib "$Platform\android.jar" `
    --output "$OutputDir\obj" `
    --min-api 24 `
    $classFiles 2>&1
if ($LASTEXITCODE -ne 0) { throw "d8 conversion failed" }

# Add classes.dex to APK
Write-Host "  Adding classes.dex to APK..." -ForegroundColor Yellow
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$OutputDir\obj\unaligned.apk", 'Update')
$dexPath = "$OutputDir\obj\classes.dex"
if (Test-Path $dexPath) {
    $null = $zip.CreateEntryFromFile($dexPath, "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal)
}
$zip.Dispose()

# Step 5: Align and sign
Write-Host "[5/5] Aligning and signing..." -ForegroundColor Yellow
& "$BuildTools\zipalign.exe" -f -v 4 "$OutputDir\obj\unaligned.apk" "$OutputDir\app-debug.apk" 2>&1

# Generate debug keystore
$keystorePath = "$env:USERPROFILE\.android\debug.keystore"
if (-not (Test-Path $keystorePath)) {
    New-Item -ItemType Directory -Force -Path "$env:USERPROFILE\.android" | Out-Null
    & "$JavaHome\bin\keytool.exe" -genkey -v -keystore $keystorePath `
        -alias androiddebugkey -storepass android -keypass android `
        -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=Android Debug,O=Android,C=US" 2>&1
}

# Sign the APK
& "$BuildTools\apksigner.bat" sign --ks $keystorePath `
    --ks-pass pass:android `
    --ks-key-alias androiddebugkey `
    --key-pass pass:android `
    "$OutputDir\app-debug.apk" 2>&1

Write-Host ""
Write-Host "=== Build Complete ===" -ForegroundColor Green
$apkSize = (Get-Item "$OutputDir\app-debug.apk").Length / 1KB
Write-Host "APK: $OutputDir\app-debug.apk ($([math]::Round($apkSize)) KB)" -ForegroundColor Green
return "$OutputDir\app-debug.apk"