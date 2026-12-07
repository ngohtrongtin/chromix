package io.github.chromix.mcp;


import io.github.chromix.core.ModuleLog;
import android.os.Handler;
import org.json.JSONArray;
import org.json.JSONObject;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Main-thread GM_mcp registry. External tools can only invoke explicitly registered handlers. */
public final class ScriptMcp {
    public interface Access {
        boolean allowed(Object owner, String script);
        String url(Object owner);
        void send(Object owner, JSONObject event);
        void cancel(Object owner, String script, String callId);
    }
    public interface SettingsStore {
        McpSettings load();
        void save(McpSettings settings);
    }
    private static final int RESULT_MAX = 256 * 1024;
    private final Handler main;
    private final Access access;
    private final BrowserMcpBridge browser;
    private final SettingsStore settingsStore;
    private final Runnable onChanged;
    private final List<WeakReference<Runnable>> observers = new ArrayList<>();
    private volatile ModuleLog moduleLog;
    private final Map<String, Document> documents = new LinkedHashMap<>();
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private ScriptMcpServer server;
    private McpHttpServer httpServer;
    private boolean persistEnabled;
    private boolean lanEnabled;
    public void attachLog(ModuleLog log) { this.moduleLog = log; }
    private String fixedToken = "";
    private String fixedSocketName = "";
    private long sequence;

    private static final class Document {
        final String id = UUID.randomUUID().toString();
        final WeakReference<Object> owner;
        final Map<String, Map<String, JSONObject>> scripts = new LinkedHashMap<>();
        Document(Object owner) { this.owner = new WeakReference<>(owner); }
    }
    private static final class Entry {
        final Document document;
        final String script;
        final JSONObject value;
        final ArrayList<Consumer<JSONObject>> waiters = new ArrayList<>();
        long updated = System.currentTimeMillis();
        Runnable expiry;
        boolean pending;
        int size;
        Entry(Document document, String script, JSONObject value) {
            this.document = document; this.script = script; this.value = value;
            size = value.toString().length() * 2;
        }
    }

    public ScriptMcp(Handler main, Access access) { this(main, access, null, null, null); }

    public ScriptMcp(Handler main, Access access, BrowserMcpBridge browser, Runnable onChanged) {
        this(main, access, browser, null, onChanged);
    }

    public ScriptMcp(
            Handler main,
            Access access,
            BrowserMcpBridge browser,
            SettingsStore settingsStore,
            Runnable onChanged) {
        this.main = main;
        this.access = access;
        this.browser = browser;
        this.settingsStore = settingsStore;
        this.onChanged = onChanged;
    }

    public void observe(Runnable action) {
        if (action != null) observers.add(new WeakReference<>(action));
    }

    public void unobserve(Runnable action) {
        observers.removeIf(ref -> ref.get() == null || ref.get() == action);
    }

    public void notifyChanged() {
        McpProtocol.notifyMain(main, () -> {
            if (onChanged != null) onChanged.run();
            observers.removeIf(ref -> ref.get() == null);
            for (WeakReference<Runnable> ref : new ArrayList<>(observers)) {
                Runnable action = ref.get();
                if (action != null) { try { action.run(); } catch (RuntimeException ignored) { } }
            }
        });
    }

    public void setEnabled(boolean value) throws Exception {
        if (value) start();
        else stopByUser();
    }

    public List<BrowserMcpBridge.TabInfo> normalTabs() {
        return browser == null ? List.of() : browser.normalTabs();
    }

    private String ensureFixedToken() {
        if (fixedToken.isEmpty()) fixedToken = McpSettings.newToken();
        return fixedToken;
    }

    private String ensureFixedSocketName() {
        if (fixedSocketName.isEmpty()) fixedSocketName = McpSettings.newSocketName();
        return fixedSocketName;
    }

    private void persistNow(boolean enabledFlag) {
        if (settingsStore == null) return;
        if (!persistEnabled) {
            settingsStore.save(McpSettings.DISABLED);
            return;
        }
        settingsStore.save(new McpSettings(
                true, enabledFlag, lanEnabled, evalEnabled(),
                ensureFixedToken(), ensureFixedSocketName()));
    }

