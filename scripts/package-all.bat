@echo off
rem 拾光统一打包（Windows）：release APK（v2/v3 签名）+ MCP 服务 fat jar -> dist\
setlocal
set ROOT=%~dp0..
cd /d "%ROOT%"

if "%GRADLE_CMD%"=="" set GRADLE_CMD=C:\Users\Administrator\gradle-8.11.1\bin\gradle.bat
if "%JDK21_WIN%"=="" set JDK21_WIN=C:\Users\Administrator\Java\jdk21
if "%APKSIGNER%"=="" set APKSIGNER=C:\Users\Administrator\AppData\Local\Android\Sdk\build-tools\36.0.0\apksigner.bat
if "%DEBUG_KEYSTORE%"=="" set DEBUG_KEYSTORE=C:\Users\Administrator\.android\debug.keystore

echo ==^> 构建 App + MCP 服务
call "%GRADLE_CMD%" --no-daemon --console=plain packageAll
if errorlevel 1 exit /b 1

echo ==^> 签名 release APK
set JAVA_HOME=%JDK21_WIN%
if exist dist\shiguang-release.apk del /q dist\shiguang-release.apk
call "%APKSIGNER%" sign --ks "%DEBUG_KEYSTORE%" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --v2-signing-enabled true --v3-signing-enabled true --out dist\shiguang-release.apk dist\shiguang-release-unsigned.apk
if errorlevel 1 exit /b 1
call "%APKSIGNER%" verify --verbose dist\shiguang-release.apk

echo ==^> 产物
dir /b dist
echo 签名完成: shiguang-release.apk (v2/v3, debug keystore)>> dist\manifest.txt
echo ==^> DONE
