package io.github.chromix.script;

import java.util.ArrayList;
import java.util.List;

/** Bound initial EditText layout work without omitting or normalizing any source characters. */
public final class ScriptEditorBuffer {
    public static final int PAGE_CHARS = 32 * 1024;
    private final List<String> pages = new ArrayList<>();

    public ScriptEditorBuffer(String source) {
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
    public int count() { return pages.size(); }
    public String page(int index) { return pages.get(index); }
    public void replace(int index, String source) { pages.set(index, source); }
    public String source() { return String.join("", pages); }
}
