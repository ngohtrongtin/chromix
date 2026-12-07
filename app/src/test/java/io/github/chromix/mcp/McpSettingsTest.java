package io.github.chromix.mcp;

import org.json.JSONObject;
import org.junit.Test;

import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public final class McpSettingsTest {
    private static final class DummyHost implements BrowserMcpBridge.Host {
        @Override public List<BrowserMcpBridge.TabInfo> listNormalTabs() { return List.of(); }
        @Override public BrowserMcpBridge.TabInfo openTab(String url, boolean active) {
            return new BrowserMcpBridge.TabInfo(1, 0, active, "", url);
        }
        @Override public void activateTab(int tabId) { }
        @Override public void closeTab(int tabId) { }
        @Override public boolean isNormalTab(int tabId) { return false; }
    }

    @Test public void jsonRoundTripAndNonPersistentClearsSecretToken() throws Exception {
        McpSettings active = new McpSettings(true, true, true, true, "tok-abc", "sock-1");
        McpSettings parsed = McpSettings.fromJson(active.toJson().toString());
        assertTrue(parsed.persist);
        assertTrue(parsed.enabled);
        assertTrue(parsed.lanEnabled);
        assertTrue(parsed.evalEnabled);
        assertEquals("tok-abc", parsed.token);
        assertEquals("sock-1", parsed.socketName);

        McpSettings nonPersist = McpSettings.fromJson("{\"persist\":false,\"enabled\":true,\"token\":\"leak\"}");
        assertFalse(nonPersist.persist);
        assertFalse(nonPersist.enabled);
        assertEquals("", nonPersist.token);

        assertFalse(McpSettings.fromJson("{bad-json").persist);
        assertFalse(McpSettings.fromJson(null).persist);
    }

    @Test public void scriptMcpPersistsFixedTokenAndSurvivesCloseWithoutErasingStore() throws Exception {
        AtomicReference<McpSettings> stored = new AtomicReference<>(McpSettings.DISABLED);
        ScriptMcp.SettingsStore memStore = new ScriptMcp.SettingsStore() {
            @Override public McpSettings load() { return stored.get(); }
            @Override public void save(McpSettings settings) { stored.set(settings); }
        };
        ScriptMcp.Access access = new ScriptMcp.Access() {
            @Override public boolean allowed(Object owner, String script) { return false; }
            @Override public String url(Object owner) { return ""; }
            @Override public void send(Object owner, JSONObject event) { }
            @Override public void cancel(Object owner, String script, String callId) { }
        };
        BrowserMcpBridge bridge = new BrowserMcpBridge(null, new DummyHost(), (id, cb) -> null, null);
        ScriptMcp mcp = new ScriptMcp(null, access, bridge, memStore, null);

        // Enable persistence + LAN + eval while stopped -> creates stable fixed token
        mcp.setPersistEnabled(true);
        mcp.setLanEnabled(true);
        mcp.setEvalEnabled(true);

        McpSettings first = stored.get();
        assertTrue(first.persist);
        assertFalse(first.enabled);
        assertTrue(first.lanEnabled);
        assertTrue(first.evalEnabled);
        assertFalse(first.token.isEmpty());
        assertFalse(first.socketName.isEmpty());

        // Rotate token while stopped -> new token stored cleanly
        mcp.rotateToken();
        McpSettings rotated = stored.get();
        assertNotEquals(first.token, rotated.token);
        assertEquals(first.socketName, rotated.socketName);

        // Process shutdown close() must not erase persisted flags
        mcp.close();
        assertEquals(rotated.token, stored.get().token);
        assertTrue(stored.get().persist);

        // Simulate fresh ScriptMcp restoring persisted settings
        BrowserMcpBridge bridge2 = new BrowserMcpBridge(null, new DummyHost(), (id, cb) -> null, null);
        ScriptMcp mcp2 = new ScriptMcp(null, access, bridge2, memStore, null);
        mcp2.restorePersisted();
        assertTrue(mcp2.persistEnabled());
        assertTrue(mcp2.lanEnabled());
        assertTrue(mcp2.evalEnabled());

        // stopByUser() clears enabled=false in store while keeping fixed token
        mcp2.stopByUser();
        assertEquals(rotated.token, stored.get().token);
        assertFalse(stored.get().enabled);
        assertTrue(stored.get().persist);

        // Disabling persistence clears saved token completely
        mcp2.setPersistEnabled(false);
        assertFalse(stored.get().persist);
        assertEquals("", stored.get().token);
        assertFalse(mcp2.persistEnabled());

        bridge.shutdown();
        bridge2.shutdown();
    }

    @Test public void persistedTokenRemainsValidAcrossHttpServerRestart() throws Exception {
        String fixedToken = McpSettings.newToken();
        ScriptMcpServer.Dispatch noop = (method, params, done) -> done.accept(new JSONObject());

        McpHttpServer s1 = new McpHttpServer(null, noop, fixedToken, false, 0, null);
        try {
            assertEquals(200, postInit(s1.port(), fixedToken));
        } finally {
            s1.close();
        }

        McpHttpServer s2 = new McpHttpServer(null, noop, fixedToken, false, 0, null);
        try {
            assertEquals(200, postInit(s2.port(), fixedToken));
        } finally {
            s2.close();
        }
    }

    private static int postInit(int port, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/mcp").openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setDoOutput(true);
        conn.getOutputStream().write("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}".getBytes(StandardCharsets.UTF_8));
        int code = conn.getResponseCode();
        conn.disconnect();
        return code;
    }
}
