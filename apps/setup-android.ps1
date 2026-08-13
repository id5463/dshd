# DSH Mobile - Android Setup Script
# Run this script to set up the Android build environment

$ErrorActionPreference = "Stop"
$androidDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$androidDir = Join-Path $androidDir "android"

Write-Host "DSH Mobile - Android Build Setup" -ForegroundColor Cyan
Write-Host "=================================" -ForegroundColor Cyan
Write-Host ""

# Check Android SDK
$sdkRoot = $env:ANDROID_SDK_ROOT
if (-not $sdkRoot) {
    $sdkRoot = "C:\Users\a\Android\Sdk"
    Write-Host "ANDROID_SDK_ROOT not set, using default: $sdkRoot" -ForegroundColor Yellow
}

if (-not (Test-Path $sdkRoot)) {
    Write-Host "ERROR: Android SDK not found at $sdkRoot" -ForegroundColor Red
    Write-Host "Please install Android SDK or set ANDROID_SDK_ROOT" -ForegroundColor Red
    exit 1
}

Write-Host "Android SDK: $sdkRoot" -ForegroundColor Green
$localProps = Join-Path $androidDir "local.properties"
$sdkPath = $sdkRoot -replace '\\', '\\'
"sdK.dir=$sdkPath" | Out-File -FilePath $localProps -Encoding ASCII
Write-Host "Created local.properties" -ForegroundColor Green

# Check Java
$javaVersion = java -version 2>&1
Write-Host "Java: $javaVersion" -ForegroundColor Green

# Download Gradle wrapper JAR
$wrapperJar = Join-Path $androidDir "gradle\wrapper\gradle-wrapper.jar"
if (-not (Test-Path $wrapperJar) -or (Get-Item $wrapperJar).Length -lt 50000) {
    Write-Host "Downloading Gradle wrapper JAR..." -ForegroundColor Yellow
    $url = "https://github.com/gradle/gradle/raw/v8.12.0/gradle/wrapper/gradle-wrapper.jar"
    try {
        Invoke-WebRequest -Uri $url -OutFile $wrapperJar -UseBasicParsing -ErrorAction Stop
        Write-Host "Downloaded Gradle wrapper JAR" -ForegroundColor Green
    } catch {
        Write-Host "WARNING: Could not download Gradle wrapper JAR: $_" -ForegroundColor Yellow
        Write-Host "The build will fail. Download the file manually from:" -ForegroundColor Yellow
        Write-Host "  $url" -ForegroundColor Yellow
        Write-Host "  Save to: $wrapperJar" -ForegroundColor Yellow
    }
} else {
    Write-Host "Gradle wrapper JAR exists" -ForegroundColor Green
}

Write-Host ""
Write-Host "Setup complete! To build the APK:" -ForegroundColor Cyan
Write-Host "  cd $androidDir" -ForegroundColor White
Write-Host "  java -jar gradle\wrapper\gradle-wrapper.jar assembleDebug" -ForegroundColor White
Write-Host ""
Write-Host "Or use the gradlew wrapper:" -ForegroundColor Cyan
Write-Host "  $androidDir\gradlew.bat assembleDebug" -ForegroundColor White