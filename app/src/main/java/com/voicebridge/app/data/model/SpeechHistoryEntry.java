package com.voicebridge.app.data.model;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Spoken utterance record stored in SQLite speech_history and synced to the REST API.
 */
public class SpeechHistoryEntry {
    public long id;
    public String clientId;
    public String label;
    public String sentence;
    public String photoPath;
    public String source; // tile, custom, translate, money, sos, voice, quick
    public long spokenAt;
    public int syncStatus; // 0 = PENDING, 1 = SYNCED

    public SpeechHistoryEntry() {
        this.clientId = "";
        this.label = "";
        this.sentence = "";
        this.photoPath = "";
        this.source = "tile";
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("clientId", clientId != null ? clientId : "");
        o.put("label", label != null ? label : "");
        o.put("sentence", sentence != null ? sentence : "");
        o.put("photoPath", photoPath != null ? photoPath : "");
        o.put("source", source != null ? source : "tile");
        o.put("spokenAt", spokenAt);
        o.put("syncStatus", syncStatus);
        return o;
    }

    public static SpeechHistoryEntry fromJson(JSONObject o) {
        SpeechHistoryEntry e = new SpeechHistoryEntry();
        if (o == null) return e;
        e.id = o.optLong("id", 0L);
        e.clientId = o.optString("clientId", "");
        e.label = o.optString("label", "");
        e.sentence = o.optString("sentence", "");
        e.photoPath = o.optString("photoPath", "");
        e.source = o.optString("source", "tile");
        e.spokenAt = o.optLong("spokenAt", 0L);
        e.syncStatus = o.optInt("syncStatus", 1);
        return e;
    }
}
