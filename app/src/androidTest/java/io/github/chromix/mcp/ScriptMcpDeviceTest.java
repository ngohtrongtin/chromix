package io.github.chromix.mcp;

import android.os.Handler;
import android.os.Looper;
import android.test.AndroidTestCase;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Registry contracts; does not invoke installed scripts or connect to an external MCP client. */
public final class ScriptMcpDeviceTest extends AndroidTestCase {
    private interface Action { void run() throws Exception; }
    private void main(Action action) throws Exception {
        FutureTask<Void> task = new FutureTask<>(() -> { action.run(); return null; });
        new Handler(Looper.getMainLooper()).post(task); task.get(10, TimeUnit.SECONDS);
    }
    private static final class Fixture implements AutoCloseable {
        final Object owner = new Object();
        final AtomicBoolean allowed = new AtomicBoolean(true);
        final List<JSONObject> events = new ArrayList<>();
        final ScriptMcp mcp = new ScriptMcp(new Handler(Looper.getMainLooper()), new ScriptMcp.Access() {
            public boolean allowed(Object page, String script) { return page == owner && allowed.get() && script.equals("s"); }
            public String url(Object page) { return "https://example.test/"; }
            public void send(Object page, JSONObject event) { events.add(event); }
            public void cancel(Object page, String script, String callId) {
                events.removeIf(event -> callId == null || callId.equals(event.optString("callId")));
            }
        });
        JSONObject register(String registration) throws Exception {
            return new JSONObject().put("registration", registration).put("handlers", new JSONArray().put(new JSONObject()
                    .put("name", "echo").put("description", "Echo params").put("inputSchema", new JSONObject().put("type", "object"))));
        }
        JSONObject tool(String name, JSONObject args) throws Exception {
            List<JSONObject> replies = new ArrayList<>();
            mcp.dispatch("tools/call", new JSONObject().put("name", name).put("arguments", args), replies::add);
            assertEquals(1, replies.size()); return replies.get(0);
        }
        JSONObject data(JSONObject reply) throws Exception {
            assertFalse(reply.optBoolean("isError"));
            return new JSONObject(reply.getJSONArray("content").getJSONObject(0).getString("text"));
        }
        JSONObject call(String id) throws Exception {
            String doc = data(tool("script_handlers", new JSONObject())).getJSONArray("scripts").getJSONObject(0).getString("documentId");
            return new JSONObject().put("name", "script_call").put("arguments", new JSONObject().put("documentId", doc)
                    .put("scriptId", "s").put("handler", "echo").put("callId", id).put("params", new JSONObject().put("x", 1)));
        }
        public void close() { mcp.close(); }
    }

    public void testDefaultOffAndRegistrationIdentity() throws Exception {
        main(() -> {
            try (Fixture f = new Fixture()) {
                try { f.mcp.message(f.owner, "s", "mcpRegister", f.register("1")); fail("Default must be off"); }
                catch (IllegalStateException expected) { }
                f.mcp.startLocalOnly(); f.allowed.set(false);
                try { f.mcp.message(f.owner, "s", "mcpRegister", f.register("1")); fail("Tab must be authorized"); }
                catch (IllegalStateException expected) { }
                f.allowed.set(true);
                f.mcp.message(f.owner, "s", "mcpRegister", f.register("1"));
                f.mcp.message(f.owner, "s", "mcpRegister", f.register("2"));
                f.mcp.message(f.owner, "s", "mcpUnregister", new JSONObject().put("registration", "1").put("names", new JSONArray().put("echo")));
                JSONObject script = f.data(f.tool("script_handlers", new JSONObject())).getJSONArray("scripts").getJSONObject(0);
                assertEquals(1, script.getJSONArray("handlers").length());
                assertFalse(script.getJSONArray("handlers").getJSONObject(0).has("registration"));
                f.mcp.message(f.owner, "s", "mcpUnregister", new JSONObject().put("registration", "2").put("names", new JSONArray().put("echo")));
                assertEquals(0, f.data(f.tool("script_handlers", new JSONObject())).getJSONArray("scripts").getJSONObject(0).getJSONArray("handlers").length());
            }
        });
    }

    public void testReplayReportsAndCompletion() throws Exception {
        main(() -> {
            try (Fixture f = new Fixture()) {
                f.mcp.startLocalOnly(); f.mcp.message(f.owner, "s", "mcpRegister", f.register("1"));
                JSONObject call = f.call("same"); List<JSONObject> replies = new ArrayList<>();
                f.mcp.dispatch("tools/call", call, replies::add); f.mcp.dispatch("tools/call", call, replies::add);
                assertEquals(1, f.events.size()); assertEquals(0, replies.size());
                f.mcp.message(f.owner, "s", "mcpReport", new JSONObject().put("callId", "same").put("value", "working"));
                f.mcp.message(f.owner, "s", "mcpReturn", new JSONObject().put("callId", "same").put("value", 42));
                assertEquals(2, replies.size()); assertEquals(42, f.data(replies.get(0)).getInt("value"));
                f.mcp.dispatch("tools/call", call, replies::add);
                assertEquals(3, replies.size()); assertEquals(0, f.events.size());
                JSONObject changed = new JSONObject(call.toString()); changed.getJSONObject("arguments").put("params", 2);
                f.mcp.dispatch("tools/call", changed, replies::add); assertTrue(replies.get(3).getBoolean("isError"));
                String doc = call.getJSONObject("arguments").getString("documentId");
                assertEquals(2, f.data(f.tool("script_results", new JSONObject().put("documentId", doc))).getJSONArray("results").length());
            }
        });
    }

    public void testRevocationAndNavigationCancelPendingCalls() throws Exception {
        main(() -> {
            for (boolean navigate : new boolean[]{false, true}) try (Fixture f = new Fixture()) {
                f.mcp.startLocalOnly(); f.mcp.message(f.owner, "s", "mcpRegister", f.register("1"));
                JSONObject call = f.call("pending"); List<JSONObject> replies = new ArrayList<>();
                f.mcp.dispatch("tools/call", call, replies::add);
                if (navigate) f.mcp.leave(f.owner); else { f.allowed.set(false); f.mcp.prune(); }
                assertEquals(0, f.events.size()); assertEquals(1, replies.size()); assertTrue(replies.get(0).getBoolean("isError"));
                assertEquals(0, f.data(f.tool("script_handlers", new JSONObject())).getJSONArray("scripts").length());
                assertTrue(f.tool("script_results", new JSONObject().put("documentId", call.getJSONObject("arguments").getString("documentId"))).getBoolean("isError"));
                f.allowed.set(true);
                try { f.mcp.message(f.owner, "s", "mcpReturn", new JSONObject().put("callId", "pending").put("value", 1)); fail("Old call must be invalid"); }
                catch (IllegalArgumentException expected) { }
            }
        });
    }
}
