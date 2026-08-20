@echo off
setlocal
cd /d "%~dp0"

rem Guncel panel.json'u dist\panel-release.jar icindeki "panel.json" kaynagina gomer.
rem Boylece tek jar ve tek exe yan dosya olmadan kendi ws/id ayarlariyla calisir.

if not exist dist\panel-release.jar (
  echo [embed] dist\panel-release.jar yok - once build_release.bat calistirin
  exit /b 1
)
if not exist dist\panel.json (
  echo [embed] dist\panel.json yok - gomulecek ayar yok
  exit /b 1
)

set JAR=jar
if not "%PFHAE_JAVA%"=="" (
  "%PFHAE_JAVA%\bin\jar.exe" --version >nul 2>&1
  if errorlevel 1 (
    echo [embed] Gomulu jar calismadi, system jar kullanilacak...
  ) else (
    set JAR="%PFHAE_JAVA%\bin\jar.exe"
  )
)

%JAR% uf dist\panel-release.jar -C dist panel.json
if errorlevel 1 (
  echo [embed] HATA: panel.json jar'a gomulemedi
  exit /b 1
)
echo [embed] panel.json dist\panel-release.jar icine gomuldu
