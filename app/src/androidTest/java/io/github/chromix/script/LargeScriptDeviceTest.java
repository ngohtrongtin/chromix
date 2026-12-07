package io.github.chromix.script;

import android.test.AndroidTestCase;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

/** Real CursorWindow, draft and transactional backup coverage in the module test app only. */
@SuppressWarnings("deprecation")
public final class LargeScriptDeviceTest extends AndroidTestCase {
    private ScriptStore store;
    private static final String HEADER = "// ==UserScript==\n// @name large\n// @namespace large-tests\n"
            + "// @match https://example.test/*\n// @version 1\n// ==/UserScript==\n";
    @Override public void setUp() throws Exception {
        super.setUp(); getContext().deleteDatabase("chrome_userscripts.db"); store = new ScriptStore(getContext());
    }
    @Override public void tearDown() throws Exception {
        store.close(); getContext().deleteDatabase("chrome_userscripts.db"); super.tearDown();
    }
    private void reopen() { store.close(); store = new ScriptStore(getContext()); }

    public void testMaximumSourceSurvivesRealCursorWindowAndReopen() {
        String source = HEADER + " ".repeat(UserScript.MAX_BYTES - HEADER.length() - 4) + "😀";
        String id = store.save(null, source, true);
        reopen();
        ScriptStore.Entry first = store.find(id);
        assertEquals(source, first.script.source);
        assertSame(first.script, store.find(id).script);
        store.enable(id, false); assertFalse(store.find(id).enabled);
        assertEquals(source, store.all().get(0).script.source);
        try { store.save(id, source + "中", true); fail("Oversized update accepted"); }
        catch (IllegalArgumentException expected) { }
        assertEquals(source, store.find(id).script.source);
    }

    public void testLargeBackupUpdateDraftAndRollbackPreserveData() throws Exception {
        String source = HEADER + "/*" + "中😀\\\"\n\0".repeat(420000) + "*/";
        String id = store.installOnline(null, source, "https://example.test/large.user.js");
        store.policy("script:" + id + ":example.test", false);
        store.changeValues(id, new JSONObject().put("key", "{\"value\":42}"), new JSONArray());
        String backup = store.backup();
        assertTrue(backup.getBytes(StandardCharsets.UTF_8).length > 4 * 1024 * 1024);
        ScriptStore.Entry old = store.find(id);
        String updated = source.replace("@version 1", "@version 2");
        store.installOnline(old, updated, old.sourceUrl);
        assertEquals("2", store.find(id).script.version);
        assertEquals("{\"value\":42}", store.values(id).getString("key"));
        ScriptDraft draft = ScriptDraft.create(getContext(), updated);
        try {
            draft.write(updated + "\n// edited");
            ScriptDraft restored = new ScriptDraft(getContext(), draft.token);
            assertEquals(updated, restored.original()); assertEquals(updated + "\n// edited", restored.read());
        } finally { draft.delete(); }
        store.getWritableDatabase().execSQL("CREATE TRIGGER fail_large BEFORE INSERT ON scripts BEGIN SELECT RAISE(ABORT, 'test'); END");
        try { store.restore(backup); fail("Expected rollback"); }
        catch (android.database.sqlite.SQLiteException expected) { }
        finally { store.getWritableDatabase().execSQL("DROP TRIGGER fail_large"); }
        assertEquals(updated, store.find(id).script.source);
        assertEquals(1, store.restore(backup)); reopen();
        assertEquals(source, store.find(id).script.source);
        assertFalse(store.allowed("script:" + id + ":example.test"));
        assertEquals("{\"value\":42}", store.values(id).getString("key"));
        assertEquals(new JSONObject(backup).getJSONObject("userscripts").toString(),
                new JSONObject(store.backup()).getJSONObject("userscripts").toString());
    }

    public void testLargeAssetCacheMatchesExactSourceAndInvalidatesAfterUpdate() throws Exception {
        String source = HEADER + "/*" + "x".repeat(3 * 1024 * 1024) + "*/";
        String id = store.save(null, source, true);
        JSONObject assets = new JSONObject().put("requires", new JSONArray().put("/*" + "😀中".repeat(400000) + "*/"))
                .put("resources", new JSONObject()).put("format", ScriptDependencies.CACHE_FORMAT);
        store.cacheAssets(store.find(id), assets); reopen();
        assertEquals(assets.toString(), store.assets(store.find(id)).toString());
        store.save(id, source + "\n// changed", true);
        assertNull(store.assets(store.find(id)));
    }

    public void testOldAssetFormatRequiresReload() throws Exception {
        String id = store.save(null, HEADER + "void 0;", true);
        JSONObject assets = new JSONObject().put("requires", new JSONArray()).put("resources", new JSONObject());
        store.cacheAssets(store.find(id), assets); reopen();
        assertNull(store.assets(store.find(id)));
        assets.put("format", ScriptDependencies.CACHE_FORMAT - 1);
        store.cacheAssets(store.find(id), assets);
        assertNull(store.assets(store.find(id)));
        assets.put("format", ScriptDependencies.CACHE_FORMAT);
        store.cacheAssets(store.find(id), assets); reopen();
        assertEquals(assets.toString(), store.assets(store.find(id)).toString());
    }
}