    public boolean enabled() {
        return (server != null && server.running())
                || (httpServer != null && httpServer.running());
    }
    public int clientCount() {
        return (server == null ? 0 : server.clientCount())
                + (httpServer == null ? 0 : httpServer.clientCount());
    }
    public int httpPort() { return httpServer == null ? 0 : httpServer.port(); }
    public boolean persistEnabled() { return persistEnabled; }
    public void setPersistEnabled(boolean value) {
        if (this.persistEnabled == value) return;
        this.persistEnabled = value;
        if (value) {
            if (server != null) {
                fixedToken = server.token();
                fixedSocketName = server.socketName();
            } else {
                ensureFixedToken();
                ensureFixedSocketName();
            }
            persistNow(enabled());
        } else {
            fixedToken = "";
            fixedSocketName = "";
            if (settingsStore != null) settingsStore.save(McpSettings.DISABLED);
        }
        notifyChanged();
    }
    public boolean lanEnabled() { return lanEnabled; }
    public void setLanEnabled(boolean value) throws Exception {
        if (this.lanEnabled == value) return;
        this.lanEnabled = value;
        if (enabled() && server != null) {
            McpHttpServer previous = httpServer;
            httpServer = null;
            if (previous != null) previous.close();
            httpServer = new McpHttpServer(main, this::dispatch, server.token(), lanEnabled, this::notifyChanged);
        }
        if (moduleLog != null) {
            if (value) {
                moduleLog.warn(ModuleLog.Source.MCP, "MCP 局域网监听已开启", "局域网",
                        "监听地址 0.0.0.0（同局域网设备可凭令牌连接）");
            } else {
                moduleLog.event(ModuleLog.Source.MCP, "MCP 局域网监听已关闭", "仅本机", "已恢复仅监听 127.0.0.1");
            }
        }
        if (persistEnabled) persistNow(enabled());
        notifyChanged();
    }
    public String connection() { return server == null ? "未开启" : server.connection(); }
    public String connectionPreview() { return server == null ? "未开启" : server.connectionPreview(); }
    public String tokenPreview() { return server == null ? "" : server.tokenPreview(); }
    public String httpUrlWithToken() { return httpServer == null ? "" : httpServer.urlWithToken(); }
    public String httpConfigJson() { return httpServer == null ? "" : httpServer.configJson(); }
    public String httpConfigJsonPreview() {
        return httpServer == null || server == null
                ? "未开启"
                : httpServer.configJsonPreview(server.tokenPreview());
    }
    public String httpPreview() {
        return httpServer == null || server == null
                ? "未开启"
                : httpServer.previewText(server.tokenPreview());
    }
    public boolean evalEnabled() { return browser != null && browser.evalEnabled(); }
    public void setEvalEnabled(boolean value) {
        if (browser != null) browser.setEvalEnabled(value);
        if (persistEnabled) persistNow(enabled());
    }
    public int totalCalls() { return browser == null ? 0 : browser.totalCalls(); }
    public List<BrowserMcpBridge.ActivityEntry> recentActivity() {
        return browser == null ? List.of() : browser.recentActivity();
    }
    public void clearActivity() { if (browser != null) browser.clearActivity(); }

    public void restorePersisted() throws Exception {
        if (settingsStore == null) return;
        McpSettings loaded = settingsStore.load();
        if (loaded == null || !loaded.persist) return;
        persistEnabled = true;
        fixedToken = loaded.token.isEmpty() ? McpSettings.newToken() : loaded.token;
        fixedSocketName = loaded.socketName.isEmpty() ? McpSettings.newSocketName() : loaded.socketName;
        lanEnabled = loaded.lanEnabled;
        if (browser != null) browser.setEvalEnabled(loaded.evalEnabled);
        if (loaded.token.isEmpty() || loaded.socketName.isEmpty()) {
            persistNow(loaded.enabled);
        }
        if (loaded.enabled) {
            start();
        } else {
            notifyChanged();
        }
    }

    public void rotateToken() throws Exception {
        String nextToken = McpSettings.newToken();
        if (persistEnabled) {
            fixedToken = nextToken;
            ensureFixedSocketName();
        }
        boolean wasEnabled = enabled();
        if (wasEnabled) {
            String socketName = persistEnabled ? fixedSocketName : McpSettings.newSocketName();
            closeServersOnly();
            startServers(socketName, nextToken);
        }
        if (persistEnabled) persistNow(wasEnabled);
        notifyChanged();
    }

