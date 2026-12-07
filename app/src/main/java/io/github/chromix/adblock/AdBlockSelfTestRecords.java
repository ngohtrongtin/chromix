// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;

/** Shared by the Android diagnostic page and desktop regression checks. */
public final class AdBlockSelfTestRecords {
    public record Check(boolean passed, String detail) {}

    private static boolean matchesRule(String rule, String address) {
        return rule.equals("|" + address + "$xhr") || rule.equals("|" + address + "$xmlhttprequest");
    }

    private static boolean matchesSource(AdBlockPageLog.Entry entry, String root) {
        String address = entry.address();
        boolean childOk = !entry.details().contains("子列表") || entry.details().contains(root + "rules/child.txt");
        if (!childOk) return false;
        if (!entry.sourceTitle().isEmpty() || !entry.rule().isEmpty()) {
            return "内置测试订阅".equals(entry.sourceTitle()) && matchesRule(entry.rule(), address);
        }
        return entry.details().contains("内置测试订阅")
                && (entry.details().contains("|" + address + "$xhr")
                || entry.details().contains("|" + address + "$xmlhttprequest"));
    }

    public static Check inspect(long blocked, AdBlockPageLog.Snapshot page, String root) {
        // Page records deliberately omit credentials, query and fragment. Count the two
        // same-origin frames separately without relying on the removed ?case= marker.
        String cross = root.replace("://127.0.0.1:", "://localhost:");
        long main = 0, same = 0, remote = 0, sources = 0;
        for (AdBlockPageLog.Entry entry : page.entries()) {
            String address = entry.address();
            if (entry.type().equals("xmlhttprequest")) {
                if (address.equals(root + "blocked-v2")) main++;
                if (address.equals(root + "frame-blocked")) same++;
                if (address.equals(cross + "frame-blocked")) remote++;
            }
            if (matchesSource(entry, root)) sources++;
        }
        boolean passed = blocked == 4 && page.total() == 4 && page.entries().size() == 4
                && main == 1 && same == 2 && remote == 1 && sources == 4;
        return new Check(passed, passed ? "服务器未收到被拦截请求；独立计数与页面来源记录一致。"
                : "累计拦截 " + blocked + "/4；页面计数 " + page.total() + "/4；记录 " + page.entries().size()
                + "/4；主文档 " + main + "/1；同源框架 " + same + "/2；跨源框架 " + remote
                + "/1；来源规则 " + sources + "/4");
    }
    private AdBlockSelfTestRecords() {}
}
