@echo off
chcp 65001 >nul
title NetBridge — Подключение Windows 11

:MENU
cls
echo ==================================================
echo           NetBridge для Windows 11
echo ==================================================
echo.
echo   [1] Подключиться по USB (ADB + Прокси 127.0.0.1:8080)
echo   [2] Включить прокси для Wi-Fi Direct (192.168.49.1:8080)
echo   [3] Отключить прокси и восстановить обычный интернет
echo   [0] Выход
echo.
set /p choice="Выберите действие (0-3): "

if "%choice%"=="1" goto USB_MODE
if "%choice%"=="2" goto WIFI_MODE
if "%choice%"=="3" goto DISABLE_PROXY
if "%choice%"=="0" exit /b
goto MENU

:USB_MODE
cls
echo [*] Поиск ADB...
set "ADB_CMD=adb"
where adb >nul 2>nul
if errorlevel 1 (
    if exist "%~dp0adb.exe" (
        set "ADB_CMD=%~dp0adb.exe"
    ) else if exist "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" (
        set "ADB_CMD=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
    ) else (
        echo.
        echo [!] ADB не найден!
        echo     Скачайте "SDK Platform Tools for Windows" с developer.android.com
        echo     и распакуйте adb.exe рядом с этим скриптом ^(в папку windows^).
        echo.
        pause
        goto MENU
    )
)

echo [*] Проверка подключённого телефона...
"%ADB_CMD%" devices
echo.
echo [*] Проброс порта tcp:8080...
"%ADB_CMD%" forward tcp:8080 tcp:8080
if errorlevel 1 (
    echo.
    echo [!] Ошибка ADB. Проверьте:
    echo     1. Включена ли "Отладка по USB" на Xiaomi ^(Настройки - Для разработчиков^)
    echo     2. Подтверждён ли запрос разрешения на экране телефона
    echo.
    pause
    goto MENU
)

echo [*] Включение системного прокси Windows 11 ^(127.0.0.1:8080^)...
reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v ProxyEnable /t REG_DWORD /d 1 /f >nul
reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v ProxyServer /t REG_SZ /d "127.0.0.1:8080" /f >nul
reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v ProxyOverride /t REG_SZ /d "localhost;127.*;192.168.*;<local>" /f >nul

echo.
echo [OK] Готово! Интернет через USB активен.
echo      Когда закончите, выберите пункт [3], чтобы отключить прокси.
echo.
pause
goto MENU

:WIFI_MODE
cls
echo [*] Убедитесь, что вы уже подключились к Wi-Fi Direct сети телефона!
echo [*] Включение системного прокси Windows 11 ^(192.168.49.1:8080^)...
reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v ProxyEnable /t REG_DWORD /d 1 /f >nul
reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v ProxyServer /t REG_SZ /d "192.168.49.1:8080" /f >nul
reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v ProxyOverride /t REG_SZ /d "localhost;127.*;192.168.*;<local>" /f >nul

echo.
echo [OK] Прокси 192.168.49.1:8080 включён.
echo      Когда закончите, выберите пункт [3], чтобы отключить прокси.
echo.
pause
goto MENU

:DISABLE_PROXY
cls
echo [*] Отключение прокси...
reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v ProxyEnable /t REG_DWORD /d 0 /f >nul
where adb >nul 2>nul
if not errorlevel 1 (
    adb forward --remove tcp:8080 >nul 2>nul
)
echo.
echo [OK] Прокси отключён, обычный интернет восстановлен.
echo.
pause
goto MENU
