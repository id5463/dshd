# DSH Work Complete - Alarm Notification
# This script shows a notification to alert the user that the work is done

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing

$notify = New-Object System.Windows.Forms.NotifyIcon
$notify.Icon = [System.Drawing.SystemIcons]::Information
$notify.BalloonTipTitle = "DSH Work Complete!"
$notify.BalloonTipText = "Desktop GUI and Android mobile app are ready!`nApps: android/, electron-dsh/, desktop_gui tool`nGit branch: feat/desktop-gui-android-app"
$notify.Visible = $true
$notify.ShowBalloonTip(30000)

# Also show a popup
[System.Windows.Forms.MessageBox]::Show(
    "DSH Desktop GUI and Android Mobile App are complete!`n`n" +
    "Desktop GUI: Use the desktop_gui tool in DSH, or run:`n" +
    "  apps\launch-desktop-gui.bat`n`n" +
    "Electron App: cd apps\electron-dsh && npm install && npm start`n`n" +
    "Android App: cd apps\android && gradlew assembleDebug`n`n" +
    "Git branch: feat/desktop-gui-android-app",
    "DSH Work Complete",
    [System.Windows.Forms.MessageBoxButtons]::OK,
    [System.Windows.Forms.MessageBoxIcon]::Information
)

$notify.Visible = $false