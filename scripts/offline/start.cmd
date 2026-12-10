@echo off
rem SYS-MRI start.
rem   start.cmd                 -> run screen in the browser (no commands to remember, D-139):
rem                                pick a source folder, tick options, analyze, save PDF/Excel, open the web screens.
rem                                Results stay in ..\sysmri-work (next to this folder, shared by new versions; SYSMRI_WORK overrides).
rem   start.cmd D:\src\myapp 7300
rem   start.cmd D:\src\myapp 7300 --no-git   (old one-shot mode: 3rd+ args go to "sysmri server")
rem Contrib tab: filled when the folder is a git work tree and git.exe is found (or set SYSMRI_GIT).
setlocal
set "HERE=%~dp0"
if "%~1"=="" goto ui
set "SRC=%~1"
set "PORT=%~2"
if "%PORT%"=="" set "PORT=7300"
echo SYS-MRI: analyzing "%SRC%" then serving http://127.0.0.1:%PORT%/  (Ctrl+C to stop)
echo The browser opens in 15 seconds. If the page is blank, wait for "ready" below and refresh.
start "" /b cmd /c "ping -n 16 127.0.0.1 >nul & start "" http://127.0.0.1:%PORT%/"
call "%HERE%sysmri.cmd" server --src "%SRC%" --port %PORT% %3 %4 %5 %6 %7 %8 %9
exit /b %ERRORLEVEL%

:ui
if "%SYSMRI_UI_PORT%"=="" set "SYSMRI_UI_PORT=7300"
if not defined SYSMRI_WORK set "SYSMRI_WORK=%HERE%..\sysmri-work"
echo SYS-MRI run screen: http://127.0.0.1:%SYSMRI_UI_PORT%/#/run  (the browser opens by itself; close this window to stop)
call "%HERE%sysmri.cmd" ui --workspace "%SYSMRI_WORK%" --sample "%HERE%sample" --port %SYSMRI_UI_PORT% --open
exit /b %ERRORLEVEL%
