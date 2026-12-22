@echo off
setlocal
cd /d "%~dp0"
call :find_python
if defined PY goto :run
echo Python is needed and was not found.
where winget >nul 2>&1 || (echo Install Python 3 from https://www.python.org/downloads/ and run this again. & goto :end)
choice /m "Install Python now"
if errorlevel 2 goto :end
winget install -e --id Python.Python.3.12
call :find_python
if not defined PY (echo Close this window and double-click make_map_usb.bat again. & goto :end)
:run
%PY% pc\make_map_usb.py %*
if errorlevel 1 echo Stopped. Send the log named above if you need help.
:end
pause
exit /b

:find_python
set "PY="
py -3 --version >nul 2>&1 && set "PY=py -3" && exit /b
python --version >nul 2>&1 && set "PY=python" && exit /b
if exist "%LOCALAPPDATA%\Programs\Python\Python312\python.exe" set PY="%LOCALAPPDATA%\Programs\Python\Python312\python.exe"
exit /b
