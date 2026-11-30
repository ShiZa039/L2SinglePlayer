@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo Step 17: report on bots and models from the logs (works with the server running).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp017_report.ps1"
pause
