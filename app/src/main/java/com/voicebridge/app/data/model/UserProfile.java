package com.voicebridge.app.data.model;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * User emergency identity and voice preferences stored in SQLite and synced via REST API.
 */
public class UserProfile {
    public String deviceId;
    public String name;
    public String bloodGroup;
    public String healthNotes;
    public String emergencyPhone;
    public float speechRate;
    public long updatedAt;
    public long syncedAt;

    public UserProfile() {
        this.deviceId = "";
        this.name = "";
        this.bloodGroup = "";
        this.healthNotes = "";
        this.emergencyPhone = "";
        this.speechRate = 0.92f;
        this.updatedAt = 0L;
        this.syncedAt = 0L;
    }

    public UserProfile(String deviceId, String name, String bloodGroup, String healthNotes,
                       String emergencyPhone, float speechRate, long updatedAt, long syncedAt) {
        this.deviceId = safe(deviceId);
        this.name = safe(name);
        this.bloodGroup = safe(bloodGroup);
        this.healthNotes = safe(healthNotes);
        this.emergencyPhone = safe(emergencyPhone);
        this.speechRate = speechRate > 0f ? speechRate : 0.92f;
        this.updatedAt = updatedAt;
        this.syncedAt = syncedAt;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("deviceId", safe(deviceId));
        o.put("name", safe(name));
        o.put("blood", safe(bloodGroup));
        o.put("bloodGroup", safe(bloodGroup));
        o.put("health", safe(healthNotes));
        o.put("healthNotes", safe(healthNotes));
        o.put("phone", safe(emergencyPhone));
        o.put("emergencyPhone", safe(emergencyPhone));
        o.put("speechRate", speechRate);
        o.put("updatedAt", updatedAt);
        o.put("syncedAt", syncedAt);
        return o;
    }

    public static UserProfile fromJson(JSONObject o, String fallbackDeviceId) {
        UserProfile p = new UserProfile();
        if (o == null) {
            p.deviceId = safe(fallbackDeviceId);
            return p;
        }
        p.deviceId = o.optString("deviceId", safe(fallbackDeviceId));
        p.name = o.optString("name", "");
        p.bloodGroup = o.has("bloodGroup") ? o.optString("bloodGroup", "") : o.optString("blood", "");
        p.healthNotes = o.has("healthNotes") ? o.optString("healthNotes", "") : o.optString("health", "");
        p.emergencyPhone = o.has("emergencyPhone") ? o.optString("emergencyPhone", "") : o.optString("phone", "");
        double rate = o.optDouble("speechRate", 0.92);
        p.speechRate = (rate >= 0.5 && rate <= 2.0) ? (float) rate : 0.92f;
        p.updatedAt = o.optLong("updatedAt", 0L);
        p.syncedAt = o.optLong("syncedAt", 0L);
        return p;
    }
}
