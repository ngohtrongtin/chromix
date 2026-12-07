package io.github.chromix.script;

import android.test.AndroidTestCase;
import org.json.JSONObject;

public final class ScriptTabDataDeviceTest extends AndroidTestCase {
    public void testIsolationCopiesAndRemoval() throws Exception {
        ScriptTabData data = new ScriptTabData();
        Object first = new Object(), second = new Object();
        JSONObject original = new JSONObject().put("nested", new JSONObject().put("count", 1));
        data.save(first, "1", "script", original);
        original.getJSONObject("nested").put("count", 99);
        data.get(first, "1", "script").getJSONObject("nested").put("count", 88);
        assertEquals(1, data.get(first, "1", "script").getJSONObject("nested").getInt("count"));
        assertEquals(0, data.get(first, "1", "other").length());
        assertEquals(0, data.get(second, "2", "script").length());
        assertEquals(2, data.all("script").length());
        data.prune(tab -> tab == first, script -> true);
        assertFalse(data.all("script").has("1")); assertEquals(0, data.all("other").length());
        data.prune(tab -> false, script -> false);
        assertEquals(0, data.all("script").length());
    }

    public void testQuotaFailurePreservesPreviousData() throws Exception {
        ScriptTabData data = new ScriptTabData(); Object first = new Object();
        data.save(first, "1", "script", new JSONObject().put("value", "original"));
        try {
            data.save(first, "1", "script", new JSONObject().put("value", "中".repeat(12000)));
            fail("UTF-8 size limit ignored");
        } catch (IllegalArgumentException expected) { }
        assertEquals("original", data.get(first, "1", "script").getString("value"));
        Object[] retained = new Object[9];
        for (int i = 0; i < 8; i++) {
            retained[i] = new Object();
            data.save(retained[i], String.valueOf(i + 2), "script", new JSONObject().put("value", "x".repeat(32000)));
        }
        retained[8] = new Object();
        try {
            data.save(retained[8], "10", "script", new JSONObject().put("value", "x".repeat(32000)));
            fail("Aggregate quota ignored");
        } catch (IllegalArgumentException expected) { }
        assertEquals(9, data.all("script").length());
        assertEquals("original", data.get(first, "1", "script").getString("value"));
    }

    public void testTabCountLimitAndReplace() throws Exception {
        ScriptTabData data = new ScriptTabData(); Object[] retained = new Object[129];
        for (int i = 0; i < 128; i++) {
            retained[i] = new Object(); data.get(retained[i], String.valueOf(i), "script");
        }
        data.save(retained[0], "0", "script", new JSONObject().put("replace", true));
        retained[128] = new Object();
        try { data.get(retained[128], "128", "script"); fail("Count limit ignored"); }
        catch (IllegalArgumentException expected) { }
        assertTrue(data.get(retained[0], "0", "script").getBoolean("replace"));
        data.prune(tab -> tab == retained[1], script -> true);
        data.get(retained[128], "128", "script");
        assertEquals(128, data.all("script").length());
        assertEquals(0, new ScriptTabData().all("script").length());
    }
}
