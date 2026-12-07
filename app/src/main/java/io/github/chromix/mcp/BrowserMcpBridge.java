// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.mcp;


import io.github.chromix.core.ReloadWorkers;
import io.github.chromix.core.ScriptDevTools;
import android.os.Handler;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Global normal-tab browser automation bridge for MCP clients. Always excludes incognito tabs. */
public final class BrowserMcpBridge {
    public record TabInfo(int tabId, int index, boolean active, String title, String url) { }
    public record ActivityEntry(long timeMs, String tool, String summary, boolean ok, long durationMs) { }

    public interface Host {
        List<TabInfo> listNormalTabs() throws Exception;
        TabInfo openTab(String url, boolean active) throws Exception;
        void activateTab(int tabId) throws Exception;
        void closeTab(int tabId) throws Exception;
        boolean isNormalTab(int tabId) throws Exception;
    }

    public interface CdpSession {
        JSONObject command(String method, JSONObject params) throws Exception;
        boolean isClosed();
        void close();
    }

    public interface CdpFactory {
        CdpSession open(int tabId, Consumer<String> onClosed) throws Exception;
    }

    private static final int MAX_CONNECTIONS = 8;
    private static final int MAX_ACTIVITY = 30;
    private static final int MAX_SCREENSHOT_BASE64 = 6 * 1024 * 1024;
    private static final int MAX_EVAL_CHARS = 64 * 1024;
    private static final int MAX_RESULT_CHARS = 256 * 1024;

    private final Handler main;
    private final Host host;
    private final CdpFactory cdpFactory;
    private final Runnable onChanged;
    private final ExecutorService cdpWorker = Executors.newFixedThreadPool(2, task -> {
        Thread thread = ReloadWorkers.thread(task, "chromix-mcp-cdp");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<Integer, CdpSession> connections = new java.util.LinkedHashMap<>(16, 0.75f, true);
    private final ArrayDeque<ActivityEntry> activity = new ArrayDeque<>(MAX_ACTIVITY);
    private final AtomicInteger totalCalls = new AtomicInteger();
    private volatile boolean evalEnabled;
    private volatile boolean shutdown;
    private static volatile String cachedBrowserJs;

    private static String browserJs() throws IOException {
        String existing = cachedBrowserJs;
        if (existing != null) return existing;
        try (java.io.InputStream input = BrowserMcpBridge.class.getResourceAsStream("/io/github/chromix/mcp-browser.js")) {
            if (input == null) throw new IOException("缺少 mcp-browser.js 资源");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = input.read(buf)) != -1) out.write(buf, 0, n);
            String loaded = out.toString(java.nio.charset.StandardCharsets.UTF_8.name());
            cachedBrowserJs = loaded;
            return loaded;
        }
    }

    private static String browserCall(String methodCall) throws IOException {
        return "(" + browserJs() + ")." + methodCall;
    }

    public BrowserMcpBridge(Handler main, Host host, Runnable onChanged) {
        this(main, host, BrowserMcpBridge::openRealCdp, onChanged);
    }

    public BrowserMcpBridge(Handler main, Host host, CdpFactory cdpFactory, Runnable onChanged) {
        this.main = main;
        this.host = host;
        this.cdpFactory = cdpFactory;
        this.onChanged = onChanged;
    }

    private static CdpSession openRealCdp(int tabId, Consumer<String> onClosed) throws Exception {
        ScriptDevTools devTools = new ScriptDevTools(tabId, ignored -> {}, onClosed);
        return new CdpSession() {
            @Override public JSONObject command(String method, JSONObject params) throws Exception {
                return devTools.command(method, params);
            }
            @Override public boolean isClosed() { return devTools.isClosed(); }
            @Override public void close() { devTools.close(); }
        };
    }

    boolean evalEnabled() { return evalEnabled; }
    void setEvalEnabled(boolean enabled) {
        evalEnabled = enabled;
        notifyChanged();
    }
    int totalCalls() { return totalCalls.get(); }

