@echo off
setlocal
where gradle >nul 2>nul
if %errorlevel%==0 (
    set "GRADLE_CMD=gradle"
) else if exist "%~dp0_toolchain\gradle-8.7\bin\gradle.bat" (
    set "GRADLE_USER_HOME=%~dp0_toolchain\gradle-home"
    set "GRADLE_CMD=%~dp0_toolchain\gradle-8.7\bin\gradle.bat"
) else (
    echo Gradle not found in PATH or _toolchain\gradle-8.7. Please install Gradle 8.7 and JDK 17.
    exit /b 1
)
echo [1/2] Running unit tests and building debug APK...
call "%GRADLE_CMD%" --no-daemon testDebugUnitTest assembleDebug
if errorlevel 1 (
    echo Build failed. Please check JDK 17 and Android SDK configuration.
    pause
    exit /b 1
)
echo [2/2] Done! APK path: %~dp0app\build\outputs\apk\debug\app-debug.apk
pause
