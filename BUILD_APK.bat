@echo off
setlocal
powershell.exe -NoLogo -NoProfile -File "%~dp0Build-Apk.ps1" %*
exit /b %ERRORLEVEL%
