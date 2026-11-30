@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 14: craft lab rates (Premium for the lab bots only: drop/spoil x100/x200, adena x50, items per monster 5). Server stopped.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp014_craftlab_rates.ps1"
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
