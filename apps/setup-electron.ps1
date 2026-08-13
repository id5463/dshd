# DSH Desktop - Electron Setup Script
# Run this script to set up the Electron desktop app

$ErrorActionPreference = "Stop"
$electronDir = Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) "electron-dsh"

Write-Host "DSH Desktop - Electron Setup" -ForegroundColor Cyan
Write-Host "=============================" -ForegroundColor Cyan
Write-Host ""

if (-not (Test-Path $electronDir)) {
    Write-Host "ERROR: Electron directory not found at $electronDir" -ForegroundColor Red
    exit 1
}

Write-Host "Installing dependencies..." -ForegroundColor Yellow
Set-Location $electronDir

# Use npm directly (not through pnpm workspace)
npm install --no-workspaces 2>&1
if ($LASTEXITCODE -ne 0) {
    Write-Host "WARNING: npm install failed. Trying alternative..." -ForegroundColor Yellow
    # Remove workspace config and try again
    npm install --ignore-workspaces 2>&1
}

if ($LASTEXITCODE -eq 0) {
    Write-Host ""
    Write-Host "Setup complete!" -ForegroundColor Green
    Write-Host ""
    Write-Host "To launch DSH Desktop:" -ForegroundColor Cyan
    Write-Host "  cd $electronDir" -ForegroundColor White
    Write-Host "  npm start" -ForegroundColor White
    Write-Host ""
    Write-Host "To build a Windows installer:" -ForegroundColor Cyan
    Write-Host "  npm run build:win" -ForegroundColor White
} else {
    Write-Host ""
    Write-Host "ERROR: Failed to install dependencies" -ForegroundColor Red
    Write-Host "Please try manually:" -ForegroundColor Yellow
    Write-Host "  cd $electronDir" -ForegroundColor White
    Write-Host "  npm install" -ForegroundColor White
}