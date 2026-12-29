@echo off
setlocal
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File "%~dp0Atualizar-Central.ps1"
if errorlevel 1 echo Falha ou atualizacao interrompida. Confira a mensagem acima.
pause
