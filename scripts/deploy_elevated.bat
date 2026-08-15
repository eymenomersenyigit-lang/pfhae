@echo off
setlocal
echo [deploy] Calisan agent/panel durduruluyor...
taskkill /f /im pfhae-agent.exe >nul 2>&1
taskkill /f /im pfhae-panel.exe >nul 2>&1
timeout /t 2 /nobreak >nul
echo [deploy] Exe'ler yeniden uretiliyor (guncel jar ustunden)...
call scripts\build_exe.bat
echo [deploy] TAMAM
endlocal