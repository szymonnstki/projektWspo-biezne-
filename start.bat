@echo off
chcp 65001 >nul
cd /d "%~dp0"
title LiveFleet - launcher

echo ============================================================
echo   LiveFleet - uruchamianie calego systemu
echo ============================================================
echo.
echo Otworza sie 3 osobne okna: BACKEND, FRONTEND i TUNEL.
echo Nie zamykaj ich - to one utrzymuja aplikacje przy zyciu.
echo.

REM ---------- 1. BACKEND (Spring Boot, port 8080) ----------
echo [1/3] Uruchamiam backend...
pushd "livefleet-backend"
start "LiveFleet BACKEND (8080)" cmd /k mvnw.cmd spring-boot:run
popd

REM ---------- 2. FRONTEND (Vite, port 5173) ----------
echo [2/3] Uruchamiam frontend...
pushd "livefleet-frontend"
start "LiveFleet FRONTEND (5173)" cmd /k "if not exist node_modules ( echo Instaluje zaleznosci... & npm install ) && npm run dev"
popd

REM ---------- 3. TUNEL HTTPS (adres dla telefonu kolegi) ----------
echo [3/3] Przygotowuje tunel HTTPS...
if not exist "cloudflared.exe" (
  echo Pobieram cloudflared ^(jednorazowo^)...
  powershell -NoProfile -Command "[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -Uri 'https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-windows-amd64.exe' -OutFile 'cloudflared.exe'"
)
start "LiveFleet TUNEL - adres dla telefonu" cmd /k "timeout /t 12 /nobreak >nul & powershell -NoProfile -ExecutionPolicy Bypass -File tunnel.ps1"

echo.
echo ============================================================
echo   GOTOWE!
echo ------------------------------------------------------------
echo   PANEL ADMINA (na tym komputerze):
echo       http://localhost:5173
echo.
echo   PANEL KIEROWCY (dla kolegi na telefonie):
echo       adres pojawi sie DUZYM tekstem w oknie "LiveFleet TUNEL"
echo       i zostanie skopiowany do schowka - wystarczy wkleic koledze.
echo ============================================================
echo.
echo To okno mozesz zamknac. Pozostale 3 zostaw otwarte.
pause
