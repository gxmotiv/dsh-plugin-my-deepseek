package com.wskbuild.mydeepseek.auth;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** GitHub OAuth Device Flow for a public OAuth App. No client secret is used or accepted. */
public final class GitHubDeviceFlow {
    private static final String DEVICE_URL = "https://github.com/login/device/code";
    private static final String TOKEN_URL = "https://github.com/login/oauth/access_token";
    private static final String GRANT = "urn:ietf:params:oauth:grant-type:device_code";
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS).build();

    public JSONObject start(String clientId) throws Exception {
        requireClientId(clientId);
        RequestBody body = new FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("scope", "read:user gist")
                .build();
        Request request = new Request.Builder().url(DEVICE_URL)
                .header("Accept", "application/json").post(body).build();
        JSONObject result = execute(request);
        if (!result.has("device_code") || !result.has("user_code") || !result.has("verification_uri")) {
            throw new IOException("GitHub device flow response is incomplete: " + result.optString("error", "unknown"));
        }
        return result;
    }

    public JSONObject poll(String clientId, String deviceCode) throws Exception {
        requireClientId(clientId);
        if (deviceCode == null || deviceCode.trim().isEmpty()) throw new IllegalArgumentException("No active device flow");
        RequestBody body = new FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("device_code", deviceCode)
                .add("grant_type", GRANT)
                .build();
        Request request = new Request.Builder().url(TOKEN_URL)
                .header("Accept", "application/json").post(body).build();
        JSONObject result = execute(request);
        if (result.has("access_token")) {
            JSONObject out = new JSONObject();
            out.put("status", "authorized");
            out.put("access_token", result.getString("access_token"));
            return out;
        }
        String error = result.optString("error", "unknown");
        JSONObject out = new JSONObject();
        if ("authorization_pending".equals(error)) out.put("status", "pending");
        else if ("slow_down".equals(error)) out.put("status", "slow_down");
        else if ("expired_token".equals(error)) out.put("status", "expired");
        else if ("access_denied".equals(error)) out.put("status", "denied");
        else out.put("status", "error");
        out.put("error", error);
        return out;
    }

    private JSONObject execute(Request request) throws Exception {
        try (Response response = client.newCall(request).execute()) {
            String raw = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) throw new IOException("GitHub HTTP " + response.code() + ": " + raw);
            return new JSONObject(raw);
        }
    }

    private static void requireClientId(String value) {
        if (value == null || value.trim().isEmpty() || value.length() > 200) {
            throw new IllegalArgumentException("Enter your GitHub OAuth App client_id");
        }
    }
}
