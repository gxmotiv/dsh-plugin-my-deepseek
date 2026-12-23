package com.wskbuild.mydeepseek.auth;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Cross-device AES-GCM envelope stored in an unlisted (public:false) GitHub Gist. */
public final class GistTokenBackup {
    public static final String FILE_NAME = "deepseek-user-token.enc.json";
    private static final String DESCRIPTION = "DeepSeek Hybrid encrypted userToken backup";
    private static final String AAD = "gxmotiv.deepseek-hybrid.userToken.v1";
    private static final int ITERATIONS = 310000;
    private static final MediaType JSON = MediaType.parse("application/json");
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS).build();

    public String backup(String githubToken, String userToken, String passphrase, String existingId) throws Exception {
        requireInputs(githubToken, userToken, passphrase);
        JSONObject encrypted = encrypt(userToken, passphrase);
        JSONObject file = new JSONObject().put("content", encrypted.toString());
        JSONObject files = new JSONObject().put(FILE_NAME, file);
        JSONObject payload = new JSONObject().put("description", DESCRIPTION)
                .put("public", false).put("files", files);
        String id = existingId;
        if (id == null || id.isEmpty()) id = findGist(githubToken);
        RequestBody body = RequestBody.create(payload.toString(), JSON);
        Request.Builder request = new Request.Builder()
                .url(id == null ? "https://api.github.com/gists" : "https://api.github.com/gists/" + id)
                .header("Authorization", "Bearer " + githubToken)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "DeepSeek-Hybrid-Android")
                .method(id == null ? "POST" : "PATCH", body);
        JSONObject result = execute(request.build());
        String savedId = result.optString("id", id);
        if (savedId == null || savedId.isEmpty()) throw new IOException("GitHub did not return a Gist ID");
        return savedId;
    }

    public String restore(String githubToken, String passphrase, String gistId) throws Exception {
        if (githubToken == null || githubToken.isEmpty()) throw new IllegalStateException("Connect GitHub first");
        if (passphrase == null || passphrase.length() < 12) throw new IllegalArgumentException("Backup password must be at least 12 characters");
        String id = gistId == null || gistId.isEmpty() ? findGist(githubToken) : gistId;
        if (id == null) throw new IOException("No DeepSeek Hybrid backup Gist found");
        JSONObject gist = execute(new Request.Builder().url("https://api.github.com/gists/" + id)
                .header("Authorization", "Bearer " + githubToken)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "DeepSeek-Hybrid-Android").get().build());
        JSONObject files = gist.optJSONObject("files");
        JSONObject file = files == null ? null : files.optJSONObject(FILE_NAME);
        if (file == null) throw new IOException("Backup file is missing from the Gist");
        String content = file.optString("content", "");
        if (content.isEmpty() || file.optBoolean("truncated", false)) throw new IOException("Gist backup content is unavailable");
        return decrypt(new JSONObject(content), passphrase);
    }

    private String findGist(String token) throws Exception {
        for (int page = 1; page <= 10; page++) {
            Request request = new Request.Builder().url("https://api.github.com/gists?per_page=100&page=" + page)
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "DeepSeek-Hybrid-Android").get().build();
            JSONArray list = new JSONArray(executeRaw(request));
            if (list.length() == 0) return null;
            for (int i = 0; i < list.length(); i++) {
                JSONObject gist = list.getJSONObject(i);
                JSONObject files = gist.optJSONObject("files");
                if (!gist.optBoolean("public", true) && DESCRIPTION.equals(gist.optString("description"))
                        && files != null && files.has(FILE_NAME)) return gist.optString("id", null);
            }
            if (list.length() < 100) return null;
        }
        return null;
    }

    private JSONObject encrypt(String token, String passphrase) throws Exception {
        byte[] salt = new byte[16], iv = new byte[12];
        SecureRandom random = new SecureRandom();
        random.nextBytes(salt); random.nextBytes(iv);
        SecretKeySpec key = derive(passphrase, salt);
        JSONObject payload = new JSONObject().put("version", 1).put("userToken", token)
                .put("createdAt", java.time.Instant.now().toString());
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        cipher.updateAAD(AAD.getBytes(StandardCharsets.UTF_8));
        byte[] ciphertext = cipher.doFinal(payload.toString().getBytes(StandardCharsets.UTF_8));
        return new JSONObject().put("format", "deepseek-hybrid-token-backup")
                .put("version", 1).put("kdf", "PBKDF2WithHmacSHA256")
                .put("iterations", ITERATIONS).put("cipher", "AES-256-GCM")
                .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .put("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP));
    }

    private String decrypt(JSONObject envelope, String passphrase) throws Exception {
        if (!"deepseek-hybrid-token-backup".equals(envelope.optString("format"))
                || envelope.optInt("version") != 1 || envelope.optInt("iterations") != ITERATIONS) {
            throw new IOException("Unsupported or invalid backup format");
        }
        byte[] salt = Base64.decode(envelope.getString("salt"), Base64.NO_WRAP);
        byte[] iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP);
        byte[] ciphertext = Base64.decode(envelope.getString("ciphertext"), Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, derive(passphrase, salt), new GCMParameterSpec(128, iv));
        cipher.updateAAD(AAD.getBytes(StandardCharsets.UTF_8));
        JSONObject payload = new JSONObject(new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8));
        if (payload.optInt("version") != 1) throw new IOException("Unsupported token payload version");
        String token = payload.optString("userToken", "");
        if (token.trim().isEmpty()) throw new IOException("Backup does not contain a userToken");
        return token;
    }

    private SecretKeySpec derive(String passphrase, byte[] salt) throws Exception {
        char[] chars = passphrase.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(chars, salt, ITERATIONS, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return new SecretKeySpec(key, "AES");
        } finally {
            spec.clearPassword();
            java.util.Arrays.fill(chars, '\0');
        }
    }

    private JSONObject execute(Request request) throws Exception { return new JSONObject(executeRaw(request)); }

    private String executeRaw(Request request) throws Exception {
        try (Response response = client.newCall(request).execute()) {
            String raw = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) throw new IOException("GitHub HTTP " + response.code() + ": " + raw);
            return raw;
        }
    }

    private static void requireInputs(String githubToken, String userToken, String passphrase) {
        if (githubToken == null || githubToken.isEmpty()) throw new IllegalStateException("Connect GitHub first");
        if (userToken == null || userToken.trim().isEmpty()) throw new IllegalStateException("Save a DeepSeek userToken first");
        if (passphrase == null || passphrase.length() < 12) throw new IllegalArgumentException("Backup password must be at least 12 characters");
    }
}
