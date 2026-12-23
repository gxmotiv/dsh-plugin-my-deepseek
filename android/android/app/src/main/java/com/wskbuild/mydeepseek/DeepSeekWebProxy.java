package com.wskbuild.mydeepseek;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;
import android.webkit.WebResourceResponse;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSource;

final class DeepSeekWebProxy {
    private static final String UPSTREAM = "https://chat.deepseek.com";
    private static final Pattern ABSOLUTE = Pattern.compile("(?i)(https?:)?//([a-z0-9.-]+)(:[0-9]+)?(/[^\\s\"'<>)]*)?");
    private final Context context;
    private final OkHttpClient client;
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private volatile ServerSocket server;
    private volatile String secret;
    private volatile String baseUrl;
    private volatile boolean running;

    DeepSeekWebProxy(Context context) {
        this.context = context.getApplicationContext();
        client = new OkHttpClient.Builder()
                .cookieJar(new EncryptedDeepSeekCookieJar(context))
                .followRedirects(false).followSslRedirects(false)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(true).build();
    }

    synchronized String start() throws Exception {
        if (running && server != null && !server.isClosed()) return baseUrl;
        secret = UUID.randomUUID().toString().replace("-", "");
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        SharedPreferences ports = context.getSharedPreferences("deepseek_web_proxy", Context.MODE_PRIVATE);
        int savedPort = ports.getInt("port", 0);
        try {
            server = savedPort > 0 ? new ServerSocket(savedPort, 64, loopback) : new ServerSocket(0, 64, loopback);
        } catch (java.net.BindException busy) {
            server = new ServerSocket(0, 64, loopback);
        }
        ports.edit().putInt("port", server.getLocalPort()).apply();
        baseUrl = "http://127.0.0.1:" + server.getLocalPort() + "/" + secret + "/";
        running = true;
        workers.execute(() -> {
            while (running) {
                try {
                    final Socket socket = server.accept();
                    workers.execute(() -> handle(socket));
                } catch (Exception e) {
                    if (running) android.util.Log.w("DeepSeekWebProxy", "accept failed", e);
                }
            }
        });
        return baseUrl;
    }

    boolean isProxyUrl(String value) {
        String base = baseUrl;
        return base != null && value != null && value.startsWith(base.substring(0, base.indexOf("/", 7) + 1));
    }

    String baseUrl() { return baseUrl; }

