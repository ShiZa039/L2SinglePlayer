@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 06: install geodata from L2_Bot_Build\geodata_src
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp006_geodata.ps1"
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
