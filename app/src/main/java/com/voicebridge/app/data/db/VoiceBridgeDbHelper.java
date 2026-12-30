package com.voicebridge.app.data.db;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.voicebridge.app.data.model.CustomPhrase;
import com.voicebridge.app.data.model.FavoriteTile;
import com.voicebridge.app.data.model.SpeechHistoryEntry;
import com.voicebridge.app.data.model.SyncConfig;
import com.voicebridge.app.data.model.UserProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Local SQLite database helper for VOICEBRIDGE (offline-first storage).
 * Stores user profile, custom phrases, favorites, speech history, and REST API sync state.
 */
public class VoiceBridgeDbHelper extends SQLiteOpenHelper {

    public static final String DB_NAME = "voicebridge.db";
    public static final int DB_VERSION = 1;

    public static final int SYNC_PENDING = 0;
    public static final int SYNC_DONE = 1;

    public static final String TABLE_PROFILE = "user_profile";
    public static final String TABLE_PHRASES = "custom_phrases";
    public static final String TABLE_FAVORITES = "favorites";
    public static final String TABLE_HISTORY = "speech_history";
    public static final String TABLE_SYNC_CONFIG = "sync_config";

    private static final int MAX_HISTORY_ROWS = 500;

    private static volatile VoiceBridgeDbHelper instance;
    private final Context appContext;

