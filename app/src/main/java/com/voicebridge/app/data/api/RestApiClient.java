package com.voicebridge.app.data.api;

import com.voicebridge.app.data.model.CustomPhrase;
import com.voicebridge.app.data.model.SyncConfig;
import com.voicebridge.app.data.model.UserProfile;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Pure-Java HTTP/JSON REST API client for VOICEBRIDGE backend sync and live translation.
 * Uses Android's built-in HttpURLConnection with explicit timeouts and UTF-8 Bangla support.
 */
public class RestApiClient {

    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 12000;

    public static class ApiResponse {
        public final boolean ok;
        public final int statusCode;
        public final String body;
        public final String error;

        public ApiResponse(boolean ok, int statusCode, String body, String error) {
            this.ok = ok;
            this.statusCode = statusCode;
            this.body = body != null ? body : "";
            this.error = error != null ? error : "";
        }

        public JSONObject json() {
            try {
                if (body == null || body.trim().isEmpty()) return new JSONObject();
                return new JSONObject(body);
            } catch (Exception e) {
                return new JSONObject();
            }
        }
    }

    public ApiResponse checkHealth(SyncConfig cfg, String deviceId) {
        if (cfg == null || !cfg.isConfigured()) {
            return new ApiResponse(false, 0, "", "REST API URL সেট করা হয়নি");
        }
        return request("GET", cfg.normalizedBaseUrl() + "/api/health", cfg.apiToken, deviceId, null);
    }

    public ApiResponse syncUserData(SyncConfig cfg, String deviceId, JSONObject payload) {
        if (cfg == null || !cfg.isConfigured()) {
            return new ApiResponse(false, 0, "", "REST API URL সেট করা হয়নি");
        }
        String url = cfg.normalizedBaseUrl() + "/api/users/" + encodePath(deviceId) + "/sync";
        return request("POST", url, cfg.apiToken, deviceId, payload != null ? payload.toString() : "{}");
    }

    public ApiResponse fetchUserData(SyncConfig cfg, String deviceId) {
        if (cfg == null || !cfg.isConfigured()) {
            return new ApiResponse(false, 0, "", "REST API URL সেট করা হয়নি");
        }
        String url = cfg.normalizedBaseUrl() + "/api/users/" + encodePath(deviceId) + "/sync";
        return request("GET", url, cfg.apiToken, deviceId, null);
    }

    public ApiResponse putProfile(SyncConfig cfg, String deviceId, UserProfile profile) {
        if (cfg == null || !cfg.isConfigured()) {
            return new ApiResponse(false, 0, "", "REST API URL সেট করা হয়নি");
        }
        try {
            String url = cfg.normalizedBaseUrl() + "/api/users/" + encodePath(deviceId) + "/profile";
            return request("PUT", url, cfg.apiToken, deviceId, profile.toJson().toString());
        } catch (Exception e) {
            return new ApiResponse(false, 0, "", e.getMessage());
        }
    }

    public ApiResponse postCustomPhrase(SyncConfig cfg, String deviceId, CustomPhrase phrase) {
        if (cfg == null || !cfg.isConfigured()) {
            return new ApiResponse(false, 0, "", "REST API URL সেট করা হয়নি");
        }
        try {
            String url = cfg.normalizedBaseUrl() + "/api/users/" + encodePath(deviceId) + "/phrases";
            return request("POST", url, cfg.apiToken, deviceId, phrase.toJson().toString());
        } catch (Exception e) {
            return new ApiResponse(false, 0, "", e.getMessage());
        }
    }

    public ApiResponse deleteCustomPhrase(SyncConfig cfg, String deviceId, String clientId) {
        if (cfg == null || !cfg.isConfigured()) {
            return new ApiResponse(false, 0, "", "REST API URL সেট করা হয়নি");
        }
        String url = cfg.normalizedBaseUrl() + "/api/users/" + encodePath(deviceId)
                + "/phrases/" + encodePath(clientId);
        return request("DELETE", url, cfg.apiToken, deviceId, null);
    }

    /**
     * Online Bangla -> English translation via public REST API (used only as fallback when online).
     */
    public String translateBanglaToEnglish(String banglaText) {
        if (banglaText == null || banglaText.trim().isEmpty()) return null;
        try {
            String q = URLEncoder.encode(banglaText.trim(), "UTF-8");
            String url = "https://api.mymemory.translated.net/get?q=" + q + "&langpair=bn|en";
            ApiResponse res = request("GET", url, "", "", null);
            if (!res.ok) return null;
            JSONObject root = res.json();
            JSONObject rd = root.optJSONObject("responseData");
            if (rd != null) {
                String translated = rd.optString("translatedText", "").trim();
                if (!translated.isEmpty() && !translated.equalsIgnoreCase(banglaText.trim())) {
                    return translated;
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private ApiResponse request(String method, String urlString, String apiToken,
                                String deviceId, String jsonBody) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json; charset=UTF-8");
            conn.setRequestProperty("User-Agent", "VOICEBRIDGE-Android/10.0");
            if (deviceId != null && !deviceId.isEmpty()) {
                conn.setRequestProperty("X-Device-Id", deviceId);
            }
            if (apiToken != null && !apiToken.trim().isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiToken.trim());
            }

            if (jsonBody != null && ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method))) {
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(bytes);
                    out.flush();
                }
            }

            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            String body = readStream(stream);
            boolean ok = code >= 200 && code < 300;
            String err = ok ? "" : ("HTTP " + code + (body.isEmpty() ? "" : ": " + truncate(body, 140)));
            return new ApiResponse(ok, code, body, err);
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return new ApiResponse(false, 0, "", msg);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readStream(InputStream in) {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        } catch (Exception ignored) { }
        return sb.toString();
    }

    private static String encodePath(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return value == null ? "" : value;
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
