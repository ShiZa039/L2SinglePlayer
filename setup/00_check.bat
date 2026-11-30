@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp000_check.ps1" > "logs\00_check.log" 2>&1
echo Done. Log: %~dp0logs\00_check.log
timeout /t 5 >nul
