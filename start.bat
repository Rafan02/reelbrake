@echo off
cd /d "%~dp0"
echo Starting ReelBrake Companion Web App at http://127.0.0.1:4580 ...
start "ReelBrake Server" /min cmd /c "python server\server.py"
timeout /t 2 /nobreak >nul
start "" "http://127.0.0.1:4580"
echo ReelBrake server is running in the minimized window.
