package com.voicebridge.app.data.model;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Custom user-authored spoken phrase persisted locally in SQLite and synced via REST API.
 */
public class CustomPhrase {
    public long id;
    public String clientId;
    public String label;
    public String sentence;
    public String category;
    public long createdAt;
    public long updatedAt;
    public boolean deleted;
    public int syncStatus; // 0 = PENDING, 1 = SYNCED

    public CustomPhrase() {
        this.clientId = "";
        this.label = "";
        this.sentence = "";
        this.category = "personal";
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("clientId", clientId != null ? clientId : "");
        o.put("label", label != null ? label : "");
        o.put("sentence", sentence != null ? sentence : "");
        o.put("category", category != null ? category : "personal");
        o.put("createdAt", createdAt);
        o.put("updatedAt", updatedAt);
        o.put("deleted", deleted);
        o.put("syncStatus", syncStatus);
        return o;
    }

    public static CustomPhrase fromJson(JSONObject o) {
        CustomPhrase p = new CustomPhrase();
        if (o == null) return p;
        p.id = o.optLong("id", 0L);
        p.clientId = o.optString("clientId", "");
        p.label = o.optString("label", "");
        p.sentence = o.optString("sentence", "");
        p.category = o.optString("category", "personal");
        p.createdAt = o.optLong("createdAt", 0L);
        p.updatedAt = o.optLong("updatedAt", p.createdAt);
        p.deleted = o.optBoolean("deleted", false);
        p.syncStatus = o.optInt("syncStatus", 1);
        return p;
    }
}
