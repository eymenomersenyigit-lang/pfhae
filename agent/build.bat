@echo off
setlocal
cd /d "%~dp0"
if exist out rmdir /s /q out
if not exist dist mkdir dist

rem PFHAE_JAVA verildiyse (panel tek dosyasindaki gomulu runtime) onu kullan;
rem ama gomulu javac calismazsa (crash/WER) PATH'teki javac/jar'a don.
set JAVAC=javac
set JAR=jar
if not "%PFHAE_JAVA%"=="" (
  "%PFHAE_JAVA%\bin\javac.exe" -version >nul 2>&1
  if errorlevel 1 (
    echo [BUILD] Gomulu javac calismadi, system javac kullanilacak...
  ) else (
    set JAVAC="%PFHAE_JAVA%\bin\javac.exe"
    set JAR="%PFHAE_JAVA%\bin\jar.exe"
  )
)

%JAVAC% -encoding UTF-8 -sourcepath ..\shared\java;src -d out src\pfhae\AgentMain.java src\pfhae\AgentLog.java src\pfhae\ConsoleAgentLog.java src\pfhae\InputController.java src\pfhae\PianoPlayer.java src\pfhae\AudioStream.java src\pfhae\Hardened.java src\pfhae\DefenseManager.java ..\shared\java\pfhae\Token.java ..\shared\java\pfhae\Msg.java ..\shared\java\pfhae\CryptoUtil.java ..\shared\java\pfhae\WssTrust.java ..\shared\java\pfhae\E2E.java
if errorlevel 1 (
  echo [BUILD] DERLEME HATASI
  exit /b 1
)
echo Main-Class: pfhae.AgentMain> manifest.mf
%JAR% cfm dist\agent.jar manifest.mf -C out .
del manifest.mf
echo [BUILD] dist\agent.jar hazir
