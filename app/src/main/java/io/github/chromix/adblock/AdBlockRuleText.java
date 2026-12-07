package io.github.chromix.adblock;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** Row offsets allow an edit to preserve surrounding whitespace, comments and line endings. */
public final class AdBlockRuleText {
    private record Row(int start, int end, int next) {}
    private final String source;
    private final List<Row> rows = new ArrayList<>();

    public AdBlockRuleText(String source) {
        this.source = source;
        for (int start = 0; start < source.length();) {
            int end = start, next;
            do {
                int newline = source.indexOf('\n', end);
                next = newline < 0 ? source.length() : newline + 1;
                end = newline < 0 ? next : newline;
                if (end > start && source.charAt(end - 1) == '\r') end--;
                if (end - start < 2 || !source.startsWith(" \\", end - 2) || !source.startsWith("    ", next)) break;
                end = next;
            } while (end < source.length());
            if (!source.substring(start, end).trim().isEmpty()) rows.add(new Row(start, end, next));
            start = next;
        }
    }

    public int size() { return rows.size(); }
    public String get(int index) {
        Row row = rows.get(index);
        return source.substring(row.start, row.end);
    }

    public String excluding(BitSet deleted) {
        if (deleted.isEmpty()) return source;
        StringBuilder result = new StringBuilder(source.length());
        int start = 0;
        for (int i = deleted.nextSetBit(0); i >= 0; i = deleted.nextSetBit(i + 1)) {
            Row row = rows.get(i);
            result.append(source, start, row.start);
            start = row.next;
        }
        return result.append(source, start, source.length()).toString();
    }

    // Preserve undo for untouched rows when a single edit inserts several lines.
    public BitSet remapDeleted(BitSet deleted, int index, AdBlockRuleText next) {
        BitSet result = new BitSet();
        int shift = next.size() - size();
        for (int i = deleted.nextSetBit(0); i >= 0; i = deleted.nextSetBit(i + 1)) {
            if (i == index) continue;
            int at = index >= 0 && i > index ? i + shift : i;
            if (at >= 0 && at < next.size() && get(i).equals(next.get(at))) result.set(at);
        }
        return result;
    }
    public String change(int index, String value) {
        if (index < 0) {
            String separator = source.isEmpty() || source.endsWith("\n") ? "" : source.contains("\r\n") ? "\r\n" : "\n";
            return source + separator + value;
        }
        Row row = rows.get(index);
        if (value == null) return source.substring(0, row.start) + source.substring(row.next);
        return source.substring(0, row.start) + value + source.substring(row.end);
    }
}
