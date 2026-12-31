@echo off
setlocal
"%~dp0runtime\bin\java.exe" -cp "%~dp0app\*" de.jadventure.client.DesktopLaunch "%~dp0." %*
exit /b %errorlevel%
