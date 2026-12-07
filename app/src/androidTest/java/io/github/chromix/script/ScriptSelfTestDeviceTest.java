package io.github.chromix.script;

import android.test.AndroidTestCase;
import org.json.JSONObject;

/** Only in-memory test databases. Does not open Chrome or touch its installed scripts. */
public final class ScriptSelfTestDeviceTest extends AndroidTestCase {
    private static void value(JSONObject values, String key, Object value) throws Exception {
        values.put(key, new JSONObject().put("value", value).toString());
    }

    private static JSONObject frames() throws Exception {
        JSONObject values = new JSONObject();
        for (String name : new String[]{"same", "cross", "nested"})
            value(values, "__frame_" + name, new JSONObject().put("ok", true).put("message", "ready")
                    .put("document", "document-" + name));
        return values;
    }

    public void testNoframesDoesNotDependOnMenuCallbacks() throws Exception {
        JSONObject values = frames(), noframes = new JSONObject();
        value(noframes, "__top", true);
        var result = ScriptSelfTest.frameResults(values, noframes);
        assertEquals("passed", result.get("iframe_noframes").status);
        assertEquals("pending", result.get("iframe_menu").status);
        assertTrue(result.get("iframe_menu").detail.contains("same、cross、nested"));
        value(noframes, "__child", true);
        assertEquals("failed", ScriptSelfTest.frameResults(values, noframes).get("iframe_noframes").status);
    }

    public void testNoframesRequiresTopAndAllPositiveControls() throws Exception {
        JSONObject values = frames(), noframes = new JSONObject();
        assertEquals("pending", ScriptSelfTest.frameResults(values, noframes).get("iframe_noframes").status);
        value(noframes, "__top", true);
        values.remove("__frame_cross");
        var result = ScriptSelfTest.frameResults(values, noframes);
        assertEquals("pending", result.get("iframe_noframes").status);
        assertTrue(result.get("iframe_noframes").detail.contains("cross"));
        value(values, "__frame_cross", new JSONObject().put("ok", false).put("message", "late"));
        result = ScriptSelfTest.frameResults(values, noframes);
        assertEquals("failed", result.get("iframe_cross").status);
        assertEquals("pending", result.get("iframe_noframes").status);
    }

    public void testMenuReportsRejectStaleAndMisroutedAcknowledgements() throws Exception {
        JSONObject values = frames(), noframes = new JSONObject();
        value(values, "__menu_same", "document-same");
        value(values, "__menu_cross", "document-same");
        value(values, "__menu_nested", "previous-document");
        var result = ScriptSelfTest.frameResults(values, noframes);
        assertEquals("pending", result.get("iframe_menu").status);
        assertTrue(result.get("iframe_menu").detail.endsWith("cross、nested"));
        value(values, "__menu_cross", "document-cross");
        value(values, "__menu_nested", "document-nested");
        assertEquals("passed", ScriptSelfTest.frameResults(values, noframes).get("iframe_menu").status);
        value(values, "__frame_cross", new JSONObject().put("ok", true).put("document", "reloaded-cross"));
        result = ScriptSelfTest.frameResults(values, noframes);
        assertEquals("pending", result.get("iframe_menu").status);
        assertTrue(result.get("iframe_menu").detail.endsWith("cross"));
    }

    public void testFrameStageRejectsPreviousDocumentEvenIfAllOldMenusSucceeded() throws Exception {
        JSONObject values = frames(), noframes = new JSONObject();
        value(noframes, "__top", "current");
        for (String name : new String[]{"same", "cross", "nested"}) {
            value(values, "__menu_" + name, "document-" + name);
            value(values, "__frame_" + name, new JSONObject().put("ok", true)
                    .put("document", "document-" + name).put("generation", name.equals("cross") ? "old" : "current"));
        }
        var result = ScriptSelfTest.frameResults(values, noframes, "current");
        assertEquals("pending", result.get("iframe_cross").status);
        assertEquals("pending", result.get("iframe_menu").status);
        value(values, "__frame_cross", new JSONObject().put("ok", true)
                .put("document", "new-cross").put("generation", "current"));
        result = ScriptSelfTest.frameResults(values, noframes, "current");
        assertEquals("passed", result.get("iframe_cross").status);
        assertEquals("pending", result.get("iframe_menu").status);
        value(values, "__menu_cross", "new-cross");
        assertEquals("passed", ScriptSelfTest.frameResults(values, noframes, "current").get("iframe_menu").status);
        value(noframes, "__top", "old");
        assertEquals("pending", ScriptSelfTest.frameResults(values, noframes, "current").get("iframe_noframes").status);
    }

