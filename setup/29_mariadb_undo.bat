@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 29 undo: removes the MariaDB program and service that step 29 installed; its data folder with the database always stays.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp029_mariadb.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\29_mariadb.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\29_mariadb.log ====
)
pause
