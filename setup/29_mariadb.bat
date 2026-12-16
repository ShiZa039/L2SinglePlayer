@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 29: MariaDB 12.3.4 LTS from mariadb.org as a Windows service. Windows asks once for administrator rights for its installer; you type the new root password here, input is hidden.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp029_mariadb.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\29_mariadb.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\29_mariadb.log ====
)
pause
