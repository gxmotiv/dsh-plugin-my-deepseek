package com.wskbuild.mydeepseek.auth;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** AES-GCM encrypted credential storage; the AES key never leaves Android Keystore. */
public final class DeepSeekUserTokenVault implements DeepSeekUserTokenProvider {
    private static final String PREFS = "deepseek_hybrid_auth_v1";
    private static final String ALIAS = "gxmotiv.deepseek.hybrid.auth.v1";
    private static final String DEEPSEEK = "deepseek_user_token";
    private static final String GITHUB = "github_access_token";
    private static final String GIST_ID = "github_gist_id";
    private static final String UPDATED = "deepseek_token_updated_at";
    private static final String SESSION_HEADERS = "deepseek_session_headers";
    private static final String SESSION_HEADERS_UPDATED = "deepseek_session_headers_updated_at";
    private final SharedPreferences prefs;

    public DeepSeekUserTokenVault(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @Override public synchronized String getDeepSeekUserToken() {
        return read(DEEPSEEK);
    }

    public synchronized String getGitHubAccessToken() { return read(GITHUB); }
    public synchronized String getGistId() { return read(GIST_ID); }
    public synchronized String getUpdatedAt() { return prefs.getString(UPDATED, null); }

    public synchronized void setSessionHeaders(JSONObject headers) throws Exception {
        if (headers == null || headers.length() == 0) return;
        String encrypted = encrypt(headers.toString());
        if (!prefs.edit().putString(SESSION_HEADERS, encrypted)
                .putString(SESSION_HEADERS_UPDATED, java.time.Instant.now().toString()).commit())
            throw new IllegalStateException("Could not persist DeepSeek session headers");
    }

    public synchronized JSONObject getSessionHeaders() {
        String value = read(SESSION_HEADERS);
        if (value == null) return new JSONObject();
        try { return new JSONObject(value); } catch (Exception e) { return new JSONObject(); }
    }

    public synchronized String getSessionHeadersUpdatedAt() { return prefs.getString(SESSION_HEADERS_UPDATED, null); }

    public synchronized boolean hasFreshSessionHeaders(long maxAgeMillis) {
        String updated = getSessionHeadersUpdatedAt();
        if (updated == null) return false;
        try { return System.currentTimeMillis() - java.time.Instant.parse(updated).toEpochMilli() <= maxAgeMillis && getSessionHeaders().length() > 0; }
        catch (Exception e) { return false; }
    }

    public synchronized void setDeepSeekUserToken(String token) throws Exception {
        final String normalized;
        try { normalized = DeepSeekTokenValidator.normalize(token); }
        catch (org.json.JSONException e) { throw new IllegalArgumentException("Invalid userToken JSON", e); }
        if (normalized.isEmpty() || normalized.length() > 8192) {
            throw new IllegalArgumentException("userToken must contain 1-8192 characters");
        }
        String encrypted = encrypt(normalized);
        if (!prefs.edit().putString(DEEPSEEK, encrypted)
                .putString(UPDATED, java.time.Instant.now().toString()).commit()) {
            throw new IllegalStateException("Could not persist DeepSeek userToken");
        }
    }

    public synchronized void clearDeepSeekUserToken() {
        prefs.edit().remove(DEEPSEEK).remove(UPDATED).commit();
    }

    public synchronized void setGitHubAccessToken(String token) throws Exception {
        if (token == null || token.trim().isEmpty()) throw new IllegalArgumentException("GitHub token is empty");
        if (!prefs.edit().putString(GITHUB, encrypt(token.trim())).commit()) {
            throw new IllegalStateException("Could not persist GitHub token");
        }
    }

    public synchronized void clearGitHubAccessToken() {
        prefs.edit().remove(GITHUB).remove(GIST_ID).commit();
    }

    public synchronized void setGistId(String id) throws Exception {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("Gist ID is empty");
        if (!prefs.edit().putString(GIST_ID, encrypt(id.trim())).commit()) {
            throw new IllegalStateException("Could not persist Gist ID");
        }
    }

    private String read(String name) {
        String value = prefs.getString(name, null);
        if (value == null) return null;
        try { return decrypt(value); }
        catch (Exception e) {
            prefs.edit().remove(name).commit();
            return null;
        }
    }

    private String encrypt(String plain) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        JSONObject envelope = new JSONObject();
        envelope.put("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
        envelope.put("ct", Base64.encodeToString(encrypted, Base64.NO_WRAP));
        return envelope.toString();
    }

    private String decrypt(String envelope) throws Exception {
        JSONObject json = new JSONObject(envelope);
        byte[] iv = Base64.decode(json.getString("iv"), Base64.NO_WRAP);
        byte[] ciphertext = Base64.decode(json.getString("ct"), Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
    }

    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key existing = store.getKey(ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT |
                        android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }
}
