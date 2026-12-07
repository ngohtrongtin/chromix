package io.github.chromix.script;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public final class LargeScriptTest {
    private static final String HEADER = "// ==UserScript==\n// @name large\n// @match https://example.test/*\n// ==/UserScript==\n";

    @Test public void acceptsSixteenMiBAndRejectsOversizedUtf8WithoutTruncating() throws Exception {
        String source = HEADER + " ".repeat(UserScript.MAX_BYTES - HEADER.length() - 4) + "😀";
        assertEquals(source, UserScript.parse(ScriptFile.read(new ByteArrayInputStream(
                source.getBytes(StandardCharsets.UTF_8)), UserScript.MAX_BYTES)).source);
        assertThrows(IllegalArgumentException.class, () -> UserScript.parse(source + "中"));
        assertThrows(java.io.IOException.class, () -> ScriptFile.read(new ByteArrayInputStream(
                (source + "中").getBytes(StandardCharsets.UTF_8)), UserScript.MAX_BYTES));
    }

    @Test public void editorPreservesAllCharactersAndEditsAcrossPageBoundaries() {
        String source = HEADER + "x".repeat(ScriptEditorBuffer.PAGE_CHARS - HEADER.length() - 1)
                + "😀\r\n中文\0" + "x".repeat(3 * 1024 * 1024);
        ScriptEditorBuffer buffer = new ScriptEditorBuffer(source);
        assertEquals(source, buffer.source());
        for (int i = 0; i < buffer.count(); i++) {
            String part = buffer.page(i);
            assertTrue(part.length() <= ScriptEditorBuffer.PAGE_CHARS);
            assertFalse(Character.isHighSurrogate(part.charAt(part.length() - 1)));
            assertFalse(Character.isLowSurrogate(part.charAt(0)));
        }
        String first = buffer.page(0);
        buffer.replace(0, first + "// inserted\n");
        buffer.replace(buffer.count() - 1, buffer.page(buffer.count() - 1) + "\n// last");
        assertEquals(first + "// inserted\n" + source.substring(first.length()) + "\n// last", buffer.source());
        assertEquals(buffer.source(), new ScriptEditorBuffer(buffer.source()).source());
        assertEquals("", new ScriptEditorBuffer("").source());
    }
}
