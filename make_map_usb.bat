@echo off
setlocal
cd /d "%~dp0"
set "RESULT=1"
if not exist pc\make_map_usb.py (
  echo Some files are missing. Extract the whole zip to a folder first, then run make_map_usb.bat from there.
  goto :end
)
call :find_python
if defined PY goto :run
echo Python 3.10 or later is needed and was not found.
where winget >nul 2>&1
if errorlevel 1 (
  echo Install Python 3 from https://www.python.org/downloads/ and run this again.
  goto :end
)
choice /m "Install Python now"
if errorlevel 2 goto :end
winget install -e --id Python.Python.3.12
call :find_python
if not defined PY (
  echo Python was not found yet. If it was installed, close this window and run make_map_usb.bat again.
  echo Otherwise install Python 3 from https://www.python.org/downloads/ first.
  goto :end
)
:run
%PY% pc\make_map_usb.py %*
set "RESULT=%ERRORLEVEL%"
if not "%RESULT%"=="0" echo Stopped. If you need help, send the log file named above.
:end
pause
exit /b %RESULT%

:find_python
set "PY="
call :try py -3
if not defined PY call :try python
if not defined PY call :try "%LOCALAPPDATA%\Programs\Python\Python312\python.exe"
exit /b

:try
%* -c "import sys; sys.exit(sys.version_info[:2] < (3, 10))" >nul 2>&1
if not errorlevel 1 set PY=%*
exit /b
