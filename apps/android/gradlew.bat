@rem Gradle startup script for Windows
@if "%DEBUG%"=="" @echo off
setlocal enabledelayedexpansion

set DIRNAME=%~dp0
if "%DIRNAME%"=="" set DIRNAME=.
set APP_BASE_NAME=%~n0
set APP_HOME=%DIRNAME%

set GRADLE_EXE=I:\gradle\gradle-8.12\bin\gradle.bat

if exist "%GRADLE_EXE%" (
    "%GRADLE_EXE%" %*
) else (
    echo Gradle not found at %GRADLE_EXE%
    echo Please install Gradle or set GRADLE_EXE to the correct path.
    pause
    exit /b 1
)