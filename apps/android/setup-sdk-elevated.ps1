# Setup Android SDK directories - run as admin
$sdk = "C:\Users\a\Android\Sdk"

# Create build-tools 34.0.0 from 33.0.0
New-Item -ItemType Directory -Force -Path "$sdk\build-tools\34.0.0" | Out-Null
Copy-Item "$sdk\build-tools\33.0.0\*" "$sdk\build-tools\34.0.0\" -Recurse -Force

# Create android-34 platform from android-33
New-Item -ItemType Directory -Force -Path "$sdk\platforms\android-34" | Out-Null
Copy-Item "$sdk\platforms\android-33\*" "$sdk\platforms\android-34\" -Recurse -Force

Write-Host "SDK setup complete" -ForegroundColor Green