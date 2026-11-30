@echo off
rem Only the chat model 4B (without the background 8B). Both: start_llm.bat.
start "L2 LLM chat 4B (GPU :8080)" "%~dp0run_4b.bat"
