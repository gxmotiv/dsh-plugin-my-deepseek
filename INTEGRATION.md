# DeepSeek Android hybrid app: local gateway and account auth

## Build
The installer restores the native account and gateway patch, adds the persistent GatewayStore, wires the mobile UI, builds the web assets and syncs them into Capacitor before Gradle.

## Settings
- General: appearance and app preferences.
- Data: official DeepSeek account sign-in, editable web userToken, Android Keystore token storage, and encrypted secret-Gist backup.
- Models: provider presets, custom OpenAI-compatible providers, API-key entry, model test/picker, daily/RPM caps, priority, enable/disable, usage and rate-limit status.

## Local gateway
The foreground service binds only to 127.0.0.1:8787. It exposes OpenAI-compatible /v1/chat/completions, /v1/models, /v1/providers, /v1/usage and /v1/runtime, plus the Anthropic-compatible adapter used by the bundled chat client. Provider secrets are AES-GCM encrypted with a non-exportable Android Keystore key; only ciphertext is stored in private SharedPreferences. Daily provider and per-model request/token counters, rolling RPM timestamps, provider rate headers and Retry-After state persist across service restarts.

## Account login boundary
The account login protocol remains unchanged. Native code calls https://platform.deepseek.com/auth-api/v0/dsh/auth_init and auth_exchange, opens the exact authorize_url returned by auth_init, intercepts the configured http://127.0.0.1 loopback redirect, and stores the resulting account credential in Android Keystore. The x-dsh-auth-token request header and /dsh/ protocol path are required by this existing DeepSeek account flow; they are protocol identifiers, not app branding.

The authorize_url page is remote DeepSeek-controlled content. Its page branding, warning, and login form are not app-controlled strings and are not modified by this patch. The app-controlled labels, settings metadata and compaction label use DeepSeek wording. Changing the remote page URL or hiding its content would require changing the authentication protocol or altering remote content, so this installer leaves it untouched.

## Credentials
The native account session, the separately editable chat.deepseek.com localStorage userToken, and third-party provider API keys are independent credentials. The web userToken is validated and normalized before Keystore storage; GitHub Device Flow uses the public OAuth client and read:user + gist scopes; the token backup is encrypted client-side before being written to a secret Gist. Provider API keys remain native-only and are not the DeepSeek account token.

## Limits
Provider free tiers, model access and quotas are controlled by each provider and can change. Local caps are additional user-configurable limits, not guarantees of free service. The gateway adapter is text-only; image/document forwarding and the DeepSeek Files API are not provided by generic OpenAI-compatible providers.