    private void startServers(String socketName, String token) throws Exception {
        try {
            server = new ScriptMcpServer(main, this::dispatch, socketName, token, this::notifyChanged);
            httpServer = new McpHttpServer(main, this::dispatch, server.token(), lanEnabled, this::notifyChanged);
        } catch (Throwable err) {
            closeServersOnly();
            throw err;
        }
    }

    private void closeServersOnly() {
        if (httpServer != null) { httpServer.close(); httpServer = null; }
        if (server != null) { server.close(); server = null; }
    }

    public void start() throws Exception {
        if (!enabled()) {
            closeServersOnly();
            String useSocket = persistEnabled ? ensureFixedSocketName() : null;
            String useToken = persistEnabled ? ensureFixedToken() : null;
            startServers(useSocket, useToken);
            if (moduleLog != null) {
                moduleLog.foldedInfo(ModuleLog.Source.MCP, "mcp_start", "MCP 服务已开启", "运行中",
                        "监听范围　" + (lanEnabled ? "0.0.0.0（局域网）" : "127.0.0.1（仅本机）")
                                + "\n持久化　" + (persistEnabled ? "固定令牌" : "临时会话"));
            }
            if (persistEnabled) persistNow(true);
            notifyChanged();
        }
    }

    /** Starts only the local abstract-socket server for in-process tests without TCP/INTERNET permission. */
    void startLocalOnly() throws Exception {
        if (!enabled()) {
            closeServersOnly();
            String useSocket = persistEnabled ? ensureFixedSocketName() : null;
            String useToken = persistEnabled ? ensureFixedToken() : null;
            server = new ScriptMcpServer(main, this::dispatch, useSocket, useToken, this::notifyChanged);
            notifyChanged();
        }
    }

    void stopByUser() {
        boolean wasRunning = enabled();
        if (persistEnabled) persistNow(false);
        closeInternal(!persistEnabled);
        if (wasRunning && moduleLog != null) {
            moduleLog.foldedInfo(ModuleLog.Source.MCP, "mcp_stop", "MCP 服务已关闭", "已停用", "用户手动关闭 MCP 桥接服务");
        }
    }

    public void close() {
        closeInternal(false);
    }

    private void closeInternal(boolean clearSessionOptions) {
        closeServersOnly();
        if (clearSessionOptions) {
            lanEnabled = false;
            fixedToken = "";
            fixedSocketName = "";
        }
        if (browser != null) browser.close();
        for (Document doc : new ArrayList<>(documents.values())) drop(doc, "MCP 已关闭");
        notifyChanged();
    }
    public void leave(Object owner) {
        for (Document doc : new ArrayList<>(documents.values())) if (doc.owner.get() == owner) drop(doc, "文档已离开");
    }
    private void drop(Document doc, String error) {
        documents.remove(doc.id);
        if (doc.owner.get() != null) access.cancel(doc.owner.get(), null, null);
        for (Map.Entry<String, Entry> item : new ArrayList<>(entries.entrySet())) if (item.getValue().document == doc) {
            settle(item.getValue(), "cancelled", JSONObject.NULL, error);
            entries.remove(item.getKey());
        }
    }
    public void prune() {
        for (Document doc : new ArrayList<>(documents.values())) {
            Object owner = doc.owner.get();
            for (String script : new ArrayList<>(doc.scripts.keySet())) if (owner == null || !access.allowed(owner, script)) {
                doc.scripts.remove(script);
                if (owner != null) access.cancel(owner, script, null);
                for (Map.Entry<String, Entry> item : new ArrayList<>(entries.entrySet())) {
                    Entry entry = item.getValue();
                    if (entry.document == doc && entry.script.equals(script)) {
                        settle(entry, "cancelled", JSONObject.NULL, "脚本或标签页授权已失效"); entries.remove(item.getKey());
                    }
                }
            }
            if (owner == null || doc.scripts.isEmpty()) drop(doc, "文档或授权已失效");
        }
        long now = System.currentTimeMillis();
        int size = 0;
        for (Entry entry : entries.values()) size += entry.size;
        for (Map.Entry<String, Entry> item : new ArrayList<>(entries.entrySet())) {
            Entry entry = item.getValue();
            if (!entry.pending && (now - entry.updated > 300000 || entries.size() > 100 || size > 2 * 1024 * 1024)) {
                entries.remove(item.getKey()); size -= entry.size;
            }
        }
    }
    private Document document(Object owner) {
        for (Document doc : documents.values()) if (doc.owner.get() == owner) return doc;
        if (documents.size() >= 128) throw new IllegalStateException("MCP 文档数量超过上限");
        Document doc = new Document(owner); documents.put(doc.id, doc); return doc;
    }
    private Document document(String id) {
        Document doc = documents.get(id);
        if (doc == null) throw new IllegalArgumentException("文档已失效，请重新获取 script_handlers");
        return doc;
    }
    private static String text(JSONObject data, String key, int max) throws Exception {
        Object raw = data.get(key);
        if (!(raw instanceof String value) || value.isEmpty() || value.length() > max) throw new IllegalArgumentException("无效的 " + key);
        return value;
    }
    private static String json(Object value) {
        String array = new JSONArray().put(value == null ? JSONObject.NULL : value).toString();
        return array.substring(1, array.length() - 1);
    }
    private static Object snapshot(Object value) throws Exception {
        String json = json(value == null ? JSONObject.NULL : value);
        if (json.length() > RESULT_MAX) throw new IllegalArgumentException("MCP 结果超过 256k 字符");
        return new org.json.JSONTokener(json).nextValue();
    }

