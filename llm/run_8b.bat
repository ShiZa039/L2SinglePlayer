@echo off
title L2 LLM background 8B (CPU :8081)
rem The background model: biographies, memories, chronicle chapters, legends, death analysis. On the CPU: slow (1-10 min a job), nobody waits for it
rem (fights, heals, buffs, parties, raids and sieges never call a model). Core 20.11 (LLM quiz): 3 threads (was 4) and a below-normal
rem priority (--prio -1) - the game server and the client get the CPU first. Threads: llm\threads_8b.txt.
cd /d "%~dp0"
if not exist "%~dp0logs" mkdir "%~dp0logs"
netstat -ano | findstr /c:":8081 " | findstr /c:"LISTENING" >nul
if not errorlevel 1 (
  echo Port 8081 is already in use - another background model is running. Close it first.
  pause
  exit /b
)
set T8=3
if exist "%~dp0threads_8b.txt" set /p T8=<"%~dp0threads_8b.txt"
echo Background model Qwen3-8B on the CPU, %T8% threads, below-normal priority, port 8081. Log: llm\logs\llm_8b.log
"%~dp0bin\llama-server.exe" -m "%~dp0models\Qwen3-8B-Q4_K_M.gguf" --host 127.0.0.1 --port 8081 -c 8192 -np 1 -fa on -ctk q8_0 -ctv q8_0 --device none -ngl 0 --jinja -t %T8% --prio -1 --log-file "%~dp0logs\llm_8b.log"
echo.
echo The background model STOPPED - the reason is in the lines above and in llm\logs\llm_8b.log.
pause
