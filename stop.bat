@echo off
chcp 65001 >nul
echo Zatrzymuje LiveFleet (backend, frontend, tunel)...
taskkill /F /IM cloudflared.exe >nul 2>&1
taskkill /F /IM java.exe >nul 2>&1
taskkill /F /IM node.exe >nul 2>&1
echo Gotowe. Mozesz zamknac pozostale okna.
echo.
echo UWAGA: to wylacza WSZYSTKIE procesy java i node na komputerze.
pause
