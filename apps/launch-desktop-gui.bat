@echo off
REM ============================================
REM DSH Desktop GUI Launcher
REM ============================================
echo.
echo DSH Desktop GUI Launcher
echo ========================
echo.

REM Check if Electron app is installed
if exist "%~dp0electron-dsh\node_modules\.bin\electron.cmd" (
    echo Launching DSH Desktop (Electron)...
    cd /d "%~dp0electron-dsh"
    start "" cmd /c "npx electron . 2>&1"
    echo DSH Desktop launched.
    goto :end
)

REM Fallback: Launch Chrome in app mode
echo Electron not installed. Launching Chrome in app mode...
echo.
set DSH_HOST=127.0.0.1
set DSH_PORT=3080

REM Check if DSH is running
powershell -Command "try { $r = Invoke-WebRequest -Uri 'http://127.0.0.1:3080' -TimeoutSec 2 -UseBasicParsing; if ($r.StatusCode -eq 200) { exit 0 } else { exit 1 } } catch { exit 1 }" 2>nul
if errorlevel 1 (
    echo.
    echo WARNING: DSH does not appear to be running on http://127.0.0.1:3080
    echo Start DSH first with: dsh --profile web
    echo.
    choice /C YN /M "Launch browser anyway?"
    if errorlevel 2 goto :end
)

REM Try Chrome app mode
start "" "C:\Program Files\Google\Chrome\Application\chrome.exe" --app=http://127.0.0.1:3080 --no-first-run --no-default-browser-check 2>nul
if errorlevel 1 (
    REM Fallback to Edge
    start "" "C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe" --app=http://127.0.0.1:3080 2>nul
    if errorlevel 1 (
        echo Could not launch browser. Please open http://127.0.0.1:3080 manually.
        pause
    )
)

:end
echo.
echo Tip: For the best desktop experience, install the Electron app:
echo   cd apps\electron-dsh
echo   npm install
echo   npm start
echo.
pause