# VOICEBRIDGE MySQL 8.0 REST API Server

Connects the VOICEBRIDGE Android app (offline-first SQLite) directly to your local **MySQL 8.0** server
so you can inspect and manage all live user data inside **MySQL Workbench**.

## Configuration (`backend/.env`)

```env
MYSQL_HOST=127.0.0.1
MYSQL_PORT=3306
MYSQL_USER=root
MYSQL_PASSWORD=<your-mysql-password>
MYSQL_DATABASE=voicebridge
PORT=8080
```

## Start the Server

Double-click `START-SERVER.bat` in the project root, or run:

```powershell
node backend/server.js
```

## View in MySQL Workbench

1. Open **MySQL Workbench** → click your **Local instance MySQL80** connection.
2. Click the **Refresh (↻)** icon in the **Schemas** sidebar → expand **`voicebridge`** → **Tables**.
3. Or open `backend/VOICEBRIDGE_WORKBENCH.sql` inside MySQL Workbench and click Execute (⚡) to see all 4 live tables:
   - `user_profiles`
   - `custom_phrases`
   - `favorites`
   - `speech_history`
