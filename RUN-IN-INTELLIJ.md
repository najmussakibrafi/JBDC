# Running VOICEBRIDGE in IntelliJ IDEA / Android Studio

Follow these steps to open, build, and run **VOICEBRIDGE** with live **MySQL 8.0** and **REST API** synchronization.

## Prerequisites
- **IntelliJ IDEA** (with Android plugin) or **Android Studio**
- **JDK 17+** and **Android SDK**
- **Node.js 18+** (for the REST API backend)
- **MySQL 8.0** + **MySQL Workbench** (running on `127.0.0.1:3306`)

## Step 1 — Start the MySQL 8.0 REST API Server
1. Ensure your local **MySQL 8.0 (`MySQL80`)** service is running on port `3306`.
2. Copy `backend/.env.example` to `backend/.env` and configure your MySQL credentials (`MYSQL_DATABASE=voicebridge`).
3. Install dependencies and launch the backend server:
   ```bash
   cd backend
   npm install
   node server.js
   ```
   Or simply double-click `START-SERVER.bat` on Windows.
4. Open the live dashboard at `http://localhost:8080` and verify health at `http://localhost:8080/api/health`.
5. In **MySQL Workbench**, open `backend/VOICEBRIDGE_WORKBENCH.sql` and click **Execute** to inspect all 4 relational InnoDB tables (`user_profiles`, `custom_phrases`, `favorites`, `speech_history`).

## Step 2 — Run the Android App
1. Open **IntelliJ IDEA** or **Android Studio**.
2. Go to **File > Open** and select the project root folder.
3. Wait for **Gradle sync** to complete.
4. Connect an Android device via USB (with USB Debugging enabled) or launch an Android Emulator (e.g., Pixel 9a).
5. Click the green **Run** button to install and launch **VOICEBRIDGE**.
   - On the Android Emulator, the app automatically connects to `http://10.0.2.2:8080` and displays a green **`● MySQL`** live badge.

## Step 3 — Build a Shareable APK
- Use **Build > Build Bundle(s) / APK(s) > Build APK(s)**, or run:
  ```bash
  ./gradlew assembleDebug
  ```
- A prebuilt, ready-to-install **`VOICEBRIDGE.apk`** is also included in the repository root.
