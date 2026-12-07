package io.github.chromix.mcp;


import io.github.chromix.core.ReloadWorkers;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Handler;
import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Opt-in, authenticated local socket. No TCP listener is exposed to websites or the LAN. */
final class ScriptMcpServer implements AutoCloseable {
    interface Dispatch { void run(String method, JSONObject params, Consumer<JSONObject> done); }
    private final String name;
    private final String token;
    private final LocalServerSocket listener;
    private final Handler main;
    private final Dispatch dispatch;
    private final Runnable onChanged;
    private final Set<LocalSocket> sockets = ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.atomic.AtomicInteger authenticatedClients = new java.util.concurrent.atomic.AtomicInteger();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2), runnable -> {
                Thread thread = ReloadWorkers.thread(runnable, "userscript-mcp-client"); thread.setDaemon(true); return thread;
            });
    private volatile boolean closed;

    ScriptMcpServer(Handler main, Dispatch dispatch) throws IOException {
        this(main, dispatch, null, null, null);
    }

    ScriptMcpServer(Handler main, Dispatch dispatch, Runnable onChanged) throws IOException {
        this(main, dispatch, null, null, onChanged);
    }

    ScriptMcpServer(Handler main, Dispatch dispatch, String socketName, String token, Runnable onChanged) throws IOException {
        this.name = (socketName == null || socketName.isEmpty()) ? McpSettings.newSocketName() : socketName;
        this.token = (token == null || token.isEmpty()) ? McpSettings.newToken() : token;
        this.main = main; this.dispatch = dispatch; this.onChanged = onChanged;
        listener = new LocalServerSocket(name);
        Thread thread = ReloadWorkers.thread(this::accept, "userscript-mcp-listen"); thread.setDaemon(true); thread.start();
    }
    boolean running() { return !closed; }
    int clientCount() { return authenticatedClients.get(); }
    String socketName() { return name; }
    String token() { return token; }
    String adbCommand() { return "adb forward tcp:18765 localabstract:" + name; }
    String tokenPreview() {
        return token.length() <= 12 ? "******" : token.substring(0, 6) + "..." + token.substring(token.length() - 4);
    }
    String connection() {
        return adbCommand() + "\npython3 tools/mcp_stdio.py --port 18765 --token " + token;
    }
    String connectionPreview() {
        return adbCommand() + "\npython3 tools/mcp_stdio.py --port 18765 --token " + tokenPreview();
    }
    private void notifyChanged() {
        if (!closed) McpProtocol.notifyMain(main, onChanged);
    }
    private void accept() {
        while (!closed) {
            try {
                LocalSocket socket = listener.accept();
                sockets.add(socket);
                try {
                    int uid = socket.getPeerCredentials().getUid();
                    if (closed || uid != 0 && uid != 2000 && uid != android.os.Process.myUid()) throw new IOException("MCP peer rejected");
                    workers.execute(() -> serve(socket));
                } catch (IOException | java.util.concurrent.RejectedExecutionException rejected) {
                    sockets.remove(socket); try { socket.close(); } catch (IOException ignored) { }
                }
            } catch (IOException failure) { if (!closed) close(); }
        }
    }
    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int size = 0; size < 2 * 1024 * 1024; size++) {
            int next = input.read();
            if (next < 0) throw new EOFException();
            if (next == '\n') return bytes.toString(StandardCharsets.UTF_8.name());
            bytes.write(next);
        }
        throw new IOException("MCP message too large");
    }
    private static void send(LocalSocket socket, JSONObject response) throws IOException {
        byte[] bytes = (response.toString() + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 8 * 1024 * 1024) throw new IOException("MCP response too large");
        socket.getOutputStream().write(bytes); socket.getOutputStream().flush();
    }
    private static JSONObject response(Object id, Object result, int code, String message) throws Exception {
        JSONObject reply = new JSONObject().put("jsonrpc", "2.0").put("id", id);
        return code == 0 ? reply.put("result", result) : reply.put("error", new JSONObject().put("code", code).put("message", message));
    }
    private void serve(LocalSocket socket) {
        boolean authenticated = false;
        try (socket) {
            socket.setSoTimeout(5000);
            InputStream input = new BufferedInputStream(socket.getInputStream());
            JSONObject auth = new JSONObject(line(input));
            if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), auth.optString("auth").getBytes(StandardCharsets.UTF_8))) return;
            send(socket, new JSONObject().put("authenticated", true));
            authenticated = true;
            authenticatedClients.incrementAndGet();
            notifyChanged();
            socket.setSoTimeout(0);
            boolean initialized = false;
            while (!closed) {
                JSONObject request;
                try { request = new JSONObject(line(input)); }
                catch (org.json.JSONException invalid) { send(socket, response(JSONObject.NULL, null, -32700, "Invalid JSON")); continue; }
                if (!"2.0".equals(request.optString("jsonrpc")) || !(request.opt("method") instanceof String)) {
                    send(socket, response(request.opt("id") == null ? JSONObject.NULL : request.opt("id"), null, -32600, "Invalid request")); continue;
                }
                String method = request.getString("method");
                if (!request.has("id")) continue; // MCP notifications need no response.
                Object id = request.get("id");
                if (!(id instanceof String) && !(id instanceof Number)) { send(socket, response(JSONObject.NULL, null, -32600, "Invalid id")); continue; }
                JSONObject params = request.optJSONObject("params"); if (params == null) params = new JSONObject();
                if (method.equals("initialize")) {
                    send(socket, McpProtocol.rpcResult(id, McpProtocol.initializeResult(params)));
                    initialized = true;
                } else if (method.equals("ping")) send(socket, McpProtocol.rpcResult(id, new JSONObject()));
                else if (!initialized) send(socket, McpProtocol.rpcError(id, -32000, "Initialize first"));
                else if (method.equals("tools/list") || method.equals("tools/call")) {
                    JSONObject reply = McpProtocol.dispatchSync(main, dispatch, () -> closed, method, params, 30);
                    reply.put("id", id);
                    send(socket, reply);
                } else send(socket, McpProtocol.rpcError(id, -32601, "Method not found"));
            }
        } catch (Exception ignored) { /* Socket loss must not crash the browser or expose tokens in logs. */ }
        finally {
            sockets.remove(socket);
            if (authenticated) {
                authenticatedClients.decrementAndGet();
                notifyChanged();
            }
        }
    }
    @Override public void close() {
        closed = true;
        try { listener.close(); } catch (IOException ignored) { }
        for (LocalSocket socket : sockets) try { socket.close(); } catch (IOException ignored) { }
        sockets.clear(); workers.shutdownNow();
    }
}
