package com.wskbuild.mydeepseek.auth;

/** Native-only access point for the local /v1 server. Never expose this value to WebView. */
public interface DeepSeekUserTokenProvider {
    String getDeepSeekUserToken();
}
