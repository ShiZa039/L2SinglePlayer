@echo off
title L2 LLM chat 4B (GPU :8080)
rem The chat model: players' lines and bots talking. Every request shows up in this window ("slot launch", "prompt eval time").
rem Core 20.11 (LLM quiz): the model runs on the GPU, so 2 CPU threads are enough (was 6 - they took half of the 6-core CPU from the
rem 8B and the server); the prompt cache in RAM is 2 GB (llama.cpp default 8 GB - the window took ~9 GB). Normal priority: a player's
rem answer must not wait for the CPU. Threads: llm\threads_4b.txt.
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
echo Chat model Qwen3-4B on the GPU (%NGL4% layers, %T4% CPU threads, prompt cache 2 GB), port 8080. Log: llm\logs\llm_4b.log
"%~dp0bin\llama-server.exe" -m "%~dp0models\Qwen3-4B-Q4_K_M.gguf" --host 127.0.0.1 --port 8080 -c 8192 -np 1 -fa on -ctk q8_0 -ctv q8_0 -ngl %NGL4% --jinja -t %T4% --cache-ram 2048 --log-file "%~dp0logs\llm_4b.log"
echo.
echo The chat model STOPPED - the reason is in the lines above and in llm\logs\llm_4b.log.
pause
