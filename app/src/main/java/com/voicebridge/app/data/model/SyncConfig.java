package com.voicebridge.app.data.model;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * REST API configuration and sync metadata stored in local SQLite.
 */
public class SyncConfig {
    public String baseUrl;
    public String apiToken;
    public boolean autoSync;
    public long lastSyncAt;
    public String lastSyncStatus;

    public SyncConfig() {
        this.baseUrl = "http://10.0.2.2:8080";
        this.apiToken = "";
        this.autoSync = true;
        this.lastSyncAt = 0L;
        this.lastSyncStatus = "অফলাইন মোড (এখনো সিঙ্ক হয়নি)";
    }

    public boolean isConfigured() {
        return baseUrl != null && !baseUrl.trim().isEmpty();
    }

    public String normalizedBaseUrl() {
        if (baseUrl == null) return "";
        String u = baseUrl.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("baseUrl", baseUrl != null ? baseUrl : "");
        o.put("hasToken", apiToken != null && !apiToken.trim().isEmpty());
        o.put("autoSync", autoSync);
        o.put("lastSyncAt", lastSyncAt);
        o.put("lastSyncStatus", lastSyncStatus != null ? lastSyncStatus : "");
        return o;
    }
}
