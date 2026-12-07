// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;


import io.github.chromix.core.ModuleLog;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

/** One current document's history. It has no dependency on the global log's state. */
public final class AdBlockPageLog {
    public record Entry(long id, long time, String address, String type, String rule, String sourceTitle, String details) {
        public Entry(long id, long time, String address, String type, String details) {
            this(id, time, address, type, "", "", details);
        }
    }
    public record Snapshot(String page, long total, List<Entry> entries) {}
    private final LinkedList<Entry> entries = new LinkedList<>();
    private final Set<Runnable> listeners = new HashSet<>();
    private String document = "", page = "", pageAddress = "";
    private long total, sequence;
    private int characters;

    public synchronized void observe(Runnable action) { listeners.add(action); }
    public synchronized void removeObserver(Runnable action) { listeners.remove(action); }
    public synchronized long total() { return total; }
    public synchronized long total(String address) { return matches(address) ? total : 0; }
    public synchronized boolean matches(String address) { return !document.isEmpty() && pageAddress.equals(address); }
    public synchronized Snapshot snapshot() { return new Snapshot(page, total, new ArrayList<>(entries)); }
    public synchronized Snapshot snapshot(String address) { return matches(address) ? snapshot() : new Snapshot("", 0, List.of()); }

    public synchronized void navigate(String nextDocument, String address) {
        if (document.equals(nextDocument)) return;
        document = nextDocument;
        pageAddress = address; page = ModuleLog.safeUrl(address);
        entries.clear(); characters = 0; total = 0;
        changed();
    }

    public synchronized void blocked(String requestDocument, String address, String type, String details) {
        blocked(requestDocument, address, type, "", "", details);
    }

    public synchronized void blocked(String requestDocument, String address, String type, String rule,
                              String sourceTitle, String details) {
        // A late acknowledgement from the previous document must not enter the new page.
        if (document.isEmpty() || !document.equals(requestDocument)) return;
        total++;
        Entry entry = new Entry(++sequence, System.currentTimeMillis(), ModuleLog.safeUrl(address),
                clip(type == null ? "" : type, 80),
                clip(rule == null ? "" : rule, 1024),
                clip(sourceTitle == null ? "" : sourceTitle, 256),
                clip(details == null ? "" : details, 16 * 1024));
        entries.addFirst(entry); characters += size(entry);
        while (entries.size() > 500 || characters > 1024 * 1024) characters -= size(entries.removeLast());
        changed();
    }

    private static int size(Entry entry) {
        return entry.address.length() + entry.type.length() + entry.rule.length()
                + entry.sourceTitle.length() + entry.details.length();
    }
    private static String clip(String value, int limit) {
        return value.length() <= limit ? value : value.substring(0, limit) + "\n…（内容过长，已截断）";
    }
    private void changed() { for (Runnable action : listeners) action.run(); }
}
