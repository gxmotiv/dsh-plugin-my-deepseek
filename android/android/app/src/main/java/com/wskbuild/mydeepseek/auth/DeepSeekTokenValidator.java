package com.wskbuild.mydeepseek.auth;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Uses the same session-create validation path and headers as DeepSeekLocalServer. */
public final class DeepSeekTokenValidator {
    private static final String URL = "https://chat.deepseek.com/api/v0/chat_session/create";
    private static final MediaType JSON = MediaType.parse("application/json");
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build();

    public static final class Result {
        public final boolean valid;
        public final int httpStatus;
        public final String message;
        Result(boolean valid, int httpStatus, String message) {
            this.valid = valid; this.httpStatus = httpStatus; this.message = message;
        }
    }

    public static String normalize(String input) throws org.json.JSONException {
        if (input == null) return "";
        String candidate = input.trim();
        if (candidate.startsWith("{")) candidate = new JSONObject(candidate).optString("value", "").trim();
        return candidate;
    }

    public Result validate(String token) {
        final String normalized;
        try { normalized = normalize(token); }
        catch (Exception e) { return new Result(false, 0, "Invalid userToken JSON: " + e.getMessage()); }
        if (normalized.isEmpty()) return new Result(false, 0, "Token is empty");
        Request request = new Request.Builder().url(URL)
                .header("Authorization", "Bearer " + normalized)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13)")
                .header("Origin", "https://chat.deepseek.com")
                .header("Referer", "https://chat.deepseek.com/")
                .header("Content-Type", "application/json")
                .post(RequestBody.create("{}", JSON))
                .build();
        try (Response response = client.newCall(request).execute()) {
            String raw = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                return new Result(false, response.code(), "DeepSeek returned HTTP " + response.code());
            }
            JSONObject root = new JSONObject(raw);
            JSONObject data = root.optJSONObject("data");
            JSONObject biz = data == null ? null : data.optJSONObject("biz_data");
            JSONObject session = data == null ? null : data.optJSONObject("chat_session");
            boolean hasId = (biz != null && biz.has("id")) || (session != null && session.has("id"));
            if (hasId) return new Result(true, response.code(), "Token accepted");
            return new Result(false, response.code(), "DeepSeek response did not contain a session ID");
        } catch (Exception e) {
            return new Result(false, 0, e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()));
        }
    }
}
