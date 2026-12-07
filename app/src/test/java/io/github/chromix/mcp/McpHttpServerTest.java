package io.github.chromix.mcp;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public final class McpHttpServerTest {
    private static final class MockHost implements BrowserMcpBridge.Host {
        final List<BrowserMcpBridge.TabInfo> tabs = new ArrayList<>(List.of(
                new BrowserMcpBridge.TabInfo(101, 0, true, "Example", "https://example.com/"),
                new BrowserMcpBridge.TabInfo(102, 1, false, "Docs", "https://docs.example.com/")
        ));
        @Override public List<BrowserMcpBridge.TabInfo> listNormalTabs() { return new ArrayList<>(tabs); }
        @Override public BrowserMcpBridge.TabInfo openTab(String url, boolean active) {
            BrowserMcpBridge.TabInfo tab = new BrowserMcpBridge.TabInfo(103, tabs.size(), active, "New", url);
            tabs.add(tab);
            return tab;
        }
        @Override public void activateTab(int tabId) { }
        @Override public void closeTab(int tabId) { tabs.removeIf(t -> t.tabId() == tabId); }
        @Override public boolean isNormalTab(int tabId) {
            return tabs.stream().anyMatch(t -> t.tabId() == tabId);
        }
    }

    private static final class MockCdp implements BrowserMcpBridge.CdpSession {
        @Override public JSONObject command(String method, JSONObject params) throws Exception {
            if ("Runtime.evaluate".equals(method)) {
                return new JSONObject().put("result", new JSONObject().put("value", 42));
            }
            return new JSONObject();
        }
        @Override public boolean isClosed() { return false; }
        @Override public void close() { }
    }

    private static ScriptMcpServer.Dispatch testDispatch(BrowserMcpBridge bridge) {
        return (method, params, done) -> {
            try {
                if ("tools/list".equals(method)) {
                    done.accept(new JSONObject().put("result", new JSONObject().put("tools", BrowserMcpBridge.tools())));
                    return;
                }
                if ("tools/call".equals(method)) {
                    String name = params == null ? "" : params.optString("name", "");
                    JSONObject args = params == null ? new JSONObject() : params.optJSONObject("arguments");
                    bridge.call(name, args, res -> {
                        try {
                            done.accept(new JSONObject().put("result", res));
                        } catch (Exception e) {
                            done.accept(new JSONObject());
                        }
                    });
                    return;
                }
                done.accept(new JSONObject().put("error",
                        new JSONObject().put("code", -32601).put("message", "Unknown method: " + method)));
            } catch (Exception e) {
                try {
                    done.accept(new JSONObject().put("error",
                            new JSONObject().put("code", -32603).put("message", String.valueOf(e.getMessage()))));
                } catch (Exception ignored) {
                    done.accept(new JSONObject());
                }
            }
        };
    }

    private static final class HttpReply {
        final int code;
        final String body;
        final String sessionId;
        HttpReply(int code, String body, String sessionId) {
            this.code = code;
            this.body = body;
            this.sessionId = sessionId;
        }
    }

    private static HttpReply http(String method, String url, String token, String origin, String sessionId, String jsonBody)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(5000);
        conn.setRequestMethod(method);
        if (token != null) conn.setRequestProperty("Authorization", "Bearer " + token);
        if (origin != null) conn.setRequestProperty("Origin", origin);
        if (sessionId != null) conn.setRequestProperty("Mcp-Session-Id", sessionId);
        if (jsonBody != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(bytes);
            }
        }
        int code = conn.getResponseCode();
        InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = stream == null ? "" : readAll(stream);
        String sid = conn.getHeaderField("Mcp-Session-Id");
        conn.disconnect();
        return new HttpReply(code, body, sid);
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test public void enforcesTokenAndOriginAndServesStreamableHttp() throws Exception {
        BrowserMcpBridge bridge = new BrowserMcpBridge(null, new MockHost(), (id, onClosed) -> new MockCdp(), null);
        String token = "test-secret-token-123456";
        McpHttpServer server = new McpHttpServer(null, testDispatch(bridge), token, false, 0, null);
        try {
            assertEquals("127.0.0.1", server.bindHost());
            String config = server.configJson();
            assertTrue(config.contains("http://127.0.0.1:" + server.port() + "/mcp"));
            assertTrue(config.contains("Bearer " + token));
            assertFalse(config.contains("\\/"));
            String preview = server.configJsonPreview("test-s...3456");
            assertTrue(preview.contains("Bearer test-s...3456"));
            assertFalse(preview.contains(token));
            String baseUrl = "http://127.0.0.1:" + server.port();

            // Health check succeeds without leaking token
            HttpReply health = http("GET", baseUrl + "/health", null, null, null, null);
            assertEquals(200, health.code);
            assertTrue(new JSONObject(health.body).getBoolean("ok"));
            assertFalse(health.body.contains(token));

            // Missing or wrong token gets 401
            String initReq = new JSONObject()
                    .put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").toString();
            assertEquals(401, http("POST", baseUrl + "/mcp", null, null, null, initReq).code);
            assertEquals(401, http("POST", baseUrl + "/mcp", "wrong-token", null, null, initReq).code);

            // Origin header is blocked with 403 even with valid token (raw Socket avoids HttpURLConnection restricted-header filtering)
            try (Socket s = new Socket("127.0.0.1", server.port())) {
                s.setSoTimeout(3000);
                byte[] bodyBytes = initReq.getBytes(StandardCharsets.UTF_8);
                String raw = "POST /mcp HTTP/1.1\r\n"
                        + "Host: 127.0.0.1:" + server.port() + "\r\n"
                        + "Authorization: Bearer " + token + "\r\n"
                        + "Origin: https://evil.example\r\n"
                        + "Content-Type: application/json\r\n"
                        + "Content-Length: " + bodyBytes.length + "\r\n\r\n";
                OutputStream out = s.getOutputStream();
                out.write(raw.getBytes(StandardCharsets.US_ASCII));
                out.write(bodyBytes);
                out.flush();
                BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                String statusLine = br.readLine();
                assertNotNull(statusLine);
                assertTrue(statusLine, statusLine.startsWith("HTTP/1.1 403"));
            }

            // Streamable HTTP initialize + session header
            String initWithVer = new JSONObject()
                    .put("jsonrpc", "2.0").put("id", 1).put("method", "initialize")
                    .put("params", new JSONObject().put("protocolVersion", "2024-11-05")).toString();
            HttpReply init = http("POST", baseUrl + "/mcp", token, null, null, initWithVer);
            assertEquals(200, init.code);
            assertNotNull(init.sessionId);
            JSONObject initJson = new JSONObject(init.body);
            assertEquals(1, initJson.getInt("id"));
            JSONObject initResult = initJson.getJSONObject("result");
            assertEquals("2024-11-05", initResult.getString("protocolVersion"));
            assertEquals("chromix", initResult.getJSONObject("serverInfo").getString("name"));

            // Default initialize protocolVersion fallback
            HttpReply initDefault = http("POST", baseUrl + "/mcp", token, null, init.sessionId, initReq);
            assertEquals(200, initDefault.code);
            assertEquals("2025-06-18",
                    new JSONObject(initDefault.body).getJSONObject("result").getString("protocolVersion"));

            // Ping & unknown method
            String pingReq = new JSONObject().put("jsonrpc", "2.0").put("id", 10).put("method", "ping").toString();
            HttpReply pingReply = http("POST", baseUrl + "/mcp", token, null, init.sessionId, pingReq);
            assertEquals(200, pingReply.code);
            assertTrue(new JSONObject(pingReply.body).has("result"));

            String badMethodReq = new JSONObject().put("jsonrpc", "2.0").put("id", 11).put("method", "foo/bar").toString();
            HttpReply badMethodReply = http("POST", baseUrl + "/mcp", token, null, init.sessionId, badMethodReq);
            assertEquals(200, badMethodReply.code);
            assertEquals(-32601, new JSONObject(badMethodReply.body).getJSONObject("error").getInt("code"));

            // Notification returns 202 Accepted
            String noteReq = new JSONObject()
                    .put("jsonrpc", "2.0").put("method", "notifications/initialized").toString();
            assertEquals(202, http("POST", baseUrl + "/mcp", token, null, init.sessionId, noteReq).code);

            // tools/list returns browser_* tools
            String listReq = new JSONObject()
                    .put("jsonrpc", "2.0").put("id", 2).put("method", "tools/list").toString();
            HttpReply listReply = http("POST", baseUrl + "/mcp", token, null, init.sessionId, listReq);
            assertEquals(200, listReply.code);
            JSONArray tools = new JSONObject(listReply.body).getJSONObject("result").getJSONArray("tools");
            assertEquals(12, tools.length());

            // Query param ?token=... also authenticates browser_tabs
            String tabsReq = new JSONObject()
                    .put("jsonrpc", "2.0").put("id", 3).put("method", "tools/call")
                    .put("params", new JSONObject().put("name", "browser_tabs").put("arguments", new JSONObject()))
                    .toString();
            HttpReply tabsReply = http("POST", baseUrl + "/mcp?token=" + token, null, null, init.sessionId, tabsReq);
            assertEquals(200, tabsReply.code);
            JSONObject tabsResult = new JSONObject(tabsReply.body).getJSONObject("result");
            assertFalse(tabsResult.getBoolean("isError"));
            JSONObject tabsText = new JSONObject(tabsResult.getJSONArray("content").getJSONObject(0).getString("text"));
            assertEquals(2, tabsText.getInt("count"));

            // browser_eval denied while evalEnabled == false, allowed once enabled
            String evalReq = new JSONObject()
                    .put("jsonrpc", "2.0").put("id", 4).put("method", "tools/call")
                    .put("params", new JSONObject().put("name", "browser_eval")
                            .put("arguments", new JSONObject().put("expression", "21*2")))
                    .toString();
            HttpReply evalDenied = http("POST", baseUrl + "/mcp", token, null, init.sessionId, evalReq);
            assertEquals(200, evalDenied.code);
            assertTrue(new JSONObject(evalDenied.body).getJSONObject("result").getBoolean("isError"));

            bridge.setEvalEnabled(true);
            HttpReply evalOk = http("POST", baseUrl + "/mcp", token, null, init.sessionId, evalReq);
            assertEquals(200, evalOk.code);
            JSONObject evalResult = new JSONObject(evalOk.body).getJSONObject("result");
            assertFalse(evalResult.getBoolean("isError"));
            JSONObject evalPayload = new JSONObject(evalResult.getJSONArray("content").getJSONObject(0).getString("text"));
            assertEquals(101, evalPayload.getInt("tabId"));
            assertEquals(42, evalPayload.getInt("result"));

            // Session teardown
            assertEquals(204, http("DELETE", baseUrl + "/mcp", token, null, init.sessionId, null).code);
        } finally {
            server.close();
            bridge.shutdown();
        }
    }

    @Test public void servesLegacySseAndMessagesRoundTripAndClosesListener() throws Exception {
        BrowserMcpBridge bridge = new BrowserMcpBridge(null, new MockHost(), (id, onClosed) -> new MockCdp(), null);
        String token = "legacy-sse-token-987654";
        McpHttpServer server = new McpHttpServer(null, testDispatch(bridge), token, false, 0, null);
        int port = server.port();
        try (Socket sseSocket = new Socket()) {
            sseSocket.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            sseSocket.setSoTimeout(5000);
            OutputStream out = sseSocket.getOutputStream();
            String rawGet = "GET /sse?token=" + token + " HTTP/1.1\r\n"
                    + "Host: 127.0.0.1:" + port + "\r\n"
                    + "Accept: text/event-stream\r\n\r\n";
            out.write(rawGet.getBytes(StandardCharsets.US_ASCII));
            out.flush();

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(sseSocket.getInputStream(), StandardCharsets.UTF_8));
            String status = reader.readLine();
            assertNotNull(status);
            assertTrue(status.contains("200"));
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                // Skip response headers
            }

            // Read initial endpoint event
            String eventType = null;
            String endpoint = null;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("event:")) eventType = line.substring(6).trim();
                else if (line.startsWith("data:")) endpoint = line.substring(5).trim();
                else if (line.isEmpty() && endpoint != null) break;
            }
            assertEquals("endpoint", eventType);
            assertNotNull(endpoint);
            assertTrue(endpoint.startsWith("/messages?sessionId="));

            // POST tools/call to announced endpoint
            String callBody = new JSONObject()
                    .put("jsonrpc", "2.0").put("id", 77).put("method", "tools/call")
                    .put("params", new JSONObject().put("name", "browser_tabs").put("arguments", new JSONObject()))
                    .toString();
            HttpReply postReply = http("POST", "http://127.0.0.1:" + port + endpoint, null, null, null, callBody);
            assertEquals(202, postReply.code);

            // Read asynchronous result frame over SSE
            String msgEvent = null;
            String msgData = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline && (line = reader.readLine()) != null) {
                if (line.startsWith("event:")) msgEvent = line.substring(6).trim();
                else if (line.startsWith("data:")) msgData = line.substring(5).trim();
                else if (line.isEmpty() && msgData != null) break;
            }
            assertEquals("message", msgEvent);
            assertNotNull(msgData);
            JSONObject msgJson = new JSONObject(msgData);
            assertEquals(77, msgJson.getInt("id"));
            assertFalse(msgJson.getJSONObject("result").getBoolean("isError"));
        } finally {
            server.close();
            bridge.shutdown();
        }

        // Listener port must be closed (allow acceptThread to unwind Linux dup2 pre-close)
        long closeDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (true) {
            try (Socket check = new Socket()) {
                check.connect(new InetSocketAddress("127.0.0.1", port), 1000);
                if (System.nanoTime() >= closeDeadline) {
                    fail("Expected HTTP listener socket to be closed");
                }
                Thread.sleep(20);
            } catch (IOException expected) {
                // Closed cleanly
                break;
            }
        }
    }
}
