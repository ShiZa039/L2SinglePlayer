@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 04: packing the datapack for the knowledge base (1-3 minutes)...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp004_kb_export.ps1"
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
