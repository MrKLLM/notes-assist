@echo off
setlocal
set "GRADLE_USER_HOME=%~dp0_toolchain\gradle-home"
echo [1/2] Running unit tests and building debug APK...
call "%~dp0_toolchain\gradle-8.7\bin\gradle.bat" --no-daemon testDebugUnitTest assembleDebug
if errorlevel 1 (
    echo Build failed. Please check JDK 17 and local.properties.
    pause
    exit /b 1
)
echo [2/2] Done! APK path: %~dp0app\build\outputs\apk\debug\app-debug.apk
pause
