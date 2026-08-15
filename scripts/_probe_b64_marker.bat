@echo off
set "mark=%TEMP%\pfhae_startb64_marker.txt"
if exist "%mark%" del /q "%mark%"
echo STARTB64-OK:executed %DATE% %TIME%> "%mark%"