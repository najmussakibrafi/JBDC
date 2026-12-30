@echo off
title VOICEBRIDGE - PC MySQL 8.0 (3306) + Live REST API Server (8080)
cd /d "%~dp0"

echo [1/2] Checking PC MySQL 8.0 server on 127.0.0.1:3306...
"C:\Program Files\MySQL\MySQL Server 8.0\bin\mysqladmin.exe" -h 127.0.0.1 -P 3306 -u root -p1234 ping >nul 2>&1
if %errorlevel% neq 0 (
    echo Starting Windows MySQL80 service...
    net start MySQL80 >nul 2>&1
    timeout /t 3 /nobreak >nul
)

echo [2/2] Starting VOICEBRIDGE MySQL REST API Server on http://localhost:8080 ...
start "" "http://localhost:8080"
node backend/server.js
pause
