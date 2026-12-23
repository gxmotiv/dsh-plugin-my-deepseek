package com.wskbuild.mydeepseek;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;

import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;
import com.getcapacitor.PluginHandle;
import com.wskbuild.mydeepseek.gateway.LocalGatewayService;

/** Existing DeepSeek account bridge plus local multi-provider gateway. */
public class MainActivity extends BridgeActivity {
    private DeepSeekAccountPlugin accountPlugin;

    @Override public void onCreate(Bundle savedInstanceState) {
        registerPlugin(DeepSeekAccountPlugin.class);
        registerPlugin(DeepSeekHybridAuthPlugin.class);
        registerPlugin(LocalGatewayPlugin.class);
        super.onCreate(savedInstanceState);
        startLocalGateway();
        installLoopbackInterceptor();
        configureLocalWebView();
        enforceWebViewVersion();
    }

    private void startLocalGateway() {
        Intent intent = new Intent(this, LocalGatewayService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent);
        else startService(intent);
    }

    private void configureLocalWebView() {
        Bridge bridge = getBridge();
        if (bridge == null || bridge.getWebView() == null) return;
        // The packaged UI only calls the loopback gateway over HTTP. Network security is restricted to localhost.
        bridge.getWebView().getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
    }

    private void enforceWebViewVersion() {
        if (!WebViewGate.isSupported()) WebViewGate.showUnsupported(this);
    }

    private void installLoopbackInterceptor() {
        final Bridge bridge = getBridge();
        if (bridge == null) return;
        final WebView webView = bridge.getWebView();
        if (webView == null) return;
        webView.setWebViewClient(new BridgeWebViewClient(bridge) {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                findAccountPlugin();
                if (accountPlugin != null && accountPlugin.completeFromLoopbackRedirect(uri)) {
                    view.postDelayed(() -> view.loadUrl(bridge.getAppUrl()), 1200);
                    return true;
                }
                return super.shouldOverrideUrlLoading(view, request);
            }
        });
    }

    private void findAccountPlugin() {
        if (accountPlugin != null) return;
        Bridge bridge = getBridge();
        if (bridge == null) return;
        PluginHandle handle = bridge.getPlugin("DeepSeekAccount");
        if (handle != null && handle.getInstance() instanceof DeepSeekAccountPlugin) accountPlugin = (DeepSeekAccountPlugin) handle.getInstance();
    }
}
