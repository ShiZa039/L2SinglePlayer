@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 28 undo: removes the Git for Windows that step 28 installed; a Git you installed yourself is never touched.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp028_git.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\28_git.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\28_git.log ====
)
pause
