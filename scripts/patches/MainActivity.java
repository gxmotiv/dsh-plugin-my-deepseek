package com.wskbuild.mydeepseek;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceResponse;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebChromeClient;
import com.getcapacitor.BridgeWebViewClient;
import com.wskbuild.mydeepseek.gateway.LocalGatewayService;
import com.wskbuild.mydeepseek.auth.DeepSeekUserTokenVault;

import org.json.JSONObject;
import java.util.Locale;
import java.util.Map;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends BridgeActivity {
    private static final String DEEPSEEK_URL = "https://chat.deepseek.com/";
    private static final String MOBILE_UA = "Mozilla/5.0 (Linux; Android 11; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private boolean webMode;
    private Button modeButton;
    private Button workspaceButton;

    @Override public void onCreate(Bundle savedInstanceState) {
        registerPlugin(DeepSeekHybridAuthPlugin.class);
        registerPlugin(LocalGatewayPlugin.class);
        registerPlugin(WorkspacePlugin.class);
        super.onCreate(savedInstanceState);
        startLocalGateway();
        configureWebView();
        installWebViewClients();
        addModeSwitcher();
        enforceWebViewVersion();
        switchToWeb();
    }

    public WebView getDeepSeekWebView() { return getBridge() == null ? null : getBridge().getWebView(); }

    private void startLocalGateway() {
        Intent intent = new Intent(this, LocalGatewayService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent);
        else startService(intent);
    }

    private void configureWebView() {
        WebView view = getBridge().getWebView();
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(true);
        settings.setUserAgentString(MOBILE_UA);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(view, true);
    }

    private void installWebViewClients() {
        Bridge bridge = getBridge();
        WebView view = bridge.getWebView();
        view.setWebViewClient(new BridgeWebViewClient(bridge) {
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView webView, WebResourceRequest request) {
                WebResourceResponse preview = WorkspacePreviewHandler.intercept(getApplicationContext(), request.getUrl());
                if (preview != null) return preview;
                captureDeepSeekHeaders(request);
                return super.shouldInterceptRequest(webView, request);
            }

            @Override public boolean shouldOverrideUrlLoading(WebView webView, WebResourceRequest request) {
                return handleNavigation(webView, request.getUrl().toString(), request.isForMainFrame());
            }

            @Override public boolean shouldOverrideUrlLoading(WebView webView, String url) {
                return handleNavigation(webView, url, true);
            }

            @Override public void onPageFinished(WebView webView, String url) {
                super.onPageFinished(webView, url);
                if (!webMode && url != null && url.startsWith(bridge.getAppUrl())) webView.clearHistory();
                if (webMode && url != null && "chat.deepseek.com".equalsIgnoreCase(Uri.parse(url).getHost())) injectWorkspaceBridge(webView);
            }
        });

        view.setWebChromeClient(new BridgeWebChromeClient(bridge) {
            @Override public boolean onCreateWindow(WebView parent, boolean isDialog,
                                                    boolean isUserGesture, Message resultMsg) {
                WebView popup = new WebView(MainActivity.this);
                popup.getSettings().setJavaScriptEnabled(true);
                popup.getSettings().setDomStorageEnabled(true);
                popup.setWebViewClient(new WebViewClient() {
                    @Override public boolean shouldOverrideUrlLoading(WebView child, WebResourceRequest request) {
                        String url = request.getUrl().toString();
                        if (request.isForMainFrame()) {
                            if (isGoogleAccounts(url)) openExternal(url);
                            else if (isWebUrl(url)) parent.loadUrl(url);
                            else openExternal(url);
                            child.destroy();
                            return true;
                        }
                        return false;
                    }

                    @Override public void onPageStarted(WebView child, String url, android.graphics.Bitmap favicon) {
                        if (url != null && !url.equals("about:blank")) {
                            if (isGoogleAccounts(url)) openExternal(url);
                            else if (isWebUrl(url)) parent.loadUrl(url);
                            else openExternal(url);
                            child.stopLoading();
                            child.destroy();
                        }
                    }
                });
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(popup);
                resultMsg.sendToTarget();
                return true;
            }
        });
    }

    private void injectWorkspaceBridge(WebView view) {
        try (InputStream input = getAssets().open("workspace-bridge.js");
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) > 0) output.write(buffer, 0, count);
            String script = new String(output.toByteArray(), StandardCharsets.UTF_8);
            view.evaluateJavascript(script, null);
        } catch (Exception error) {
            android.util.Log.w("WorkspaceBridge", "Could not inject workspace bridge", error);
        }
    }

    private void captureDeepSeekHeaders(WebResourceRequest request) {
        if (request == null || request.getUrl() == null) return;
        Uri uri = request.getUrl();
        if (!"chat.deepseek.com".equalsIgnoreCase(uri.getHost()) || uri.getPath() == null || !uri.getPath().contains("/api/v0/chat/completion")) return;
        try {
            JSONObject captured = new JSONObject();
            String cookie = CookieManager.getInstance().getCookie(uri.toString());
            if (cookie != null && !cookie.isEmpty()) captured.put("Cookie", cookie);
            Map<String, String> headers = request.getRequestHeaders();
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                String key = entry.getKey();
                if (key == null || entry.getValue() == null) continue;
                String lower = key.toLowerCase(Locale.ROOT);
                if (lower.equals("authorization") || lower.equals("x-hif-leim") || lower.equals("x-ds-pow-response") || lower.startsWith("x-client-") || lower.equals("x-app-version")) captured.put(key, entry.getValue());
            }
            if (captured.length() > 0) new DeepSeekUserTokenVault(getApplicationContext()).setSessionHeaders(captured);
        } catch (Exception error) { android.util.Log.w("DeepSeekHeaders", "Could not capture completion headers", error); }
    }

    private boolean handleNavigation(WebView view, String rawUrl, boolean mainFrame) {
        if (rawUrl == null) return false;
        Uri uri = Uri.parse(rawUrl);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (webMode && mainFrame && isGoogleAccounts(rawUrl)) {
            openExternal(rawUrl);
            return true;
        }
        if ("http".equals(scheme) || "https".equals(scheme)) return false;
        if (mainFrame && !"about".equals(scheme)) openExternal(rawUrl);
        return true;
    }

    private boolean isGoogleAccounts(String url) {
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        return host != null && (host.equalsIgnoreCase("accounts.google.com") ||
                host.toLowerCase().endsWith(".accounts.google.com"));
    }

    private boolean isWebUrl(String url) {
        String scheme = Uri.parse(url).getScheme();
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
    }

    private void openExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, "No browser is available to open this link.", Toast.LENGTH_LONG).show();
        }
    }

    private void addModeSwitcher() {
        FrameLayout root = findViewById(android.R.id.content);
        modeButton = new Button(this);
        modeButton.setText("Local mode");
        modeButton.setTextColor(Color.WHITE);
        modeButton.setTextSize(13);
        modeButton.setAllCaps(false);
        modeButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(35, 82, 135)));
        modeButton.setElevation(dp(6));
        modeButton.setPadding(dp(12), 0, dp(12), 0);
        modeButton.setOnClickListener(v -> {
            if (webMode) switchToLocal();
            else switchToWeb();
        });
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42), Gravity.TOP | Gravity.END);
        params.setMargins(0, dp(42), dp(12), 0);
        root.addView(modeButton, params);
        modeButton.bringToFront();
        workspaceButton = new Button(this);
        workspaceButton.setText("Agent / Workspace");
        workspaceButton.setTextColor(Color.WHITE);
        workspaceButton.setTextSize(13);
        workspaceButton.setAllCaps(false);
        workspaceButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(35, 82, 135)));
        workspaceButton.setElevation(dp(12));
        workspaceButton.setOnClickListener(v -> WorkspaceDrawer.show(this));
        FrameLayout.LayoutParams workspaceParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(46), Gravity.BOTTOM | Gravity.END);
        workspaceParams.setMargins(0, 0, dp(12), dp(18));
        root.addView(workspaceButton, workspaceParams);
        workspaceButton.setVisibility(View.VISIBLE);
    }

    private void switchToWeb() {
        webMode = true;
        modeButton.setText("Local mode");
        if (workspaceButton != null) workspaceButton.setVisibility(View.VISIBLE);
        WebView view = getBridge().getWebView();
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true);
        view.addJavascriptInterface(new WorkspaceJavascriptBridge(this), "WorkspaceNative");
        view.loadUrl(DEEPSEEK_URL);
    }

    private void switchToLocal() {
        webMode = false;
        modeButton.setText("DeepSeek Web");
        if (workspaceButton != null) workspaceButton.setVisibility(View.VISIBLE);
        WebView view = getBridge().getWebView();
        view.removeJavascriptInterface("WorkspaceNative");
        view.loadUrl(getBridge().getAppUrl());
    }

    @Override public void onPause() {
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override public void onBackPressed() {
        WebView view = getBridge() == null ? null : getBridge().getWebView();
        if (webMode) {
            if (view != null && view.canGoBack()) {
                view.goBack();
                return;
            }
            switchToLocal();
            return;
        }
        super.onBackPressed();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void enforceWebViewVersion() {
        if (!WebViewGate.isSupported()) WebViewGate.showUnsupported(this);
    }
}
