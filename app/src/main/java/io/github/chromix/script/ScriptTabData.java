package io.github.chromix.script;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

/** Main-thread, process-local data. Weak tab keys do not keep closed Chrome tabs alive. */
final class ScriptTabData {
    static final int MAX_VALUE_BYTES = 32 * 1024;
    private static final int MAX_SCRIPT_BYTES = 256 * 1024, MAX_TOTAL_BYTES = 4 * 1024 * 1024;
    private static final int MAX_SCRIPT_TABS = 128;
    private static final class Data {
        final String id;
        final Map<String, String> scripts = new HashMap<>();
        Data(String id) { this.id = id; }
    }
    private final Map<Object, Data> tabs = new WeakHashMap<>();

    JSONObject get(Object tab, String tabId, String script) throws Exception {
        Data data = tabs.get(tab);
        if (data == null || !data.scripts.containsKey(script)) {
            save(tab, tabId, script, new JSONObject());
            data = tabs.get(tab);
        }
        return new JSONObject(data.scripts.get(script));
    }

    void save(Object tab, String tabId, String script, JSONObject value) throws Exception {
        if (tab == null) throw new IllegalArgumentException("标签页不可用");
        String encoded = value.toString();
        int size = encoded == null ? Integer.MAX_VALUE : bytes(encoded);
        if (size > MAX_VALUE_BYTES) throw new IllegalArgumentException("标签页数据超过 32 KiB");
        int scriptBytes = size, totalBytes = size, scriptTabs = 1;
        for (Map.Entry<Object, Data> item : tabs.entrySet()) {
            for (Map.Entry<String, String> entry : item.getValue().scripts.entrySet()) {
                if (item.getKey() == tab && entry.getKey().equals(script)) continue;
                int length = bytes(entry.getValue()); totalBytes += length;
                if (entry.getKey().equals(script)) { scriptBytes += length; scriptTabs++; }
            }
        }
        if (scriptBytes > MAX_SCRIPT_BYTES || scriptTabs > MAX_SCRIPT_TABS || totalBytes > MAX_TOTAL_BYTES) {
            throw new IllegalArgumentException("标签页数据超过配额（每脚本 256 KiB / 128 页，总计 4 MiB）");
        }
        tabs.computeIfAbsent(tab, ignored -> new Data(tabId)).scripts.put(script, encoded);
    }

    JSONObject all(String script) throws Exception {
        JSONObject result = new JSONObject();
        for (Data data : tabs.values()) {
            String value = data.scripts.get(script);
            if (value != null) result.put(data.id, new JSONObject(value));
        }
        return result;
    }

    void prune(Predicate<Object> closed, Predicate<String> installed) {
        tabs.entrySet().removeIf(entry -> {
            if (closed.test(entry.getKey())) return true;
            entry.getValue().scripts.keySet().removeIf(script -> !installed.test(script));
            return entry.getValue().scripts.isEmpty();
        });
    }

    private static int bytes(String value) { return value.getBytes(StandardCharsets.UTF_8).length; }
}
