@echo off
setlocal
cd /d "%~dp0"
set "PY="
py -3 --version >nul 2>&1 && set "PY=py -3"
if not defined PY python --version >nul 2>&1 && set "PY=python"
if not defined PY (
    echo Python is needed and was not found.
    choice /m "Install it now with Windows winget"
    if errorlevel 2 goto :end
    winget install -e --id Python.Python.3.12
    echo Close this window and double-click make_map_usb.bat again.
    goto :end
)
%PY% pc\make_map_usb.py %*
if errorlevel 1 echo Stopped. Send gen5w-prepare.log from the USB drive if you need help.
:end
pause
