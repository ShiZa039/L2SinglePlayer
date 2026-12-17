@echo off
title L2 LLM chat 4B (GPU :8080)
rem The chat model: players' lines and bots talking. Every request shows up in this window ("slot launch", "prompt eval time").
rem Core 20.11 (LLM quiz): the model runs on the GPU, so 2 CPU threads are enough (was 6 - they took half of the 6-core CPU from the
rem 8B and the server); the prompt cache in RAM is 2 GB (llama.cpp default 8 GB - the window took ~9 GB). Normal priority: a player's
rem answer must not wait for the CPU. Threads: llm\threads_4b.txt.
rem Owner quiz 14.12 evening: two slots of the same model (llm\slots_4b.txt, default 2; 1 - one slot as before). With 2+ slots the
rem context memory is shared (--kv-unified, the same -c 8192 for all slots): the bots' death analyses and memories run in the second
rem slot beside the chat (life.ini ParallelJobs). Does not fit on the video card - write 1 into llm\slots_4b.txt.
cd /d "%~dp0"
if not exist "%~dp0logs" mkdir "%~dp0logs"
netstat -ano | findstr /c:":8080 " | findstr /c:"LISTENING" >nul
if not errorlevel 1 (
  echo Port 8080 is already in use - another chat model is running. Close it first.
  pause
  exit /b
)
set NGL4=99
set T4=2
if exist "%~dp0threads_4b.txt" set /p T4=<"%~dp0threads_4b.txt"
if exist "%~dp0ngl_4b.txt" set /p NGL4=<"%~dp0ngl_4b.txt"
set SLOTS4=2
if exist "%~dp0slots_4b.txt" set /p SLOTS4=<"%~dp0slots_4b.txt"
set KVU4=
if %SLOTS4% GEQ 2 set KVU4=--kv-unified
echo Chat model Qwen3-4B on the GPU (%NGL4% layers, %T4% CPU threads, %SLOTS4% slots, prompt cache 2 GB), port 8080. Log: llm\logs\llm_4b.log
"%~dp0bin\llama-server.exe" -m "%~dp0models\Qwen3-4B-Q4_K_M.gguf" --host 127.0.0.1 --port 8080 -c 8192 -np %SLOTS4% %KVU4% -fa on -ctk q8_0 -ctv q8_0 -ngl %NGL4% --jinja -t %T4% --cache-ram 2048 --log-file "%~dp0logs\llm_4b.log"
echo.
echo The chat model STOPPED - the reason is in the lines above and in llm\logs\llm_4b.log.
pause
