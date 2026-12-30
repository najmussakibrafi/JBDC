# VOICEBRIDGE — Bangla AAC Android Application (Java + SQLite + REST API + MySQL 8.0)

**VOICEBRIDGE** is a picture-first Bangla Augmentative and Alternative Communication (AAC) Android application built with **Pure Java (Android SDK)**, an **Offline-First SQLite Database**, a **Node.js REST API Backend**, and **MySQL 8.0 (MySQL Workbench)** live synchronization.

It empowers speech-impaired users to communicate naturally in Bangla with a single tap — **42 communication boards, 688 real photos, and 693 Bangla audio clips**, enhanced with Android `LoudnessEnhancer (+14 dB)` and neural Bangla Text-to-Speech (`bn-BD`).

---

## Key Features
- **Picture-First Bangla AAC:** 42 categorized boards with real photos, story-ring favorites, quick `Yes / No / Replay` controls, and life-area filter lenses.
- **Loud & Clear Bangla Voice:** Built-in Bangla MP3 playback + `TextToSpeech (bn-BD)` boosted with Android `LoudnessEnhancer (+14 dB)` and `AudioFocusRequest`.
- **Smart Assistive Tools:** Scan, Talk, Map, Bengali Money Keypad, SOS Emergency Alert (999 alert, pain scale `0–10`, SMS/WhatsApp, digital ID card), and Bangla-to-English Translator.
- **Flagship Smooth UI:** Deep Aurora Obsidian & Arctic Teal glassmorphic interface, custom anti-aliased vector Canvas bottom dock, 16 MB `LruCache` bitmap caching, and ViewHolder recycling.
- **Offline-First Dual-Database Architecture:** Works 100% offline via local **SQLite (`voicebridge.db`)** and auto-syncs bidirectionally to **MySQL 8.0 (`voicebridge`)** via **REST API** whenever online.

---

## Architecture & Database Schema

```text
Android App (Pure Java + WebView Bridge)
   ├── Local Offline DB: SQLite (voicebridge.db — 5 tables, WAL mode)
   └── RestApiClient (HttpURLConnection, UTF-8 JSON)
            │  HTTP REST API (http://10.0.2.2:8080)
            ▼
Node.js REST API Server (backend/server.js — Port 8080)
            │  mysql2/promise Pool (utf8mb4_unicode_ci)
            ▼
MySQL 8.0 Server (127.0.0.1:3306 / voicebridge — 4 InnoDB tables)
            └── Live inspection in MySQL Workbench
```

### 1. Local SQLite Tables (`app/src/main/java/com/voicebridge/app/data/db/VoiceBridgeDbHelper.java`)
| Table | Purpose |
| :--- | :--- |
| `user_profile` | Device ID, user name, blood group, health notes, emergency phone, speech rate |
| `custom_phrases` | User-created Bangla phrases with soft-delete & `sync_status` |
| `favorites` | Starred quick-access photo tiles |
| `speech_history` | Timestamped log of spoken sentences |
| `sync_config` | REST API base URL, auto-sync flag, and last sync status |

### 2. Remote MySQL 8.0 Tables (`backend/mysql_schema.sql`)
All 4 InnoDB tables use `utf8mb4_unicode_ci` for full Bangla Unicode support and `FOREIGN KEY (device_id) REFERENCES user_profiles(device_id) ON DELETE CASCADE`:
- `user_profiles`
- `custom_phrases`
- `favorites`
- `speech_history`

---

## REST API Endpoints (`backend/server.js`)
| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/` | Live auto-refreshing MySQL & REST API Web Dashboard |
| `GET` | `/api/health` | Health check + live MySQL 8.0 version & port verification |
| `GET` | `/api/stats` | Live table row counts & latest speech history JSON |
| `GET / POST` | `/api/users/:deviceId/sync` | Bidirectional offline-first sync (profile, phrases, favorites, history) |
| `GET / PUT` | `/api/users/:deviceId/profile` | Read / update user emergency profile |
| `GET / POST / DELETE` | `/api/users/:deviceId/phrases` | Manage custom Bangla phrases |
| `GET / POST` | `/api/users/:deviceId/favorites` | Manage favorite photo tiles |
| `GET / POST` | `/api/users/:deviceId/history` | Fetch / append speech history |

---

## How to Run

### 1. Start MySQL 8.0 & REST API Backend
1. Ensure **MySQL 8.0** is running on `127.0.0.1:3306` (create schema automatically or run `backend/mysql_schema.sql` in MySQL Workbench).
2. Copy `backend/.env.example` to `backend/.env` and set your MySQL credentials (`MYSQL_DATABASE=voicebridge`).
3. Install dependencies and start the server:
   ```bash
   cd backend
   npm install
   node server.js
   ```
4. Open the live dashboard at `http://localhost:8080` and inspect tables in MySQL Workbench using `backend/VOICEBRIDGE_WORKBENCH.sql`.

### 2. Run the Android App
- **Direct Install:** Install the prebuilt **`VOICEBRIDGE.apk`** (includes all 688 photos & 693 Bangla MP3 audio assets) on any Android emulator or device.
- **From Source:** Open this project in **IntelliJ IDEA** or **Android Studio** and run on an emulator (`http://10.0.2.2:8080` connects automatically to the PC's REST API).
