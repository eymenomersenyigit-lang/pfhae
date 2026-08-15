@echo off
setlocal
cd /d "%~dp0"

rem Guncel agent.json'u dist\agent.jar icindeki "agent.json" kaynagina gomer.
rem Boylece tek jar (java -jar) ve tek exe yan dosya olmadan calisir.

if not exist dist\agent.jar (
  echo [embed] dist\agent.jar yok - once build.bat calistirin
  exit /b 1
)
if not exist dist\agent.json (
  echo [embed] dist\agent.json yok - gomulecek ayar yok
  exit /b 1
)

set JAR=jar
if not "%PFHAE_JAVA%"=="" set JAR="%PFHAE_JAVA%\bin\jar.exe"

%JAR% uf dist\agent.jar -C dist agent.json
if errorlevel 1 (
  echo [embed] HATA: agent.json jar'a gomulemedi
  exit /b 1
)
echo [embed] agent.json dist\agent.jar icine gomuldu
