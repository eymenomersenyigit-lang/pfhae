@echo off
setlocal
cd /d "%~dp0"

rem Tek dosyalik tasinabilir panel exe uretir: dist\single\pfhae-panel.exe
rem  1) jlink ile kucultulmus JRE -> dist\runtime (PFHAE_RUNTIME_ZIP verildiyse atlanir)
rem  2) runtime -> dist\runtime.zip (exe icine gomulur)
rem  3) buildkit -> dist\buildkit.zip (kaynak + betik + ikon; panel kendi kendine uretir)
rem  4) launcher (csc) -> runtime.zip + panel-release.jar + buildkit.zip gomulur, tek exe olur
rem Kullanim: pack_panel.bat [icon.ico]  (istege bagli exe ikonu)
rem PFHAE_JAVA: javac/jar icin gomulu runtime (panel tek dosyasi). PFHAE_RUNTIME_ZIP:
rem hazir runtime.zip verildiyse jlink calistirilmaz. PFHAE_BUILDKIT_ZIP: hazir
rem buildkit.zip verildiyse kaynak agacindan yeniden uretilmez, o kopyalanir.

set JDK=C:\Program Files\Microsoft\jdk-21.0.12.8-hotspot
set CSC=C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe
set JAR=jar
if not "%PFHAE_JAVA%"=="" set JAR="%PFHAE_JAVA%\bin\jar.exe"

rem Istege bagli ikon: %1 .ico dosyasi ise exe'ye gomulur
set ICON=%~1
set ICONFLAG=
if defined ICON if exist "%ICON%" set ICONFLAG=/win32icon:"%ICON%"
if defined ICON if not exist "%ICON%" echo [exe] uyari: ikon bulunamadi, varsayilanla devam: "%ICON%"

if not exist dist\panel-release.jar (
  echo [exe] dist\panel-release.jar yok - once build_release.bat calistirin
  exit /b 1
)

rem -- 1) runtime.zip: PFHAE_RUNTIME_ZIP verildiyse yeniden kullan, yoksa jlink --
rem    Not: panel runtime'i javac/jar icin derleyici modullerini de icerir.
set MODS=java.base,java.desktop,java.net.http,java.logging,java.management,java.naming,java.xml,jdk.crypto.ec,jdk.crypto.cryptoki,jdk.crypto.mscapi,java.security.jgss,java.security.sasl,java.transaction.xa,java.sql,jdk.charsets,jdk.localedata,jdk.compiler,jdk.jartool,jdk.zipfs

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

rem -- 2) buildkit.zip: PFHAE_BUILDKIT_ZIP verildiyse kullan, yoksa kaynak agacindan uret --
if not "%PFHAE_BUILDKIT_ZIP%"=="" (
  if not exist "%PFHAE_BUILDKIT_ZIP%" (
    echo [exe] PFHAE_BUILDKIT_ZIP bulunamadi: "%PFHAE_BUILDKIT_ZIP%"
    exit /b 1
  )
  copy /y "%PFHAE_BUILDKIT_ZIP%" dist\buildkit.zip >nul
  echo [exe] buildkit.zip yeniden kullanildi
) else (
  if exist dist\bkit rmdir /s /q dist\bkit
  mkdir dist\bkit 2>nul
  if not exist dist\bkit\agent mkdir dist\bkit\agent
  if not exist dist\bkit\agent\launcher mkdir dist\bkit\agent\launcher
  if not exist dist\bkit\panel mkdir dist\bkit\panel
  xcopy /e /i /y ..\agent\src dist\bkit\agent\src >nul
  xcopy /e /i /y ..\shared\java dist\bkit\shared\java >nul
  xcopy /e /i /y ..\panel\src dist\bkit\panel\src >nul
  xcopy /e /i /y ..\agent\icons dist\bkit\agent\icons >nul
  copy /y ..\agent\build.bat dist\bkit\agent\ >nul
  copy /y ..\agent\embed_config.bat dist\bkit\agent\ >nul
  copy /y ..\agent\pack_exe.bat dist\bkit\agent\ >nul
  copy /y ..\agent\launcher\Launcher.cs dist\bkit\agent\launcher\ >nul
  copy /y ..\panel\build_release.bat dist\bkit\panel\ >nul
  copy /y ..\panel\embed_config.bat dist\bkit\panel\ >nul
  copy /y ..\panel\pack_panel.bat dist\bkit\panel\ >nul
  if exist dist\buildkit.zip del dist\buildkit.zip
  %JAR% cf dist\buildkit.zip -C dist\bkit .
  if errorlevel 1 (
    echo [exe] BUILDKIT ZIP HATASI
    exit /b 1
  )
  rmdir /s /q dist\bkit
  echo [exe] buildkit.zip hazir
)

rem -- 3) launcher'i derle: runtime.zip + panel-release.jar + buildkit.zip gom (winexe) --
if not exist dist\single mkdir dist\single
"%CSC%" /nologo /target:winexe /out:dist\single\pfhae-panel.exe ^
  %ICONFLAG% ^
  /reference:C:\Windows\Microsoft.NET\Framework64\v4.0.30319\System.IO.Compression.dll ^
  /reference:C:\Windows\Microsoft.NET\Framework64\v4.0.30319\System.IO.Compression.FileSystem.dll ^
  /resource:dist\runtime.zip,runtime.zip ^
  /resource:dist\panel-release.jar,panel.jar ^
  /resource:dist\buildkit.zip,buildkit.zip ^
  ..\agent\launcher\Launcher.cs
if errorlevel 1 (
  echo [exe] LAUNCHER DERLEME HATASI
  exit /b 1
)
echo [exe] TEK DOSYA HAZIR: dist\single\pfhae-panel.exe
