@echo off
setlocal

cd /d "%~dp0"
call gradlew.bat :app:assembleRelease %*
exit /b %ERRORLEVEL%
