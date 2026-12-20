@echo off
rem Saves the part of the player's memory that the install changes, plus the parts that are
rem unique to YOUR player (Wi-Fi/Bluetooth calibration). restore-stock.bat puts it back.
setlocal
call "%~dp0_common.bat" || (pause & exit /b 1)
set "OUT=%HERE%backup"
if exist "%OUT%\q5-backup.bin" (
    echo.
    echo  There is already a backup in %OUT%
    echo  Move that folder somewhere safe first. It may be your only copy of stock.
    pause & exit /b 1
)
mkdir "%OUT%" 2>nul
echo.
echo  BACKUP: reads about 1.6 GB from the player. Takes 10-15 minutes.
echo  Nothing on the player is changed.
call "%HERE%_common.bat" :connect

rem 0x0..0x62000000 holds the partition table, calibration, bootloader, boot, recovery, system
rem and the start of cache/data. On the players Bidhata was made on, the first 8 MiB are blank
rem and the table starts at 0x800000, but not on every Q5, so head.bin keeps them too.
echo  Working... this window stays quiet for 10-15 minutes. That is normal.
"%PY%" -u mtk.py multi "ro 0x0 0x800000 %OUT%\head.bin;ro 0x800000 0x61800000 %OUT%\q5-backup.bin;ro 0x0 0x400000 %OUT%\preloader.bin --parttype boot1" > "%OUT%\backup.log" 2>&1

set "SZ=" & set "HS=" & set "PS="
for %%F in ("%OUT%\q5-backup.bin") do set "SZ=%%~zF"
for %%F in ("%OUT%\head.bin") do set "HS=%%~zF"
for %%F in ("%OUT%\preloader.bin") do set "PS=%%~zF"
if not "%SZ%"=="1635778560" goto incomplete
if not "%HS%"=="8388608" goto incomplete
if not "%PS%"=="4194304" goto incomplete

rem find the partition table and the bootloader instead of assuming where they are
set "LAYOUT=unknown" & set "LK=notfound"
del "%OUT%\layout.txt" "%OUT%\bootloader.txt" 2>nul
"%PY%" "%HERE%q5layout.py" "%OUT%" > "%OUT%\layout.log" 2>&1
if exist "%OUT%\layout.txt" set /p LAYOUT=<"%OUT%\layout.txt"
if exist "%OUT%\bootloader.txt" set /p LK=<"%OUT%\bootloader.txt"
echo.
echo  Backup done. Partition layout: %LAYOUT%.  Bootloader: %LK%.
if "%LAYOUT%"=="unknown" goto notsupported
if "%LK%"=="stock" goto done
if not "%LK%"=="other" goto notsupported
echo.
echo  NOTE: this player's bootloader is a different version from the one Bidhata-Q5
echo  was tested with. install.bat will still work, but it is not known whether that
echo  bootloader starts Bidhata. Keep this backup: restore-stock.bat puts it back.
goto done

:notsupported
echo.
echo  NOTE: this player is set up differently from the ones Bidhata-Q5 has been
echo  tested on, so install.bat will stop. Nothing on it was changed.
echo  Please open an Issue on GitHub and attach this one file:
echo    %OUT%\partitions.txt
echo  ^(If it is missing, attach layout.log from the same folder instead.^)
echo  It only lists where things are on the player; there is nothing personal in it.

:done
echo  Copy the whole "backup" folder somewhere safe too (a USB stick, cloud drive).
echo  Unplug the cable; the player starts normally ^(or press RESET^).
pause
exit /b 0

:incomplete
echo.
echo  The backup is incomplete. Details: %OUT%\backup.log
echo  Delete the backup folder and run backup.bat again.
pause & exit /b 1
