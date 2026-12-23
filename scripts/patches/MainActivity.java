package com.wskbuild.mydeepseek;

import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;
import com.wskbuild.mydeepseek.gateway.LocalGatewayService;

public class MainActivity extends BridgeActivity {
    private DeepSeekWebProxy webProxy;
    private boolean webMode;
    private Button modeButton;

    @Override public void onCreate(Bundle savedInstanceState) {
        registerPlugin(DeepSeekHybridAuthPlugin.class);
        registerPlugin(LocalGatewayPlugin.class);
        super.onCreate(savedInstanceState);
        webProxy = new DeepSeekWebProxy(this);
        startLocalGateway();
        configureLocalWebView();
        installWebViewClient();
        addModeSwitcher();
        enforceWebViewVersion();
        switchToWeb();
    }

    private void startLocalGateway() {
        Intent intent = new Intent(this, LocalGatewayService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent);
        else startService(intent);
    }

    private void configureLocalWebView() {
        Bridge bridge = getBridge();
        if (bridge == null || bridge.getWebView() == null) return;
        bridge.getWebView().getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        bridge.getWebView().getSettings().setDomStorageEnabled(true);
        bridge.getWebView().getSettings().setJavaScriptEnabled(true);
    }

    private void installWebViewClient() {
        Bridge bridge = getBridge();
        if (bridge == null || bridge.getWebView() == null) return;
        WebView webView = bridge.getWebView();
        webView.setWebViewClient(new BridgeWebViewClient(bridge) {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
                if (webMode) {
                    if (("http".equals(scheme) || "https".equals(scheme)) &&
                            webProxy.isProxyUrl(uri.toString())) return false;
                    if ("http".equals(scheme) || "https".equals(scheme)) {
                        view.loadUrl(webProxy.proxyUrl(uri.toString()));
                        return true;
                    }
                    return true;
                }
                return super.shouldOverrideUrlLoading(view, request);
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (!webMode && url != null && url.startsWith(bridge.getAppUrl())) view.clearHistory();
                super.onPageFinished(view, url);
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (webMode) {
                    Uri uri = request.getUrl();
                    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
                    if (("http".equals(scheme) || "https".equals(scheme)) &&
                            !webProxy.isProxyUrl(uri.toString())) {
                        return webProxy.interceptResource(uri.toString(), request.getMethod(), request.getRequestHeaders());
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }
        });
    }

    private void addModeSwitcher() {
        FrameLayout root = findViewById(android.R.id.content);
        modeButton = new Button(this);
        modeButton.setText("DeepSeek Web");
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
    }

    private void switchToWeb() {
        try {
            String url = webProxy.start();
            webMode = true;
            modeButton.setText("Local mode");
            WebView webView = getBridge().getWebView();
            webView.loadUrl(url);
        } catch (Exception error) {
            webMode = false;
            modeButton.setText("DeepSeek Web");
            Toast.makeText(this, "Could not start DeepSeek proxy: " + error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void switchToLocal() {
        webMode = false;
        modeButton.setText("DeepSeek Web");
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getWebView() != null) bridge.getWebView().loadUrl(bridge.getAppUrl());
    }

    @Override public void onBackPressed() {
        if (webMode) {
            WebView webView = getBridge() == null ? null : getBridge().getWebView();
            if (webView != null && webView.canGoBack()) {
                android.webkit.WebBackForwardList history = webView.copyBackForwardList();
                int previous = history.getCurrentIndex() - 1;
                if (previous >= 0 && webProxy.isProxyUrl(history.getItemAtIndex(previous).getUrl())) {
                    webView.goBack();
                    return;
                }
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

    @Override public void onDestroy() {
        if (webProxy != null) webProxy.stop();
        super.onDestroy();
    }
}