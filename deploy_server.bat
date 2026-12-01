@echo off
setlocal
powershell.exe -NoProfile -NonInteractive -File "%~dp0tools\prepare-deployment.ps1" %*
exit /b %errorlevel%