    public void testIndependentStoresAndNativeDiagnostics() throws Exception {
        try (ScriptStore first = new ScriptStore(getContext(), null); ScriptStore second = new ScriptStore(getContext(), null)) {
            String source = "// ==UserScript==\n// @name unrelated\n// @match https://example.test/*\n// ==/UserScript==\nvoid 0;";
            String id = first.save(null, source, false);
            String before = first.backup();
            ScriptSelfTest.nativeChecks(getContext(), second);
            assertTrue(second.all().isEmpty()); assertNull(second.find(id));
            assertEquals(before, first.backup()); assertFalse(first.find(id).enabled);
        }
    }
    public void testFixturesAreRunnableOnlyInTheirOwnSuiteAndReportsDecodeWithoutCoercion() throws Exception {
        String include = "/^http:\\/\\/127\\.0\\.0\\.1:12345\\/__chrome_userscripts_selftest\\/test\\/suite(?:\\?.*)?(?:#.*)?$/";
        String root = "http://127.0.0.1:12345/__chrome_userscripts_selftest/test/";
        String source = ScriptSelfTest.resource("selftest.user.js").replace("__INCLUDE__", include)
                .replace("__ROOT__", JSONObject.quote(root)).replace("__SAVE_PICKER__", "false")
                .replace("__HEAVY__", "true").replace("__GROUPS__", "[\"all\"]")
                .replace("__DOWNLOAD_CHECK__", ScriptSelfTest.resource("selftest-download.js"))
                .replace("__SYSTEM__", "false").replace("__BROWSER_CHECK__", ScriptSelfTest.resource("selftest-browser.js"))
                .replace("__LIFECYCLE_CHECK__", ScriptSelfTest.resource("selftest-lifecycle.js"))
                .replace("__FRAME_STAGE__", ScriptSelfTest.resource("selftest-frame-stage.js"));
        for (String script : new String[]{source, ScriptSelfTest.earlySource(include, true), ScriptSelfTest.earlySource(include, false)}) {
            UserScript parsed = UserScript.parse(script);
            assertTrue(parsed.limitations.toString(), parsed.limitations.isEmpty());
            assertTrue(parsed.matches(root + "suite")); assertTrue(parsed.matches(root + "suite?phase=2#fragment"));
            assertFalse(parsed.matches(root + "warmup")); assertFalse(parsed.matches(root.replace(":12345", ":12346") + "suite"));
            assertFalse(parsed.matches("https://example.test/"));
        }
        for (String id : new String[]{"body_content", "body_page", "await_content", "await_page"}) {
            UserScript parsed = UserScript.parse(ScriptSelfTest.executionSource(include, id));
            assertTrue(parsed.limitations.toString(), parsed.limitations.isEmpty());
            assertTrue(parsed.matches(root + "suite")); assertFalse(parsed.matches(root + "warmup"));
            assertFalse(parsed.matches("https://example.test/"));
            assertEquals(id.startsWith("await_"), parsed.topLevelAwait());
            assertEquals(id.startsWith("body_") ? "document-body" : "document-end", parsed.runAt);
            if (id.startsWith("await_")) {
                JSONObject dependencies = ScriptDependencies.load(parsed, new ScriptNetwork.Cancellation());
                assertTrue(dependencies.getJSONArray("requires").getString(0).contains("await Promise.resolve()"));
            }
        }
        assertNull(ScriptSelfTest.decoded(new JSONObject(), "missing"));
        assertEquals(Boolean.TRUE, ScriptSelfTest.decoded(new JSONObject().put("done", "{\"value\":true}"), "done"));
        assertEquals("true", ScriptSelfTest.decoded(new JSONObject().put("done", "{\"value\":\"true\"}"), "done"));
    }
}
