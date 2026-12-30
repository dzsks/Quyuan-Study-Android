@echo off
setlocal
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -STA -ExecutionPolicy RemoteSigned -File "%~dp0setup-signing.ps1"
set "code=%ERRORLEVEL%"
pause
exit /b %code%