    List<ActivityEntry> recentActivity() {
        synchronized (activity) {
            return new ArrayList<>(activity);
        }
    }

    void clearActivity() {
        synchronized (activity) {
            activity.clear();
        }
        notifyChanged();
    }

    List<TabInfo> normalTabs() {
        try {
            return onMain(host::listNormalTabs);
        } catch (Exception error) {
            return List.of();
        }
    }

    void recordActivity(String tool, String summary, boolean ok, long startMs) {
        long duration = Math.max(0L, System.currentTimeMillis() - startMs);
        totalCalls.incrementAndGet();
        synchronized (activity) {
            if (activity.size() >= MAX_ACTIVITY) activity.removeLast();
            activity.addFirst(new ActivityEntry(System.currentTimeMillis(), tool,
                    trimText(summary, 96), ok, duration));
        }
        notifyChanged();
    }

    void close() {
        evalEnabled = false;
        closeConnections();
        notifyChanged();
    }

    public void shutdown() {
        shutdown = true;
        close();
        cdpWorker.shutdownNow();
    }

    private void closeConnections() {
        List<CdpSession> toClose;
        synchronized (connections) {
            toClose = new ArrayList<>(connections.values());
            connections.clear();
        }
        for (CdpSession session : toClose) {
            try { session.close(); } catch (Throwable ignored) { }
        }
    }

    private void closeTabConnection(int tabId) {
        CdpSession session;
        synchronized (connections) {
            session = connections.remove(tabId);
        }
        if (session != null) {
            try { session.close(); } catch (Throwable ignored) { }
        }
    }

    private void removeConnection(int tabId, CdpSession session) {
        synchronized (connections) {
            if (connections.get(tabId) == session) connections.remove(tabId);
        }
    }

    private void notifyChanged() {
        if (!shutdown) McpProtocol.notifyMain(main, onChanged);
    }

    static String requireWebUrl(String raw) {
        if (raw == null || raw.trim().isEmpty()) throw new IllegalArgumentException("网址不能为空");
        return io.github.chromix.core.RemoteUrls.httpUrl(raw.trim());
    }

