package io.github.chromix.script;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ScriptDataUrlTest {
    private ScriptDataUrl decode(String url, int limit) throws IOException {
        return ScriptDataUrl.decode(url, limit, new ScriptNetwork.Cancellation());
    }

    @Test public void decodesPercentBytesUnicodeAndLiteralPlus() throws Exception {
        ScriptDataUrl value = decode("data:text/plain;charset=utf-8,%E4%B8%AD%E6%96%87+ok%20😀,%23#fragment", 64);
        assertEquals("text/plain;charset=utf-8", value.mime);
        assertEquals("中文+ok 😀,#", new String(value.bytes, StandardCharsets.UTF_8));
        assertArrayEquals(new byte[]{0, (byte) 255}, decode("data:,%00%FF", 2).bytes);
        assertEquals("bad%2G%", new String(decode("data:,bad%2G%", 32).bytes, StandardCharsets.UTF_8));
    }

    @Test public void base64PreservesBinaryPaddingAndEscapedWhitespace() throws Exception {
        assertArrayEquals(new byte[]{0, 1, (byte) 255}, decode("DATA:application/octet-stream;BASE64,AAH%2F", 3).bytes);
        assertArrayEquals(new byte[]{97}, decode("data:;base64,%20Y%09Q%0A%0D%0C%3D%3D", 1).bytes);
        assertArrayEquals(new byte[]{97}, decode("data:;base64,YQ", 1).bytes);
        assertArrayEquals(new byte[]{97, 98}, decode("data:;base64,YWI=", 2).bytes);
        for (String body : new String[]{"A", "%%%", "AA-_", "YQ===", "YQ==AA"}) {
            assertThrows(IOException.class, () -> decode("data:;base64," + body, 64));
        }
    }

    @Test public void emptyResourcesAndDefaultMimeRemainUsable() throws Exception {
        ScriptDataUrl empty = decode("data:,", 0);
        assertEquals(0, empty.bytes.length);
        assertEquals("text/plain;charset=US-ASCII", empty.mime);
        assertEquals(0, decode("data:;base64,", 0).bytes.length);
        assertEquals("text/plain;charset=utf-8", decode("data:;charset=utf-8,x", 1).mime);
        assertEquals("text/plain;charset=US-ASCII", decode("data:invalid,x", 1).mime);
        for (String url : new String[]{"https://example.com/a", "data:text/plain", "data:#fragment,x", "data:text/中,x"}) {
            assertThrows(IOException.class, () -> decode(url, 64));
        }
    }

    @Test public void decodedBytesEnforceLimitsBeforeAndAfterBase64() throws Exception {
        assertArrayEquals(new byte[]{0, 1, 2}, decode("data:;base64,AAEC", 3).bytes);
        assertThrows(IOException.class, () -> decode("data:;base64,AAEC", 2));
        assertThrows(IOException.class, () -> decode("data:;base64,AAECBA==", 3));
        assertThrows(IOException.class, () -> decode("data:,%00%01%02", 2));
        assertThrows(IOException.class, () -> decode("data:,😀", 3));
        assertEquals(4, decode("data:,😀", 4).bytes.length);
        assertThrows(IOException.class, () -> decode("data:,x", 0));
        assertThrows(IOException.class, () -> decode("data:,", -1));
        ScriptNetwork.Cancellation cancel = new ScriptNetwork.Cancellation();
        cancel.abort();
        assertThrows(IOException.class, () -> ScriptDataUrl.decode("data:,", 0, cancel));
    }
}
