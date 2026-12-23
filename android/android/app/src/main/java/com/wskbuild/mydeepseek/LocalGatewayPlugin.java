package com.wskbuild.mydeepseek;

import android.text.InputType;
import android.widget.EditText;

import android.app.AlertDialog;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.wskbuild.mydeepseek.gateway.LocalGatewayService;
import com.wskbuild.mydeepseek.gateway.GatewayStore;

import org.json.JSONObject;

import java.util.concurrent.CompletableFuture;

/** Native-only credential entry and provider key checks. Raw keys never return to JavaScript. */
@CapacitorPlugin(name = "LocalGateway")
public final class LocalGatewayPlugin extends Plugin {
    @PluginMethod public void enterProviderKey(PluginCall call) {
        String providerId = call.getString("providerId", "");
        if (!providerId.matches("[a-z0-9-]{1,48}")) { call.reject("Invalid provider id"); return; }
        getActivity().runOnUiThread(() -> {
            EditText input = new EditText(getActivity());
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            input.setHint("Paste provider API key");
            input.setImportantForAutofill(EditText.IMPORTANT_FOR_AUTOFILL_NO);
            new AlertDialog.Builder(getActivity())
                    .setTitle("Save " + providerId + " key")
                    .setMessage("The key is encrypted with Android Keystore and is not returned to the WebView.")
                    .setView(input)
                    .setNegativeButton("Cancel", (d, w) -> call.reject("Cancelled"))
                    .setPositiveButton("Save securely", (d, w) -> {
                        String secret = input.getText().toString();
                        CompletableFuture.runAsync(() -> {
                            try {
                                new GatewayStore(getContext()).saveKey(providerId, secret);
                                JSObject result = new JSObject(); result.put("saved", true); result.put("providerId", providerId);
                                call.resolve(result);
                            } catch (Exception e) { call.reject("Could not save provider key: " + e.getMessage(), e); }
                        });
                    }).show();
        });
    }

    @PluginMethod public void removeProviderKey(PluginCall call) {
        String id = call.getString("providerId", "");
        if (!id.matches("[a-z0-9-]{1,48}")) { call.reject("Invalid provider id"); return; }
        new GatewayStore(getContext()).deleteKey(id);
        call.resolve();
    }

    @PluginMethod public void testProviderKey(PluginCall call) {
        String id = call.getString("providerId", "");
        CompletableFuture.runAsync(() -> {
            try {
                JSONObject result = LocalGatewayService.testProvider(getContext(), id);
                JSObject output = new JSObject();
                java.util.Iterator<String> keys = result.keys();
                while (keys.hasNext()) { String key = keys.next(); output.put(key, result.get(key)); }
                call.resolve(output);
            } catch (Exception e) { call.reject("GET /models failed: " + e.getMessage(), e); }
        });
    }

    @PluginMethod public void gatewayStatus(PluginCall call) {
        JSObject result = new JSObject();
        result.put("running", LocalGatewayService.isRunning());
        result.put("baseUrl", "http://127.0.0.1:8787/v1");
        call.resolve(result);
    }
}
