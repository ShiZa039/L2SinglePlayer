@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 28: MinGit 2.56.1 - the portable Git from GitHub, about 50 MB, unpacked into tools\git of this project - for step 01 and step 23.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp028_git.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\28_git.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\28_git.log ====
)
pause
