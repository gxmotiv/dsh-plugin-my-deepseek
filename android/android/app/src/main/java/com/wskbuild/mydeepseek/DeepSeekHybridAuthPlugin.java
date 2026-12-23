package com.wskbuild.mydeepseek;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.wskbuild.mydeepseek.auth.DeepSeekTokenValidator;
import com.wskbuild.mydeepseek.auth.DeepSeekUserTokenVault;
import com.wskbuild.mydeepseek.auth.GistTokenBackup;
import com.wskbuild.mydeepseek.auth.GitHubDeviceFlow;

import org.json.JSONObject;

import java.util.concurrent.CompletableFuture;

/** WebView-safe auth API. The raw DeepSeek/GitHub credentials never leave native code. */
@CapacitorPlugin(name = "DeepSeekHybridAuth")
public final class DeepSeekHybridAuthPlugin extends Plugin {
    private DeepSeekUserTokenVault vault;
    private final DeepSeekTokenValidator validator = new DeepSeekTokenValidator();
    private final GitHubDeviceFlow deviceFlow = new GitHubDeviceFlow();
    private final GistTokenBackup gistBackup = new GistTokenBackup();
    private volatile String githubClientId;
    private volatile String githubDeviceCode;
    private volatile int githubInterval = 5;

    @Override public void load() {
        super.load();
        vault = new DeepSeekUserTokenVault(getContext());
    }

    @PluginMethod public void getDeepSeekTokenStatus(PluginCall call) {
        String token = vault.getDeepSeekUserToken();
        JSObject out = new JSObject();
        out.put("hasToken", token != null);
        out.put("maskedToken", token == null ? "" : mask(token));
        out.put("updatedAt", vault.getUpdatedAt());
        call.resolve(out);
    }

    @PluginMethod public void saveDeepSeekUserToken(PluginCall call) {
        String token = call.getString("token", "");
        try {
            vault.setDeepSeekUserToken(token);
            call.resolve(status());
        } catch (Exception e) { call.reject(e.getMessage(), e); }
    }

    @PluginMethod public void clearDeepSeekUserToken(PluginCall call) {
        vault.clearDeepSeekUserToken();
        call.resolve(status());
    }

    @PluginMethod public void validateDeepSeekUserToken(PluginCall call) {
        String candidate = call.getString("token", "");
        if (candidate.trim().isEmpty()) candidate = vault.getDeepSeekUserToken();
        final String token = candidate;
        if (token == null || token.trim().isEmpty()) {
            call.reject("Enter a DeepSeek userToken first");
            return;
        }
        CompletableFuture.runAsync(() -> {
            DeepSeekTokenValidator.Result result = validator.validate(token);
            JSObject out = new JSObject();
            out.put("valid", result.valid);
            out.put("httpStatus", result.httpStatus);
            out.put("message", result.message);
            call.resolve(out);
        });
    }

    @PluginMethod public void startGitHubDeviceFlow(PluginCall call) {
        String clientId = call.getString("clientId", "");
        CompletableFuture.runAsync(() -> {
            try {
                JSONObject result = deviceFlow.start(clientId);
                githubClientId = clientId.trim();
                githubDeviceCode = result.getString("device_code");
                githubInterval = Math.max(5, result.optInt("interval", 5));
                JSObject out = new JSObject();
                out.put("userCode", result.getString("user_code"));
                out.put("verificationUri", result.getString("verification_uri"));
                out.put("expiresIn", result.optInt("expires_in", 900));
                out.put("interval", githubInterval);
                call.resolve(out);
            } catch (Exception e) { call.reject(e.getMessage(), e); }
        });
    }

    @PluginMethod public void pollGitHubDeviceFlow(PluginCall call) {
        final String clientId = githubClientId;
        final String deviceCode = githubDeviceCode;
        if (clientId == null || deviceCode == null) {
            call.reject("Start GitHub Device Flow first");
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                JSONObject result = deviceFlow.poll(clientId, deviceCode);
                String state = result.optString("status", "error");
                if ("authorized".equals(state)) {
                    vault.setGitHubAccessToken(result.getString("access_token"));
                    githubDeviceCode = null;
                } else if ("expired".equals(state) || "denied".equals(state) || "error".equals(state)) {
                    githubDeviceCode = null;
                } else if ("slow_down".equals(state)) {
                    githubInterval += 5;
                }
                JSObject out = new JSObject();
                out.put("status", state);
                out.put("interval", githubInterval);
                out.put("error", result.optString("error", ""));
                out.put("connected", vault.getGitHubAccessToken() != null);
                call.resolve(out);
            } catch (Exception e) { call.reject(e.getMessage(), e); }
        });
    }

    @PluginMethod public void getGitHubStatus(PluginCall call) {
        JSObject out = new JSObject();
        out.put("connected", vault.getGitHubAccessToken() != null);
        call.resolve(out);
    }

    @PluginMethod public void disconnectGitHub(PluginCall call) {
        vault.clearGitHubAccessToken();
        call.resolve();
    }

    @PluginMethod public void backupDeepSeekToken(PluginCall call) {
        String passphrase = call.getString("passphrase", "");
        CompletableFuture.runAsync(() -> {
            try {
                String id = gistBackup.backup(vault.getGitHubAccessToken(),
                        vault.getDeepSeekUserToken(), passphrase, vault.getGistId());
                vault.setGistId(id);
                JSObject out = new JSObject();
                out.put("gistId", id);
                out.put("message", "Encrypted backup saved");
                call.resolve(out);
            } catch (Exception e) { call.reject(e.getMessage(), e); }
        });
    }

    @PluginMethod public void restoreDeepSeekToken(PluginCall call) {
        String passphrase = call.getString("passphrase", "");
        CompletableFuture.runAsync(() -> {
            try {
                String token = gistBackup.restore(vault.getGitHubAccessToken(), passphrase, vault.getGistId());
                vault.setDeepSeekUserToken(token);
                JSObject out = status();
                out.put("message", "Encrypted backup restored. Validate the token before using it.");
                call.resolve(out);
            } catch (Exception e) { call.reject(e.getMessage(), e); }
        });
    }

    private JSObject status() {
        String token = vault.getDeepSeekUserToken();
        JSObject out = new JSObject();
        out.put("hasToken", token != null);
        out.put("maskedToken", token == null ? "" : mask(token));
        out.put("updatedAt", vault.getUpdatedAt());
        return out;
    }

    private static String mask(String token) {
        if (token.length() <= 8) return "••••";
        return token.substring(0, 4) + "••••••" + token.substring(token.length() - 4);
    }
}
