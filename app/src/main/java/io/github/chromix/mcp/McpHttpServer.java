package io.github.chromix.mcp;


import io.github.chromix.core.ReloadWorkers;
import android.os.Handler;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Network MCP transport exposing Streamable HTTP ({@code /mcp}) and legacy SSE
 * ({@code /sse} + {@code /messages}) over loopback by default, or LAN ({@code 0.0.0.0})
 * when explicitly enabled by the user.
 */
final class McpHttpServer implements Closeable {
    static final int DEFAULT_PORT = 18766;
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final int MAX_HEADER_LINE_BYTES = 16 * 1024;
    private static final int MAX_HEADERS = 64;
    private static final int MAX_SSE_SESSIONS = 4;
    private static final int MAX_HTTP_SESSIONS = 32;
    private static final long HTTP_SESSION_TTL_MS = 30L * 60L * 1000L;
    private static final long DISPATCH_TIMEOUT_SECONDS = 30L;

    private final Handler main;
    private final ScriptMcpServer.Dispatch dispatch;
    private final String token;
    private final boolean lanEnabled;
    private final Runnable onChanged;
    private final ServerSocket listener;
    private final int port;
    private final String bindHost;
    private final ExecutorService workers = Executors.newCachedThreadPool(ReloadWorkers.named("chromix-mcp-http-worker"));
    private final Map<String, SseSession> sseSessions = new LinkedHashMap<>();
    private final Map<String, Long> httpSessions = new LinkedHashMap<>(16, 0.75f, true);
    private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();
    private final Thread acceptThread;
    private volatile boolean closed;

    McpHttpServer(
            Handler main,
            ScriptMcpServer.Dispatch dispatch,
            String token,
            boolean lanEnabled,
            Runnable onChanged) throws IOException {
        this(main, dispatch, token, lanEnabled, DEFAULT_PORT, onChanged);
    }

    McpHttpServer(
            Handler main,
            ScriptMcpServer.Dispatch dispatch,
            String token,
            boolean lanEnabled,
            int preferredPort,
            Runnable onChanged) throws IOException {
        this.main = main;
        this.dispatch = dispatch;
        this.token = token;
        this.lanEnabled = lanEnabled;
        this.onChanged = onChanged;
        this.bindHost = lanEnabled ? "0.0.0.0" : "127.0.0.1";
        this.listener = bind(bindHost, preferredPort);
        this.port = listener.getLocalPort();
        this.acceptThread = ReloadWorkers.thread(this::acceptLoop, "chromix-mcp-http");
        this.acceptThread.setDaemon(true);
        this.acceptThread.start();
    }