    String proxyUrl(String absolute) {
        try {
            Uri u = Uri.parse(absolute);
            String host = u.getHost();
            if (host == null || !("http".equalsIgnoreCase(u.getScheme()) || "https".equalsIgnoreCase(u.getScheme()))) return baseUrl;
            String encoded = Base64.encodeToString(host.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            String path = u.getEncodedPath();
            if (path == null || path.isEmpty()) path = "/";
            return baseUrl + "_p/" + encoded + path + (u.getEncodedQuery() == null ? "" : "?" + u.getEncodedQuery());
        } catch (Exception e) { return baseUrl; }
    }

    private void handle(Socket socket) {
        try (Socket s = socket;
             BufferedInputStream in = new BufferedInputStream(s.getInputStream());
             BufferedOutputStream out = new BufferedOutputStream(s.getOutputStream())) {
            s.setSoTimeout(60000);
            String first = line(in);
            if (first == null) return;
            String[] requestLine = first.split(" ");
            if (requestLine.length < 2) return;
            String method = requestLine[0].toUpperCase(Locale.ROOT);
            String target = requestLine[1];
            java.util.LinkedHashMap<String,String> headers = new java.util.LinkedHashMap<>();
            String h;
            while ((h = line(in)) != null && !h.isEmpty()) {
                int colon = h.indexOf(':');
                if (colon > 0) headers.put(h.substring(0, colon).trim().toLowerCase(Locale.ROOT), h.substring(colon + 1).trim());
            }
            int length = 0;
            try { length = Integer.parseInt(headers.getOrDefault("content-length", "0")); } catch (Exception ignored) { }
            if (length < 0 || length > 20 * 1024 * 1024) { writeError(out, 413, "Request too large"); return; }
            byte[] body = readBytes(in, length);
            String path = target.startsWith("http://") || target.startsWith("https://") ? Uri.parse(target).getEncodedPath() : target;
            if (path == null) path = "/";
            String host = "chat.deepseek.com";
            String upstreamPath = path;
            String prefix = "/" + secret;
            String tail = path.startsWith(prefix) ? path.substring(prefix.length()) : path;
            if (tail.startsWith("/_p/")) {
                int slash = tail.indexOf('/', 4);
                String encodedHost = slash < 0 ? tail.substring(4) : tail.substring(4, slash);
                host = new String(Base64.decode(encodedHost, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING), StandardCharsets.UTF_8);
                upstreamPath = slash < 0 ? "/" : tail.substring(slash);
                if (!host.matches("[A-Za-z0-9.-]{1,253}") || host.startsWith(".") || host.endsWith(".")) {
                    writeError(out, 400, "Invalid upstream host"); return;
                }
            } else {
                upstreamPath = tail.isEmpty() || "/".equals(tail) ? "/" : tail;
            }
            String query = "";
            int q = upstreamPath.indexOf('?');
            if (q >= 0) { query = upstreamPath.substring(q); upstreamPath = upstreamPath.substring(0, q); }
            StringBuilder targetUrl = new StringBuilder("https://").append(host).append(upstreamPath).append(query);
            Request.Builder rb = new Request.Builder().url(targetUrl.toString());
            for (String key : headers.keySet()) {
                if (key.equals("host") || key.equals("connection") || key.equals("content-length") ||
                        key.equals("cookie") || key.equals("accept-encoding") || key.equals("origin") ||
                        key.equals("referer") || key.startsWith("sec-fetch-")) continue;
                rb.header(key, headers.get(key));
            }
            if (headers.containsKey("origin")) rb.header("Origin", UPSTREAM);
            if (headers.containsKey("referer")) rb.header("Referer", UPSTREAM + "/");
            if (!method.equals("GET") && !method.equals("HEAD") && !method.equals("OPTIONS")) {
                MediaType mt = MediaType.parse(headers.getOrDefault("content-type", "application/octet-stream"));
                rb.method(method, RequestBody.create(body, mt));
            } else rb.method(method, null);

            try (Response response = client.newCall(rb.build()).execute()) {
                int code = response.code();
                ResponseBody responseBody = response.body();
                String type = response.header("Content-Type", "application/octet-stream");
                boolean text = type.contains("text/") || type.contains("javascript") || type.contains("json") ||
                        type.contains("xml") || type.contains("svg");
                boolean stream = type.toLowerCase(Locale.ROOT).contains("text/event-stream");
                ByteArrayOutputStream bytes = null;
                if (responseBody != null && text && !stream) {
                    bytes = new ByteArrayOutputStream();
                    InputStream page = responseBody.byteStream();
                    byte[] pageBuffer = new byte[16384];
                    int pageRead;
                    while ((pageRead = page.read(pageBuffer)) != -1) bytes.write(pageBuffer, 0, pageRead);
                }
                StringBuilder head = new StringBuilder("HTTP/1.1 ").append(code).append(' ')
                        .append(response.message()).append("\r\n");
                head.append("Content-Type: ").append(type).append("\r\n");
                for (String name : response.headers().names()) {
                    String lower = name.toLowerCase(Locale.ROOT);
                    if (lower.equals("content-type") || lower.equals("content-length") || lower.equals("transfer-encoding") ||
                            lower.equals("connection") || lower.equals("set-cookie") || lower.equals("x-frame-options")) continue;
                    if (lower.equals("content-security-policy") || lower.equals("content-security-policy-report-only")) {
                        String policy = response.header(name);
                        String cleaned = cleanCsp(policy);
                        head.append(name).append(": ").append(cleaned).append("\r\n");
                    } else if (lower.equals("location")) {
                        head.append("Location: ").append(rewriteUrl(response.header(name))).append("\r\n");
                    } else head.append(name).append(": ").append(response.header(name)).append("\r\n");
                }
                head.append("Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n");
                out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
                if (!method.equals("HEAD") && code != 204 && code != 304 && responseBody != null) {
                    if (bytes != null) {
                        String content = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
                        byte[] rewritten = rewriteBody(content).getBytes(StandardCharsets.UTF_8);
                        chunk(out, rewritten);
                    } else {
                        InputStream streamIn = responseBody.byteStream();
                        byte[] buffer = new byte[8192];
                        int n;
                        while ((n = streamIn.read(buffer)) != -1) {
                            byte[] part = new byte[n];
                            System.arraycopy(buffer, 0, part, 0, n);
                            chunk(out, part);
                        }
                    }
                }
                out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
        } catch (Exception e) {
            android.util.Log.w("DeepSeekWebProxy", "proxy request failed: " + e.getClass().getSimpleName());
        }
    }


    WebResourceResponse interceptResource(String absoluteUrl, String method, Map<String,String> incoming) {
        try {
            if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method) && !"OPTIONS".equalsIgnoreCase(method))
                return new WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
                        java.util.Collections.singletonMap("Cache-Control", "no-store"),
                        new java.io.ByteArrayInputStream("External POST must use the rewritten proxy URL".getBytes(StandardCharsets.UTF_8)));
            Uri uri = Uri.parse(absoluteUrl);
            String host = uri.getHost();
            if (host == null) return null;
            String path = uri.getEncodedPath();
            if (path == null || path.isEmpty()) path = "/";
            String target = "https://" + host + path +
                    (uri.getEncodedQuery() == null ? "" : "?" + uri.getEncodedQuery());
            Request.Builder rb = new Request.Builder().url(target).method(method.toUpperCase(Locale.ROOT), null);
            for (Map.Entry<String,String> entry : incoming.entrySet()) {
                String key = entry.getKey().toLowerCase(Locale.ROOT);
                if (key.equals("host") || key.equals("cookie") || key.equals("origin") ||
                        key.equals("referer") || key.equals("accept-encoding") || key.startsWith("sec-fetch-")) continue;
                rb.header(entry.getKey(), entry.getValue());
            }
            rb.header("Origin", UPSTREAM);
            rb.header("Referer", UPSTREAM + "/");
            try (Response response = client.newCall(rb.build()).execute()) {
                ResponseBody body = response.body();
                String contentType = response.header("Content-Type", "application/octet-stream");
                MediaType parsed = MediaType.parse(contentType);
                String mime = parsed == null ? "application/octet-stream" : parsed.type() + "/" + parsed.subtype();
                String charset = parsed == null || parsed.charset() == null ? "UTF-8" : parsed.charset().name();
                LinkedHashMap<String,String> outHeaders = new LinkedHashMap<>();
                String localOrigin = baseUrl.substring(0, baseUrl.indexOf("/", 7));
                outHeaders.put("Access-Control-Allow-Origin", localOrigin);
                outHeaders.put("Access-Control-Allow-Credentials", "true");
                outHeaders.put("Vary", "Origin");
                for (String name : response.headers().names()) {
                    String lower = name.toLowerCase(Locale.ROOT);
                    if (lower.equals("x-frame-options") || lower.equals("set-cookie") ||
                            lower.equals("access-control-allow-origin") || lower.equals("access-control-allow-credentials") ||
                            lower.equals("vary") || lower.equals("content-length") || lower.equals("content-encoding") ||
                            lower.equals("transfer-encoding")) continue;
                    if (lower.equals("content-security-policy") || lower.equals("content-security-policy-report-only"))
                        outHeaders.put(name, cleanCsp(response.header(name)));
                    else if (lower.equals("location")) outHeaders.put(name, rewriteUrl(response.header(name)));
                    else outHeaders.put(name, response.header(name));
                }
                if (body == null) return new WebResourceResponse(mime, charset, response.code(), response.message(), outHeaders,
                        new java.io.ByteArrayInputStream(new byte[0]));
                boolean text = contentType.contains("text/") || contentType.contains("javascript") ||
                        contentType.contains("json") || contentType.contains("xml") || contentType.contains("svg");
                byte[] raw = body.bytes();
                byte[] output = text ? rewriteBody(new String(raw, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8) : raw;
                return new WebResourceResponse(mime, charset, response.code(), response.message(), outHeaders,
                        new java.io.ByteArrayInputStream(output));
            }
        } catch (Exception e) {
            byte[] error = ("DeepSeek proxy error: " + e.getClass().getSimpleName()).getBytes(StandardCharsets.UTF_8);
            return new WebResourceResponse("text/plain", "UTF-8", 502, "Proxy error",
                    java.util.Collections.singletonMap("Cache-Control", "no-store"),
                    new java.io.ByteArrayInputStream(error));
        }
    }

