@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 26 undo: removes the Python 3.15.3 that step 26 installed; a Python you installed yourself is never touched.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp026_python.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\26_python.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\26_python.log ====
)
pause
