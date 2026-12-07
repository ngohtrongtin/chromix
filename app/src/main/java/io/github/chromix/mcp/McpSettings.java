package io.github.chromix.mcp;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/** Optional persisted state for Chromix MCP across Chrome restarts. */
public final class McpSettings {
    public static final McpSettings DISABLED = new McpSettings(false, false, false, false, "", "");

    public final boolean persist;
    public final boolean enabled;
    public final boolean lanEnabled;
    public final boolean evalEnabled;
    public final String token;
    public final String socketName;

    public McpSettings(
            boolean persist,
            boolean enabled,
            boolean lanEnabled,
            boolean evalEnabled,
            String token,
            String socketName) {
        this.persist = persist;
        this.enabled = persist && enabled;
        this.lanEnabled = persist && lanEnabled;
        this.evalEnabled = persist && evalEnabled;
        this.token = token == null ? "" : token;
        this.socketName = socketName == null ? "" : socketName;
    }

    static String newToken() {
        return UUID.randomUUID().toString() + UUID.randomUUID();
    }

    static String newSocketName() {
        return "chrome_userscripts_mcp_" + UUID.randomUUID().toString().replace("-", "");
    }

    public JSONObject toJson() throws JSONException {
        return new JSONObject()
                .put("persist", persist)
                .put("enabled", enabled)
                .put("lanEnabled", lanEnabled)
                .put("evalEnabled", evalEnabled)
                .put("token", persist ? token : "")
                .put("socketName", persist ? socketName : "");
    }

    public static McpSettings fromJson(String raw) {
        if (raw == null || raw.isEmpty()) return DISABLED;
        try {
            JSONObject obj = new JSONObject(raw);
            if (!obj.optBoolean("persist", false)) return DISABLED;
            return new McpSettings(
                    true,
                    obj.optBoolean("enabled", false),
                    obj.optBoolean("lanEnabled", false),
                    obj.optBoolean("evalEnabled", false),
                    obj.optString("token", ""),
                    obj.optString("socketName", ""));
        } catch (Exception ignored) {
            return DISABLED;
        }
    }
}
