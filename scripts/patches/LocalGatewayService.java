package com.wskbuild.mydeepseek.gateway;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.util.Base64;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.Semaphore;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Loopback-only OpenAI-compatible gateway. Provider secrets never appear in HTTP responses. */
public final class LocalGatewayService extends Service {
    public static final String HOST = "127.0.0.1";
    public static final int PORT = 8787;
    private static final int MAX_REQUEST_BYTES = 6_000_000;
    private static final String CHANNEL = "local_llm_gateway";
    private static final int NOTIFICATION_ID = 8787;
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final Semaphore LOW_TRAFFIC_GATE = new Semaphore(1, true);
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final OkHttpClient UPSTREAM = new OkHttpClient.Builder()
            .connectTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .writeTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build();

    private volatile boolean stopping;
    private ServerSocket server;
    private ExecutorService clients;
    private GatewayStore store;
    private DeepSeekWebClient deepSeekWeb;
    private AgentRuntime agentRuntime;

    @Override public void onCreate() {
        super.onCreate();
        store = new GatewayStore(this);
        deepSeekWeb = new DeepSeekWebClient(this);
        agentRuntime = new AgentRuntime(this, store);
        startForeground(NOTIFICATION_ID, notification());
        startServer();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (store == null) store = new GatewayStore(this);
        if (deepSeekWeb == null) deepSeekWeb = new DeepSeekWebClient(this);
        if (agentRuntime == null) agentRuntime = new AgentRuntime(this, store);
        if (clients == null || clients.isShutdown()) startServer();
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        stopping = true;
        if (agentRuntime != null) agentRuntime.shutdown();
        if (deepSeekWeb != null) deepSeekWeb.cancelCurrent();
        RUNNING.set(false);
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        if (clients != null) clients.shutdownNow();
        super.onDestroy();
    }

