// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;


import io.github.chromix.Vi;
import io.github.chromix.core.ModuleLog;
import org.json.JSONArray;
import org.json.JSONObject;

/** Converts engine diagnostics into display fields before they enter the module history. */
public final class AdBlockLogDetails {
    static void complete(ModuleLog log, long id, JSONObject decision, String outcome) {
        if (id == 0) return;
        String status = switch (outcome) {
            case "allowed" -> "已放行";
            case "blocked" -> "已拦截";
            case "rewritten" -> "已改写";
            case "substituted" -> "已替代";
            case "failed" -> "处理失败";
            default -> "未确认";
        };
        ModuleLog.Level level = "failed".equals(outcome) ? ModuleLog.Level.ERROR
                : ("blocked".equals(outcome) || "rewritten".equals(outcome) || "substituted".equals(outcome))
                ? ModuleLog.Level.INFO : ModuleLog.Level.DEBUG;
        log.complete(id, status, safeRule(decision.optString("rule")), details(decision, outcome), level);
    }

    static String details(JSONObject decision, String outcome) {
        StringBuilder details = new StringBuilder();
        String reason = decision.optString("reason");
        field(details, "原因", switch (reason) {
            case "rule" -> "命中拦截规则";
            case "exception-rule" -> "命中例外规则";
            case "no-match" -> "未命中规则";
            case "site-exception" -> "本站已设为例外";
            case "main-frame-not-supported" -> "主页面请求";
            case "removeparam" -> "清理查询参数";
            case "redirect-resource" -> "使用内置替代资源";
            case "match-timeout" -> "匹配超时";
            case "match-failed" -> "匹配失败";
            case "disconnected" -> "连接已断开";
            case "disabled", "not-ready" -> "过滤未就绪";
            case "configuration-changed" -> "配置已更改";
            case "document-changed" -> "页面已变化";
            case "module-selftest" -> "模块自动测试";
            case "invalid-query-rewrite", "query-rewrite-limit", "invalid-decision" -> "规则结果无效或达到限制";
            default -> "";
        });
        field(details, "命中规则", safeRule(decision.optString("rule")));
        sources(details, decision.optJSONArray("origins"));
        field(details, "改写地址", ModuleLog.safeUrl(decision.optString("rewriteURL")));
        String evaluated = decision.optString("evaluatedURL");
        if (!evaluated.equals(decision.optString("rewriteURL"))) field(details, "匹配地址", ModuleLog.safeUrl(evaluated));
        String resource = decision.optString("redirectResource");
        if ("substituted".equals(outcome)) field(details, "替代资源", resource);
        if (!decision.optString("modifierStatus").isEmpty()) field(details, "修饰状态", "未应用修饰规则");
        JSONArray modifiers = decision.optJSONArray("modifiers");
        for (int i = 0; modifiers != null && i < modifiers.length() && details.length() < 4096; i++) {
            JSONObject item = modifiers.optJSONObject(i);
            if (item == null) continue;
            field(details, "修饰规则", safeRule(item.optString("rule")));
            sources(details, item.optJSONArray("origins"));
        }
        if (decision.optBoolean("modifiersTruncated")) details.append("\n…");
        return clip(details.toString());
    }
    /** Filter text comes from installed lists, never from request headers or bodies. */
    static String blockedDetails(JSONObject decision) {
        StringBuilder out = new StringBuilder();
        JSONArray origins = decision.optJSONArray("origins");
        if (origins == null || origins.length() == 0) {
            out.append(Vi.t("订阅来源") + "　" + Vi.t("未能定位") + "\n" + Vi.t("命中规则") + "　")
                    .append(decision.optString("rule", Vi.t("未提供")));
            return out.toString();
        }
        for (int i = 0; i < origins.length() && out.length() < 12 * 1024; i++) {
            JSONObject origin = origins.optJSONObject(i);
            if (origin == null) continue;
            if (out.length() > 0) out.append("\n\n");
            String source = origin.optString("source"), title = origin.optString("title");
            if ("user-rules".equals(source)) title = "自定义规则";
            if (title.isEmpty()) title = ModuleLog.safeUrl(source);
            out.append("订阅来源　").append(title);
            String resource = ModuleLog.safeUrl(origin.optString("resource"));
            if (!resource.isEmpty()) out.append("\n子列表　").append(resource);
            int line = origin.optInt("line");
            if (line > 0) out.append(" · 第 ").append(line).append(" 行");
            String raw = origin.optString("raw", decision.optString("rule"));
            out.append("\n命中规则　").append(raw);
            if (origin.optBoolean("truncated")) out.append("…（规则过长，已截断）");
        }
        if (decision.optBoolean("originsTruncated")) out.append("\n…（还有其他来源）");
        return out.toString();
    }
    static String primaryRule(JSONObject decision) {
        if (decision == null) return "";
        JSONArray origins = decision.optJSONArray("origins");
        if (origins != null && origins.length() > 0) {
            JSONObject first = origins.optJSONObject(0);
            if (first != null) {
                String raw = first.optString("raw");
                if (!raw.isEmpty()) return raw;
            }
        }
        return decision.optString("rule", "");
    }

    static String primarySource(JSONObject decision) {
        if (decision == null) return "";
        JSONArray origins = decision.optJSONArray("origins");
        if (origins == null || origins.length() == 0) return "";
        JSONObject first = origins.optJSONObject(0);
        if (first == null) return "";
        String source = first.optString("source");
        if ("user-rules".equals(source)) return "自定义规则";
        String title = first.optString("title");
        return title.isEmpty() ? ModuleLog.safeUrl(source) : title;
    }

    private static final java.util.regex.Pattern SAFE_RULE_PATTERN = java.util.regex.Pattern.compile(
            "^[\\x21-\\x7E&&[^?]]{1,256}$");
    private static final java.util.regex.Pattern SECRET_RULE_OPTION = java.util.regex.Pattern.compile(
            "(?i)(?:\\$|,)(?:header|requestheader|responseheader|cookie|authorization|token|auth)\\b");

    public static String safeRule(String rule) {
        if (rule == null || rule.isEmpty()) return "";
        if (rule.length() <= 256 && SAFE_RULE_PATTERN.matcher(rule).matches()
                && !SECRET_RULE_OPTION.matcher(rule).find()) {
            return rule;
        }
        return "请在规则来源中查看";
    }
    private static void sources(StringBuilder details, JSONArray origins) {
        for (int i = 0; origins != null && i < origins.length() && details.length() < 4096; i++) {
            JSONObject origin = origins.optJSONObject(i);
            if (origin == null) continue;
            String source = origin.optString("source");
            String resource = ModuleLog.safeUrl(origin.optString("resource"));
            if (!resource.isEmpty()) field(details, "子列表", resource);
            field(details, "规则来源", ("user-rules".equals(source) ? Vi.t("自定义规则") : ModuleLog.safeUrl(source))
                    + " · " + Vi.t("第") + " " + origin.optInt("line") + " " + Vi.t("行"));
        }
    }
    private static void field(StringBuilder out, String label, String value) {
        if (value.isEmpty() || out.length() >= 4096) return;
        if (out.length() > 0) out.append('\n');
        out.append(Vi.t(label)).append("　").append(clip(Vi.t(value)));
    }
    private static String clip(String text) { return text.length() > 4096 ? text.substring(0, 4096) + "…" : text; }
}
