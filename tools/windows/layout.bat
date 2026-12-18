@echo off
rem Looks at an existing backup again with the current q5layout.py and rewrites only
rem partitions.txt, layout.txt and bootloader.txt. The player is not needed; nothing is read
rem from it or written to it, and the backup's .bin files stay as they are.
setlocal
call "%~dp0_common.bat" || (pause & exit /b 1)
if not exist "%HERE%backup\q5-backup.bin" (
    echo.
    echo  No backup found in %HERE%backup
    echo  Put your backup folder there ^(or run backup.bat^), then run this again.
    pause & exit /b 1
)
"%PY%" "%HERE%q5layout.py" --check "%HERE%backup" > "%HERE%backup\layout.log" 2>&1
echo.
if exist "%HERE%backup\partitions.txt" (type "%HERE%backup\partitions.txt") else (type "%HERE%backup\layout.log")
echo.
echo  Saved in %HERE%backup\partitions.txt
pause
exit /b 0
