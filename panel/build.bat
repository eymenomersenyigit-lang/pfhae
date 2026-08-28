@echo off
setlocal
cd /d "%~dp0"
if exist out rmdir /s /q out
if not exist dist mkdir dist
javac -encoding UTF-8 -d out src\pfhae\*.java ..\shared\java\pfhae\Token.java ..\shared\java\pfhae\Msg.java ..\shared\java\pfhae\CryptoUtil.java ..\shared\java\pfhae\WssTrust.java ..\shared\java\pfhae\E2E.java ..\shared\java\pfhae\PfDb.java
if errorlevel 1 (
  echo [BUILD] DERLEME HATASI
  exit /b 1
)
echo Main-Class: pfhae.PanelMain> manifest.mf
jar cfm dist\panel.jar manifest.mf -C out .
del manifest.mf
echo [BUILD] dist\panel.jar hazir