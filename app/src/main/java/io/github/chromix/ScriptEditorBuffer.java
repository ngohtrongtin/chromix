package io.github.chromix;

import java.util.ArrayList;
import java.util.List;

/** Bound initial EditText layout work without omitting or normalizing any source characters. */
final class ScriptEditorBuffer {
    static final int PAGE_CHARS = 32 * 1024;
    private final List<String> pages = new ArrayList<>();

    ScriptEditorBuffer(String source) {
        for (int start = 0; start < source.length();) {
            int end = Math.min(source.length(), start + PAGE_CHARS);
            if (end < source.length()) {
                int newline = source.lastIndexOf('\n', end - 1);
                if (newline >= end - 4096) end = newline + 1;
                else if (Character.isHighSurrogate(source.charAt(end - 1))) end--;
            }
            pages.add(source.substring(start, end)); start = end;
        }
        if (pages.isEmpty()) pages.add("");
    }
    int count() { return pages.size(); }
    String page(int index) { return pages.get(index); }
    void replace(int index, String source) { pages.set(index, source); }
    String source() { return String.join("", pages); }
}
