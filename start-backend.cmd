@echo off
rem One-click backend launcher (FastAPI + SQLite).
rem
rem Usage:
rem   start-backend.cmd
rem   start-backend.cmd --host 0.0.0.0
rem   start-backend.cmd --port 9000
rem
rem Starts the backend only: if the virtualenv or the dependencies are
rem missing, it prints the exact commands to run and exits.
rem
rem Output is intentionally plain ASCII: the default cmd code page (936/437)
rem mangles non-ASCII text, and "chcp 65001" has its own side effects.
rem Chinese documentation lives in README.md instead.
rem
rem NOTE: this file must keep CRLF line endings. cmd.exe tracks label offsets
rem by byte position, so a LF-only batch file can fail to find its labels.

setlocal EnableExtensions

rem --- run from the repo root: "backend.main:app" is a package import ---
cd /d "%~dp0"

rem --- parse --host / --port ---
rem uvicorn uses argparse, so the last occurrence of an option wins.
rem We parse them here only for the port pre-check and the banner;
rem the values that actually take effect are the ones passed to uvicorn.
set "HOST=127.0.0.1"
set "PORT=8000"

:parse
if "%~1"=="" goto parsed

rem handle the --host=VALUE / --port=VALUE spelling
for /f "tokens=1,2 delims==" %%A in ("%~1") do (
    if not "%%B"=="" (
        if /I "%%A"=="--host" set "HOST=%%B"
        if /I "%%A"=="--port" set "PORT=%%B"
    )
)

if /I "%~1"=="--host" goto opt_host
if /I "%~1"=="--port" goto opt_port
shift
goto parse

:opt_host
if "%~2"=="" goto bad_args
if /I "%~2"=="--host" goto bad_args
if /I "%~2"=="--port" goto bad_args
set "HOST=%~2"
shift
shift
goto parse

:opt_port
if "%~2"=="" goto bad_args
if /I "%~2"=="--host" goto bad_args
if /I "%~2"=="--port" goto bad_args
set "PORT=%~2"
shift
shift
goto parse

:parsed

rem --- locate the interpreter ---
set "PY=.venv\Scripts\python.exe"
if not exist "%PY%" goto no_venv

rem --- dependency check ---
rem python-multipart is a hard dependency: without it POST /ai/identify
rem and POST /verify-image fail with 500. "import fastapi" covers pydantic.
"%PY%" -c "import fastapi, uvicorn, multipart" >nul 2>&1
if errorlevel 1 goto no_deps

rem --- port number check (done with the interpreter, so a hostile-looking
rem     value can never be echoed into a pipe) ---
"%PY%" -c "import sys; int(sys.argv[1])" "%PORT%" >nul 2>&1
if errorlevel 1 goto bad_port

rem probing 0.0.0.0 would hit the wildcard address; use loopback instead
set "CHECK_HOST=%HOST%"
if /I "%CHECK_HOST%"=="0.0.0.0" set "CHECK_HOST=127.0.0.1"
if /I "%CHECK_HOST%"=="::" set "CHECK_HOST=127.0.0.1"

rem --- port pre-check (same interpreter, no ss/lsof/netstat needed) ---
"%PY%" -c "import socket,sys;s=socket.socket();s.settimeout(1.0);sys.exit(0 if s.connect_ex((sys.argv[1],int(sys.argv[2])))==0 else 1)" "%CHECK_HOST%" "%PORT%" >nul 2>&1
if not errorlevel 1 goto port_busy

rem --- banner ---
echo Starting backend...
echo   API      : http://%HOST%:%PORT%
echo   Swagger  : http://%HOST%:%PORT%/docs
echo   Phone    : adb reverse tcp:%PORT% tcp:%PORT%
echo              then rebuild the APK with -Psma.apiBaseUrl=http://127.0.0.1:%PORT%
echo              (adb reverse is more reliable than the emulator's 10.0.2.2 alias,
echo               whose TCP is blocked on some machines. The URL is baked into the
echo               APK at build time, so a tunnel cannot fix an already-installed APK.)
if not defined SMA_AI_API_KEY if not defined SMA_AI_MOCK echo   [NOTE] AI is not configured: the photo-verification endpoints return the business failure "AI service not configured". Other endpoints work fine.
echo.

rem The parsed HOST/PORT go last: argparse lets the later value win, so the
rem port shown in the banner and checked above is always the one actually bound.
"%PY%" -m uvicorn backend.main:app --reload %* --host "%HOST%" --port "%PORT%"
exit /b %ERRORLEVEL%

:no_venv
echo [ERROR] Virtualenv interpreter not found: %PY%
echo.
echo Run these in PowerShell from the repo root:
echo     py -3 -m venv .venv
echo     .\.venv\Scripts\python.exe -m pip install -r backend\requirements.txt
echo.
pause
exit /b 1

:no_deps
echo [ERROR] Backend dependencies are incomplete (missing fastapi / uvicorn / python-multipart).
echo.
echo Run this in PowerShell from the repo root:
echo     .\.venv\Scripts\python.exe -m pip install -r backend\requirements.txt
echo.
pause
exit /b 1

:port_busy
echo [ERROR] Port %PORT% is already in use - a backend may already be running.
echo.
echo Use another port: start-backend.cmd --port 9000
echo (this script never kills the process holding the port.)
echo.
pause
exit /b 1

:bad_port
echo [ERROR] Invalid port number: %PORT%
echo.
pause
exit /b 1

:bad_args
echo [ERROR] Missing value for an option.
echo Usage: start-backend.cmd [--host HOST] [--port PORT]
echo.
pause
exit /b 1
