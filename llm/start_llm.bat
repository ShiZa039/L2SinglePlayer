@echo off
setlocal
title L2 LLM launcher
rem Starts the two local models, EACH IN ITS OWN VISIBLE WINDOW, then checks that both answer:
rem  1. "L2 LLM chat 4B (GPU :8080)"        - llm\run_4b.bat: players' lines and bots talking (every request shows up there);
rem  2. "L2 LLM background 8B (CPU :8081)"  - llm\run_8b.bat: biographies, memories, chronicle, legends, death analysis (slow).
rem A model that already runs (its port is busy) is not started twice. Logs: llm\logs\llm_4b.log, llm\logs\llm_8b.log.
rem Without models\Qwen3-8B-Q4_K_M.gguf only the chat model starts and the background jobs share it.
rem GPU layers of the 4B: llm\ngl_4b.txt (default 99); CPU threads: llm\threads_4b.txt (default 2), llm\threads_8b.txt (default 3).
cd /d "%~dp0"
if not exist "%~dp0logs" mkdir "%~dp0logs"

set START4=1
netstat -ano | findstr /c:":8080 " | findstr /c:"LISTENING" >nul && set START4=0
if "%START4%"=="1" (
  echo Starting the chat model 4B in its own window...
  start "L2 LLM chat 4B (GPU :8080)" "%~dp0run_4b.bat"
) else (
  echo Port 8080 is already in use - the chat model runs already, not starting a second one.
)

set HAS8=0
if exist "%~dp0models\Qwen3-8B-Q4_K_M.gguf" set HAS8=1
set START8=%HAS8%
netstat -ano | findstr /c:":8081 " | findstr /c:"LISTENING" >nul && set START8=0
if "%HAS8%"=="0" echo No models\Qwen3-8B-Q4_K_M.gguf - the background jobs share the chat model (download: setup\11_llm_8b.bat).
if "%START8%"=="1" (
  echo Starting the background model 8B in its own window...
  start "L2 LLM background 8B (CPU :8081)" "%~dp0run_8b.bat"
) else (
  if "%HAS8%"=="1" echo Port 8081 is already in use - the background model runs already.
)

where curl >nul 2>nul
if errorlevel 1 (
  echo curl.exe not found - cannot check the models. Look at their windows.
  goto end
)
echo.
echo Waiting for the models to load (up to 3 minutes)...
set /a WAITED=0
:wait
timeout /t 5 /nobreak >nul
set /a WAITED+=5
call :health 8080 C4
set C8=off
if "%HAS8%"=="1" call :health 8081 C8
if not "%C4%"=="200" goto again
if "%HAS8%"=="1" if not "%C8%"=="200" goto again
goto ready
:again
if %WAITED% LSS 180 goto wait
:ready
echo.
echo ===== %DATE% %TIME% =====
if "%C4%"=="200" (echo   chat 4B        :8080  OK) else (echo   chat 4B        :8080  NOT READY [%C4%] - see its window and llm\logs\llm_4b.log)
if "%HAS8%"=="1" (
  if "%C8%"=="200" (echo   background 8B  :8081  OK) else (echo   background 8B  :8081  NOT READY [%C8%] - see its window and llm\logs\llm_8b.log)
) else (
  echo   background 8B  :8081  not installed - background shares the chat model
)
echo.
echo This window can be closed; the model windows must stay open while you play.
:end
pause
exit /b

:health
set %2=---
for /f %%c in ('curl -s -m 3 -o nul -w "%%{http_code}" http://127.0.0.1:%1/health 2^>nul') do set %2=%%c
exit /b
