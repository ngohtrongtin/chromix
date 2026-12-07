// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.mcp;

import io.github.chromix.BuildConfig;
import android.os.Handler;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Shared MCP JSON-RPC 2.0 protocol helpers used by both local socket and HTTP/SSE transports. */
final class McpProtocol {
    static final Set<String> SUPPORTED_VERSIONS = Set.of("2024-11-05", "2025-03-26", "2025-06-18");
    static final String DEFAULT_VERSION = "2025-06-18";

    private McpProtocol() {}

    static JSONObject initializeResult(JSONObject params) throws Exception {
        String version = params == null ? "" : params.optString("protocolVersion");
        if (!SUPPORTED_VERSIONS.contains(version)) version = DEFAULT_VERSION;
        return new JSONObject()
                .put("protocolVersion", version)
                .put("capabilities", new JSONObject().put("tools", new JSONObject()))
                .put("serverInfo", new JSONObject()
                        .put("name", "chromix")
                        .put("version", BuildConfig.VERSION_NAME));
    }

    static JSONObject toolDefinition(String name, String description, JSONObject properties, JSONArray required) throws Exception {
        return new JSONObject()
                .put("name", name)
                .put("description", description)
                .put("inputSchema", new JSONObject()
                        .put("type", "object")
                        .put("properties", properties)
                        .put("required", required)
                        .put("additionalProperties", false));
    }

    static JSONObject textResult(String text, boolean isError) throws Exception {
        return new JSONObject()
                .put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", text)))
                .put("isError", isError);
    }

    static JSONObject rpcResult(Object id, Object result) throws Exception {
        JSONObject reply = new JSONObject().put("jsonrpc", "2.0");
        if (id != null) reply.put("id", id);
        return reply.put("result", result == null ? new JSONObject() : result);
    }

    static JSONObject rpcError(Object id, int code, String message) throws Exception {
        JSONObject reply = new JSONObject().put("jsonrpc", "2.0");
        reply.put("id", id == null ? JSONObject.NULL : id);
        return reply.put("error", new JSONObject()
                .put("code", code)
                .put("message", message == null ? "Error" : message));
    }

    static JSONObject dispatchSync(Handler main, ScriptMcpServer.Dispatch dispatch, BooleanSupplier isClosed,
                                   String method, JSONObject params, long timeoutSeconds) throws Exception {
        if ("initialize".equals(method)) {
            return new JSONObject().put("jsonrpc", "2.0").put("result", initializeResult(params));
        }
        if ("ping".equals(method)) {
            return new JSONObject().put("jsonrpc", "2.0").put("result", new JSONObject());
        }
        if (!"tools/list".equals(method) && !"tools/call".equals(method)) {
            return new JSONObject().put("jsonrpc", "2.0")
                    .put("error", new JSONObject().put("code", -32601).put("message", "Method not found: " + method));
        }

        CountDownLatch latch = new CountDownLatch(1);
        final JSONObject[] holder = new JSONObject[1];
        JSONObject safeParams = params == null ? new JSONObject() : params;
        Runnable task = () -> {
            if (isClosed != null && isClosed.getAsBoolean()) {
                try {
                    holder[0] = new JSONObject().put("error",
                            new JSONObject().put("code", -32000).put("message", "MCP closed"));
                } catch (Exception ignored) { }
                latch.countDown();
                return;
            }
            dispatch.run(method, safeParams, res -> {
                holder[0] = res;
                latch.countDown();
            });
        };
        if (main != null) {
            if (!main.post(task)) {
                return new JSONObject().put("jsonrpc", "2.0")
                        .put("error", new JSONObject().put("code", -32000).put("message", "Main looper unavailable"));
            }
        } else {
            task.run();
        }
        if (!latch.await(timeoutSeconds, TimeUnit.SECONDS)) {
            return new JSONObject().put("jsonrpc", "2.0")
                    .put("error", new JSONObject().put("code", -32001).put("message", "MCP dispatch timed out"));
        }
        JSONObject response = new JSONObject().put("jsonrpc", "2.0");
        JSONObject payload = holder[0];
        if (payload == null) {
            response.put("result", new JSONObject());
        } else if (payload.has("error") && !payload.has("result")) {
            response.put("error", payload.get("error"));
        } else if (payload.has("result")) {
            response.put("result", payload.get("result"));
        } else {
            response.put("result", payload);
        }
        return response;
    }

    static void notifyMain(Handler main, Runnable onChanged) {
        if (onChanged == null) return;
        if (main != null) main.post(onChanged);
        else onChanged.run();
    }
}