    private Notification notification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Local LLM gateway", NotificationManager.IMPORTANCE_LOW));
        }
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle("Local LLM gateway is running")
                .setContentText("127.0.0.1:8787 · provider keys stay on this device")
                .setOngoing(true)
                .setShowWhen(false)
                .build();
    }

    private synchronized void startServer() {
        if (RUNNING.get()) return;
        stopping = false;
        try {
            server = new ServerSocket(PORT, 16, InetAddress.getByName(HOST));
            clients = Executors.newFixedThreadPool(4);
            RUNNING.set(true);
            Thread accept = new Thread(() -> {
                while (!stopping && !server.isClosed()) {
                    try {
                        Socket socket = server.accept();
                        socket.setSoTimeout(120_000);
                        clients.execute(() -> handleClient(socket));
                    } catch (IOException error) {
                        if (!stopping) android.util.Log.e("LocalGateway", "accept failed", error);
                    }
                }
            }, "local-gateway-accept");
            accept.setDaemon(true);
            accept.start();
        } catch (IOException error) {
            RUNNING.set(false);
            android.util.Log.e("LocalGateway", "Cannot bind 127.0.0.1:" + PORT, error);
            stopSelf();
        }
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket; BufferedInputStream in = new BufferedInputStream(s.getInputStream()); OutputStream out = s.getOutputStream()) {
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] first = requestLine.split(" ");
            if (first.length < 2) { writeJson(out, 400, error("Bad request"), null); return; }
            String method = first[0].toUpperCase(Locale.ROOT);
            String path = first[1];
            java.util.Map<String, String> headers = new java.util.HashMap<>();
            for (String line; (line = readLine(in)) != null && !line.isEmpty();) {
                int colon = line.indexOf(':');
                if (colon > 0) headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
            }
            String origin = headers.get("origin");
            if (origin != null && !isAllowedOrigin(origin)) { writeJson(out, 403, error("Origin not allowed"), null); return; }
            if ("OPTIONS".equals(method)) { writeOptions(out, origin); return; }
            byte[] bodyBytes;
            if (headers.getOrDefault("transfer-encoding", "").toLowerCase(Locale.ROOT).contains("chunked")) {
                bodyBytes = readChunked(in, MAX_REQUEST_BYTES);
            } else {
                int length = 0;
                try { length = Integer.parseInt(headers.getOrDefault("content-length", "0")); } catch (NumberFormatException ignored) { }
                if (length < 0 || length > MAX_REQUEST_BYTES) { writeJson(out, 413, error("Request body too large"), origin); return; }
                bodyBytes = readExact(in, length);
            }
            String body = new String(bodyBytes, StandardCharsets.UTF_8);
            dispatch(method, path, body, origin, out);
        } catch (Exception error) {
            android.util.Log.e("LocalGateway", "request failed", error);
            try { writeJson(socket.getOutputStream(), 500, error(error.getMessage()), null); } catch (Exception ignored) { }
        }
    }

    private void dispatch(String method, String rawPath, String body, String origin, OutputStream out) throws Exception {
        android.net.Uri uri = android.net.Uri.parse("http://127.0.0.1" + rawPath);
        String path = uri.getPath();
        if ("GET".equals(method) && "/health".equals(path)) {
            JSONObject result = new JSONObject().put("ok", true).put("host", HOST).put("port", PORT);
            writeJson(out, 200, result, origin); return;
        }
        if ("GET".equals(method) && "/v1/providers".equals(path)) { writeJson(out, 200, store.providersJson(), origin); return; }
        if ("POST".equals(method) && "/v1/providers".equals(path)) {
            try { writeJson(out, 200, store.saveProvider(new JSONObject(body)), origin); }
            catch (Exception e) { writeJson(out, 400, error(e.getMessage()), origin); }
            return;
        }
        if ("DELETE".equals(method) && path.startsWith("/v1/providers/")) {
            String id = path.substring("/v1/providers/".length());
            JSONObject prior = store.getProvider(id);
            if (prior == null) { writeJson(out, 404, error("Unknown provider: " + id), origin); return; }
            store.deleteKey(prior.optString("apiKeyRef", id));
            store.removeProvider(id);
            writeJson(out, 200, new JSONObject().put("deleted", id).put("disabled", true), origin); return;
        }
        if (("GET".equals(method) && ("/v1/models".equals(path) || "/models".equals(path)))) { writeJson(out, 200, store.modelsJson(), origin); return; }
        if ("GET".equals(method) && "/v1/usage".equals(path)) { writeJson(out, 200, store.usageJson(), origin); return; }
        if ("POST".equals(method) && "/v1/runtime".equals(path)) { writeJson(out, 200, store.saveRuntime(new JSONObject(body)), origin); return; }
        if ("GET".equals(method) && "/v1/agent/status".equals(path)) { writeJson(out, 200, agentRuntime.status(), origin); return; }
        if ("POST".equals(method) && "/v1/agent/start".equals(path)) { writeJson(out, 200, agentRuntime.start(new JSONObject(body)), origin); return; }
        if ("POST".equals(method) && "/v1/agent/stop".equals(path)) { writeJson(out, 200, agentRuntime.stop(), origin); return; }
        if ("POST".equals(method) && "/v1/agent/approve".equals(path)) { writeJson(out, 200, agentRuntime.approve(new JSONObject(body)), origin); return; }
        if ("GET".equals(method) && "/v1/deepseek/status".equals(path)) { writeJson(out, 200, deepSeekWeb.status(), origin); return; }
        if ("POST".equals(method) && "/v1/deepseek/self-test".equals(path)) {
            boolean ok = deepSeekWeb.ensureSelfTest();
            writeJson(out, ok ? 200 : 503, new JSONObject().put("ok", ok).put("status", deepSeekWeb.status()), origin); return;
        }
        if ("POST".equals(method) && "/v1/chat/completions".equals(path)) { chat(new JSONObject(body), origin, out); return; }
        if ("POST".equals(method) && "/anthropic/v1/messages".equals(path)) { chatAnthropic(new JSONObject(body), origin, out); return; }
        if ("POST".equals(method) && "/anthropic/v1/files".equals(path)) {
            writeJson(out, 501, error("File uploads are not supported by the local free-provider gateway. Send text-only messages."), origin); return;
        }
        if ("DELETE".equals(method) && path.startsWith("/anthropic/v1/files/")) { writeJson(out, 200, new JSONObject().put("deleted", true), origin); return; }
        writeJson(out, 404, error("Not found"), origin);
    }

    private void chat(JSONObject input, String origin, OutputStream clientOut) throws Exception {
        String mode = input.optString("gateway_mode", store.runtimeJson().optString("mode", "low"));
        boolean high = "high".equalsIgnoreCase(mode);
        if (!high && !LOW_TRAFFIC_GATE.tryAcquire()) {
            store.recordLocalRetry("local", 2);
            writeProviderError(clientOut, origin, 429, "", "Low traffic mode allows one request at a time", 2);
            return;
        }
        try {
            String requested = input.optString("model", "auto");
            boolean useWeb = "auto".equalsIgnoreCase(requested) || "deepseek-web".equalsIgnoreCase(requested) || requested.startsWith("deepseek-web/");
            if (!useWeb || !tryDeepSeekWeb(input, origin, clientOut)) chatInternal(input, origin, clientOut, false, high);
        } finally { if (!high) LOW_TRAFFIC_GATE.release(); }
    }


    private boolean tryDeepSeekWeb(JSONObject input, String origin, OutputStream out) throws Exception {
        if (deepSeekWeb == null || !deepSeekWeb.ensureSelfTest()) return false;
        String token = new com.wskbuild.mydeepseek.auth.DeepSeekUserTokenVault(getApplicationContext()).getDeepSeekUserToken();
        if (token == null || token.isEmpty()) return false;
        String prompt = deepSeekPrompt(input.optJSONArray("messages"));
        if (prompt.isEmpty()) return false;
        String session;
        try { session = deepSeekWeb.createSession(token); }
        catch (Exception failure) {
            deepSeekWeb.markUnavailable("DeepSeek Web session creation failed: " + clip(failure.getMessage(), 240));
            return false;
        }
        final String streamId = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "");
        final java.util.concurrent.atomic.AtomicBoolean started = new java.util.concurrent.atomic.AtomicBoolean(false);
        final int[] chars = new int[]{0};
        try {
            String answer = deepSeekWeb.complete(token, session, null, prompt, chunk -> {
                try {
                    if (!started.getAndSet(true)) writeWebSseHeaders(out, origin);
                    chars[0] += chunk.length();
                    writeWebDelta(out, streamId, chunk, null);
                } catch (IOException error) { throw new RuntimeException(error); }
            });
            if (!started.get()) writeWebSseHeaders(out, origin);
            writeWebDelta(out, streamId, "", "stop");
            writeSse(out, "data: [DONE]\n\n");
            out.flush();
            int tokens = Math.max(1, answer.length() / 4);
            store.recordTokens("deepseek-web", "deepseek-chat", Math.max(1, prompt.length()/4), tokens, Math.max(1,prompt.length()/4)+tokens);
            store.recordLastProvider("deepseek-web", "DeepSeek Web");
            return true;
        } catch (Exception failure) {
            if (started.get()) {
                try {
                    JSONObject error = new JSONObject().put("error", new JSONObject().put("message", clip(failure.getMessage(), 280)).put("type", "deepseek_web_stream_error"));
                    writeSse(out, "data: " + error.toString() + "\n\n");
                    writeSse(out, "data: [DONE]\n\n"); out.flush();
                } catch (Exception ignored) { }
                deepSeekWeb.markUnavailable("DeepSeek Web stream failed: " + clip(failure.getMessage(), 240));
                return true;
            }
            deepSeekWeb.markUnavailable("DeepSeek Web completion failed: " + clip(failure.getMessage(), 240));
            return false;
        }
    }

    private String deepSeekPrompt(JSONArray messages) {
        if (messages == null || messages.length() == 0) return "";
        StringBuilder prompt = new StringBuilder();
        int first = Math.max(0, messages.length() - 24);
        for (int i = first; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null) continue;
            String role = message.optString("role", "user");
            if (!"user".equals(role) && !"assistant".equals(role) && !"system".equals(role)) continue;
            String text = contentText(message.opt("content"));
            if (text.isEmpty()) continue;
            if (prompt.length() > 0) prompt.append("\n\n");
            prompt.append("[").append(role.toUpperCase(Locale.ROOT)).append("]\n").append(clip(text, 12000));
        }
        return prompt.toString();
    }

    private void writeWebSseHeaders(OutputStream out, String origin) throws IOException {
        String h = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\nCache-Control: no-cache\r\nConnection: close\r\n"
                + cors(origin) + "Access-Control-Expose-Headers: X-Provider-Id, X-Provider-Name\r\n"
                + "X-Provider-Id: deepseek-web\r\nX-Provider-Name: DeepSeek Web\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.UTF_8)); out.flush();
    }

    private void writeWebDelta(OutputStream out, String id, String text, String finish) throws IOException {
        try {
            JSONObject delta = new JSONObject();
            if (!text.isEmpty()) delta.put("content", text);
            JSONObject choice = new JSONObject().put("index", 0).put("delta", delta)
                    .put("finish_reason", finish == null ? JSONObject.NULL : finish);
            JSONObject chunk = new JSONObject().put("id", id).put("object", "chat.completion.chunk")
                    .put("created", System.currentTimeMillis()/1000L).put("model", "deepseek-chat")
                    .put("choices", new JSONArray().put(choice));
            writeSse(out, "data: " + chunk.toString() + "\n\n"); out.flush();
        } catch (org.json.JSONException e) { throw new IOException(e); }
    }

    private void chatInternal(JSONObject input, String origin, OutputStream clientOut, boolean anthropic, boolean high) throws Exception {
        String askedModel = input.optString("model", "auto");
        JSONArray candidates = store.candidates(askedModel);
        int maxAttempts = high ? Math.min(4, candidates.length()) : Math.min(2, candidates.length());
        if (maxAttempts == 0) { writeJson(clientOut, 503, error("No enabled provider has a saved key and matching model"), origin); return; }
        int retrySeconds = 0;
        boolean sawRateLimit = false;
        boolean sawLocalLimit = false;
        String lastFailure = "No provider available";
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            JSONObject provider = candidates.getJSONObject(attempt);
            String id = provider.getString("id");
            int wait = store.reserveRequest(provider);
            if (wait > 0) { store.recordLocalRetry(id, wait); sawLocalLimit = true; retrySeconds = Math.max(retrySeconds, wait); lastFailure = "Local rate cap reached for " + id; continue; }
            String key = store.keyFor(provider);
            if (key == null || key.isEmpty()) continue;
            JSONObject payload = new JSONObject(input.toString());
            payload.remove("gateway_mode");
            payload.put("model", provider.getString("model"));
            payload.put("stream", true);
            payload.put("stream_options", new JSONObject().put("include_usage", true));
            JSONObject runtime = store.runtimeJson();
            int requested = high ? Math.min(input.optInt("max_tokens", runtime.optInt("maxTokens", 4096)), provider.optInt("maxTokens", 8192)) : 512;
            payload.put("max_tokens", Math.max(1, requested));
            Request.Builder builder = new Request.Builder()
                    .url(trimSlash(provider.getString("baseUrl")) + "/chat/completions")
                    .header("Authorization", "Bearer " + key)
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .post(RequestBody.create(payload.toString(), JSON));
            if ("openrouter".equals(id)) {
                builder.header("HTTP-Referer", "https://localhost").header("X-Title", "My DeepSeek Local Gateway");
            }
            Response upstream = null;
            boolean responseStarted = false;
            try {
                upstream = UPSTREAM.newCall(builder.build()).execute();
                store.recordRateHeaders(id, provider.optString("model"), upstream);
                if (!upstream.isSuccessful()) {
                    String message = upstream.body() == null ? "" : upstream.body().string();
                    int code = upstream.code();
                    retrySeconds = Math.max(retrySeconds, retryAfter(upstream.header("retry-after")));
                    if (code == 429) sawRateLimit = true;
                    lastFailure = "Provider " + id + " returned HTTP " + code + ": " + clip(message, 700);
                    if (code == 429 || code >= 500) {
                        if (code == 429 && attempt + 1 < maxAttempts) {
                            int backoff = Math.max(retryAfter(upstream.header("retry-after")), 1 << Math.min(attempt, 5));
                            retrySeconds = Math.max(retrySeconds, backoff);
                            upstream.close();
                            try { Thread.sleep(backoff * 1000L); }
                            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw interrupted; }
                        } else upstream.close();
                        continue;
                    }
                    writeProviderError(clientOut, origin, code, id, lastFailure, retrySeconds); return;
                }
                responseStarted = true;
                writeSseHeaders(clientOut, origin, id, provider.optString("name", id), upstream);
                if (anthropic) relayAnthropicSse(upstream, clientOut, id, provider.optString("model"));
                else relayOpenAiSse(upstream, clientOut, id, provider.optString("model"));
                store.recordLastProvider(id, provider.optString("name", id));
                return;
            } catch (Exception error) {
                // Once SSE headers/chunks are sent, another provider cannot be spliced into that stream.
                if (responseStarted) return;
                lastFailure = "Provider " + id + " connection failed: " + error.getMessage();
                if (upstream != null) upstream.close();
            } finally {
                if (upstream != null) upstream.close();
            }
        }
        int status = (sawRateLimit || sawLocalLimit) ? 429 : 503;
        writeProviderError(clientOut, origin, status, "", lastFailure, retrySeconds);
    }

    private void chatAnthropic(JSONObject request, String origin, OutputStream out) throws Exception {
        JSONObject runtime = store.runtimeJson();
        boolean high = "high".equalsIgnoreCase(runtime.optString("mode", "low"));
        JSONObject openAi = new JSONObject();
        openAi.put("model", request.optString("model", "auto"));
        JSONArray messages = new JSONArray();
        Object system = request.opt("system");
        String systemText = contentText(system);
        if (!systemText.isEmpty()) messages.put(new JSONObject().put("role", "system").put("content", systemText));
        JSONArray source = request.optJSONArray("messages");
        if (source != null) {
            boolean geminiLongContext = high && request.optString("model", "").startsWith("gemini/");
            int perMessageChars = geminiLongContext ? 80_000 : (high ? 24_000 : 6_000);
            int first = high ? Math.max(0, source.length() - 48) : Math.max(0, source.length() - 8);
            for (int i = first; i < source.length(); i++) {
                JSONObject message = source.optJSONObject(i);
                if (message == null) continue;
                String role = message.optString("role", "user");
                if ("latest_reminder".equals(role)) role = "system";
                if (!"user".equals(role) && !"assistant".equals(role) && !"system".equals(role)) continue;
                if (hasUnsupportedContent(message.opt("content"))) {
                    writeJson(out, 501, error("This provider gateway accepts text messages only; image and file blocks are not supported."), origin);
                    return;
                }
                String text = contentText(message.opt("content"));
                if (!text.isEmpty()) messages.put(new JSONObject().put("role", role).put("content", clip(text, perMessageChars)));
            }
        }
        openAi.put("messages", messages);
        openAi.put("stream", true);
        openAi.put("stream_options", new JSONObject().put("include_usage", true));
        openAi.put("max_tokens", high ? runtime.optInt("maxTokens", 4096) : 512);
        if (!high && !LOW_TRAFFIC_GATE.tryAcquire()) {
            store.recordLocalRetry("local", 2);
            writeProviderError(out, origin, 429, "", "Low traffic mode allows one request at a time", 2);
            return;
        }
        try { chatInternal(openAi, origin, out, true, high); }
        finally { if (!high) LOW_TRAFFIC_GATE.release(); }
    }

    private static boolean hasUnsupportedContent(Object value) {
        if (!(value instanceof JSONArray)) return false;
        JSONArray blocks = (JSONArray) value;
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block != null && ("image".equals(block.optString("type")) || "document".equals(block.optString("type")) || "file".equals(block.optString("type")))) return true;
        }
        return false;
    }

    private static String contentText(Object value) {
        if (value == null || value == JSONObject.NULL) return "";
        if (value instanceof String) return (String) value;
        if (value instanceof JSONArray) {
            JSONArray blocks = (JSONArray) value;
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < blocks.length(); i++) {
                JSONObject block = blocks.optJSONObject(i);
                if (block != null && "text".equals(block.optString("type"))) {
                    if (text.length() > 0) text.append('\n');
                    text.append(block.optString("text", ""));
                }
            }
            return text.toString();
        }
        return "";
    }

    private void relayOpenAiSse(Response response, OutputStream out, String providerId, String model) throws IOException {
        if (response.body() == null) { writeSse(out, "data: [DONE]\n\n"); return; }
        okio.BufferedSource source = response.body().source();
        while (!source.exhausted()) {
            String line = source.readUtf8Line();
            if (line == null) break;
            writeSse(out, line + "\n");
            if (line.isEmpty()) out.flush();
            if (line.startsWith("data:")) recordUsageLine(line.substring(5).trim(), providerId, model);
        }
        out.flush();
    }

    private void relayAnthropicSse(Response response, OutputStream out, String providerId, String model) throws IOException, JSONException {
        String messageId = UUID.randomUUID().toString().replace("-", "");
        emitAnthropic(out, "message_start", new JSONObject().put("type", "message_start").put("message",
                new JSONObject().put("id", "msg_" + messageId).put("type", "message").put("role", "assistant")
                        .put("model", model).put("content", new JSONArray()).put("stop_reason", JSONObject.NULL)
                        .put("stop_sequence", JSONObject.NULL).put("usage", new JSONObject().put("input_tokens", 0).put("output_tokens", 0))));
        boolean textStarted = false, thinkingStarted = false;
        int textIndex = -1, thinkingIndex = -1, nextIndex = 0;
        int prompt = 0, completion = 0, total = 0;
        String finishReason = "stop";
        if (response.body() != null) {
            okio.BufferedSource source = response.body().source();
            while (!source.exhausted()) {
                String line = source.readUtf8Line();
                if (line == null || !line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if ("[DONE]".equals(data)) break;
                try {
                    JSONObject chunk = new JSONObject(data);
                    JSONObject usage = chunk.optJSONObject("usage");
                    if (usage != null) {
                        prompt = usage.optInt("prompt_tokens", usage.optInt("input_tokens", prompt));
                        completion = usage.optInt("completion_tokens", usage.optInt("output_tokens", completion));
                        total = usage.optInt("total_tokens", prompt + completion);
                        if (total <= 0) total = prompt + completion;
                        store.recordTokens(providerId, model, prompt, completion, total);
                    }
                    JSONArray choices = chunk.optJSONArray("choices");
                    if (choices == null || choices.length() == 0) continue;
                    JSONObject choice = choices.optJSONObject(0);
                    if (choice == null) continue;
                    String reason = choice.optString("finish_reason", "");
                    if (!reason.isEmpty() && !"null".equals(reason)) finishReason = reason;
                    JSONObject delta = choice.optJSONObject("delta");
                    if (delta == null) continue;
                    String thought = delta.optString("reasoning_content", "");
                    if (!thought.isEmpty()) {
                        if (!thinkingStarted) {
                            thinkingStarted = true; thinkingIndex = nextIndex++;
                            emitAnthropic(out, "content_block_start", new JSONObject().put("type", "content_block_start").put("index", thinkingIndex).put("content_block", new JSONObject().put("type", "thinking").put("thinking", "").put("signature", "")));
                        }
                        emitAnthropic(out, "content_block_delta", new JSONObject().put("type", "content_block_delta").put("index", thinkingIndex).put("delta", new JSONObject().put("type", "thinking_delta").put("thinking", thought)));
                    }
                    String text = delta.optString("content", "");
                    if (!text.isEmpty()) {
                        if (!textStarted) {
                            textStarted = true; textIndex = nextIndex++;
                            emitAnthropic(out, "content_block_start", new JSONObject().put("type", "content_block_start").put("index", textIndex).put("content_block", new JSONObject().put("type", "text").put("text", "")));
                        }
                        emitAnthropic(out, "content_block_delta", new JSONObject().put("type", "content_block_delta").put("index", textIndex).put("delta", new JSONObject().put("type", "text_delta").put("text", text)));
                    }
                } catch (JSONException ignored) { }
            }
        }
        if (thinkingStarted) emitAnthropic(out, "content_block_stop", new JSONObject().put("type", "content_block_stop").put("index", thinkingIndex));
        if (textStarted) emitAnthropic(out, "content_block_stop", new JSONObject().put("type", "content_block_stop").put("index", textIndex));
        String stop = "length".equals(finishReason) ? "max_tokens" : ("content_filter".equals(finishReason) ? "refusal" : "end_turn");
        emitAnthropic(out, "message_delta", new JSONObject().put("type", "message_delta")
                .put("delta", new JSONObject().put("stop_reason", stop).put("stop_sequence", JSONObject.NULL))
                .put("usage", new JSONObject().put("input_tokens", prompt).put("output_tokens", completion)));
        emitAnthropic(out, "message_stop", new JSONObject().put("type", "message_stop"));
    }

    private void recordUsageLine(String data, String providerId, String model) {
        if (data == null || data.isEmpty() || "[DONE]".equals(data)) return;
        try {
            JSONObject chunk = new JSONObject(data); JSONObject usage = chunk.optJSONObject("usage");
            if (usage != null) store.recordTokens(providerId, model,
                    usage.optInt("prompt_tokens", usage.optInt("input_tokens", 0)),
                    usage.optInt("completion_tokens", usage.optInt("output_tokens", 0)),
                    usage.optInt("total_tokens", 0));
        } catch (JSONException ignored) { }
    }

    private void emitAnthropic(OutputStream out, String event, JSONObject data) throws IOException {
        writeSse(out, "event: " + event + "\ndata: " + data.toString() + "\n\n");
        out.flush();
    }

    private void writeProviderError(OutputStream out, String origin, int status, String provider, String message, int retrySeconds) throws IOException {
        JSONObject err = error(message);
        try { if (!provider.isEmpty()) err.put("provider", provider); if (retrySeconds > 0) err.put("retry_after_seconds", retrySeconds); } catch (Exception ignored) { }
        byte[] bytes = err.toString().getBytes(StandardCharsets.UTF_8);
        String cors = cors(origin);
        String headers = "HTTP/1.1 " + status + " " + reason(status) + "\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\n" + cors + "Access-Control-Expose-Headers: Retry-After, X-Provider-Id, X-Provider-Name\r\n" + (retrySeconds > 0 ? "Retry-After: " + retrySeconds + "\r\n" : "") + "\r\n";
        out.write(headers.getBytes(StandardCharsets.UTF_8)); out.write(bytes); out.flush();
    }

    private void writeSseHeaders(OutputStream out, String origin, String id, String name, Response response) throws IOException {
        StringBuilder h = new StringBuilder("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\nCache-Control: no-cache\r\nConnection: close\r\n");
        h.append(cors(origin)).append("Access-Control-Expose-Headers: X-Provider-Id, X-Provider-Name, X-RateLimit-Remaining-Requests, X-RateLimit-Remaining-Tokens, X-RateLimit-Limit-Requests, X-RateLimit-Limit-Tokens, Retry-After\r\n");
        h.append("X-Provider-Id: ").append(safeHeader(id)).append("\r\nX-Provider-Name: ").append(safeHeader(name)).append("\r\n");
        copyHeader(response, h, "x-ratelimit-remaining-requests", "X-RateLimit-Remaining-Requests");
        copyHeader(response, h, "x-ratelimit-remaining-tokens", "X-RateLimit-Remaining-Tokens");
        copyHeader(response, h, "x-ratelimit-limit-requests", "X-RateLimit-Limit-Requests");
        copyHeader(response, h, "x-ratelimit-limit-tokens", "X-RateLimit-Limit-Tokens");
        copyHeader(response, h, "retry-after", "Retry-After");
        h.append("\r\n"); out.write(h.toString().getBytes(StandardCharsets.UTF_8)); out.flush();
    }

    private static void copyHeader(Response r, StringBuilder b, String from, String to) {
        String value = r.header(from); if (value != null) b.append(to).append(": ").append(safeHeader(value)).append("\r\n");
    }

    private static void writeSse(OutputStream out, String s) throws IOException { out.write(s.getBytes(StandardCharsets.UTF_8)); }

    private void writeOptions(OutputStream out, String origin) throws IOException {
        String h = "HTTP/1.1 204 No Content\r\n" + cors(origin) + "Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\nAccess-Control-Allow-Headers: authorization, content-type, accept, x-api-key, anthropic-version, anthropic-beta, x-requested-with\r\nAccess-Control-Max-Age: 600\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.UTF_8)); out.flush();
    }

    private void writeJson(OutputStream out, int status, JSONObject json, String origin) throws IOException {
        byte[] bytes = json.toString().getBytes(StandardCharsets.UTF_8);
        String h = "HTTP/1.1 " + status + " " + reason(status) + "\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\n" + cors(origin) + "\r\n";
        out.write(h.getBytes(StandardCharsets.UTF_8)); out.write(bytes); out.flush();
    }

    private void writeJson(OutputStream out, int status, JSONArray json, String origin) throws IOException {
        byte[] bytes = json.toString().getBytes(StandardCharsets.UTF_8);
        String h = "HTTP/1.1 " + status + " " + reason(status) + "\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\n" + cors(origin) + "\r\n";
        out.write(h.getBytes(StandardCharsets.UTF_8)); out.write(bytes); out.flush();
    }

    private static boolean isAllowedOrigin(String origin) {
        return "https://localhost".equals(origin) || "http://localhost".equals(origin) || "capacitor://localhost".equals(origin);
    }

    private static String cors(String origin) {
        String allowed = isAllowedOrigin(origin) ? origin : "https://localhost";
        return "Access-Control-Allow-Origin: " + allowed + "\r\nVary: Origin\r\n";
    }

    private static JSONObject error(String message) {
        JSONObject e = new JSONObject();
        try { e.put("error", new JSONObject().put("message", message == null ? "Gateway error" : message).put("type", "gateway_error")); }
        catch (Exception ignored) { }
        return e;
    }

    private static String reason(int status) {
        switch (status) { case 200: return "OK"; case 204: return "No Content"; case 400: return "Bad Request"; case 401: return "Unauthorized"; case 404: return "Not Found"; case 413: return "Payload Too Large"; case 429: return "Too Many Requests"; default: return status >= 500 ? "Gateway Error" : "Error"; }
    }

    private static String readLine(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); int c;
        while ((c = in.read()) != -1) { if (c == '\n') break; if (c != '\r') b.write(c); if (b.size() > 16_384) throw new IOException("HTTP line too long"); }
        if (c == -1 && b.size() == 0) return null;
        return b.toString("UTF-8");
    }
    private static byte[] readChunked(BufferedInputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            if (sizeLine == null) throw new IOException("Unexpected end of chunked request");
            int semicolon = sizeLine.indexOf(';');
            String sizeText = (semicolon >= 0 ? sizeLine.substring(0, semicolon) : sizeLine).trim();
            int size;
            try { size = Integer.parseInt(sizeText, 16); }
            catch (NumberFormatException e) { throw new IOException("Invalid chunk size", e); }
            if (size < 0 || out.size() + size > maxBytes) throw new IOException("Request body too large");
            if (size == 0) {
                while (true) { String trailer = readLine(in); if (trailer == null || trailer.isEmpty()) break; }
                break;
            }
            out.write(readExact(in, size));
            int cr = in.read(), lf = in.read();
            if (cr != '\r' || lf != '\n') throw new IOException("Invalid chunk terminator");
        }
        return out.toByteArray();
    }

    private static byte[] readExact(BufferedInputStream in, int len) throws IOException {
        byte[] result = new byte[len]; int offset = 0;
        while (offset < len) { int n = in.read(result, offset, len - offset); if (n < 0) throw new IOException("Unexpected end of request body"); offset += n; }
        return result;
    }
    private static String trimSlash(String s) { while (s.endsWith("/")) s = s.substring(0, s.length() - 1); return s; }
    private static String safeHeader(String s) { return s == null ? "" : s.replace("\r", "").replace("\n", "").trim(); }
    private static String clip(String s, int max) { if (s == null) return ""; return s.length() > max ? s.substring(0, max) : s; }
    private static int retryAfter(String v) {
        if (v == null) return 0;
        try { return Math.max(0, Integer.parseInt(v.trim())); }
        catch (Exception ignored) {
            try { return (int) Math.max(0, ZonedDateTime.parse(v.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() - Instant.now().getEpochSecond()); }
            catch (Exception ignoredDate) { return 0; }
        }
    }

    public static boolean isRunning() { return RUNNING.get(); }

    public static JSONObject testProvider(Context context, String providerId) throws Exception {
        GatewayStore store = new GatewayStore(context);
        JSONObject provider = store.getProvider(providerId);
        if (provider == null) throw new IllegalArgumentException("Unknown provider: " + providerId);
        if (GatewayStore.isDeepSeekWebHost(provider.optString("baseUrl",""))) throw new SecurityException("DeepSeek Web is manual-only; gateway probes are disabled.");
        String key = store.keyFor(provider);
        if (key == null || key.isEmpty()) throw new IllegalStateException("Save a provider key first");
        Request request = new Request.Builder().url(trimSlash(provider.getString("baseUrl")) + "/models")
                .header("Authorization", "Bearer " + key).get().build();
        try (Response response = UPSTREAM.newCall(request).execute()) {
            JSONObject result = new JSONObject().put("status", response.code()).put("ok", response.isSuccessful());
            JSONObject headers = new JSONObject();
            for (String name : new String[]{"x-ratelimit-remaining-requests", "x-ratelimit-remaining-tokens", "x-ratelimit-limit-requests", "x-ratelimit-limit-tokens", "retry-after"}) {
                String value = response.header(name); if (value != null) headers.put(name, value);
            }
            result.put("headers", headers);
            String text = response.body() == null ? "" : response.body().string();
            if (response.isSuccessful()) {
                JSONObject body = new JSONObject(text); JSONArray data = body.optJSONArray("data");
                JSONArray models = new JSONArray();
                if (data != null) for (int i = 0; i < data.length(); i++) { JSONObject m = data.optJSONObject(i); if (m != null) models.put(m.optString("id")); }
                result.put("models", models);
            } else result.put("message", clip(text, 500));
            return result;
        }
    }

}
