@echo off
setlocal
cd /d "%~dp0"
where py >nul 2>&1 && (py -3 pc\make_map_usb.py %*) || (python pc\make_map_usb.py %*)
if errorlevel 1 echo Stopped. If Python is missing, install it from python.org and run this again.
pause
