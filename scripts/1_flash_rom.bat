@echo off
setlocal EnableDelayedExpansion
title Xiaomi 17T Pro (warhol) - ColorOS 17 Global 301 Flasher

echo ========================================================================
echo   Xiaomi 17T Pro (warhol) - ColorOS 17 Global 301 Permanent ROM Flasher
echo ========================================================================
echo.
echo [!] WARNING:
echo     - This script is ONLY for Xiaomi 17T Pro (codename: warhol, MT6993).
echo     - Your device MUST be on stock HyperOS 4 (Android 16 GRF) vendor, Slot A.
echo     - Flashing will WIPE ALL USERDATA (fastboot -w). Back up your data first!
echo     - NEVER flash vbmeta with --disable-verity or --disable-verification.
echo.

set "KIT_DIR=%~dp0.."
set "INIT_BOOT=%KIT_DIR%\init_boot_warhol_fswrap.img"
set "SUPER_IMG=%~1"
if "%SUPER_IMG%"=="" set "SUPER_IMG=%KIT_DIR%\super_coloros_global_301.img"

if not exist "%INIT_BOOT%" (
    echo [ERROR] Missing: %INIT_BOOT%
    pause
    exit /b 1
)
if not exist "%SUPER_IMG%" (
    echo [ERROR] Missing super image: %SUPER_IMG%
    echo Place super_coloros_global_301.img next to README.md or drag-and-drop it onto this script.
    pause
    exit /b 1
)

where fastboot >nul 2>&1
if errorlevel 1 (
    echo [ERROR] fastboot not found in PATH. Install Android Platform Tools first.
    pause
    exit /b 1
)

echo Checking fastboot connection...
fastboot devices
for /f "tokens=2 delims=: " %%S in ('fastboot getvar current-slot 2^>^&1 ^| findstr /i "current-slot"') do set "SLOT=%%S"
echo Detected active slot: !SLOT!
if /i not "!SLOT!"=="a" (
    echo [ERROR] Active slot is "!SLOT!", but this super image requires Slot A.
    echo Run "fastboot set_active a" only if your stock HyperOS 4 vendor is on Slot A.
    pause
    exit /b 1
)

echo.
set /p CONFIRM=Type YES to flash init_boot_a + super and WIPE userdata: 
if not "%CONFIRM%"=="YES" (
    echo Aborted by user.
    pause
    exit /b 0
)

echo.
echo [1/3] Flashing init_boot_a (fs_wrap)...
fastboot flash init_boot_a "%INIT_BOOT%"
if errorlevel 1 goto :fail

echo.
echo [2/3] Flashing super (ColorOS 17 Global 301, ~5 minutes)...
fastboot flash super "%SUPER_IMG%"
if errorlevel 1 goto :fail

echo.
echo [3/3] Formatting userdata (fastboot -w)...
fastboot -w
if errorlevel 1 goto :fail

echo.
echo [DONE] Flash completed cleanly! Rebooting into ColorOS 17 Global 301...
fastboot reboot
echo.
echo Next: Complete Android setup, install APatch, patch your stock boot.img,
echo then run scripts\2_setup_post_apatch.bat.
pause
exit /b 0

:fail
echo.
echo [ERROR] A fastboot command failed. Do NOT reboot until the error is resolved.
pause
exit /b 1
