@echo off
setlocal
REM One-click build: finds the Node.js bundled with DeepSeek Harness (no install needed),
REM builds the app and packages it. Output: release\
set "NODE_DIR="
for /d %%r in ("%USERPROFILE%\.dsh\dsh-runtimes\*") do (
  if exist "%%r\dependencies\node\bin\node.exe" set "NODE_DIR=%%r\dependencies\node\bin"
)
if defined NODE_DIR (
  set "PATH=%NODE_DIR%;%PATH%"
  echo [build] using bundled Node: %NODE_DIR%
) else (
  where node >nul 2>nul
  if errorlevel 1 (
    echo [build] Node.js not found. Install it from https://nodejs.org/ and run again.
    if not defined LS_NO_PAUSE pause
    exit /b 1
  )
  echo [build] using Node from PATH
)
set "ELECTRON_RUN_AS_NODE="
set "ELECTRON_MIRROR=https://npmmirror.com/mirrors/electron/"
set "ELECTRON_BUILDER_BINARIES_MIRROR=https://npmmirror.com/mirrors/electron-builder-binaries/"
cd /d "%~dp0"
echo [build] packaging... output goes to release\
node scripts\dev.mjs dist %*
set "RC=%ERRORLEVEL%"
echo.
if "%RC%"=="0" (echo [build] DONE. See release\) else (echo [build] FAILED, exit code %RC%)
if not defined LS_NO_PAUSE pause
exit /b %RC%
