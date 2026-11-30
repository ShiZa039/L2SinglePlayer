@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 08: local LLM (llama.cpp + Qwen3-4B). Downloads ~3 GB, then runs a short self-test. Do not close this window.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp008_llm.ps1"
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
