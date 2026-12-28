@echo off
setlocal

set "PROJECT_DIR=%~dp0"
set "SIGNING_DIR=%PROJECT_DIR%.local-release-signing"
set "CREDENTIALS_FILE=%SIGNING_DIR%\KEEP-PRIVATE-credentials.txt"
set "KEYSTORE_FILE=%SIGNING_DIR%\ferrite-console-release.jks"
set "OUTPUT_DIR=%SIGNING_DIR%\output"

if not exist "%CREDENTIALS_FILE%" (
    echo Missing private signing credentials: "%CREDENTIALS_FILE%"
    exit /b 1
)
if not exist "%KEYSTORE_FILE%" (
    echo Missing release keystore: "%KEYSTORE_FILE%"
    exit /b 1
)

for /f "usebackq tokens=1,* delims==" %%A in ("%CREDENTIALS_FILE%") do (
    if "%%A"=="ANDROID_KEY_ALIAS" set "ANDROID_KEY_ALIAS=%%B"
    if "%%A"=="ANDROID_KEYSTORE_PASSWORD" set "ANDROID_KEYSTORE_PASSWORD=%%B"
    if "%%A"=="ANDROID_KEY_PASSWORD" set "ANDROID_KEY_PASSWORD=%%B"
)

if not defined ANDROID_KEY_ALIAS (
    echo Signing alias is missing from the credentials file.
    exit /b 1
)
if not defined ANDROID_KEYSTORE_PASSWORD (
    echo Keystore password is missing from the credentials file.
    exit /b 1
)
if not defined ANDROID_KEY_PASSWORD (
    echo Key password is missing from the credentials file.
    exit /b 1
)

set "ANDROID_KEYSTORE_FILE=%KEYSTORE_FILE%"
set "RELEASE_VERSION=0.2.0-beta"
set "RELEASE_VERSION_CODE=4001"
if not "%~1"=="" set "RELEASE_VERSION=%~1"
if not "%~2"=="" set "RELEASE_VERSION_CODE=%~2"

echo Building signed Ferrite Console %RELEASE_VERSION%...
call "%PROJECT_DIR%gradlew.bat" --no-daemon :app:assembleRelease
if errorlevel 1 (
    echo Release build failed.
    exit /b 1
)

if not exist "%OUTPUT_DIR%" mkdir "%OUTPUT_DIR%"
set "OUTPUT_APK=%OUTPUT_DIR%\Ferrite-Console-Mobile-%RELEASE_VERSION%.apk"
copy /Y "%PROJECT_DIR%app\build\outputs\apk\release\app-release.apk" "%OUTPUT_APK%" >nul
if errorlevel 1 (
    echo Could not copy the signed APK to the ignored output folder.
    exit /b 1
)

set "SDK_DIR=%ANDROID_SDK_ROOT%"
if not defined SDK_DIR set "SDK_DIR=%ANDROID_HOME%"
if not defined SDK_DIR if exist "%PROJECT_DIR%local.properties" (
    for /f "usebackq delims=" %%S in (`powershell -NoProfile -Command "$p=Join-Path '%PROJECT_DIR%' 'local.properties'; $l=Get-Content -LiteralPath $p | Where-Object { $_.StartsWith('sdk.dir=') } | Select-Object -First 1; if($l){$v=$l.Substring(8).Replace('\:',':').Replace('\\','\'); [Console]::WriteLine($v)}"`) do set "SDK_DIR=%%S"
)
if not defined SDK_DIR set "SDK_DIR=%LOCALAPPDATA%\Android\Sdk"

set "APKSIGNER="
for /f "delims=" %%V in ('dir /b /ad /o-n "%SDK_DIR%\build-tools" 2^>nul') do (
    if not defined APKSIGNER if exist "%SDK_DIR%\build-tools\%%V\apksigner.bat" set "APKSIGNER=%SDK_DIR%\build-tools\%%V\apksigner.bat"
)
if not exist "%APKSIGNER%" (
    echo Could not find apksigner under "%SDK_DIR%\build-tools".
    echo Set ANDROID_SDK_ROOT or ANDROID_HOME to your Android SDK folder.
    exit /b 1
)
call "%APKSIGNER%" verify --print-certs "%OUTPUT_APK%"
if errorlevel 1 (
    echo APK signature verification failed.
    del "%OUTPUT_APK%" >nul 2>nul
    exit /b 1
)

powershell -NoProfile -Command "$apk='%OUTPUT_APK%'; $hash=(Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant(); [IO.File]::WriteAllText($apk+'.sha256', ($hash+'  '+[IO.Path]::GetFileName($apk)), [Text.Encoding]::ASCII)"
if errorlevel 1 (
    echo Could not write the APK checksum.
    exit /b 1
)

echo.
echo Signed APK and SHA-256 checksum saved in:
echo "%OUTPUT_DIR%"
exit /b 0
