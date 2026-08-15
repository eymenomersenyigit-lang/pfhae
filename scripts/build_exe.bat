@echo off
setlocal
cd /d "%~dp0\.."
echo [exe] jar'lari guncel oldugundan emin ol: once build edelim...
call agent\build.bat || exit /b 1
call panel\build_release.bat || exit /b 1

echo [exe] Agent tek dosya exe uretiliyor (jlink + launcher)...
call agent\embed_config.bat || exit /b 1
call agent\pack_exe.bat || exit /b 1

echo [exe] Panel tek dosya exe uretiliyor (jlink + launcher)...
call panel\embed_config.bat || exit /b 1
call panel\pack_panel.bat || exit /b 1

echo.
echo [exe] TAMAM
echo   Panel (tek dosya): panel\dist\single\pfhae-panel.exe
echo   Agent (tek dosya): agent\dist\single\pfhae-agent.exe
