@echo off
setlocal
cd /d "%~dp0"
if exist out rmdir /s /q out
if not exist dist mkdir dist

rem PFHAE_JAVA verildiyse (panel tek dosyasindaki gomulu runtime) onu kullan; yoksa PATH'teki javac/jar.
set JAVAC=javac
set JAR=jar
if not "%PFHAE_JAVA%"=="" (
  set JAVAC="%PFHAE_JAVA%\bin\javac.exe"
  set JAR="%PFHAE_JAVA%\bin\jar.exe"
)

%JAVAC% -encoding UTF-8 -d out src\pfhae\*.java ..\shared\java\pfhae\Token.java ..\shared\java\pfhae\Msg.java ..\shared\java\pfhae\CryptoUtil.java ..\shared\java\pfhae\WssTrust.java ..\shared\java\pfhae\E2E.java
if errorlevel 1 (
  echo [BUILD] DERLEME HATASI
  exit /b 1
)
echo Main-Class: pfhae.PanelMain> manifest.mf
%JAR% cfm dist\panel-release.jar manifest.mf -C out .
del manifest.mf
echo [BUILD] dist\panel-release.jar hazir
