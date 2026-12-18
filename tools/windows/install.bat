@echo off
rem First install of Bidhata-Q5 from a PC: works from stock firmware or any earlier Bidhata.
rem Writes the Bidhata partition table, TWRP, boot and system, and clears cache and data.
rem The player's bootloader (preloader, lk) is never touched.
setlocal
set "LK=unknown" & set "LAYOUT=unknown" & set "OK="
call "%~dp0_common.bat" || (pause & exit /b 1)
for %%F in (ebr1-q5.bin twrp-q5.img boot.img system.img zeros-1m.bin) do (
    if not exist "%HERE%%%F" (echo  Missing file: %%F. Unpack the whole package again. & pause & exit /b 1)
)
for %%F in ("%HERE%system.img") do set "SZ=%%~zF"
if not "%SZ%"=="1000341504" (echo  system.img has the wrong size; download the package again. & pause & exit /b 1)
if /i not "%~1"=="nobackup" (
    if not exist "%HERE%backup\q5-backup.bin" (
        echo.
        echo  No backup found. Run backup.bat first: it is your way back to stock.
        pause & exit /b 1
    )
    rem older backups guessed where things are; check them properly now
    if not exist "%HERE%backup\partitions.txt" "%PY%" "%HERE%q5layout.py" --check "%HERE%backup" > "%HERE%backup\layout.log" 2>&1
    if exist "%HERE%backup\bootloader.txt" set /p LK=<"%HERE%backup\bootloader.txt"
    if exist "%HERE%backup\layout.txt" set /p LAYOUT=<"%HERE%backup\layout.txt"
)
rem The addresses below are only right for the stock or Bidhata partition table at 0x800000.
rem backup.bat checks that; "unknown" means somewhere else, and writing would hit other data.
if /i "%~1"=="nobackup" goto checked
if not "%LK%"=="stock" goto unsupported
if "%LAYOUT%"=="stock" goto checked
if "%LAYOUT%"=="bidhata" goto checked
:unsupported
echo.
echo  This player is set up differently from the ones Bidhata-Q5 has been tested
echo  with ^(bootloader: %LK%, partition layout: %LAYOUT%^).
echo  Stopping here to keep your player safe. Nothing was changed.
echo  Please open an Issue on GitHub and attach backup\partitions.txt.
pause & exit /b 1
:checked
echo.
echo  ==================================================================
echo   INSTALL BIDHATA-Q5
echo.
echo   This ERASES the player's internal storage: music copied to the
echo   player itself, apps and settings. The microSD card is NOT touched.
echo   Copy anything you want to keep off the player first.
echo.
echo   Battery should be above 50%%. Takes about 25 minutes.
echo  ==================================================================
set /p OK=  Type YES and press Enter to continue: 
if /i not "%OK%"=="YES" (echo  Cancelled. Nothing was changed. & pause & exit /b 0)

set "CHK=%HERE%check"
if exist "%CHK%" rmdir /s /q "%CHK%"
mkdir "%CHK%"
call "%HERE%_common.bat" :hexsize TS "%HERE%twrp-q5.img"
call "%HERE%_common.bat" :hexsize BS "%HERE%boot.img"
call "%HERE%_common.bat" :connect

rem write, then read every piece back for checking
echo  Working... this window stays quiet for about 25 minutes. That is normal.
"%PY%" -u mtk.py multi "wo 0x880000 0x200 %HERE%ebr1-q5.bin;wo 0x3580000 0x1000000 %HERE%twrp-q5.img;wo 0x2580000 0x1000000 %HERE%boot.img;wo 0x5900000 0x3BA00000 %HERE%system.img;wo 0x41300000 0x100000 %HERE%zeros-1m.bin;wo 0x49100000 0x100000 %HERE%zeros-1m.bin;ro 0x880000 0x200 %CHK%\ebr1-q5.bin;ro 0x3580000 %TS% %CHK%\twrp-q5.img;ro 0x2580000 %BS% %CHK%\boot.img;ro 0x5900000 0x3BA00000 %CHK%\system.img" > "%HERE%install.log" 2>&1

set "BAD="
for %%F in (ebr1-q5.bin twrp-q5.img boot.img system.img) do (
    call "%HERE%_common.bat" :sha256 A "%HERE%%%F"
    call "%HERE%_common.bat" :sha256 B "%CHK%\%%F"
    call :same %%F
)
if defined BAD (
    echo.
    echo  These did not check out:%BAD%
    echo  Details: %HERE%install.log
    echo  Don't worry: the bootloader was not touched, so you can simply retry.
    echo  Run install.bat again ^(it works even if the player won't start^).
    pause & exit /b 1
)
rmdir /s /q "%CHK%"
echo.
echo  ==================================================================
echo   Installed and verified.
echo   Unplug the cable, then press RESET ^(or hold Power 10 seconds^) to start.
echo   The first start takes about 5 minutes. That's normal.
echo  ==================================================================
pause
exit /b 0

:same
if not "%A%"=="%B%" set "BAD=%BAD% %1"
if "%A%"=="" set "BAD=%BAD% %1"
exit /b 0
