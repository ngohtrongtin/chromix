package io.github.chromix.script;

import android.test.AndroidTestCase;
import org.json.JSONObject;

public final class ScriptCookiePermissionDeviceTest extends AndroidTestCase {
    private ScriptStore store;
    private static final String SOURCE = "// ==UserScript==\n// @name Cookie\n// @match https://example.test/*\n"
            + "// @grant GM_cookie\n// ==/UserScript==\nvoid 0;";
    @Override public void setUp() throws Exception {
        super.setUp(); getContext().deleteDatabase("chrome_userscripts.db"); store = new ScriptStore(getContext());
    }
    @Override public void tearDown() throws Exception {
        store.close(); getContext().deleteDatabase("chrome_userscripts.db"); super.tearDown();
    }
    public void testBothPermissionsRequiredAndPersistAfterUpdate() throws Exception {
        String id = store.save(null, SOURCE, true), key = ScriptStore.cookiePermission(id);
        assertFalse(store.optedIn(ScriptStore.COOKIE_HTTP_ONLY)); assertFalse(store.optedIn(key));
        for (boolean global : new boolean[]{false, true}) for (boolean local : new boolean[]{false, true}) {
            store.policy(ScriptStore.COOKIE_HTTP_ONLY, global); store.policy(key, local);
            assertEquals(global && local, store.cookieHttpOnly(id));
        }
        store.save(id, SOURCE + "\n// updated", true);
        store.close(); store = new ScriptStore(getContext());
        assertTrue(store.cookieHttpOnly(id));
        String backup = store.backup();
        assertEquals(2, ScriptStore.previewBackup(backup).strippedHttpOnlyPermissions);
        store.delete(id); assertFalse(store.optedIn(key));
        store.restore(backup);
        assertFalse(store.cookieHttpOnly(id));
        assertFalse(store.optedIn(ScriptStore.COOKIE_HTTP_ONLY));
        assertFalse(store.optedIn(key));
        assertFalse(store.cookieHttpOnly("another-script"));
    }
    public void testOldBackupResetsSensitivePermissionsAndMalformedBackupRollsBack() throws Exception {
        String id = store.save(null, SOURCE, true);
        String old = store.backup();
        store.policy(ScriptStore.COOKIE_HTTP_ONLY, true); store.policy(ScriptStore.cookiePermission(id), true);
        String enabled = store.backup();
        JSONObject malformed = new JSONObject(enabled);
        malformed.getJSONObject("userscripts").getJSONObject("policies").put(ScriptStore.COOKIE_HTTP_ONLY, "true");
        try { store.restore(malformed.toString()); fail(); } catch (IllegalArgumentException expected) { }
        assertEquals(enabled, store.backup());
        store.restore(old); assertFalse(store.cookieHttpOnly(id));
        assertFalse(store.optedIn(ScriptStore.COOKIE_HTTP_ONLY));
        assertFalse(store.optedIn(ScriptStore.cookiePermission(id)));
    }
}
