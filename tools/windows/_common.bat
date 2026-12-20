@echo off
rem Shared bits for the Bidhata-Q5 PC scripts. Not meant to be run on its own.
if not "%~1"=="" goto %~1

set "HERE=%~dp0"
rem spaces break mtkclient, and brackets or ^& break these scripts ("Bidhata-Q5 (1)" from a
rem second download is the usual way to get one). Checked outside any ( ) block on purpose.
set "_T=%HERE: =%"
set "_T=%_T:(=%"
set "_T=%_T:)=%"
set "_T=%_T:&=%"
if "%_T%"=="%HERE%" goto pathok
echo.
echo  This folder's path contains a space or a bracket:
echo    "%HERE%"
echo  The tools can't handle that. Move the whole folder somewhere simple,
echo  for example C:\Q5, and run the script again.
exit /b 1
:pathok
set "PY=%HERE%mtkclient\.venv\Scripts\python.exe"
if exist "%HERE%mtkclient\.venv\q5-ok" goto pyok
echo.
echo  mtkclient isn't set up yet. Run setup-mtkclient.bat first.
exit /b 1
:pyok
cd /d "%HERE%mtkclient"
rem a leftover session file from an earlier run makes mtkclient talk to a dead session
if exist .state del .state
exit /b 0

:base
rem SHIFT = how much further along this player keeps everything than the players Bidhata was
rem made on (backup\base.txt, written by q5layout.py, minus 0x800000). No base.txt: 0.
set "BASE=0x800000"
if exist "%HERE%backup\base.txt" set /p BASE=<"%HERE%backup\base.txt"
set /a "SHIFT=%BASE%-0x800000" 2>nul || set "SHIFT=-1"
if %SHIFT% LSS 0 goto badbase
if %SHIFT% GTR 12582912 goto badbase
exit /b 0
:badbase
echo.
echo  backup\base.txt doesn't look right ^(%BASE%^). Run layout.bat, then try again.
exit /b 1

:addr
rem %2 = address %3 moved by SHIFT, in hex (0x...)
set /a "_a=%~3+SHIFT"
cmd /c exit /b %_a%
set "%2=0x%=ExitCode%"
exit /b 0

:connect
echo.
echo  ------------------------------------------------------------------
echo   Get the player ready:
echo     - Plug the USB cable into the PC and the player.
echo     - Have a paperclip or SIM pin ready for the small RESET hole.
echo   It doesn't matter whether the player is on, off, or stuck on the logo.
echo  ------------------------------------------------------------------
pause
echo.
echo  NOW press the RESET hole once (a short press is enough).
echo.
echo  How to tell it worked: the player's screen stays BLACK. Then just wait;
echo  this window says so when it has finished, and stays quiet until then.
echo  If the player shows its logo and starts up normally, it was missed:
echo  press RESET once more.
echo.
exit /b 0

:hexsize
rem %2 = file size of %3 in hex (0x...), the form mtkclient wants
set "_sz=%~z3"
cmd /c exit /b %_sz%
set "%2=0x%=ExitCode%"
exit /b 0

:sha256
rem %2 = SHA-256 of file %3 (lower case, no spaces)
set "%2="
for /f "skip=1 delims=" %%H in ('certutil -hashfile "%~3" SHA256') do (
    if not defined %2 set "%2=%%H"
)
call set "%2=%%%2: =%%"
exit /b 0
