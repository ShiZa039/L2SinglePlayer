@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 09: build server with AI bots and deploy jars (3-5 minutes). Close the server windows first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp009_build_bots.ps1"
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
