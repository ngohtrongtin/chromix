package io.github.chromix.adblock;



import io.github.chromix.script.ScriptStore;
import io.github.chromix.core.BackupArchive;
import android.test.AndroidTestCase;
import java.io.ByteArrayInputStream;
import java.util.EnumSet;

/** Uses only databases in the instrumentation application's sandbox. */
public final class AdBlockStatsDeviceTest extends AndroidTestCase {
    private static final String NAME = "adblock-statistics-test.db";
    private AdBlockStatsStore stats;
    @Override public void setUp() throws Exception {
        super.setUp(); getContext().deleteDatabase(NAME); stats = new AdBlockStatsStore(getContext(), NAME);
    }
    @Override public void tearDown() throws Exception {
        stats.close(); getContext().deleteDatabase(NAME); super.tearDown();
    }
    public void testReopeningPreservesTotalAndOtherConnectionsAddAtomically() {
        assertEquals(0, stats.add(0)); assertEquals(5, stats.add(5));
        stats.close(); stats = new AdBlockStatsStore(getContext(), NAME);
        assertEquals(5, stats.add(0));
        try (AdBlockStatsStore other = new AdBlockStatsStore(getContext(), NAME)) {
            assertEquals(8, other.add(3)); assertEquals(10, stats.add(2)); assertEquals(10, other.add(0));
        }
    }
    public void testFailedUpdateRollsBackAndOverflowCannotMakeTotalNegative() {
        stats.add(10);
        stats.getWritableDatabase().execSQL("CREATE TRIGGER fail_stats BEFORE UPDATE ON totals BEGIN SELECT RAISE(ABORT, 'test'); END");
        try { stats.add(5); fail("Write failure ignored"); }
        catch (android.database.sqlite.SQLiteException expected) { }
        finally { stats.getWritableDatabase().execSQL("DROP TRIGGER fail_stats"); }
        assertEquals(10, stats.add(0));
        try { stats.add(-1); fail("Negative addition accepted"); }
        catch (IllegalArgumentException expected) { }
        assertEquals(Long.MAX_VALUE, stats.add(Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, stats.add(1));
    }
    public void testJsonAndZipBackupsExcludeStatisticsAndRestoresLeaveThemAlone() throws Exception {
        try (ScriptStore settings = new ScriptStore(getContext(), null)) {
            var parts = EnumSet.allOf(BackupArchive.Part.class);
            String json = settings.backup(); byte[] zip = settings.backup(parts);
            var sections = BackupArchive.read(new ByteArrayInputStream(zip)).sections();
            stats.add(42);
            assertEquals(json, settings.backup());
            assertEquals(sections, BackupArchive.read(new ByteArrayInputStream(settings.backup(parts))).sections());
            settings.restore(json); assertEquals(42, stats.add(0));
            settings.restore(ScriptStore.previewBackup(new ByteArrayInputStream(zip), parts));
            assertEquals(42, stats.add(0));
            try (ScriptStore destination = new ScriptStore(getContext(), null);
                 AdBlockStatsStore destinationStats = new AdBlockStatsStore(getContext(), null)) {
                destination.restore(ScriptStore.previewBackup(new ByteArrayInputStream(zip), parts));
                assertEquals(0, destinationStats.add(0));
            }
        }
    }
}
