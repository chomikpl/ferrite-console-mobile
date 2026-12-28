@echo off
setlocal

set "PROJECT_DIR=%~dp0"
set "SDK_DIR=%ANDROID_SDK_ROOT%"
if not defined SDK_DIR set "SDK_DIR=%ANDROID_HOME%"
if not defined SDK_DIR if exist "%PROJECT_DIR%local.properties" (
    for /f "usebackq delims=" %%S in (`powershell -NoProfile -Command "$p=Join-Path '%PROJECT_DIR%' 'local.properties'; $l=Get-Content -LiteralPath $p | Where-Object { $_.StartsWith('sdk.dir=') } | Select-Object -First 1; if($l){$v=$l.Substring(8).Replace('\:',':').Replace('\\','\'); [Console]::WriteLine($v)}"`) do set "SDK_DIR=%%S"
)
if not defined SDK_DIR set "SDK_DIR=%LOCALAPPDATA%\Android\Sdk"

set "ADB=%SDK_DIR%\platform-tools\adb.exe"
if not exist "%ADB%" (
    echo Could not find adb at "%ADB%".
    echo Set ANDROID_SDK_ROOT or ANDROID_HOME to your Android SDK folder.
    exit /b 1
)

echo Building debug APK...
call "%PROJECT_DIR%gradlew.bat" --no-daemon :app:assembleDebug
if errorlevel 1 (
    echo Debug APK build failed.
    exit /b 1
)

set "APK=%PROJECT_DIR%app\build\outputs\apk\debug\app-debug.apk"
if not exist "%APK%" (
    echo Debug APK was not created: "%APK%"
    exit /b 1
)

"%ADB%" get-state >nul 2>nul
if errorlevel 1 (
    echo No authorized Android device found. Enable USB debugging, connect the phone, and accept its authorization prompt.
    echo Built APK: "%APK%"
    exit /b 1
)

echo Installing debug APK...
"%ADB%" install -r "%APK%"
if errorlevel 1 (
    echo Install failed. Check the device prompt and package signing compatibility.
    exit /b 1
)

echo Install complete.
exit /b 0