    private String rewriteBody(String input) {
        Matcher m = ABSOLUTE.matcher(input);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String host = m.group(2);
            String path = m.group(4) == null ? "/" : m.group(4);
            String encoded = Base64.encodeToString(host.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            m.appendReplacement(out, Matcher.quoteReplacement(baseUrl + "_p/" + encoded + path));
        }
        m.appendTail(out);
        return out.toString();
    }

    private String rewriteUrl(String value) {
        if (value == null) return "";
        if (value.startsWith("/")) return baseUrl + value.substring(1);
        if (!value.matches("(?i)^https?://.*")) value = UPSTREAM + "/" + value;
        return proxyUrl(value);
    }

    private String cleanCsp(String policy) {
        if (policy == null) return "";
        String cleaned = policy.replaceAll("(?i)(^|;)\\s*frame-ancestors\\s+[^;]*", "");
        String localOrigin = baseUrl.substring(0, baseUrl.indexOf("/", 7));
        return cleaned.replaceAll("(?i)https?://[^\\s;]+", Matcher.quoteReplacement(localOrigin));
    }

    private static String line(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int previous = -1, c;
        while ((c = in.read()) != -1) {
            if (previous == 13 && c == 10) break;
            if (previous != -1) out.write(previous);
            previous = c;
        }
        if (c == -1 && out.size() == 0 && previous == -1) return null;
        if (previous != -1 && previous != 13) out.write(previous);
        return out.toString("ISO-8859-1");
    }

    private static byte[] readBytes(InputStream in, int length) throws Exception {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int n = in.read(data, offset, length - offset);
            if (n < 0) throw new java.io.EOFException();
            offset += n;
        }
        return data;
    }

    private static void chunk(OutputStream out, byte[] data) throws Exception {
        if (data.length == 0) return;
        out.write((Integer.toHexString(data.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(data);
        out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static void writeError(OutputStream out, int status, String message) throws Exception {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + status + " Error\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " +
                body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        server = null;
        baseUrl = null;
    }
}