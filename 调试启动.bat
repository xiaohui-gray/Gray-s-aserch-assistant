@echo off
setlocal
REM Debug launcher: runs the unpacked app with logging, then prints the logs.
set "ELECTRON_RUN_AS_NODE="
set "ELECTRON_ENABLE_LOGGING=1"
cd /d "%~dp0release\win-unpacked"
set "LOG=%~dp0release\debug.log"
if exist "%LOG%" del "%LOG%"
echo [debug] launching hui-search-assistant.exe ... close the app window to continue.
start "" /wait "hui-search-assistant.exe" --enable-logging --log-file="%LOG%"
echo [debug] app exited.
echo.
if exist "%APPDATA%\hui-search-assistant\app.log" (
  echo --- app.log ---
  type "%APPDATA%\hui-search-assistant\app.log"
) else (
  echo --- app.log not found: %APPDATA%\hui-search-assistant\app.log ---
)
echo.
if exist "%LOG%" (
  echo --- chromium debug.log, last 40 lines ---
  powershell -NoProfile -Command "Get-Content -LiteralPath '%LOG%' -Tail 40"
)
pause
