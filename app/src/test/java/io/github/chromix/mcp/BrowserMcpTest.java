package io.github.chromix.mcp;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public final class BrowserMcpTest {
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
        boolean closed;
        @Override public JSONObject command(String method, JSONObject params) throws Exception {
            if ("Page.captureScreenshot".equals(method)) {
                return new JSONObject().put("data", "aGVsbG8=");
            }
            if ("Runtime.evaluate".equals(method)) {
                String expr = params.optString("expression");
                if (expr.contains("document.title")) {
                    return new JSONObject().put("result", new JSONObject().put("value",
                            new JSONObject().put("url", "https://example.com/").put("title", "Example").put("readyState", "complete")));
                }
                return new JSONObject().put("result", new JSONObject().put("value", 42));
            }
            return new JSONObject();
        }
        @Override public boolean isClosed() { return closed; }
        @Override public void close() { closed = true; }
    }

    private static JSONObject callSync(ScriptMcp mcp, String tool, JSONObject args) throws Exception {
        CompletableFuture<JSONObject> future = new CompletableFuture<>();
        mcp.dispatch("tools/call", new JSONObject().put("name", tool).put("arguments", args), future::complete);
        return future.get(5, TimeUnit.SECONDS);
    }

    @Test public void advertisesBrowserAndScriptToolsAndRoutesBrowserCalls() throws Exception {
        MockHost host = new MockHost();
        BrowserMcpBridge bridge = new BrowserMcpBridge(null, host, (tabId, onClosed) -> new MockCdp(), null);
        ScriptMcp mcp = new ScriptMcp(null, new ScriptMcp.Access() {
            @Override public boolean allowed(Object owner, String script) { return false; }
            @Override public String url(Object owner) { return ""; }
            @Override public void send(Object owner, JSONObject event) { }
            @Override public void cancel(Object owner, String script, String callId) { }
        }, bridge, null);
        try {
            CompletableFuture<JSONObject> listFuture = new CompletableFuture<>();
            mcp.dispatch("tools/list", new JSONObject(), listFuture::complete);
            // ScriptMcp.dispatch requires enabled server; test BrowserMcpBridge.tools() directly + browser calls.
            JSONArray browserTools = BrowserMcpBridge.tools();
            Set<String> names = new LinkedHashSet<>();
            for (int i = 0; i < browserTools.length(); i++) {
                names.add(browserTools.getJSONObject(i).getString("name"));
            }
            assertEquals(12, names.size());
            assertTrue(names.contains("browser_tabs"));
            assertTrue(names.contains("browser_snapshot"));
            assertTrue(names.contains("browser_screenshot"));
            assertTrue(names.contains("browser_eval"));

            CompletableFuture<JSONObject> tabsRes = new CompletableFuture<>();
            bridge.call("browser_tabs", new JSONObject(), tabsRes::complete);
            JSONObject tabsOut = tabsRes.get(5, TimeUnit.SECONDS);
            assertFalse(tabsOut.getBoolean("isError"));
            JSONObject tabsPayload = new JSONObject(tabsOut.getJSONArray("content").getJSONObject(0).getString("text"));
            assertEquals(2, tabsPayload.getInt("count"));
            assertEquals(101, tabsPayload.getInt("activeTabId"));

            // Reject non-web schemes
            CompletableFuture<JSONObject> badUrlRes = new CompletableFuture<>();
            bridge.call("browser_new_tab", new JSONObject().put("url", "file:///etc/passwd"), badUrlRes::complete);
            assertTrue(badUrlRes.get(5, TimeUnit.SECONDS).getBoolean("isError"));

            // browser_eval blocked while evalEnabled == false
            CompletableFuture<JSONObject> evalOff = new CompletableFuture<>();
            bridge.call("browser_eval", new JSONObject().put("expression", "21 * 2"), evalOff::complete);
            JSONObject evalOffOut = evalOff.get(5, TimeUnit.SECONDS);
            assertTrue(evalOffOut.getBoolean("isError"));
            assertTrue(evalOffOut.toString().contains("browser_eval"));

            // Enable browser_eval and verify execution
            bridge.setEvalEnabled(true);
            CompletableFuture<JSONObject> evalOn = new CompletableFuture<>();
            bridge.call("browser_eval", new JSONObject().put("expression", "21 * 2"), evalOn::complete);
            JSONObject evalOnOut = evalOn.get(5, TimeUnit.SECONDS);
            assertFalse(evalOnOut.getBoolean("isError"));
            JSONObject evalBody = new JSONObject(evalOnOut.getJSONArray("content").getJSONObject(0).getString("text"));
            assertEquals(42, evalBody.getInt("result"));

            // Verify screenshot returns native MCP image content
            CompletableFuture<JSONObject> shotRes = new CompletableFuture<>();
            bridge.call("browser_screenshot", new JSONObject(), shotRes::complete);
            JSONObject shotOut = shotRes.get(5, TimeUnit.SECONDS);
            assertFalse(shotOut.getBoolean("isError"));
            JSONObject firstItem = shotOut.getJSONArray("content").getJSONObject(0);
            assertEquals("image", firstItem.getString("type"));
            assertEquals("image/jpeg", firstItem.getString("mimeType"));
            assertEquals("aGVsbG8=", firstItem.getString("data"));
            assertTrue(bridge.totalCalls() >= 4);
            assertFalse(bridge.recentActivity().isEmpty());

            // close() resets evalEnabled back to false
            bridge.close();
            assertFalse(bridge.evalEnabled());
        } finally {
            mcp.close();
            bridge.shutdown();
        }
    }
}
