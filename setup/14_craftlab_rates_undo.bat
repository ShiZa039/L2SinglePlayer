@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 14 undo: the normal rates again (PremiumSystem.ini and Rates.ini from the backup). Server stopped.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp014_craftlab_rates.ps1" -Undo
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
