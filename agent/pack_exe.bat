@echo off
setlocal
cd /d "%~dp0"

rem Tek dosyalik tasinabilir agent exe uretir: dist\single\pfhae-agent.exe
rem  1) jlink ile kucultulmus JRE -> dist\runtime (PFHAE_RUNTIME_ZIP verildiyse atlanir)
rem  2) runtime -> dist\runtime.zip (exe icine gomulur)
rem  3) launcher (csc) -> runtime.zip + agent.jar gomulur, tek exe olur
rem Kullanim: pack_exe.bat [icon.ico]  (istege bagli exe ikonu)
rem PFHAE_JAVA: javac/jar icin gomulu runtime (panel tek dosyasi). PFHAE_RUNTIME_ZIP:
rem hazir runtime.zip verildiyse jlink calistirilmaz, bu zip kopyalanir.

set JDK=C:\Program Files\Microsoft\jdk-21.0.12.8-hotspot
set CSC=C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe
set JAR=jar
if not "%PFHAE_JAVA%"=="" set JAR="%PFHAE_JAVA%\bin\jar.exe"

rem Istege bagli ikon: %1 .ico dosyasi ise exe'ye gomulur
set ICON=%~1
set ICONFLAG=
if defined ICON if exist "%ICON%" set ICONFLAG=/win32icon:"%ICON%"
if defined ICON if not exist "%ICON%" echo [exe] uyari: ikon bulunamadi, varsayilanla devam: "%ICON%"

if not exist dist\agent.jar (
  echo [exe] dist\agent.jar yok - once build.bat calistirin
  exit /b 1
)

rem -- 1) runtime.zip: PFHAE_RUNTIME_ZIP verildiyse yeniden kullan, yoksa jlink --
set MODS=java.base,java.desktop,java.net.http,java.logging,java.management,java.naming,java.xml,jdk.crypto.ec,jdk.crypto.cryptoki,jdk.crypto.mscapi,java.security.jgss,java.security.sasl,java.transaction.xa,java.sql,jdk.charsets,jdk.localedata

if not "%PFHAE_RUNTIME_ZIP%"=="" (
  if not exist "%PFHAE_RUNTIME_ZIP%" (
    echo [exe] PFHAE_RUNTIME_ZIP bulunamadi: "%PFHAE_RUNTIME_ZIP%"
    exit /b 1
  )
  copy /y "%PFHAE_RUNTIME_ZIP%" dist\runtime.zip >nul
  echo [exe] runtime.zip yeniden kullanildi - jlink atlandi
) else (
  if exist dist\runtime rmdir /s /q dist\runtime
  "%JDK%\bin\jlink.exe" --add-modules %MODS% --strip-debug --compress=2 --no-header-files --no-man-pages --output dist\runtime
  if errorlevel 1 (
    echo [exe] JLINK HATASI
    exit /b 1
  )
  echo [exe] jlink runtime: dist\runtime

  if exist dist\runtime.zip del dist\runtime.zip
  %JAR% cf dist\runtime.zip -C dist\runtime .
  if errorlevel 1 (
    echo [exe] RUNTIME ZIP HATASI
    exit /b 1
  )
  echo [exe] runtime.zip hazir
)

rem -- 3) launcher'i derle: runtime.zip + agent.jar gom (winexe = konsol penceresi acilmaz) --
if not exist dist\single mkdir dist\single
"%CSC%" /nologo /target:winexe /out:dist\single\pfhae-agent.exe ^
  %ICONFLAG% ^
  /reference:C:\Windows\Microsoft.NET\Framework64\v4.0.30319\System.IO.Compression.dll ^
  /reference:C:\Windows\Microsoft.NET\Framework64\v4.0.30319\System.IO.Compression.FileSystem.dll ^
  /resource:dist\runtime.zip,runtime.zip ^
  /resource:dist\agent.jar,agent.jar ^
  launcher\Launcher.cs
if errorlevel 1 (
  echo [exe] LAUNCHER DERLEME HATASI
  exit /b 1
)
echo [exe] TEK DOSYA HAZIR: dist\single\pfhae-agent.exe