    public static VoiceBridgeDbHelper getInstance(Context context) {
        if (instance == null) {
            synchronized (VoiceBridgeDbHelper.class) {
                if (instance == null) {
                    instance = new VoiceBridgeDbHelper(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private VoiceBridgeDbHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
        this.appContext = context;
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_PROFILE + " ("
                + "id INTEGER PRIMARY KEY CHECK (id = 1),"
                + "device_id TEXT NOT NULL,"
                + "name TEXT NOT NULL DEFAULT '',"
                + "blood_group TEXT NOT NULL DEFAULT '',"
                + "health_notes TEXT NOT NULL DEFAULT '',"
                + "emergency_phone TEXT NOT NULL DEFAULT '',"
                + "speech_rate REAL NOT NULL DEFAULT 0.92,"
                + "updated_at INTEGER NOT NULL DEFAULT 0,"
                + "synced_at INTEGER NOT NULL DEFAULT 0"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_PHRASES + " ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "client_id TEXT NOT NULL UNIQUE,"
                + "label TEXT NOT NULL,"
                + "sentence TEXT NOT NULL,"
                + "category TEXT NOT NULL DEFAULT 'personal',"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL,"
                + "is_deleted INTEGER NOT NULL DEFAULT 0,"
                + "sync_status INTEGER NOT NULL DEFAULT 0"
                + ")");
        db.execSQL("CREATE INDEX idx_phrases_active ON " + TABLE_PHRASES + "(is_deleted, created_at DESC)");
        db.execSQL("CREATE INDEX idx_phrases_sync ON " + TABLE_PHRASES + "(sync_status)");

        db.execSQL("CREATE TABLE " + TABLE_FAVORITES + " ("
                + "tile_label TEXT PRIMARY KEY,"
                + "sentence TEXT NOT NULL DEFAULT '',"
                + "photo_path TEXT NOT NULL DEFAULT '',"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL,"
                + "is_deleted INTEGER NOT NULL DEFAULT 0,"
                + "sync_status INTEGER NOT NULL DEFAULT 0"
                + ")");
        db.execSQL("CREATE INDEX idx_favorites_active ON " + TABLE_FAVORITES + "(is_deleted, updated_at DESC)");
        db.execSQL("CREATE INDEX idx_favorites_sync ON " + TABLE_FAVORITES + "(sync_status)");

        db.execSQL("CREATE TABLE " + TABLE_HISTORY + " ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "client_id TEXT NOT NULL UNIQUE,"
                + "label TEXT NOT NULL DEFAULT '',"
                + "sentence TEXT NOT NULL,"
                + "photo_path TEXT NOT NULL DEFAULT '',"
                + "source TEXT NOT NULL DEFAULT 'tile',"
                + "spoken_at INTEGER NOT NULL,"
                + "sync_status INTEGER NOT NULL DEFAULT 0"
                + ")");
        db.execSQL("CREATE INDEX idx_history_spoken_at ON " + TABLE_HISTORY + "(spoken_at DESC)");
        db.execSQL("CREATE INDEX idx_history_sync ON " + TABLE_HISTORY + "(sync_status)");

        db.execSQL("CREATE TABLE " + TABLE_SYNC_CONFIG + " ("
                + "id INTEGER PRIMARY KEY CHECK (id = 1),"
                + "base_url TEXT NOT NULL DEFAULT 'http://10.0.2.2:8080',"
                + "api_token TEXT NOT NULL DEFAULT '',"
                + "auto_sync INTEGER NOT NULL DEFAULT 1,"
                + "last_sync_at INTEGER NOT NULL DEFAULT 0,"
                + "last_sync_status TEXT NOT NULL DEFAULT 'অফলাইন মোড (এখনো সিঙ্ক হয়নি)'"
                + ")");

        seedDefaultRows(db);
    }

    private void seedDefaultRows(SQLiteDatabase db) {
        // Migrate legacy SharedPreferences("voicebridge") if present so existing user data is preserved.
        SharedPreferences legacy = appContext.getSharedPreferences("voicebridge", Context.MODE_PRIVATE);
        String legacyName = legacy.getString("name", "");
        String legacyBlood = legacy.getString("blood", "");
        String legacyPhone = legacy.getString("phone", "");
        boolean hasLegacy = !legacyName.isEmpty() || !legacyBlood.isEmpty() || !legacyPhone.isEmpty();

        ContentValues pv = new ContentValues();
        pv.put("id", 1);
        pv.put("device_id", "vb-" + UUID.randomUUID().toString());
        pv.put("name", legacyName);
        pv.put("blood_group", legacyBlood);
        pv.put("health_notes", "");
        pv.put("emergency_phone", legacyPhone);
        pv.put("speech_rate", 0.92f);
        pv.put("updated_at", hasLegacy ? System.currentTimeMillis() : 0L);
        pv.put("synced_at", 0L);
        db.insertWithOnConflict(TABLE_PROFILE, null, pv, SQLiteDatabase.CONFLICT_IGNORE);

        ContentValues cv = new ContentValues();
        cv.put("id", 1);
        cv.put("base_url", "http://10.0.2.2:8080");
        cv.put("api_token", "");
        cv.put("auto_sync", 1);
        cv.put("last_sync_at", 0L);
        cv.put("last_sync_status", "অফলাইন মোড (এখনো সিঙ্ক হয়নি)");
        db.insertWithOnConflict(TABLE_SYNC_CONFIG, null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Future schema migrations go here.
    }

    // ==================== USER PROFILE ====================

    public synchronized UserProfile getProfile() {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_PROFILE, null, "id = 1", null, null, null, null)) {
            if (c.moveToFirst()) {
                return new UserProfile(
                        c.getString(c.getColumnIndexOrThrow("device_id")),
                        c.getString(c.getColumnIndexOrThrow("name")),
                        c.getString(c.getColumnIndexOrThrow("blood_group")),
                        c.getString(c.getColumnIndexOrThrow("health_notes")),
                        c.getString(c.getColumnIndexOrThrow("emergency_phone")),
                        c.getFloat(c.getColumnIndexOrThrow("speech_rate")),
                        c.getLong(c.getColumnIndexOrThrow("updated_at")),
                        c.getLong(c.getColumnIndexOrThrow("synced_at"))
                );
            }
        }
        SQLiteDatabase wdb = getWritableDatabase();
        seedDefaultRows(wdb);
        return getProfile();
    }

    public synchronized UserProfile saveProfile(String name, String bloodGroup, String healthNotes,
                                                String emergencyPhone, float speechRate) {
        UserProfile existing = getProfile();
        long now = System.currentTimeMillis();
        float safeRate = (speechRate >= 0.5f && speechRate <= 2.0f) ? speechRate : existing.speechRate;

        ContentValues cv = new ContentValues();
        cv.put("name", name != null ? name.trim() : "");
        cv.put("blood_group", bloodGroup != null ? bloodGroup.trim() : "");
        cv.put("health_notes", healthNotes != null ? healthNotes.trim() : "");
        cv.put("emergency_phone", emergencyPhone != null ? emergencyPhone.trim() : "");
        cv.put("speech_rate", safeRate);
        cv.put("updated_at", now);

        SQLiteDatabase db = getWritableDatabase();
        db.update(TABLE_PROFILE, cv, "id = 1", null);
        return getProfile();
    }

    public synchronized void updateSpeechRate(float speechRate) {
        UserProfile p = getProfile();
        saveProfile(p.name, p.bloodGroup, p.healthNotes, p.emergencyPhone, speechRate);
    }

    public synchronized void markProfileSynced(long syncedAt) {
        ContentValues cv = new ContentValues();
        cv.put("synced_at", syncedAt);
        getWritableDatabase().update(TABLE_PROFILE, cv, "id = 1", null);
    }

    public synchronized void mergeRemoteProfile(UserProfile remote) {
        if (remote == null) return;
        UserProfile local = getProfile();
        if (remote.updatedAt > local.updatedAt) {
            ContentValues cv = new ContentValues();
            cv.put("name", remote.name != null ? remote.name : "");
            cv.put("blood_group", remote.bloodGroup != null ? remote.bloodGroup : "");
            cv.put("health_notes", remote.healthNotes != null ? remote.healthNotes : "");
            cv.put("emergency_phone", remote.emergencyPhone != null ? remote.emergencyPhone : "");
            cv.put("speech_rate", remote.speechRate > 0f ? remote.speechRate : 0.92f);
            cv.put("updated_at", remote.updatedAt);
            cv.put("synced_at", System.currentTimeMillis());
            getWritableDatabase().update(TABLE_PROFILE, cv, "id = 1", null);
        }
    }

    // ==================== CUSTOM PHRASES ====================

    public synchronized CustomPhrase addCustomPhrase(String label, String sentence, String category) {
        String cleanSentence = sentence != null ? sentence.trim() : "";
        if (cleanSentence.isEmpty()) return null;
        String cleanLabel = (label != null && !label.trim().isEmpty()) ? label.trim() : cleanSentence;
        String cleanCat = (category != null && !category.trim().isEmpty()) ? category.trim() : "personal";
        long now = System.currentTimeMillis();
        String clientId = "phr-" + UUID.randomUUID().toString();

        ContentValues cv = new ContentValues();
        cv.put("client_id", clientId);
        cv.put("label", cleanLabel);
        cv.put("sentence", cleanSentence);
        cv.put("category", cleanCat);
        cv.put("created_at", now);
        cv.put("updated_at", now);
        cv.put("is_deleted", 0);
        cv.put("sync_status", SYNC_PENDING);

        SQLiteDatabase db = getWritableDatabase();
        long id = db.insert(TABLE_PHRASES, null, cv);

        CustomPhrase p = new CustomPhrase();
        p.id = id;
        p.clientId = clientId;
        p.label = cleanLabel;
        p.sentence = cleanSentence;
        p.category = cleanCat;
        p.createdAt = now;
        p.updatedAt = now;
        p.deleted = false;
        p.syncStatus = SYNC_PENDING;
        return p;
    }

    public synchronized boolean deleteCustomPhrase(String clientId) {
        if (clientId == null || clientId.trim().isEmpty()) return false;
        ContentValues cv = new ContentValues();
        cv.put("is_deleted", 1);
        cv.put("updated_at", System.currentTimeMillis());
        cv.put("sync_status", SYNC_PENDING);
        int rows = getWritableDatabase().update(TABLE_PHRASES, cv, "client_id = ?", new String[]{clientId});
        return rows > 0;
    }

    public synchronized List<CustomPhrase> getActiveCustomPhrases() {
        return queryPhrases("is_deleted = 0", null, "created_at DESC");
    }

    public synchronized List<CustomPhrase> getPendingCustomPhrases() {
        return queryPhrases("sync_status = ?", new String[]{String.valueOf(SYNC_PENDING)}, "updated_at ASC");
    }

    private List<CustomPhrase> queryPhrases(String selection, String[] args, String orderBy) {
        List<CustomPhrase> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_PHRASES, null, selection, args, null, null, orderBy)) {
            while (c.moveToNext()) {
                CustomPhrase p = new CustomPhrase();
                p.id = c.getLong(c.getColumnIndexOrThrow("id"));
                p.clientId = c.getString(c.getColumnIndexOrThrow("client_id"));
                p.label = c.getString(c.getColumnIndexOrThrow("label"));
                p.sentence = c.getString(c.getColumnIndexOrThrow("sentence"));
                p.category = c.getString(c.getColumnIndexOrThrow("category"));
                p.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
                p.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
                p.deleted = c.getInt(c.getColumnIndexOrThrow("is_deleted")) == 1;
                p.syncStatus = c.getInt(c.getColumnIndexOrThrow("sync_status"));
                list.add(p);
            }
        }
        return list;
    }