    static JSONArray tools() throws Exception {
        JSONObject intType = new JSONObject().put("type", "integer");
        JSONObject numType = new JSONObject().put("type", "number");
        JSONObject strType = new JSONObject().put("type", "string");
        JSONObject boolType = new JSONObject().put("type", "boolean");

        return new JSONArray()
                .put(definition("browser_tabs",
                        "List all open normal Chrome tabs (incognito tabs are excluded)",
                        new JSONObject(), new JSONArray()))
                .put(definition("browser_new_tab",
                        "Open a new normal Chrome tab with an http/https URL",
                        new JSONObject().put("url", strType).put("active", boolType),
                        new JSONArray().put("url")))
                .put(definition("browser_activate_tab",
                        "Switch Chrome focus to the specified normal tabId",
                        new JSONObject().put("tabId", intType),
                        new JSONArray().put("tabId")))
                .put(definition("browser_close_tab",
                        "Close the specified normal tabId",
                        new JSONObject().put("tabId", intType),
                        new JSONArray().put("tabId")))
                .put(definition("browser_navigate",
                        "Navigate a normal Chrome tab (defaults to active tab) to an http/https URL",
                        new JSONObject().put("url", strType).put("tabId", intType),
                        new JSONArray().put("url")))
                .put(definition("browser_history",
                        "Navigate back, forward, or reload a normal Chrome tab",
                        new JSONObject().put("action", new JSONObject().put("type", "string")
                                        .put("enum", new JSONArray().put("back").put("forward").put("reload")))
                                .put("tabId", intType),
                        new JSONArray().put("action")))
                .put(definition("browser_snapshot",
                        "Inspect current page metadata, text snippet, and interactive DOM elements with ref IDs (e1..eN)",
                        new JSONObject().put("tabId", intType)
                                .put("maxElements", new JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 200))
                                .put("includeText", boolType),
                        new JSONArray()))
                .put(definition("browser_screenshot",
                        "Capture a screenshot of the Chrome tab as an MCP image",
                        new JSONObject().put("tabId", intType)
                                .put("format", new JSONObject().put("type", "string").put("enum", new JSONArray().put("jpeg").put("png")))
                                .put("quality", new JSONObject().put("type", "integer").put("minimum", 10).put("maximum", 100))
                                .put("fullPage", boolType),
                        new JSONArray()))
                .put(definition("browser_click",
                        "Click a page element by snapshot ref, CSS selector, or viewport coordinates (x, y)",
                        new JSONObject().put("tabId", intType).put("ref", strType).put("selector", strType)
                                .put("x", numType).put("y", numType),
                        new JSONArray()))
                .put(definition("browser_type",
                        "Focus an optional ref/selector, optionally clear it, type text, and optionally press Enter",
                        new JSONObject().put("tabId", intType).put("text", strType).put("ref", strType)
                                .put("selector", strType).put("clear", boolType).put("submit", boolType),
                        new JSONArray().put("text")))
                .put(definition("browser_scroll",
                        "Scroll the page or bring a ref/selector element into view",
                        new JSONObject().put("tabId", intType)
                                .put("direction", new JSONObject().put("type", "string")
                                        .put("enum", new JSONArray().put("down").put("up").put("top").put("bottom")))
                                .put("amount", intType).put("x", intType).put("y", intType)
                                .put("ref", strType).put("selector", strType),
                        new JSONArray()))
                .put(definition("browser_eval",
                        "Execute JavaScript inside the page (requires the browser_eval toggle in chromix MCP settings)",
                        new JSONObject().put("tabId", intType).put("expression", strType)
                                .put("awaitPromise", boolType)
                                .put("timeoutMs", new JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 20000)),
                        new JSONArray().put("expression")));
    }

    private static JSONObject definition(String name, String description, JSONObject properties, JSONArray required) throws Exception {
        return McpProtocol.toolDefinition(name, description, properties, required);
    }

    void call(String name, JSONObject args, Consumer<JSONObject> done) {
        long start = System.currentTimeMillis();
        if (shutdown) {
            done.accept(textResult("MCP 已关闭", true));
            return;
        }
        if ("browser_eval".equals(name) && !evalEnabled) {
            String message = "请在 chromix → MCP 设置中开启「允许执行页面 JS (browser_eval)」";
            recordActivity(name, "未开启 JS 执行权限", false, start);
            done.accept(textResult(message, true));
            return;
        }
        try {
            switch (name) {
                case "browser_tabs" -> {
                    JSONObject payload = tabsPayload(onMain(host::listNormalTabs));
                    recordActivity(name, payload.optInt("count") + " 个普通标签页", true, start);
                    done.accept(textResult(payload, false));
                }
                case "browser_new_tab" -> {
                    String url = requireWebUrl(args.optString("url", ""));
                    boolean active = !args.has("active") || args.optBoolean("active", true);
                    TabInfo tab = onMain(() -> host.openTab(url, active));
                    recordActivity(name, "新建 #" + tab.tabId + " " + hostOf(url), true, start);
                    done.accept(textResult(tabJson(tab), false));
                }
                case "browser_activate_tab" -> {
                    int tabId = requireTabIdArg(args);
                    onMain(() -> {
                        if (!host.isNormalTab(tabId)) throw new IllegalArgumentException("标签页不存在或为无痕模式");
                        host.activateTab(tabId);
                        return null;
                    });
                    recordActivity(name, "切换到标签页 #" + tabId, true, start);
                    done.accept(textResult(new JSONObject().put("activated", true).put("tabId", tabId), false));
                }
                case "browser_close_tab" -> {
                    int tabId = requireTabIdArg(args);
                    onMain(() -> {
                        if (!host.isNormalTab(tabId)) throw new IllegalArgumentException("标签页不存在或为无痕模式");
                        host.closeTab(tabId);
                        return null;
                    });
                    closeTabConnection(tabId);
                    recordActivity(name, "关闭标签页 #" + tabId, true, start);
                    done.accept(textResult(new JSONObject().put("closed", true).put("tabId", tabId), false));
                }
                case "browser_navigate", "browser_history", "browser_snapshot", "browser_screenshot",
                        "browser_click", "browser_type", "browser_scroll", "browser_eval" ->
                        runCdpTool(name, args, start, done);
                default -> {
                    recordActivity(name, "未知工具", false, start);
                    done.accept(textResult("未知的浏览器工具：" + name, true));
                }
            }
        } catch (Exception error) {
            String message = error.getMessage() == null ? "浏览器操作失败" : error.getMessage();
            recordActivity(name, message, false, start);
            done.accept(textResult(message, true));
        }
    }

    private void runCdpTool(String name, JSONObject args, long start, Consumer<JSONObject> done) {
        cdpWorker.execute(() -> {
            try {
                if (shutdown) {
                    done.accept(textResult("MCP 已关闭", true));
                    return;
                }
                int tabId = resolveTargetTabId(args);
                Outcome outcome = withCdp(tabId, cdp -> executeCdpTool(name, tabId, args, cdp));
                recordActivity(name, outcome.summary, true, start);
                done.accept(outcome.mcpResult);
            } catch (Exception error) {
                String message = error.getMessage() == null ? "浏览器控制失败" : error.getMessage();
                recordActivity(name, message, false, start);
                done.accept(textResult(message, true));
            }
        });
    }

    private record Outcome(JSONObject mcpResult, String summary) { }

    @FunctionalInterface
    private interface CdpTask {
        Outcome run(CdpSession cdp) throws Exception;
    }

    private Outcome withCdp(int tabId, CdpTask task) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            CdpSession cdp = acquireCdp(tabId);
            try {
                return task.run(cdp);
            } catch (IOException error) {
                removeConnection(tabId, cdp);
                try { cdp.close(); } catch (Throwable ignored) { }
                if (attempt == 1 || shutdown) throw error;
            }
        }
        throw new IOException("Chrome 调试连接不可用");
    }

    private CdpSession acquireCdp(int tabId) throws Exception {
        synchronized (connections) {
            CdpSession existing = connections.get(tabId);
            if (existing != null && !existing.isClosed()) return existing;
            if (existing != null) connections.remove(tabId);
        }
        final CdpSession[] holder = new CdpSession[1];
        CdpSession created = cdpFactory.open(tabId, ignored -> {
            if (holder[0] != null) removeConnection(tabId, holder[0]);
        });
        holder[0] = created;
        try {
            created.command("Page.enable", new JSONObject());
            created.command("Runtime.enable", new JSONObject());
        } catch (Exception failure) {
            try { created.close(); } catch (Throwable ignored) { }
            throw failure;
        }
        CdpSession displaced = null;
        CdpSession evicted = null;
        synchronized (connections) {
            if (shutdown) {
                displaced = created;
            } else {
                CdpSession winner = connections.get(tabId);
                if (winner != null && !winner.isClosed()) {
                    displaced = created;
                    created = winner;
                } else {
                    if (connections.size() >= MAX_CONNECTIONS) {
                        Integer oldestKey = connections.keySet().iterator().next();
                        evicted = connections.remove(oldestKey);
                    }
                    connections.put(tabId, created);
                }
            }
        }
        if (evicted != null) { try { evicted.close(); } catch (Throwable ignored) { } }
        if (displaced != null) {
            try { displaced.close(); } catch (Throwable ignored) { }
            if (shutdown) throw new IOException("MCP 已关闭");
        }
        return created;
    }

    private Outcome executeCdpTool(String name, int tabId, JSONObject args, CdpSession cdp) throws Exception {
        return switch (name) {
            case "browser_navigate" -> doNavigate(tabId, args, cdp);
            case "browser_history" -> doHistory(tabId, args, cdp);
            case "browser_snapshot" -> doSnapshot(tabId, args, cdp);
            case "browser_screenshot" -> doScreenshot(tabId, args, cdp);
            case "browser_click" -> doClick(tabId, args, cdp);
            case "browser_type" -> doType(tabId, args, cdp);
            case "browser_scroll" -> doScroll(tabId, args, cdp);
            case "browser_eval" -> doEval(tabId, args, cdp);
            default -> throw new IllegalArgumentException("未知的浏览器工具：" + name);
        };
    }

    private Outcome doNavigate(int tabId, JSONObject args, CdpSession cdp) throws Exception {
        String url = requireWebUrl(args.optString("url", ""));
        JSONObject nav = cdp.command("Page.navigate", new JSONObject().put("url", url));
        if (!nav.optString("errorText").isEmpty()) {
            throw new IllegalStateException("页面加载失败：" + nav.optString("errorText"));
        }
        waitForDocumentSettle(cdp, 2500);
        JSONObject page = evalJson(cdp, "({url: location.href, title: document.title, readyState: document.readyState})", 3000);
        page.put("tabId", tabId);
        if (nav.has("frameId")) page.put("frameId", nav.optString("frameId"));
        return new Outcome(textResult(page, false), "#" + tabId + " → " + hostOf(page.optString("url", url)));
    }

    private Outcome doHistory(int tabId, JSONObject args, CdpSession cdp) throws Exception {
        String action = args.optString("action", "");
        if ("reload".equals(action)) {
            cdp.command("Page.reload", new JSONObject());
            waitForDocumentSettle(cdp, 2000);
        } else if ("back".equals(action) || "forward".equals(action)) {
            JSONObject history = cdp.command("Page.getNavigationHistory", new JSONObject());
            int index = history.getInt("currentIndex") + ("back".equals(action) ? -1 : 1);
            JSONArray entries = history.getJSONArray("entries");
            if (index < 0 || index >= entries.length()) {
                throw new IllegalStateException("back".equals(action) ? "没有可后退的页面" : "没有可前进的页面");
            }
            int entryId = entries.getJSONObject(index).getInt("id");
            cdp.command("Page.navigateToHistoryEntry", new JSONObject().put("entryId", entryId));
            waitForDocumentSettle(cdp, 2000);
        } else {
            throw new IllegalArgumentException("action 必须是 back、forward 或 reload");
        }
        JSONObject page = evalJson(cdp, "({url: location.href, title: document.title, readyState: document.readyState})", 3000);
        page.put("tabId", tabId).put("action", action);
        return new Outcome(textResult(page, false), "#" + tabId + " " + action);
    }

    private Outcome doSnapshot(int tabId, JSONObject args, CdpSession cdp) throws Exception {
        int maxElements = Math.max(1, Math.min(200, args.optInt("maxElements", 80)));
        boolean includeText = !args.has("includeText") || args.optBoolean("includeText", true);
        JSONObject snapshot = evalJson(cdp, browserCall("snapshot(" + maxElements + "," + includeText + ")"), 6000);
        snapshot.put("tabId", tabId);
        int elementCount = snapshot.has("elements") ? snapshot.getJSONArray("elements").length() : 0;
        return new Outcome(textResult(snapshot, false), "#" + tabId + " " + elementCount + " 个元素");
    }

    private Outcome doScreenshot(int tabId, JSONObject args, CdpSession cdp) throws Exception {
        String format = args.optString("format", "jpeg").toLowerCase(Locale.ROOT);
        if (!"jpeg".equals(format) && !"png".equals(format)) {
            throw new IllegalArgumentException("format 必须是 jpeg 或 png");
        }
        int quality = Math.max(10, Math.min(100, args.optInt("quality", 75)));
        boolean fullPage = args.optBoolean("fullPage", false);
        JSONObject params = new JSONObject().put("format", format);
        if ("jpeg".equals(format)) params.put("quality", quality);
        if (fullPage) params.put("captureBeyondViewport", true);
        JSONObject shot = cdp.command("Page.captureScreenshot", params);
        String base64 = shot.optString("data");
        if (base64.isEmpty()) throw new IllegalStateException("截图数据为空");
        if (base64.length() > MAX_SCREENSHOT_BASE64) {
            throw new IllegalStateException("截图过大，请关闭 fullPage 或改用 jpeg 较低画质");
        }
        String mime = "png".equals(format) ? "image/png" : "image/jpeg";
        JSONObject meta = new JSONObject().put("tabId", tabId).put("format", format).put("fullPage", fullPage)
                .put("base64Bytes", base64.length());
        JSONArray content = new JSONArray()
                .put(new JSONObject().put("type", "image").put("data", base64).put("mimeType", mime))
                .put(new JSONObject().put("type", "text").put("text", meta.toString()));
        return new Outcome(new JSONObject().put("content", content).put("isError", false),
                "#" + tabId + " " + format.toUpperCase(Locale.ROOT) + " (" + (base64.length() / 1024) + " KiB)");
    }

    private Outcome doClick(int tabId, JSONObject args, CdpSession cdp) throws Exception {
        String ref = args.optString("ref", "");
        String selector = args.optString("selector", "");
        double x, y;
        String tag = "", text = "";
        if (!ref.isEmpty() || !selector.isEmpty()) {
            JSONObject target = locateElement(cdp, ref, selector);
            x = target.getDouble("x");
            y = target.getDouble("y");
            tag = target.optString("tag");
            text = target.optString("text");
        } else if (args.has("x") && args.has("y")) {
            x = args.getDouble("x");
            y = args.getDouble("y");
        } else {
            throw new IllegalArgumentException("请提供 ref、selector 或坐标 x/y");
        }
        dispatchTap(cdp, x, y);
        JSONObject info = evalJson(cdp, "({url: location.href, title: document.title})", 3000);
        JSONObject reply = new JSONObject().put("clicked", true).put("tabId", tabId)
                .put("x", Math.round(x)).put("y", Math.round(y))
                .put("url", info.optString("url")).put("title", info.optString("title"));
        if (!tag.isEmpty()) reply.put("tag", tag);
        if (!text.isEmpty()) reply.put("text", text);
        return new Outcome(textResult(reply, false),
                !ref.isEmpty() ? "#" + tabId + " " + ref : "#" + tabId + " (" + Math.round(x) + "," + Math.round(y) + ")");
    }

    private Outcome doType(int tabId, JSONObject args, CdpSession cdp) throws Exception {
        String text = args.getString("text");
        if (text.length() > 32 * 1024) throw new IllegalArgumentException("输入文本超过 32k 字符");
        String ref = args.optString("ref", "");
        String selector = args.optString("selector", "");
        boolean clear = args.optBoolean("clear", false);
        boolean submit = args.optBoolean("submit", false);
        if (!ref.isEmpty() || !selector.isEmpty()) {
            JSONObject target = locateElement(cdp, ref, selector);
            dispatchTap(cdp, target.getDouble("x"), target.getDouble("y"));
            evalRaw(cdp, browserCall("prepInput(" + JSONObject.quote(ref) + "," + JSONObject.quote(selector) + "," + clear + ")"), false, 3000);
        } else if (clear) {
            evalRaw(cdp, browserCall("clearActive()"), false, 3000);
        }
        cdp.command("Input.insertText", new JSONObject().put("text", text));
        if (submit) {
            JSONObject down = new JSONObject().put("type", "rawKeyDown").put("key", "Enter")
                    .put("code", "Enter").put("windowsVirtualKeyCode", 13).put("nativeVirtualKeyCode", 13);
            JSONObject up = new JSONObject().put("type", "keyUp").put("key", "Enter")
                    .put("code", "Enter").put("windowsVirtualKeyCode", 13).put("nativeVirtualKeyCode", 13);
            cdp.command("Input.dispatchKeyEvent", down);
            cdp.command("Input.dispatchKeyEvent", up);
        }
        JSONObject reply = new JSONObject().put("typed", true).put("tabId", tabId)
                .put("length", text.length()).put("submitted", submit);
        return new Outcome(textResult(reply, false), "#" + tabId + " 输入 " + text.length() + " 字");
    }

    private Outcome doScroll(int tabId, JSONObject args, CdpSession cdp) throws Exception {
        String ref = args.optString("ref", "");
        String selector = args.optString("selector", "");
        String js;
        if (!ref.isEmpty() || !selector.isEmpty()) {
            js = browserCall("scrollToTarget(" + JSONObject.quote(ref) + "," + JSONObject.quote(selector) + ")");
        } else if (args.has("x") || args.has("y")) {
            int dx = args.optInt("x", 0), dy = args.optInt("y", 0);
            js = browserCall("scrollBy(" + dx + "," + dy + ")");
        } else {
            String dir = args.optString("direction", "down");
            int amount = args.optInt("amount", 0);
            js = browserCall("scrollDirection(" + JSONObject.quote(dir) + "," + amount + ")");
        }
        JSONObject state = evalJson(cdp, js, 3000);
        state.put("tabId", tabId);
        return new Outcome(textResult(state, false), "#" + tabId + " y=" + state.optInt("scrollY"));
    }

    private Outcome doEval(int tabId, JSONObject args, CdpSession cdp) throws Exception {
        if (!evalEnabled) {
            throw new IllegalStateException("请在 chromix → MCP 设置中开启「允许执行页面 JS (browser_eval)」");
        }
        String expression = args.getString("expression");
        if (expression.trim().isEmpty()) throw new IllegalArgumentException("expression 不能为空");
        if (expression.length() > MAX_EVAL_CHARS) throw new IllegalArgumentException("JS 表达式超过 64k 字符");
        int timeoutMs = Math.max(1, Math.min(20000, args.optInt("timeoutMs", 10000)));
        boolean awaitPromise = !args.has("awaitPromise") || args.optBoolean("awaitPromise", true);
        JSONObject eval = evalRaw(cdp, expression, awaitPromise, timeoutMs);
        JSONObject resultObj = eval.optJSONObject("result");
        Object value = resultObj != null && resultObj.has("value")
                ? resultObj.get("value")
                : (resultObj != null ? resultObj.optString("description", resultObj.optString("type", "undefined")) : JSONObject.NULL);
        String json = new JSONArray().put(value == null ? JSONObject.NULL : value).toString();
        if (json.length() > MAX_RESULT_CHARS) {
            throw new IllegalStateException("JS 返回结果超过 256k 字符，请在表达式中截断或摘要");
        }
        JSONObject reply = new JSONObject().put("tabId", tabId).put("result", value == null ? JSONObject.NULL : value);
        return new Outcome(textResult(reply, false), "#" + tabId + " eval (" + json.length() + " chars)");
    }

    private JSONObject locateElement(CdpSession cdp, String ref, String selector) throws Exception {
        return evalJson(cdp, browserCall("locate(" + JSONObject.quote(ref) + "," + JSONObject.quote(selector) + ")"), 4000);
    }

    private static void dispatchTap(CdpSession cdp, double x, double y) throws Exception {
        cdp.command("Input.dispatchMouseEvent", new JSONObject().put("type", "mouseMoved").put("x", x).put("y", y));
        cdp.command("Input.dispatchMouseEvent", new JSONObject().put("type", "mousePressed")
                .put("x", x).put("y", y).put("button", "left").put("clickCount", 1));
        cdp.command("Input.dispatchMouseEvent", new JSONObject().put("type", "mouseReleased")
                .put("x", x).put("y", y).put("button", "left").put("clickCount", 1));
    }

    private static void waitForDocumentSettle(CdpSession cdp, long budgetMs) {
        long deadline = System.currentTimeMillis() + budgetMs;
        try {
            Thread.sleep(200);
            while (System.currentTimeMillis() < deadline) {
                JSONObject res = evalRaw(cdp, "document.readyState", false, 1500);
                String state = res.optJSONObject("result") == null ? "" : res.optJSONObject("result").optString("value");
                if ("interactive".equals(state) || "complete".equals(state)) break;
                Thread.sleep(150);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) { }
    }

    private static JSONObject evalJson(CdpSession cdp, String expression, int timeoutMs) throws Exception {
        JSONObject res = evalRaw(cdp, expression, false, timeoutMs);
        Object value = res.getJSONObject("result").opt("value");
        if (value instanceof JSONObject obj) return obj;
        throw new IllegalStateException("页面状态返回格式无效");
    }

    private static JSONObject evalRaw(CdpSession cdp, String expression, boolean awaitPromise, int timeoutMs) throws Exception {
        JSONObject params = new JSONObject().put("expression", expression)
                .put("returnByValue", true).put("awaitPromise", awaitPromise)
                .put("userGesture", true).put("timeout", timeoutMs);
        JSONObject response = cdp.command("Runtime.evaluate", params);
        if (response.has("exceptionDetails")) {
            JSONObject details = response.getJSONObject("exceptionDetails");
            JSONObject ex = details.optJSONObject("exception");
            String desc = ex != null ? ex.optString("description", ex.optString("value", details.optString("text")))
                    : details.optString("text", "脚本执行异常");
            throw new IllegalStateException(trimText(desc, 400));
        }
        return response;
    }

    private int resolveTargetTabId(JSONObject args) throws Exception {
        return onMain(() -> {
            if (args.has("tabId") && !args.isNull("tabId")) {
                int id = args.getInt("tabId");
                if (!host.isNormalTab(id)) throw new IllegalArgumentException("指定标签页不存在或为无痕模式");
                return id;
            }
            List<TabInfo> tabs = host.listNormalTabs();
            for (TabInfo tab : tabs) if (tab.active()) return tab.tabId();
            if (!tabs.isEmpty()) return tabs.get(0).tabId();
            throw new IllegalStateException("Chrome 中没有可控制的普通标签页");
        });
    }

    private static int requireTabIdArg(JSONObject args) throws Exception {
        if (!args.has("tabId") || args.isNull("tabId")) throw new IllegalArgumentException("缺少 tabId 参数");
        return args.getInt("tabId");
    }

    private <T> T onMain(Callable<T> action) throws Exception {
        if (main == null || main.getLooper().getThread() == Thread.currentThread()) {
            return action.call();
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        if (!main.post(() -> {
            try { future.complete(action.call()); }
            catch (Throwable error) { future.completeExceptionally(error); }
        })) {
            throw new IllegalStateException("Chrome 主线程已停止");
        }
        try {
            return future.get(5, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof Exception ex) throw ex;
            if (cause instanceof Error err) throw err;
            throw new IllegalStateException(cause);
        }
    }

    private static JSONObject tabsPayload(List<TabInfo> tabs) throws Exception {
        JSONArray array = new JSONArray();
        int activeId = -1;
        for (TabInfo tab : tabs) {
            if (tab.active()) activeId = tab.tabId();
            array.put(tabJson(tab));
        }
        return new JSONObject().put("activeTabId", activeId).put("count", tabs.size()).put("tabs", array);
    }

    private static JSONObject tabJson(TabInfo tab) throws Exception {
        return new JSONObject().put("tabId", tab.tabId()).put("index", tab.index())
                .put("active", tab.active()).put("title", tab.title()).put("url", tab.url());
    }

    static JSONObject textResult(Object value, boolean error) {
        try {
            String text = value instanceof String str ? str : String.valueOf(value);
            return McpProtocol.textResult(text, error);
        } catch (Exception impossible) { throw new IllegalStateException(impossible); }
    }

    private static String hostOf(String url) {
        try {
            String host = java.net.URI.create(url).getHost();
            return host == null || host.isEmpty() ? trimText(url, 32) : host;
        } catch (Exception ignored) {
            return trimText(url, 32);
        }
    }

    private static String trimText(String text, int max) {
        if (text == null) return "";
        String flat = text.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() <= max ? flat : flat.substring(0, max - 1) + "…";
    }
}
