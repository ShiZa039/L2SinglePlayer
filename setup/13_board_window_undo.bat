@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 13 undo: the client's own Alt+B window size again. Close the game first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp013_board_window.ps1" -Undo
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