    private static ServerSocket bind(String host, int preferredPort) throws IOException {
        InetAddress addr = InetAddress.getByName(host);
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new java.net.InetSocketAddress(addr, preferredPort), 16);
            return ss;
        } catch (IOException firstFailure) {
            if (preferredPort == 0) throw firstFailure;
            ServerSocket fallback = new ServerSocket();
            fallback.setReuseAddress(true);
            fallback.bind(new java.net.InetSocketAddress(addr, 0), 16);
            return fallback;
        }
    }

    boolean running() { return !closed; }
    boolean lanEnabled() { return lanEnabled; }
    int port() { return port; }
    String bindHost() { return bindHost; }
    int clientCount() {
        int sseCount;
        synchronized (sseSessions) { sseCount = sseSessions.size(); }
        int httpCount;
        synchronized (httpSessions) {
            pruneHttpSessions(System.currentTimeMillis());
            httpCount = httpSessions.size();
        }
        return sseCount + httpCount;
    }

    private void pruneHttpSessions(long now) {
        httpSessions.entrySet().removeIf(entry -> now - entry.getValue() > HTTP_SESSION_TTL_MS);
        while (httpSessions.size() > MAX_HTTP_SESSIONS) {
            String oldest = httpSessions.keySet().iterator().next();
            httpSessions.remove(oldest);
        }
    }

    private boolean touchHttpSession(String sid) {
        long now = System.currentTimeMillis();
        synchronized (httpSessions) {
            pruneHttpSessions(now);
            boolean added = httpSessions.put(sid, now) == null;
            if (httpSessions.size() > MAX_HTTP_SESSIONS) {
                String oldest = httpSessions.keySet().iterator().next();
                httpSessions.remove(oldest);
            }
            return added;
        }
    }

    private boolean removeHttpSession(String sid) {
        synchronized (httpSessions) { return httpSessions.remove(sid) != null; }
    }

    String displayHost() {
        return lanEnabled ? detectLanIpv4() : "127.0.0.1";
    }

    String endpointUrl() {
        return "http://" + displayHost() + ":" + port + "/mcp";
    }

    String sseEndpointUrl() {
        return "http://" + displayHost() + ":" + port + "/sse";
    }

    String urlWithToken() {
        return endpointUrl() + "?token=" + token;
    }

    String configJson() {
        return configJsonWithToken(token);
    }

    String configJsonPreview(String tokenPreview) {
        return configJsonWithToken(tokenPreview);
    }

    private String configJsonWithToken(String displayToken) {
        JSONObject headers = new JSONObject();
        JSONObject server = new JSONObject();
        JSONObject servers = new JSONObject();
        JSONObject root = new JSONObject();
        try {
            headers.put("Authorization", "Bearer " + displayToken);
            server.put("type", "http");
            server.put("url", endpointUrl());
            server.put("headers", headers);
            servers.put("chromix", server);
            root.put("mcpServers", servers);
            return root.toString(2).replace("\\/", "/");
        } catch (Exception ignored) {
            return "{}";
        }
    }

    String previewText(String tokenPreview) {
        String mode = lanEnabled
                ? "局域网监听 0.0.0.0:" + port + " (Wi-Fi)"
                : "仅本机监听 127.0.0.1:" + port + " (需 adb forward)";
        return mode
                + "\nStreamable HTTP: " + endpointUrl()
                + "\nLegacy SSE:      " + sseEndpointUrl()
                + "\nBearer Token:    " + tokenPreview;
    }

    static String detectLanIpv4() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return "127.0.0.1";
            String fallback = null;
            for (NetworkInterface nif : Collections.list(ifaces)) {
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) continue;
                String name = nif.getName() == null ? "" : nif.getName().toLowerCase(Locale.ROOT);
                if (name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("rmnet")) continue;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) continue;
                    if (addr.isSiteLocalAddress()) {
                        if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("eth")) {
                            return addr.getHostAddress();
                        }
                        if (fallback == null) fallback = addr.getHostAddress();
                    }
                }
            }
            if (fallback != null) return fallback;
        } catch (Throwable ignored) {
        }
        return "127.0.0.1";
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                Socket client = listener.accept();
                if (closed) {
                    closeQuietly(client);
                    break;
                }
                client.setTcpNoDelay(true);
                activeSockets.add(client);
                workers.execute(() -> handleConnection(client));
            } catch (IOException e) {
                if (!closed) {
                    notifyChanged();
                }
                break;
            }
        }
    }

    private void handleConnection(Socket socket) {
        boolean keepOpen = false;
        try {
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            while (!closed) {
                socket.setSoTimeout(30_000);
                HttpRequest req;
                try {
                    req = readHttpRequest(in);
                } catch (EOFException eof) {
                    break;
                }
                if (req == null) break;

                // Block browser-initiated CSRF/DNS-rebinding requests regardless of token.
                String origin = req.headers.get("origin");
                if (origin != null && !origin.isEmpty()) {
                    writeJson(out, 403, "Forbidden", errorJson("Origin header is not allowed"), null);
                    break;
                }

                if ("GET".equals(req.method) && "/health".equals(req.path)) {
                    JSONObject health = new JSONObject()
                            .put("ok", true)
                            .put("lan", lanEnabled)
                            .put("port", port);
                    writeJson(out, 200, "OK", health.toString(), null);
                    if (req.closeAfterResponse()) break;
                    continue;
                }

                String queryToken = req.query.get("token");
                if (!isAuthorized(req.headers.get("authorization"), queryToken)) {
                    Map<String, String> headers = Collections.singletonMap("WWW-Authenticate", "Bearer");
                    writeJson(out, 401, "Unauthorized", errorJson("Invalid or missing MCP token"), headers);
                    break;
                }

                if ("/mcp".equals(req.path)) {
                    if ("POST".equals(req.method)) {
                        handleStreamablePost(req, out);
                    } else if ("GET".equals(req.method)) {
                        String accept = req.headers.get("accept");
                        if (accept != null && accept.toLowerCase(Locale.ROOT).contains("text/event-stream")) {
                            openPassiveStream(socket, req, out);
                            keepOpen = true;
                            return;
                        }
                        writeJson(out, 405, "Method Not Allowed",
                                errorJson("Use POST /mcp or GET /mcp with Accept: text/event-stream"),
                                Collections.singletonMap("Allow", "POST, GET, DELETE"));
                    } else if ("DELETE".equals(req.method)) {
                        String sid = req.headers.get("mcp-session-id");
                        if (sid != null && !sid.isEmpty() && removeHttpSession(sid)) {
                            notifyChanged();
                        }
                        writeEmpty(out, 204, "No Content", null);
                    } else {
                        writeJson(out, 405, "Method Not Allowed", errorJson("Method not allowed"),
                                Collections.singletonMap("Allow", "POST, GET, DELETE"));
                    }
                } else if ("/sse".equals(req.path) && "GET".equals(req.method)) {
                    openLegacySse(socket, out, queryToken != null);
                    keepOpen = true;
                    return;
                } else if ("/messages".equals(req.path) && "POST".equals(req.method)) {
                    handleLegacyMessagePost(req, out);
                } else {
                    writeJson(out, 404, "Not Found", errorJson("Unknown endpoint: " + req.path), null);
                }

                if (req.closeAfterResponse()) break;
            }
        } catch (HttpTooLargeException e) {
            try {
                writeJson(socket.getOutputStream(), 413, "Payload Too Large", errorJson(e.getMessage()), null);
            } catch (IOException ignored) {
            }
        } catch (BadRequestException e) {
            try {
                writeJson(socket.getOutputStream(), 400, "Bad Request", errorJson(e.getMessage()), null);
            } catch (IOException ignored) {
            }
        } catch (Throwable ignored) {
        } finally {
            if (!keepOpen) {
                activeSockets.remove(socket);
                closeQuietly(socket);
            }
        }
    }

    private record ParsedRpc(String method, Object id, boolean isNotification, JSONObject params) {}

    private ParsedRpc parseRpcRequest(HttpRequest req, OutputStream out) throws Exception {
        JSONObject rpc;
        try {
            rpc = new JSONObject(new String(req.body, StandardCharsets.UTF_8));
        } catch (Exception e) {
            writeJson(out, 400, "Bad Request", rpcError(null, -32700, "Invalid JSON: " + e.getMessage()), null);
            return null;
        }
        String method = rpc.optString("method", "");
        if (method.isEmpty()) {
            writeJson(out, 400, "Bad Request", rpcError(rpc.opt("id"), -32600, "Missing method"), null);
            return null;
        }
        boolean isNotification = !rpc.has("id") || rpc.isNull("id");
        Object id = isNotification ? null : rpc.get("id");
        return new ParsedRpc(method, id, isNotification, rpc.optJSONObject("params"));
    }

    private void handleStreamablePost(HttpRequest req, OutputStream out) throws Exception {
        ParsedRpc parsed = parseRpcRequest(req, out);
        if (parsed == null) return;

        String sid = req.headers.get("mcp-session-id");
        if ("initialize".equals(parsed.method) && (sid == null || sid.isEmpty())) {
            sid = UUID.randomUUID().toString();
            touchHttpSession(sid);
            notifyChanged();
        } else if (sid != null && !sid.isEmpty() && touchHttpSession(sid)) {
            notifyChanged();
        }

        Map<String, String> headers = sid != null && !sid.isEmpty()
                ? Collections.singletonMap("Mcp-Session-Id", sid)
                : null;
        if (parsed.isNotification) {
            dispatchNotificationAsync(parsed.method, parsed.params);
            writeEmpty(out, 202, "Accepted", headers);
            return;
        }

        JSONObject reply = dispatchAndAwait(parsed.method, parsed.params);
        reply.put("id", parsed.id);
        writeJson(out, 200, "OK", reply.toString(), headers);
    }

    private void openPassiveStream(Socket socket, HttpRequest req, OutputStream out) throws Exception {
        String sid = req.headers.get("mcp-session-id");
        Map<String, String> extraHeaders = new LinkedHashMap<>();
        if (sid != null && !sid.isEmpty()) {
            extraHeaders.put("Mcp-Session-Id", sid);
        }
        writeSseHeaders(out, extraHeaders);
        out.write(": connected\n\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
        keepSseAlive(socket, out, null);
    }

    private void openLegacySse(Socket socket, OutputStream out, boolean usedQueryToken) throws Exception {
        String sessionId = UUID.randomUUID().toString();
        SseSession session = new SseSession(sessionId, socket, out);
        SseSession evicted = null;
        synchronized (sseSessions) {
            if (sseSessions.size() >= MAX_SSE_SESSIONS) {
                String oldest = sseSessions.keySet().iterator().next();
                evicted = sseSessions.remove(oldest);
            }
            sseSessions.put(sessionId, session);
        }
        if (evicted != null) evicted.close();
        notifyChanged();

        try {
            writeSseHeaders(out, null);
            String endpoint = "/messages?sessionId=" + sessionId + (usedQueryToken ? "&token=" + token : "");
            session.sendEvent("endpoint", endpoint);
            keepSseAlive(socket, out, session);
        } finally {
            synchronized (sseSessions) { sseSessions.remove(sessionId, session); }
            session.close();
            activeSockets.remove(socket);
            notifyChanged();
        }
    }

    private void handleLegacyMessagePost(HttpRequest req, OutputStream out) throws Exception {
        String sessionId = req.query.get("sessionId");
        SseSession session;
        synchronized (sseSessions) {
            session = sessionId == null ? null : sseSessions.get(sessionId);
        }
        if (session == null || session.closed) {
            writeJson(out, 404, "Not Found", errorJson("Unknown or closed SSE session"), null);
            return;
        }

        ParsedRpc parsed = parseRpcRequest(req, out);
        if (parsed == null) return;

        writeEmpty(out, 202, "Accepted", null);

        workers.execute(() -> {
            try {
                if (parsed.isNotification) {
                    dispatchNotificationAsync(parsed.method, parsed.params);
                    return;
                }
                JSONObject reply = dispatchAndAwait(parsed.method, parsed.params);
                reply.put("id", parsed.id);
                session.sendEvent("message", reply.toString());
            } catch (Throwable ignored) {
                session.close();
            }
        });
    }

    private void dispatchNotificationAsync(String method, JSONObject params) {
        if (method.startsWith("notifications/")) return;
        JSONObject safeParams = params == null ? new JSONObject() : params;
        Runnable task = () -> dispatch.run(method, safeParams, ignored -> {});
        if (main != null) {
            main.post(task);
        } else {
            task.run();
        }
    }

    private void keepSseAlive(Socket socket, OutputStream out, SseSession session) throws IOException {
        socket.setSoTimeout(15_000);
        InputStream in = socket.getInputStream();
        byte[] probe = new byte[128];
        while (!closed && (session == null || !session.closed)) {
            try {
                int n = in.read(probe);
                if (n < 0) break;
            } catch (java.net.SocketTimeoutException ping) {
                if (session != null) {
                    session.sendComment("ping");
                } else {
                    out.write(": ping\n\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            }
        }
    }

    private JSONObject dispatchAndAwait(String method, JSONObject params) throws Exception {
        return McpProtocol.dispatchSync(main, dispatch, () -> closed, method, params, DISPATCH_TIMEOUT_SECONDS);
    }

    private boolean isAuthorized(String authHeader, String queryToken) {
        if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String candidate = authHeader.substring(7).trim();
            if (constantTimeEquals(candidate, token)) return true;
        }
        return queryToken != null && constantTimeEquals(queryToken, token);
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    private void notifyChanged() {
        McpProtocol.notifyMain(main, onChanged);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        closeQuietly(listener);
        acceptThread.interrupt();
        java.util.List<SseSession> sessionsToClose;
        synchronized (sseSessions) {
            sessionsToClose = new java.util.ArrayList<>(sseSessions.values());
            sseSessions.clear();
        }
        for (SseSession session : sessionsToClose) {
            session.close();
        }
        synchronized (httpSessions) {
            httpSessions.clear();
        }
        for (Socket socket : activeSockets) {
            closeQuietly(socket);
        }
        activeSockets.clear();
        workers.shutdownNow();
    }

    private static final class SseSession {
        final String id;
        final Socket socket;
        final OutputStream out;
        volatile boolean closed;

        SseSession(String id, Socket socket, OutputStream out) {
            this.id = id;
            this.socket = socket;
            this.out = out;
        }

        synchronized void sendEvent(String event, String data) throws IOException {
            if (closed) throw new IOException("SSE closed");
            String frame = "event: " + event + "\ndata: " + data.replace("\n", "\ndata: ") + "\n\n";
            out.write(frame.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        synchronized void sendComment(String comment) throws IOException {
            if (closed) throw new IOException("SSE closed");
            out.write((": " + comment + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        void close() {
            closed = true;
            closeQuietly(socket);
        }
    }

    private static final class HttpRequest {
        final String method;
        final String path;
        final Map<String, String> query;
        final Map<String, String> headers;
        final byte[] body;

        HttpRequest(String method, String path, Map<String, String> query,
                    Map<String, String> headers, byte[] body) {
            this.method = method;
            this.path = path;
            this.query = query;
            this.headers = headers;
            this.body = body;
        }

        boolean closeAfterResponse() {
            String conn = headers.get("connection");
            return conn != null && "close".equalsIgnoreCase(conn.trim());
        }
    }

    private static HttpRequest readHttpRequest(BufferedInputStream in) throws IOException {
        String requestLine = readLine(in);
        if (requestLine == null) throw new EOFException();
        while (requestLine.isEmpty()) {
            requestLine = readLine(in);
            if (requestLine == null) throw new EOFException();
        }

        String[] parts = requestLine.split(" ");
        if (parts.length < 2) throw new BadRequestException("Malformed request line");
        String method = parts[0].trim().toUpperCase(Locale.ROOT);
        String target = parts[1].trim();
        String path = target;
        Map<String, String> query = new LinkedHashMap<>();
        int q = target.indexOf('?');
        if (q >= 0) {
            path = target.substring(0, q);
            parseQuery(target.substring(q + 1), query);
        }

        Map<String, String> headers = new LinkedHashMap<>();
        int headerCount = 0;
        while (true) {
            String line = readLine(in);
            if (line == null) throw new EOFException();
            if (line.isEmpty()) break;
            if (++headerCount > MAX_HEADERS) throw new BadRequestException("Too many headers");
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String val = line.substring(colon + 1).trim();
            headers.put(key, val);
        }

        byte[] body = new byte[0];
        String te = headers.get("transfer-encoding");
        if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
            body = readChunkedBody(in);
        } else if (headers.containsKey("content-length")) {
            int len;
            try {
                len = Integer.parseInt(headers.get("content-length"));
            } catch (NumberFormatException e) {
                throw new BadRequestException("Invalid Content-Length");
            }
            if (len < 0) throw new BadRequestException("Negative Content-Length");
            if (len > MAX_BODY_BYTES) throw new HttpTooLargeException("Request body exceeds 1MB");
            body = readFixedBody(in, len);
        }
        return new HttpRequest(method, path, query, headers, body);
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int b;
        boolean sawAny = false;
        while ((b = in.read()) != -1) {
            sawAny = true;
            if (b == '\n') break;
            if (b != '\r') {
                if (buf.size() >= MAX_HEADER_LINE_BYTES) {
                    throw new BadRequestException("Header line too long");
                }
                buf.write(b);
            }
        }
        if (!sawAny && b == -1) return null;
        return new String(buf.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static byte[] readFixedBody(InputStream in, int len) throws IOException {
        byte[] data = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(data, off, len - off);
            if (n < 0) throw new EOFException("Unexpected EOF reading body");
            off += n;
        }
        return data;
    }

    private static byte[] readChunkedBody(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            if (sizeLine == null) throw new EOFException("Unexpected EOF in chunked body");
            int semi = sizeLine.indexOf(';');
            if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
            int size;
            try {
                size = Integer.parseInt(sizeLine.trim(), 16);
            } catch (NumberFormatException e) {
                throw new BadRequestException("Invalid chunk size");
            }
            if (size < 0) throw new BadRequestException("Negative chunk size");
            if (size == 0) {
                String trailer;
                while ((trailer = readLine(in)) != null && !trailer.isEmpty()) {
                    // Consume trailing headers
                }
                break;
            }
            if (out.size() + size > MAX_BODY_BYTES) {
                throw new HttpTooLargeException("Chunked body exceeds 1MB");
            }
            out.write(readFixedBody(in, size));
            readLine(in);
        }
        return out.toByteArray();
    }

    private static void parseQuery(String raw, Map<String, String> out) {
        if (raw == null || raw.isEmpty()) return;
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            try {
                if (eq < 0) {
                    out.put(URLDecoder.decode(pair, "UTF-8"), "");
                } else {
                    String k = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                    String v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                    out.put(k, v);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static void writeJson(OutputStream out, int code, String reason, String json,
                                  Map<String, String> extraHeaders) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        sb.append("Content-Type: application/json; charset=utf-8\r\n");
        sb.append("Content-Length: ").append(bytes.length).append("\r\n");
        sb.append("Cache-Control: no-store\r\n");
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static void writeEmpty(OutputStream out, int code, String reason,
                                   Map<String, String> extraHeaders) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        sb.append("Content-Length: 0\r\n");
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static void writeSseHeaders(OutputStream out, Map<String, String> extraHeaders) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 200 OK\r\n");
        sb.append("Content-Type: text/event-stream; charset=utf-8\r\n");
        sb.append("Cache-Control: no-cache, no-store\r\n");
        sb.append("Connection: keep-alive\r\n");
        sb.append("X-Accel-Buffering: no\r\n");
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static String errorJson(String message) {
        try {
            return new JSONObject().put("error", message).toString();
        } catch (Exception ignored) {
            return "{\"error\":\"error\"}";
        }
    }

    private static String rpcError(Object id, int code, String message) {
        try {
            return McpProtocol.rpcError(id, code, message).toString();
        } catch (Exception ignored) {
            return "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32603,\"message\":\"error\"}}";
        }
    }

    private static void closeQuietly(Closeable c) {
        if (c == null) return;
        try { c.close(); } catch (Throwable ignored) {}
    }

    private static final class BadRequestException extends IOException {
        BadRequestException(String msg) { super(msg); }
    }

    private static final class HttpTooLargeException extends IOException {
        HttpTooLargeException(String msg) { super(msg); }
    }
}
