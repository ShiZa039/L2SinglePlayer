@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo [1/2] Checking environment...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp000_check.ps1" > "logs\00_check.log" 2>&1
echo [2/2] Downloading JDK 25 + Ant, cloning L2J Mobius C6, building. This takes 10-30 minutes, do not close this window...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp001_setup.ps1" > "logs\01_setup.log" 2>&1
echo.
echo Finished. Tell Claude "gotovo". Logs: %~dp0logs
pause
