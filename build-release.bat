@echo off
rem Builds the signed app bundle for Google Play and the signed APK. Double-click it, or run it from a terminal.
rem "build-release.bat nopause" ends without waiting for a key.
setlocal
title FilePitara release build
cd /d "%~dp0"

echo.
echo  FilePitara: signed release build
echo  --------------------------------

rem --- The signing key
if not exist "upload-key.properties" goto nokey
set "KEYFILE="
for /f "usebackq tokens=1,* delims==" %%a in ("upload-key.properties") do if "%%a"=="storeFile" set "KEYFILE=%%b"
if not defined KEYFILE goto nokey
if not exist "%KEYFILE%" goto nokey

rem --- Java. The one inside Android Studio comes first, because it always fits.
set "STUDIO="
if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" set "STUDIO=%ProgramFiles%\Android\Android Studio\jbr"
if not defined STUDIO if exist "%LOCALAPPDATA%\Programs\Android Studio\jbr\bin\java.exe" set "STUDIO=%LOCALAPPDATA%\Programs\Android Studio\jbr"
if defined STUDIO set "JAVA_HOME=%STUDIO%"
if not defined JAVA_HOME goto nojava
if not exist "%JAVA_HOME%\bin\java.exe" goto nojava

rem --- The Android SDK. Android Studio writes local.properties when it opens the project.
if exist "local.properties" goto sdkfound
if defined ANDROID_HOME if exist "%ANDROID_HOME%\" goto sdkfound
if not exist "%LOCALAPPDATA%\Android\Sdk\" goto nosdk
set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
:sdkfound

rem --- The version, for the file names
set "VNAME="
set "VCODE="
for /f "usebackq tokens=1,2,3" %%a in ("app\build.gradle.kts") do (
  if "%%a %%b"=="versionName =" set "VNAME=%%~c"
  if "%%a %%b"=="versionCode =" set "VCODE=%%c"
)
if not defined VNAME goto noversion
if not defined VCODE goto noversion
echo  Version %VNAME%, version code %VCODE%
echo.
echo  Building. The first time takes several minutes and needs the internet.
echo.

call gradlew.bat bundleRelease assembleRelease
if errorlevel 1 goto failed

set "NAME=FilePitara-%VNAME%-%VCODE%"
if not exist "release\" mkdir release
copy /y "app\build\outputs\bundle\release\app-release.aab" "release\%NAME%.aab" >nul
if errorlevel 1 goto nocopy
copy /y "app\build\outputs\apk\release\app-release.apk" "release\%NAME%.apk" >nul
if errorlevel 1 goto nocopy

echo.
echo  Done. Both files are signed and in the "release" folder:
echo.
echo    %NAME%.aab   upload this one to Google Play
echo    %NAME%.apk   install this one on a phone to try it
echo.
echo  Before the next upload, raise versionCode in app\build.gradle.kts to more than %VCODE%.
echo.
if /i "%~1"=="nopause" exit /b 0
start "" explorer "%~dp0release"
pause
exit /b 0

:nokey
echo.
echo  The signing key is missing. Put upload-key.properties and the .jks file it names next to this file.
goto stop

:nojava
echo.
echo  Java was not found. Install Android Studio, or set JAVA_HOME to a JDK 17 or later.
goto stop

:nosdk
echo.
echo  The Android SDK was not found. Open this project in Android Studio once, then run this file again.
goto stop

:noversion
echo.
echo  versionName or versionCode could not be read from app\build.gradle.kts.
goto stop

:failed
echo.
echo  The build failed. The reason is in the lines above, after "What went wrong".
goto stop

:nocopy
echo.
echo  The build worked, but its files could not be copied to the "release" folder. Is one of them open in another program?
goto stop

:stop
echo.
if /i not "%~1"=="nopause" pause
exit /b 1
