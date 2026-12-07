package io.github.chromix.script;

import java.io.IOException;
import java.util.Base64;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScriptImageSourceTest {
    @Test public void sourceAllowsWebAndRasterDataButRejectsPrivilegedAndActiveUrls() {
        assertEquals("https://example.test/icon.png", ScriptImageSource.address("https://example.test/icon.png#preview"));
        assertEquals("data:image/png;base64,AAAA", ScriptImageSource.address("data:image/png;base64,AAAA"));
        assertEquals("DATA:IMAGE/WEBP;BASE64,AAAA", ScriptImageSource.address("DATA:IMAGE/WEBP;BASE64,AAAA"));
        for (String source : new String[]{"file:///sdcard/a.png", "content://media/1", "javascript:alert(1)",
                "blob:https://example.test/a", "https://user:secret@example.test/a", "/relative.png",
                "data:image/svg+xml,<svg/>", "data:text/html,hello", "http://example.test:0/a",
                "https://example.test:70000/a"}) assertEquals(source, "", ScriptImageSource.address(source));
    }

    @Test public void inlineSourcesPreserveBytesAndEnforceSizeAndCancellation() throws Exception {
        byte[] bytes = {0, -1, 42};
        assertArrayEquals(bytes, ScriptImageSource.read("data:image/png;base64," + Base64.getEncoder().encodeToString(bytes),
                new ScriptNetwork.Cancellation()));
        assertArrayEquals(new byte[]{0, -1, 43}, ScriptImageSource.read("data:image/png,%00%ff+#ignored",
                new ScriptNetwork.Cancellation()));
        String tooLarge = "data:image/png;base64," + Base64.getEncoder().encodeToString(new byte[ScriptImageSource.MAX_BYTES + 1]);
        assertThrows(IOException.class, () -> ScriptImageSource.read(tooLarge, new ScriptNetwork.Cancellation()));
        assertThrows(IOException.class, () -> ScriptImageSource.read("data:image/png;base64,invalid!",
                new ScriptNetwork.Cancellation()));
        ScriptNetwork.Cancellation cancel = new ScriptNetwork.Cancellation(); cancel.abort();
        assertThrows(IOException.class, () -> ScriptImageSource.read("data:image/png;base64,AAAA", cancel));
    }
}
