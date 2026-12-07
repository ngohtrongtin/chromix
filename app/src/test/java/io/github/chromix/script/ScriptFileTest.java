package io.github.chromix.script;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public final class ScriptFileTest {
    @Test public void readsBomAndPreservesSourceWhitespace() throws Exception {
        String script = "// ==UserScript==\r\n// @name 中文\r\n";
        assertEquals(script, read("\uFEFF" + script));
        assertEquals("  {\"format\":\"chrome-userscripts\"}\n", read("\uFEFF  {\"format\":\"chrome-userscripts\"}\n"));
    }

    @Test public void rejectsEmptyAndMalformedUtf8() {
        for (byte[] bytes : new byte[][]{new byte[0], "\uFEFF \n".getBytes(StandardCharsets.UTF_8),
                new byte[]{(byte) 0xc3, 0x28}}) {
            assertThrows(IOException.class, () -> ScriptFile.read(new ByteArrayInputStream(bytes)));
        }
    }

    @Test public void boundsInputBeforeDecoding() throws Exception {
        byte[] bytes = new byte[ScriptStore.MAX_BACKUP_BYTES];
        java.util.Arrays.fill(bytes, (byte) 'a');
        assertEquals(bytes.length, ScriptFile.read(new ByteArrayInputStream(bytes)).length());
        assertThrows(IOException.class, () -> ScriptFile.read(new ByteArrayInputStream(
                new byte[ScriptStore.MAX_BACKUP_BYTES + 1])));
    }

    @Test public void scriptImportRejectsBackupWithoutSwitchingOperations() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> ScriptFile.script("{\"format\":\"chrome-enhancements\",\"version\":2}"));
        assertTrue(failure.getMessage().contains("备份与恢复"));
        assertEquals("test", ScriptFile.script("// ==UserScript==\n// @name test\n"
                + "// @match https://example.test/*\n// ==/UserScript==\nvoid 0;").name);
    }

    private String read(String value) throws IOException {
        return ScriptFile.read(new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)));
    }
}
