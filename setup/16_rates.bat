@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 16: server rates - you type each value (Enter = keep). Restart the server after.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp016_rates.ps1"
echo.
pause
