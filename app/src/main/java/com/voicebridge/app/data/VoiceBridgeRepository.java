package com.voicebridge.app.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.voicebridge.app.data.api.RestApiClient;
import com.voicebridge.app.data.db.VoiceBridgeDbHelper;
import com.voicebridge.app.data.model.CustomPhrase;
import com.voicebridge.app.data.model.FavoriteTile;
import com.voicebridge.app.data.model.SpeechHistoryEntry;
import com.voicebridge.app.data.model.SyncConfig;
import com.voicebridge.app.data.model.UserProfile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Offline-first repository combining local SQLite (VoiceBridgeDbHelper) with REST API sync (RestApiClient).
 * All reads and writes work immediately offline against SQLite; when a REST API endpoint is configured,
 * pending changes synchronize automatically in the background or on demand.
 */
public class VoiceBridgeRepository {

    public static class SyncResult {
        public final boolean success;
        public final String message;
        public final int pushedCount;
        public final int pulledCount;
        public final int pendingCount;
        public final long syncedAt;

        public SyncResult(boolean success, String message, int pushedCount,
                          int pulledCount, int pendingCount, long syncedAt) {
            this.success = success;
            this.message = message;
            this.pushedCount = pushedCount;
            this.pulledCount = pulledCount;
            this.pendingCount = pendingCount;
            this.syncedAt = syncedAt;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("success", success);
                o.put("message", message);
                o.put("pushedCount", pushedCount);
                o.put("pulledCount", pulledCount);
                o.put("pendingCount", pendingCount);
                o.put("syncedAt", syncedAt);
            } catch (Exception ignored) { }
            return o;
        }
    }

    public interface Callback<T> {
        void onResult(T result);
    }

    private static volatile VoiceBridgeRepository instance;

    private final VoiceBridgeDbHelper db;
    private final RestApiClient api;
    private final ExecutorService ioExecutor;
    private final Handler mainHandler;
    private final AtomicBoolean syncing = new AtomicBoolean(false);
    private Runnable scheduledAutoSync;
    private volatile Callback<SyncResult> syncListener;

    public void setSyncListener(Callback<SyncResult> listener) {
        this.syncListener = listener;
    }

    public static VoiceBridgeRepository getInstance(Context context) {
        if (instance == null) {
            synchronized (VoiceBridgeRepository.class) {
                if (instance == null) {
                    instance = new VoiceBridgeRepository(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private VoiceBridgeRepository(Context appContext) {
        this.db = VoiceBridgeDbHelper.getInstance(appContext);
        this.api = new RestApiClient();
        this.ioExecutor = Executors.newSingleThreadExecutor();
        this.mainHandler = new Handler(Looper.getMainLooper());
    }

    // ==================== PROFILE ====================

    public UserProfile getProfile() {
        return db.getProfile();
    }

    public UserProfile saveProfile(String name, String bloodGroup, String healthNotes,
                                   String emergencyPhone, float speechRate) {
        UserProfile saved = db.saveProfile(name, bloodGroup, healthNotes, emergencyPhone, speechRate);
        scheduleAutoSync();
        return saved;
    }

    public void updateSpeechRate(float speechRate) {
        db.updateSpeechRate(speechRate);
        scheduleAutoSync();
    }

    // ==================== CUSTOM PHRASES ====================

    public List<CustomPhrase> getCustomPhrases() {
        return db.getActiveCustomPhrases();
    }

    public CustomPhrase addCustomPhrase(String label, String sentence) {
        CustomPhrase created = db.addCustomPhrase(label, sentence, "personal");
        if (created != null) scheduleAutoSync();
        return created;
    }

    public boolean deleteCustomPhrase(String clientId) {
        boolean deleted = db.deleteCustomPhrase(clientId);
        if (deleted) scheduleAutoSync();
        return deleted;
    }

    // ==================== FAVORITES ====================

    public List<FavoriteTile> getFavorites() {
        return db.getActiveFavorites();
    }

    public boolean isFavorite(String tileLabel) {
        return db.isFavorite(tileLabel);
    }

    public boolean toggleFavorite(String tileLabel, String sentence, String photoPath) {
        boolean nowFav = db.toggleFavorite(tileLabel, sentence, photoPath);
        scheduleAutoSync();
        return nowFav;
    }

    // ==================== SPEECH HISTORY ====================

    public SpeechHistoryEntry recordSpeech(String label, String sentence, String photoPath, String source) {
        SpeechHistoryEntry entry = db.recordSpeech(label, sentence, photoPath, source);
        if (entry != null) scheduleAutoSync();
        return entry;
    }

    public List<SpeechHistoryEntry> getRecentHistory(int limit) {
        return db.getRecentHistory(limit);
    }

    public int getHistoryCount() {
        return db.getHistoryCount();
    }

    public void clearHistory() {
        db.clearHistory();
    }

    // ==================== SYNC CONFIG & SNAPSHOT ====================

    public SyncConfig getSyncConfig() {
        return db.getSyncConfig();
    }

    public void saveSyncConfig(String baseUrl, String apiToken, boolean autoSync) {
        db.saveSyncConfig(baseUrl, apiToken, autoSync);
    }

    public int getPendingSyncCount() {
        return db.getPendingSyncCount();
    }

    /**
     * Full JSON snapshot of SQLite state used to hydrate the WebView UI cleanly.
     */
    public String buildWebSnapshotJson() {
        try {
            JSONObject root = new JSONObject();
            UserProfile profile = db.getProfile();
            root.put("profile", profile.toJson());
            root.put("rate", profile.speechRate);

            JSONArray phrasesArr = new JSONArray();
            for (CustomPhrase p : db.getActiveCustomPhrases()) {
                phrasesArr.put(p.toJson());
            }
            root.put("phrases", phrasesArr);

            JSONArray favsArr = new JSONArray();
            for (FavoriteTile f : db.getActiveFavorites()) {
                favsArr.put(f.toJson());
            }
            root.put("favorites", favsArr);

            JSONArray histArr = new JSONArray();
            for (SpeechHistoryEntry h : db.getRecentHistory(25)) {
                histArr.put(h.toJson());
            }
            root.put("history", histArr);

            root.put("syncConfig", db.getSyncConfig().toJson());
            root.put("pendingCount", db.getPendingSyncCount());
            return root.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    // ==================== REST API OPERATIONS ====================

    public void testConnection(Callback<SyncResult> callback) {
        ioExecutor.execute(() -> {
            SyncConfig cfg = db.getSyncConfig();
            UserProfile profile = db.getProfile();
            RestApiClient.ApiResponse res = api.checkHealth(cfg, profile.deviceId);
            SyncResult result;
            if (res.ok) {
                String serverName = res.json().optString("service", "VOICEBRIDGE API");
                result = new SyncResult(true, "কানেক্ট হয়েছে ✅ (" + serverName + ")",
                        0, 0, db.getPendingSyncCount(), System.currentTimeMillis());
            } else {
                result = new SyncResult(false, "কানেক্ট হয়নি: " + res.error,
                        0, 0, db.getPendingSyncCount(), 0L);
            }
            postToMain(callback, result);
        });
    }

    public void syncNow(Callback<SyncResult> callback) {
        ioExecutor.execute(() -> {
            SyncResult res = performSyncBlocking();
            postToMain(callback, res);
        });
    }

    /**
     * Async REST translation fallback for Translate tab.
     */
    public void translateOnline(String banglaText, Callback<String> callback) {
        ioExecutor.execute(() -> {
            String en = api.translateBanglaToEnglish(banglaText);
            postToMain(callback, en);
        });
    }

    private void scheduleAutoSync() {
        SyncConfig cfg = db.getSyncConfig();
        if (!cfg.autoSync || !cfg.isConfigured()) return;
        mainHandler.post(() -> {
            if (scheduledAutoSync != null) {
                mainHandler.removeCallbacks(scheduledAutoSync);
            }
            scheduledAutoSync = () -> ioExecutor.execute(() -> {
                SyncResult res = performSyncBlocking();
                Callback<SyncResult> listener = syncListener;
                if (listener != null) postToMain(listener, res);
            });
            // Debounce by 1.5 seconds so live MySQL Workbench sync feels instantaneous while batching taps.
            mainHandler.postDelayed(scheduledAutoSync, 1500L);
        });
    }

    private SyncResult performSyncBlocking() {
        if (!syncing.compareAndSet(false, true)) {
            return new SyncResult(false, "সিঙ্ক চলছে...", 0, 0, db.getPendingSyncCount(), 0L);
        }
        try {
            SyncConfig cfg = db.getSyncConfig();
            if (!cfg.isConfigured()) {
                String msg = "REST API URL সেট করা হয়নি (অফলাইন মোড)";
                db.updateSyncStatus(0L, msg);
                return new SyncResult(false, msg, 0, 0, db.getPendingSyncCount(), 0L);
            }

            UserProfile localProfile = db.getProfile();
            boolean profileDirty = localProfile.updatedAt > localProfile.syncedAt;
            List<CustomPhrase> pendingPhrases = db.getPendingCustomPhrases();
            List<FavoriteTile> pendingFavs = db.getPendingFavorites();
            List<SpeechHistoryEntry> pendingHistory = db.getPendingHistory(100);

            JSONObject payload = new JSONObject();
            payload.put("deviceId", localProfile.deviceId);
            payload.put("lastSyncAt", cfg.lastSyncAt);
            if (profileDirty) {
                payload.put("profile", localProfile.toJson());
            }

            JSONArray phrasesJson = new JSONArray();
            List<String> pushedPhraseIds = new ArrayList<>();
            for (CustomPhrase p : pendingPhrases) {
                phrasesJson.put(p.toJson());
                pushedPhraseIds.add(p.clientId);
            }
            payload.put("phrases", phrasesJson);

            JSONArray favsJson = new JSONArray();
            List<String> pushedFavLabels = new ArrayList<>();
            for (FavoriteTile f : pendingFavs) {
                favsJson.put(f.toJson());
                pushedFavLabels.add(f.tileLabel);
            }
            payload.put("favorites", favsJson);

            JSONArray histJson = new JSONArray();
            List<String> pushedHistIds = new ArrayList<>();
            for (SpeechHistoryEntry h : pendingHistory) {
                histJson.put(h.toJson());
                pushedHistIds.add(h.clientId);
            }
            payload.put("history", histJson);

            int pushedCount = (profileDirty ? 1 : 0)
                    + pushedPhraseIds.size() + pushedFavLabels.size() + pushedHistIds.size();

            RestApiClient.ApiResponse res = api.syncUserData(cfg, localProfile.deviceId, payload);
            if (!res.ok) {
                String msg = "অফলাইন / সার্ভার পাওয়া যায়নি (" + res.error + ")";
                db.updateSyncStatus(0L, msg);
                return new SyncResult(false, msg, 0, 0, db.getPendingSyncCount(), 0L);
            }

            long now = System.currentTimeMillis();
            if (profileDirty) db.markProfileSynced(now);
            db.markPhrasesSynced(pushedPhraseIds);
            db.markFavoritesSynced(pushedFavLabels);
            db.markHistorySynced(pushedHistIds);

            int pulledCount = 0;
            JSONObject server = res.json();
            JSONObject remoteProfileObj = server.optJSONObject("profile");
            JSONArray remoteHistArrCheck = server.optJSONArray("history");
            // If connected to a fresh empty MySQL DB while local SQLite already has history, push local rows once.
            if ((remoteHistArrCheck == null || remoteHistArrCheck.length() == 0)
                    && db.getHistoryCount() > 0 && pushedHistIds.isEmpty()) {
                db.markAllPendingForResync();
                UserProfile lp2 = db.getProfile();
                List<CustomPhrase> pp2 = db.getPendingCustomPhrases();
                List<FavoriteTile> pf2 = db.getPendingFavorites();
                List<SpeechHistoryEntry> ph2 = db.getPendingHistory(100);
                JSONObject p2 = new JSONObject();
                p2.put("deviceId", lp2.deviceId);
                p2.put("profile", lp2.toJson());
                JSONArray pa2 = new JSONArray();
                List<String> pid2 = new ArrayList<>();
                for (CustomPhrase p : pp2) { pa2.put(p.toJson()); pid2.add(p.clientId); }
                p2.put("phrases", pa2);
                JSONArray fa2 = new JSONArray();
                List<String> fl2 = new ArrayList<>();
                for (FavoriteTile f : pf2) { fa2.put(f.toJson()); fl2.add(f.tileLabel); }
                p2.put("favorites", fa2);
                JSONArray ha2 = new JSONArray();
                List<String> hid2 = new ArrayList<>();
                for (SpeechHistoryEntry h : ph2) { ha2.put(h.toJson()); hid2.add(h.clientId); }
                p2.put("history", ha2);
                RestApiClient.ApiResponse res2 = api.syncUserData(cfg, lp2.deviceId, p2);
                if (res2.ok) {
                    db.markProfileSynced(now);
                    db.markPhrasesSynced(pid2);
                    db.markFavoritesSynced(fl2);
                    db.markHistorySynced(hid2);
                    pushedCount += 1 + pid2.size() + fl2.size() + hid2.size();
                    server = res2.json();
                    remoteProfileObj = server.optJSONObject("profile");
                }
            }
            if (remoteProfileObj != null) {
                UserProfile rp = UserProfile.fromJson(remoteProfileObj, localProfile.deviceId);
                if (rp.updatedAt > localProfile.updatedAt) pulledCount++;
                db.mergeRemoteProfile(rp);
            }

            JSONArray remotePhrasesArr = server.optJSONArray("phrases");
            if (remotePhrasesArr != null && remotePhrasesArr.length() > 0) {
                List<CustomPhrase> remotePhrases = new ArrayList<>();
                for (int i = 0; i < remotePhrasesArr.length(); i++) {
                    JSONObject o = remotePhrasesArr.optJSONObject(i);
                    if (o != null) remotePhrases.add(CustomPhrase.fromJson(o));
                }
                db.mergeRemotePhrases(remotePhrases);
                pulledCount += remotePhrases.size();
            }

            JSONArray remoteFavsArr = server.optJSONArray("favorites");
            if (remoteFavsArr != null && remoteFavsArr.length() > 0) {
                List<FavoriteTile> remoteFavs = new ArrayList<>();
                for (int i = 0; i < remoteFavsArr.length(); i++) {
                    JSONObject o = remoteFavsArr.optJSONObject(i);
                    if (o != null) remoteFavs.add(FavoriteTile.fromJson(o));
                }
                db.mergeRemoteFavorites(remoteFavs);
                pulledCount += remoteFavs.size();
            }

            JSONArray remoteHistArr = server.optJSONArray("history");
            if (remoteHistArr != null && remoteHistArr.length() > 0) {
                List<SpeechHistoryEntry> remoteHist = new ArrayList<>();
                for (int i = 0; i < remoteHistArr.length(); i++) {
                    JSONObject o = remoteHistArr.optJSONObject(i);
                    if (o != null) remoteHist.add(SpeechHistoryEntry.fromJson(o));
                }
                db.mergeRemoteHistory(remoteHist);
                pulledCount += remoteHist.size();
            }

            int remaining = db.getPendingSyncCount();
            String msg = "সিঙ্ক সফল ✅ (পাঠানো: " + pushedCount + ", প্রাপ্ত: " + pulledCount + ")";
            db.updateSyncStatus(now, msg);
            return new SyncResult(true, msg, pushedCount, pulledCount, remaining, now);
        } catch (Exception e) {
            String msg = "সিঙ্ক ত্রুটি: " + e.getMessage();
            db.updateSyncStatus(0L, msg);
            return new SyncResult(false, msg, 0, 0, db.getPendingSyncCount(), 0L);
        } finally {
            syncing.set(false);
        }
    }

    private <T> void postToMain(Callback<T> cb, T value) {
        if (cb == null) return;
        mainHandler.post(() -> cb.onResult(value));
    }
}