    public void message(Object owner, String script, String op, JSONObject data) throws Exception {
        prune();
        if (!enabled() || !access.allowed(owner, script)) throw new IllegalStateException("请在模块设置 → MCP 中开启并授权此标签页，然后刷新网页");
        Document doc = document(owner);
        Map<String, JSONObject> own = doc.scripts.get(script);
        if (op.equals("mcpRegister")) {
            String registration = text(data, "registration", 32);
            JSONArray list = data.getJSONArray("handlers");
            if (list.length() < 1 || list.length() > 32) throw new IllegalArgumentException("每次注册 1–32 个 MCP 处理函数");
            Map<String, JSONObject> next = own == null ? new LinkedHashMap<>() : new LinkedHashMap<>(own);
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                String name = text(item, "name", 64);
                if (!name.matches("[A-Za-z0-9_.-]+")) throw new IllegalArgumentException("无效的 MCP 函数名称");
                JSONObject metadata = new JSONObject().put("name", name).put("registration", registration);
                if (item.has("description")) {
                    Object description = item.get("description");
                    if (!(description instanceof String) || ((String) description).length() > 1024) throw new IllegalArgumentException("MCP 描述超过上限");
                    metadata.put("description", description);
                }
                if (item.has("inputSchema")) {
                    JSONObject schema = item.getJSONObject("inputSchema");
                    if (schema.toString().length() > 16 * 1024) throw new IllegalArgumentException("MCP schema 超过 16k 字符");
                    metadata.put("inputSchema", new JSONObject(schema.toString()));
                }
                next.put(name, metadata);
            }
            if (next.size() > 32) throw new IllegalArgumentException("每脚本最多 32 个 MCP 函数");
            int size = 0;
            for (Document other : documents.values()) for (Map.Entry<String, Map<String, JSONObject>> registered : other.scripts.entrySet()) {
                if (other == doc && registered.getKey().equals(script)) continue;
                for (JSONObject metadata : registered.getValue().values()) size += metadata.toString().length();
            }
            for (JSONObject metadata : next.values()) size += metadata.toString().length();
            if (size > 512 * 1024) throw new IllegalArgumentException("MCP 注册信息总量超过 512k 字符");
            doc.scripts.put(script, next);
        } else if (op.equals("mcpUnregister")) {
            String registration = text(data, "registration", 32);
            JSONArray names = data.getJSONArray("names");
            if (names.length() > 32) throw new IllegalArgumentException("过多的 MCP 函数名称");
            if (own != null) for (int i = 0; i < names.length(); i++) {
                String name = names.getString(i); JSONObject metadata = own.get(name);
                if (metadata != null && registration.equals(metadata.optString("registration"))) own.remove(name);
            }
        } else if (op.equals("mcpReport") || op.equals("mcpReturn")) {
            Object value = snapshot(data.opt("value"));
            String error = data.optString("error", "");
            if (error.length() > 4096) throw new IllegalArgumentException("MCP 错误超过 4096 字符");
            String callId = data.optString("callId");
            Entry call = callId.isEmpty() ? null : entries.get("c:" + callId);
            if (!callId.isEmpty() && (call == null || call.document != doc || !call.script.equals(script)))
                throw new IllegalArgumentException("MCP 调用已过期或不属于此脚本");
            if (op.equals("mcpReturn")) {
                if (call == null) throw new IllegalArgumentException("MCP 返回缺少调用 ID");
                if (call.pending) settle(call, error.isEmpty() ? "fulfilled" : "rejected", value, error);
            } else {
                // A script can report without having registered a handler.
                if (own == null) doc.scripts.put(script, new LinkedHashMap<>());
                JSONObject result = new JSONObject().put("kind", "report").put("scriptId", script).put("documentId", doc.id)
                        .put("value", value).put("seq", ++sequence).put("createdAt", System.currentTimeMillis());
                if (!callId.isEmpty()) result.put("callId", callId);
                if (!error.isEmpty()) result.put("error", error);
                entries.put("r:" + sequence, new Entry(doc, script, result)); prune();
            }
        } else throw new IllegalArgumentException("未知的 MCP 操作");
    }

    private static JSONObject tool(Object value, boolean error) {
        try { return new JSONObject().put("content", new JSONArray().put(new JSONObject().put("type", "text")
                .put("text", json(value)))).put("isError", error); }
        catch (Exception impossible) { throw new IllegalStateException(impossible); }
    }
    private void settle(Entry entry, String status, Object value, String error) {
        if (!entry.pending) return;
        entry.pending = false; entry.updated = System.currentTimeMillis();
        if (entry.document.owner.get() != null) access.cancel(entry.document.owner.get(), entry.script, entry.value.optString("callId"));
        if (entry.expiry != null) main.removeCallbacks(entry.expiry);
        try {
            entry.value.put("status", status).put("value", value).put("seq", ++sequence).put("finishedAt", entry.updated);
            if (!error.isEmpty()) entry.value.put("error", error);
            entry.size = entry.value.toString().length() * 2;
            JSONObject result = tool(entry.value, !error.isEmpty());
            for (Consumer<JSONObject> waiter : entry.waiters) waiter.accept(result);
            entry.waiters.clear();
        } catch (Exception failure) { throw new IllegalStateException(failure); }
    }

    private void call(JSONObject args, Consumer<JSONObject> done) throws Exception {
        Document doc = document(text(args, "documentId", 64));
        String script = text(args, "scriptId", 128), handler = text(args, "handler", 64);
        Map<String, JSONObject> own = doc.scripts.get(script);
        JSONObject metadata = own == null ? null : own.get(handler);
        if (metadata == null || !access.allowed(doc.owner.get(), script)) throw new IllegalArgumentException("MCP 处理函数或授权已失效");
        Object params = snapshot(args.opt("params"));
        String callId = args.has("callId") ? text(args, "callId", 128) : UUID.randomUUID().toString();
        Entry old = entries.get("c:" + callId);
        if (old != null) {
            if (old.document != doc || !old.script.equals(script) || !handler.equals(old.value.optString("handler"))
                    || !json(params).equals(json(old.value.opt("params"))))
                throw new IllegalArgumentException("callId 已被其他调用使用");
            if (!old.pending) done.accept(tool(old.value, !"fulfilled".equals(old.value.optString("status"))));
            else if (old.waiters.size() < 8) old.waiters.add(done);
            else throw new IllegalStateException("MCP 调用等待数量超过上限");
            return;
        }
        if (entries.values().stream().filter(entry -> entry.pending).count() >= 32) throw new IllegalStateException("MCP 调用数量超过上限");
        int timeout = args.optInt("timeoutMs", 10000);
        if (timeout < 1 || timeout > 25000) throw new IllegalArgumentException("MCP 超时范围为 1–25000 ms");
        // Results may have been evicted before their reports; never attach old reports to a reused ID.
        entries.values().removeIf(entry -> "report".equals(entry.value.optString("kind")) && callId.equals(entry.value.optString("callId")));
        long callSequence = ++sequence;
        JSONObject value = new JSONObject().put("kind", "call").put("callId", callId).put("documentId", doc.id)
                .put("scriptId", script).put("handler", handler).put("params", params).put("status", "pending")
                .put("startedAt", System.currentTimeMillis()).put("seq", callSequence);
        Entry entry = new Entry(doc, script, value); entry.pending = true; entry.waiters.add(done);
        entry.expiry = () -> settle(entry, "timed_out", JSONObject.NULL, "MCP 调用超时；正在执行的脚本无法强制撤销");
        entries.put("c:" + callId, entry); main.postDelayed(entry.expiry, timeout);
        access.send(doc.owner.get(), new JSONObject().put("event", "mcpCall").put("script", script)
                .put("handler", handler).put("registration", metadata.getString("registration"))
                .put("callId", callId).put("sequence", callSequence).put("params", params));
    }

    void dispatch(String method, JSONObject params, Consumer<JSONObject> done) {
        try {
            prune();
            if (!enabled()) throw new IllegalStateException("MCP 已关闭");
            if (method.equals("tools/list")) { done.accept(new JSONObject().put("tools", tools())); return; }
            if (!method.equals("tools/call")) throw new IllegalArgumentException("不支持的 MCP 方法");
            String name = params.getString("name");
            JSONObject args = params.optJSONObject("arguments"); if (args == null) args = new JSONObject();
            if (name.startsWith("browser_") && browser != null) {
                browser.call(name, args, done);
                return;
            }
            long startedAt = System.currentTimeMillis();
            String summary = args.optString("handler", args.optString("documentId", name));
            Consumer<JSONObject> tracked = result -> {
                if (browser != null) {
                    boolean ok = !result.optBoolean("isError", false);
                    browser.recordActivity(name, summary, ok, startedAt);
                }
                done.accept(result);
            };
            if (name.equals("script_handlers")) {
                JSONArray list = new JSONArray();
                for (Document doc : documents.values()) for (Map.Entry<String, Map<String, JSONObject>> item : doc.scripts.entrySet()) {
                    JSONArray handlers = new JSONArray();
                    for (JSONObject metadata : item.getValue().values()) {
                        JSONObject shown = new JSONObject(metadata.toString()); shown.remove("registration"); handlers.put(shown);
                    }
                    list.put(new JSONObject().put("documentId", doc.id).put("scriptId", item.getKey())
                            .put("url", access.url(doc.owner.get())).put("handlers", handlers));
                }
                tracked.accept(tool(new JSONObject().put("scripts", list), false));
            } else if (name.equals("script_call")) call(args, tracked);
            else if (name.equals("script_results")) {
                Document doc = document(text(args, "documentId", 64));
                JSONArray results = new JSONArray();
                for (Entry entry : entries.values()) if (entry.document == doc) results.put(entry.value);
                tracked.accept(tool(new JSONObject().put("results", results), false));
            } else throw new IllegalArgumentException("未知的 MCP 工具");
        } catch (Exception failure) {
            done.accept(tool(failure.getMessage() == null ? "MCP 操作失败" : failure.getMessage(), true));
        }
    }
    private JSONArray tools() throws Exception {
        JSONArray all = browser != null ? BrowserMcpBridge.tools() : new JSONArray();
        JSONObject id = new JSONObject().put("type", "string");
        JSONObject args = new JSONObject().put("documentId", id).put("scriptId", id).put("handler", id)
                .put("params", new JSONObject()).put("callId", id)
                .put("timeoutMs", new JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 25000));
        all.put(definition("script_handlers", "List handlers from authorized normal Chrome tabs", new JSONObject(), new JSONArray()))
                .put(definition("script_call", "Call a registered userscript handler. Reuse callId to deduplicate retries. The handler may change the page.", args,
                        new JSONArray().put("documentId").put("scriptId").put("handler")))
                .put(definition("script_results", "Read retained results and reports (up to 5 minutes)", new JSONObject().put("documentId", id),
                        new JSONArray().put("documentId")));
        return all;
    }
    private static JSONObject definition(String name, String description, JSONObject properties, JSONArray required) throws Exception {
        return McpProtocol.toolDefinition(name, description, properties, required);
    }
}
