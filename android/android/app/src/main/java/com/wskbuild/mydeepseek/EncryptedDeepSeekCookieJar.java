package com.wskbuild.mydeepseek;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;

import org.json.JSONArray;
import org.json.JSONObject;

final class EncryptedDeepSeekCookieJar implements CookieJar {
    private static final String ALIAS = "deepseek_web_cookie_key_v1";
    private final SharedPreferences prefs;
    private final Object lock = new Object();
    private List<Cookie> cookies = new ArrayList<>();

    EncryptedDeepSeekCookieJar(Context context) {
        prefs = context.getSharedPreferences("deepseek_web_cookie_vault", Context.MODE_PRIVATE);
        restore();
    }

    @Override public void saveFromResponse(HttpUrl url, List<Cookie> received) {
        synchronized (lock) {
            long now = System.currentTimeMillis();
            for (Cookie next : received) {
                for (Iterator<Cookie> it = cookies.iterator(); it.hasNext();) {
                    Cookie old = it.next();
                    if (old.name().equals(next.name()) && old.domain().equals(next.domain())
                            && old.path().equals(next.path())) it.remove();
                }
                if (next.expiresAt() > now) cookies.add(next);
            }
            persist();
        }
    }

    @Override public List<Cookie> loadForRequest(HttpUrl url) {
        synchronized (lock) {
            long now = System.currentTimeMillis();
            for (Iterator<Cookie> it = cookies.iterator(); it.hasNext();) {
                if (it.next().expiresAt() <= now) it.remove();
            }
            persist();
            List<Cookie> result = new ArrayList<>();
            for (Cookie cookie : cookies) if (cookie.matches(url)) result.add(cookie);
            return result;
        }
    }

    private void restore() {
        synchronized (lock) {
            String stored = prefs.getString("payload", null);
            if (stored == null) return;
            try {
                JSONArray array = new JSONArray(decrypt(Base64.decode(stored, Base64.NO_WRAP)));
                long now = System.currentTimeMillis();
                for (int i = 0; i < array.length(); i++) {
                    JSONObject o = array.getJSONObject(i);
                    if (o.optLong("expires", Long.MAX_VALUE) <= now) continue;
                    Cookie.Builder b = new Cookie.Builder().name(o.getString("name"))
                            .value(o.getString("value")).path(o.optString("path", "/"));
                    String domain = o.getString("domain");
                    if (o.optBoolean("hostOnly")) b.hostOnlyDomain(domain); else b.domain(domain);
                    b.expiresAt(o.optLong("expires", Long.MAX_VALUE));
                    if (o.optBoolean("secure")) b.secure();
                    if (o.optBoolean("httpOnly")) b.httpOnly();
                    Cookie cookie = b.build();
                    cookies.add(cookie);
                }
            } catch (Exception ignored) {
                cookies.clear();
            }
        }
    }

    private void persist() {
        try {
            JSONArray array = new JSONArray();
            for (Cookie c : cookies) {
                JSONObject o = new JSONObject();
                o.put("name", c.name());
                o.put("value", c.value());
                o.put("domain", c.domain());
                o.put("path", c.path());
                o.put("expires", c.expiresAt());
                o.put("hostOnly", c.hostOnly());
                o.put("secure", c.secure());
                o.put("httpOnly", c.httpOnly());
                array.put(o);
            }
            byte[] encrypted = encrypt(array.toString());
            prefs.edit().putString("payload", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit();
        } catch (Exception ignored) { }
    }

    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key existing = store.getKey(ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }

    private byte[] encrypt(String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(encrypted, 0, out, iv.length, encrypted.length);
        return out;
    }

    private String decrypt(byte[] value) throws Exception {
        if (value.length < 13) throw new IllegalArgumentException("Invalid cookie vault");
        byte[] iv = new byte[12];
        System.arraycopy(value, 0, iv, 0, 12);
        byte[] encrypted = new byte[value.length - 12];
        System.arraycopy(value, 12, encrypted, 0, encrypted.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }
}