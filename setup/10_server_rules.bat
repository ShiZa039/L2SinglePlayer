@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 10: server rules - rates x25, auto-learn skills, Spoil for all, GM Shop / Class / Event managers. Close the server windows first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp010_server_rules.ps1" %*
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
