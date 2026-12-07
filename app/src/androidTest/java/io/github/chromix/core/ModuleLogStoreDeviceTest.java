package io.github.chromix.core;

import android.test.AndroidTestCase;
import io.github.chromix.script.ScriptStore;
import java.io.ByteArrayInputStream;
import java.util.EnumSet;
import static io.github.chromix.core.ModuleLog.Source.*;

/** Isolated instrumentation database; never accesses Chrome's own logs. */
public final class ModuleLogStoreDeviceTest extends AndroidTestCase {
    private static final String NAME = "module-log-test.db";
    private ModuleLogStore store;

    @Override public void setUp() throws Exception {
        super.setUp(); getContext().deleteDatabase(NAME); store = new ModuleLogStore(getContext(), NAME);
    }
    @Override public void tearDown() throws Exception {
        store.close(); getContext().deleteDatabase(NAME); super.tearDown();
    }

    public void testReopenPreservesDataTimestampsAndRecordingAndClearIsDurable() {
        ModuleLog log = new ModuleLog();
        log.recording(true); log.event(MODULE, "loaded", "version");
        log.error(SCRIPT, "id", "script", "TypeError", 3);
        log.scriptOutput("script", "https://example.test/?secret=hidden", "hello");
        long request = log.begin(1, "https://example.test/ad?secret=hidden", "", "", "script");
        log.complete(request, "已拦截", "rule");
        ModuleLog.History history = log.history();
        assertTrue(store.read().rows().isEmpty()); store.write(history);
        store.close(); store = new ModuleLogStore(getContext(), NAME);
        assertEquals(history, store.read());
        assertFalse(store.read().toString().contains("hidden"));
        log.clear(); store.write(log.history());
        store.close(); store = new ModuleLogStore(getContext(), NAME);
        assertTrue(store.read().rows().isEmpty()); assertTrue(store.read().recording());
    }

    public void testFailedTransactionKeepsRowsSettingsAndRetryCacheConsistent() {
        ModuleLog log = new ModuleLog(); log.event(MODULE, "old", "");
        ModuleLog.History before = log.history();
        store.read(); store.write(before);
        log.clear(); log.recording(true); log.event(MODULE, "replacement", "");
        store.getWritableDatabase().execSQL("CREATE TRIGGER reject_log BEFORE INSERT ON history "
                + "BEGIN SELECT RAISE(ABORT, 'test'); END");
        try { store.write(log.history()); fail("Failed write accepted"); }
        catch (android.database.sqlite.SQLiteException expected) { }
        finally { store.getWritableDatabase().execSQL("DROP TRIGGER reject_log"); }
        try (ModuleLogStore reader = new ModuleLogStore(getContext(), NAME)) { assertEquals(before, reader.read()); }
        // Do not read through the writer: retry must use the cache retained after rollback.
        store.write(log.history());
        try (ModuleLogStore reader = new ModuleLogStore(getContext(), NAME)) { assertEquals(log.history(), reader.read()); }
    }

    public void testRestartedModelFlushesStartupAndHistoryWithoutIdCollisions() {
        ModuleLog first = new ModuleLog(); first.recording(true); first.event(MODULE, "old", "");
        first.attach(store, error -> { throw new AssertionError(error); }); first.close();
        store = new ModuleLogStore(getContext(), NAME);
        ModuleLog second = new ModuleLog(); second.event(MODULE, "new", "");
        second.attach(store, error -> { throw new AssertionError(error); }); second.close();
        store = new ModuleLogStore(getContext(), NAME);
        assertEquals(2, store.read().rows().size()); assertTrue(store.read().recording());
        assertEquals("old", store.read().rows().get(0).entry().title());
        assertEquals("new", store.read().rows().get(1).entry().title());
    }

    public void testSettingsBackupsNeitherIncludeNorRestoreLogs() throws Exception {
        try (ScriptStore settings = new ScriptStore(getContext(), null)) {
            var parts = EnumSet.allOf(BackupArchive.Part.class);
            String json = settings.backup(); byte[] zip = settings.backup(parts);
            var sections = BackupArchive.read(new ByteArrayInputStream(zip)).sections();
            ModuleLog log = new ModuleLog(); log.recording(true); log.event(MODULE, "private log", "value");
            store.read(); store.write(log.history());
            assertEquals(json, settings.backup());
            assertEquals(sections, BackupArchive.read(new ByteArrayInputStream(settings.backup(parts))).sections());
            settings.restore(json); assertEquals(log.history(), store.read());
            settings.restore(ScriptStore.previewBackup(new ByteArrayInputStream(zip), parts));
            assertEquals(log.history(), store.read());
        }
    }
}