    public synchronized void markPhrasesSynced(List<String> clientIds) {
        if (clientIds == null || clientIds.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            cv.put("sync_status", SYNC_DONE);
            for (String cid : clientIds) {
                db.update(TABLE_PHRASES, cv, "client_id = ?", new String[]{cid});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void mergeRemotePhrases(List<CustomPhrase> remoteList) {
        if (remoteList == null || remoteList.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (CustomPhrase r : remoteList) {
                if (r.clientId == null || r.clientId.isEmpty()) continue;
                long localUpdated = -1;
                try (Cursor c = db.query(TABLE_PHRASES, new String[]{"updated_at"},
                        "client_id = ?", new String[]{r.clientId}, null, null, null)) {
                    if (c.moveToFirst()) localUpdated = c.getLong(0);
                }
                if (localUpdated < 0 || r.updatedAt >= localUpdated) {
                    ContentValues cv = new ContentValues();
                    cv.put("client_id", r.clientId);
                    cv.put("label", r.label != null ? r.label : "");
                    cv.put("sentence", r.sentence != null ? r.sentence : "");
                    cv.put("category", r.category != null ? r.category : "personal");
                    cv.put("created_at", r.createdAt > 0 ? r.createdAt : System.currentTimeMillis());
                    cv.put("updated_at", r.updatedAt > 0 ? r.updatedAt : System.currentTimeMillis());
                    cv.put("is_deleted", r.deleted ? 1 : 0);
                    cv.put("sync_status", SYNC_DONE);
                    if (localUpdated < 0) {
                        db.insertWithOnConflict(TABLE_PHRASES, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                    } else {
                        db.update(TABLE_PHRASES, cv, "client_id = ?", new String[]{r.clientId});
                    }
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ==================== FAVORITES ====================

    public synchronized boolean toggleFavorite(String tileLabel, String sentence, String photoPath) {
        if (tileLabel == null || tileLabel.trim().isEmpty()) return false;
        String cleanLabel = tileLabel.trim();
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();

        boolean exists = false;
        boolean currentlyDeleted = true;
        try (Cursor c = db.query(TABLE_FAVORITES, new String[]{"is_deleted"},
                "tile_label = ?", new String[]{cleanLabel}, null, null, null)) {
            if (c.moveToFirst()) {
                exists = true;
                currentlyDeleted = c.getInt(0) == 1;
            }
        }

        boolean nowActive = !exists || currentlyDeleted;
        ContentValues cv = new ContentValues();
        cv.put("tile_label", cleanLabel);
        cv.put("sentence", sentence != null ? sentence : "");
        cv.put("photo_path", photoPath != null ? photoPath : "");
        cv.put("updated_at", now);
        cv.put("is_deleted", nowActive ? 0 : 1);
        cv.put("sync_status", SYNC_PENDING);

        if (!exists) {
            cv.put("created_at", now);
            db.insert(TABLE_FAVORITES, null, cv);
        } else {
            db.update(TABLE_FAVORITES, cv, "tile_label = ?", new String[]{cleanLabel});
        }
        return nowActive;
    }

    public synchronized boolean isFavorite(String tileLabel) {
        if (tileLabel == null || tileLabel.trim().isEmpty()) return false;
        try (Cursor c = getReadableDatabase().query(TABLE_FAVORITES, new String[]{"is_deleted"},
                "tile_label = ? AND is_deleted = 0", new String[]{tileLabel.trim()},
                null, null, null)) {
            return c.moveToFirst();
        }
    }

    public synchronized List<FavoriteTile> getActiveFavorites() {
        return queryFavorites("is_deleted = 0", null, "updated_at DESC");
    }

    public synchronized List<FavoriteTile> getPendingFavorites() {
        return queryFavorites("sync_status = ?", new String[]{String.valueOf(SYNC_PENDING)}, "updated_at ASC");
    }

    private List<FavoriteTile> queryFavorites(String selection, String[] args, String orderBy) {
        List<FavoriteTile> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_FAVORITES, null, selection, args, null, null, orderBy)) {
            while (c.moveToNext()) {
                FavoriteTile f = new FavoriteTile();
                f.tileLabel = c.getString(c.getColumnIndexOrThrow("tile_label"));
                f.sentence = c.getString(c.getColumnIndexOrThrow("sentence"));
                f.photoPath = c.getString(c.getColumnIndexOrThrow("photo_path"));
                f.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
                f.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
                f.deleted = c.getInt(c.getColumnIndexOrThrow("is_deleted")) == 1;
                f.syncStatus = c.getInt(c.getColumnIndexOrThrow("sync_status"));
                list.add(f);
            }
        }
        return list;
    }

    public synchronized void markFavoritesSynced(List<String> tileLabels) {
        if (tileLabels == null || tileLabels.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            cv.put("sync_status", SYNC_DONE);
            for (String lbl : tileLabels) {
                db.update(TABLE_FAVORITES, cv, "tile_label = ?", new String[]{lbl});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void mergeRemoteFavorites(List<FavoriteTile> remoteList) {
        if (remoteList == null || remoteList.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (FavoriteTile r : remoteList) {
                if (r.tileLabel == null || r.tileLabel.isEmpty()) continue;
                long localUpdated = -1;
                try (Cursor c = db.query(TABLE_FAVORITES, new String[]{"updated_at"},
                        "tile_label = ?", new String[]{r.tileLabel}, null, null, null)) {
                    if (c.moveToFirst()) localUpdated = c.getLong(0);
                }
                if (localUpdated < 0 || r.updatedAt >= localUpdated) {
                    ContentValues cv = new ContentValues();
                    cv.put("tile_label", r.tileLabel);
                    cv.put("sentence", r.sentence != null ? r.sentence : "");
                    cv.put("photo_path", r.photoPath != null ? r.photoPath : "");
                    cv.put("created_at", r.createdAt > 0 ? r.createdAt : System.currentTimeMillis());
                    cv.put("updated_at", r.updatedAt > 0 ? r.updatedAt : System.currentTimeMillis());
                    cv.put("is_deleted", r.deleted ? 1 : 0);
                    cv.put("sync_status", SYNC_DONE);
                    db.insertWithOnConflict(TABLE_FAVORITES, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ==================== SPEECH HISTORY ====================

    public synchronized SpeechHistoryEntry recordSpeech(String label, String sentence,
                                                        String photoPath, String source) {
        String cleanSentence = sentence != null ? sentence.trim() : "";
        if (cleanSentence.isEmpty()) return null;
        long now = System.currentTimeMillis();
        String clientId = "his-" + UUID.randomUUID().toString();
        String cleanLabel = (label != null && !label.trim().isEmpty()) ? label.trim() : "";
        String cleanPhoto = photoPath != null ? photoPath : "";
        String cleanSource = (source != null && !source.trim().isEmpty()) ? source.trim() : "tile";

        ContentValues cv = new ContentValues();
        cv.put("client_id", clientId);
        cv.put("label", cleanLabel);
        cv.put("sentence", cleanSentence);
        cv.put("photo_path", cleanPhoto);
        cv.put("source", cleanSource);
        cv.put("spoken_at", now);
        cv.put("sync_status", SYNC_PENDING);

        SQLiteDatabase db = getWritableDatabase();
        long id = db.insert(TABLE_HISTORY, null, cv);

        // Keep history table bounded so storage stays lightweight.
        db.execSQL("DELETE FROM " + TABLE_HISTORY + " WHERE id NOT IN ("
                + "SELECT id FROM " + TABLE_HISTORY + " ORDER BY spoken_at DESC LIMIT " + MAX_HISTORY_ROWS + ")");

        SpeechHistoryEntry e = new SpeechHistoryEntry();
        e.id = id;
        e.clientId = clientId;
        e.label = cleanLabel;
        e.sentence = cleanSentence;
        e.photoPath = cleanPhoto;
        e.source = cleanSource;
        e.spokenAt = now;
        e.syncStatus = SYNC_PENDING;
        return e;
    }

    public synchronized List<SpeechHistoryEntry> getRecentHistory(int limit) {
        List<SpeechHistoryEntry> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_HISTORY, null, null, null, null, null,
                "spoken_at DESC", String.valueOf(Math.max(1, limit)))) {
            while (c.moveToNext()) {
                list.add(readHistoryRow(c));
            }
        }
        return list;
    }

    public synchronized List<SpeechHistoryEntry> getPendingHistory(int limit) {
        List<SpeechHistoryEntry> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_HISTORY, null, "sync_status = ?",
                new String[]{String.valueOf(SYNC_PENDING)}, null, null,
                "spoken_at ASC", String.valueOf(Math.max(1, limit)))) {
            while (c.moveToNext()) {
                list.add(readHistoryRow(c));
            }
        }
        return list;
    }

    private SpeechHistoryEntry readHistoryRow(Cursor c) {
        SpeechHistoryEntry e = new SpeechHistoryEntry();
        e.id = c.getLong(c.getColumnIndexOrThrow("id"));
        e.clientId = c.getString(c.getColumnIndexOrThrow("client_id"));
        e.label = c.getString(c.getColumnIndexOrThrow("label"));
        e.sentence = c.getString(c.getColumnIndexOrThrow("sentence"));
        e.photoPath = c.getString(c.getColumnIndexOrThrow("photo_path"));
        e.source = c.getString(c.getColumnIndexOrThrow("source"));
        e.spokenAt = c.getLong(c.getColumnIndexOrThrow("spoken_at"));
        e.syncStatus = c.getInt(c.getColumnIndexOrThrow("sync_status"));
        return e;
    }

    public synchronized void markHistorySynced(List<String> clientIds) {
        if (clientIds == null || clientIds.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            cv.put("sync_status", SYNC_DONE);
            for (String cid : clientIds) {
                db.update(TABLE_HISTORY, cv, "client_id = ?", new String[]{cid});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void mergeRemoteHistory(List<SpeechHistoryEntry> remoteList) {
        if (remoteList == null || remoteList.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (SpeechHistoryEntry r : remoteList) {
                if (r.clientId == null || r.clientId.isEmpty() || r.sentence == null || r.sentence.isEmpty()) {
                    continue;
                }
                ContentValues cv = new ContentValues();
                cv.put("client_id", r.clientId);
                cv.put("label", r.label != null ? r.label : "");
                cv.put("sentence", r.sentence);
                cv.put("photo_path", r.photoPath != null ? r.photoPath : "");
                cv.put("source", r.source != null ? r.source : "tile");
                cv.put("spoken_at", r.spokenAt > 0 ? r.spokenAt : System.currentTimeMillis());
                cv.put("sync_status", SYNC_DONE);
                db.insertWithOnConflict(TABLE_HISTORY, null, cv, SQLiteDatabase.CONFLICT_IGNORE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void clearHistory() {
        getWritableDatabase().delete(TABLE_HISTORY, null, null);
    }

    // ==================== SYNC CONFIG & STATS ====================

    public synchronized SyncConfig getSyncConfig() {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query(TABLE_SYNC_CONFIG, null, "id = 1", null, null, null, null)) {
            if (c.moveToFirst()) {
                SyncConfig cfg = new SyncConfig();
                cfg.baseUrl = c.getString(c.getColumnIndexOrThrow("base_url"));
                cfg.apiToken = c.getString(c.getColumnIndexOrThrow("api_token"));
                cfg.autoSync = c.getInt(c.getColumnIndexOrThrow("auto_sync")) == 1;
                cfg.lastSyncAt = c.getLong(c.getColumnIndexOrThrow("last_sync_at"));
                cfg.lastSyncStatus = c.getString(c.getColumnIndexOrThrow("last_sync_status"));
                return cfg;
            }
        }
        return new SyncConfig();
    }

    public synchronized void saveSyncConfig(String baseUrl, String apiToken, boolean autoSync) {
        ContentValues cv = new ContentValues();
        cv.put("base_url", baseUrl != null ? baseUrl.trim() : "");
        cv.put("api_token", apiToken != null ? apiToken.trim() : "");
        cv.put("auto_sync", autoSync ? 1 : 0);
        getWritableDatabase().update(TABLE_SYNC_CONFIG, cv, "id = 1", null);
    }

    public synchronized void updateSyncStatus(long syncTime, String statusMessage) {
        ContentValues cv = new ContentValues();
        if (syncTime > 0) cv.put("last_sync_at", syncTime);
        cv.put("last_sync_status", statusMessage != null ? statusMessage : "");
        getWritableDatabase().update(TABLE_SYNC_CONFIG, cv, "id = 1", null);
    }

    public synchronized int getPendingSyncCount() {
        int count = 0;
        UserProfile p = getProfile();
        if (p.updatedAt > p.syncedAt) count += 1;
        count += countRows(TABLE_PHRASES, "sync_status = 0");
        count += countRows(TABLE_FAVORITES, "sync_status = 0");
        count += countRows(TABLE_HISTORY, "sync_status = 0");
        return count;
    }

    public synchronized int getHistoryCount() {
        return countRows(TABLE_HISTORY, null);
    }

    /** Marks all local rows pending once so a freshly connected MySQL database receives existing data. */
    public synchronized void markAllPendingForResync() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues pCv = new ContentValues();
            pCv.put("synced_at", 0L);
            db.update(TABLE_PROFILE, pCv, "id = 1", null);

            ContentValues sCv = new ContentValues();
            sCv.put("sync_status", SYNC_PENDING);
            db.update(TABLE_PHRASES, sCv, null, null);
            db.update(TABLE_FAVORITES, sCv, null, null);
            db.update(TABLE_HISTORY, sCv, null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private int countRows(String table, String where) {
        String sql = "SELECT COUNT(*) FROM " + table + (where != null ? " WHERE " + where : "");
        try (Cursor c = getReadableDatabase().rawQuery(sql, null)) {
            if (c.moveToFirst()) return c.getInt(0);
        }
        return 0;
    }
}
