package com.voicebridge.app.data.model;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Favorited communication tile persisted locally in SQLite and synced via REST API.
 */
public class FavoriteTile {
    public String tileLabel;
    public String sentence;
    public String photoPath;
    public long createdAt;
    public long updatedAt;
    public boolean deleted;
    public int syncStatus; // 0 = PENDING, 1 = SYNCED

    public FavoriteTile() {
        this.tileLabel = "";
        this.sentence = "";
        this.photoPath = "";
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("tileLabel", tileLabel != null ? tileLabel : "");
        o.put("sentence", sentence != null ? sentence : "");
        o.put("photoPath", photoPath != null ? photoPath : "");
        o.put("createdAt", createdAt);
        o.put("updatedAt", updatedAt);
        o.put("deleted", deleted);
        o.put("syncStatus", syncStatus);
        return o;
    }

    public static FavoriteTile fromJson(JSONObject o) {
        FavoriteTile f = new FavoriteTile();
        if (o == null) return f;
        f.tileLabel = o.optString("tileLabel", "");
        f.sentence = o.optString("sentence", "");
        f.photoPath = o.optString("photoPath", "");
        f.createdAt = o.optLong("createdAt", 0L);
        f.updatedAt = o.optLong("updatedAt", f.createdAt);
        f.deleted = o.optBoolean("deleted", false);
        f.syncStatus = o.optInt("syncStatus", 1);
        return f;
    }
}
