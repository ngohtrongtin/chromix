package io.github.chromix.adblock;


import io.github.chromix.core.ModuleLog;
import org.junit.Test;
import static org.junit.Assert.*;

public final class AdBlockPageLogTest {
    private final AdBlockPageLog page = new AdBlockPageLog();
    private void block(String document) {
        page.blocked(document, "https://user:secret@ads.test/banner.js?secret#secret", "script",
                "订阅来源　EasyList · 第 12 行\n命中规则　||ads.test/banner.js$script,domain=site.test");
    }
    @Test public void recordsAreIndependentOfGlobalLoggingAndClearing() {
        ModuleLog global = new ModuleLog();
        page.navigate("doc1", "https://site.test/page?secret"); block("doc1");
        assertTrue(global.isEmpty()); assertFalse(global.recording());
        global.recording(true); global.clear(); global.recording(false);
        assertEquals(1, page.snapshot().entries().size());
        assertEquals(1, page.total());
        assertFalse(page.snapshot().toString().contains("secret"));
        assertTrue(page.snapshot().entries().get(0).details().contains("EasyList"));
        assertTrue(page.snapshot().entries().get(0).details().contains("$script,domain=site.test"));
    }
    @Test public void navigationAndReloadClearCurrentRecordsAndIgnoreLateOldAcknowledgements() {
        page.navigate("doc1", "https://site.test/"); block("doc1");
        page.navigate("doc2", "https://site.test/");
        assertTrue(page.snapshot().entries().isEmpty()); assertEquals(0, page.total());
        block("doc1"); assertEquals(0, page.total());
        block("doc2"); assertEquals(1, page.total());
        page.navigate("doc3", "https://other.test/");
        assertTrue(page.snapshot().entries().isEmpty());
        block("doc2"); assertEquals(0, page.total());
    }
    @Test public void reconnectToSameDocumentPreservesRecordsButTabsRemainIsolated() {
        page.navigate("doc1", "https://site.test/"); block("doc1");
        page.navigate("doc1", "https://site.test/"); assertEquals(1, page.total());
        AdBlockPageLog other = new AdBlockPageLog(); other.navigate("doc1", "https://site.test/");
        assertEquals(0, other.total());
        page.navigate("", ""); block("doc1"); block("");
        assertEquals(0, page.total()); assertTrue(page.snapshot().entries().isEmpty());
    }
    @Test public void boundedRecordsRetainTotalAndSnapshotsCannotChangeHistory() {
        page.navigate("doc1", "https://site.test/");
        for (int i = 0; i < 510; i++) block("doc1");
        assertEquals(510, page.total()); assertEquals(500, page.snapshot().entries().size());
        assertTrue(page.snapshot().entries().get(0).id() > page.snapshot().entries().get(1).id());
        page.snapshot().entries().clear(); assertEquals(500, page.snapshot().entries().size());
        for (int i = 0; i < 150; i++) page.blocked("doc1", "https://ads.test/a", "image", "x".repeat(20000));
        assertEquals(660, page.total()); assertTrue(page.snapshot().entries().size() < 100);
        assertTrue(page.snapshot().entries().get(0).details().endsWith("…（内容过长，已截断）"));
    }
    @Test public void navigationNotifiesAttachedPageAndUnsubscribeStopsUpdates() {
        int[] updates = {0}; Runnable listener = () -> updates[0]++;
        page.observe(listener); page.navigate("doc1", "https://site.test/"); block("doc1");
        page.navigate("doc1", "https://site.test/"); block("old");
        assertEquals(2, updates[0]);
        page.removeObserver(listener); page.navigate("doc2", "https://site.test/");
        assertEquals(2, updates[0]);
    }
    @Test public void viewsForOtherPageAddressesCannotReadCurrentHistory() {
        String address = "https://site.test/page?name=private#one";
        page.navigate("doc1", address); block("doc1");
        assertEquals(1, page.total(address));
        assertEquals(1, page.snapshot(address).entries().size());
        for (String other : new String[]{"", "https://other.test/", "https://site.test/page?name=private#two"}) {
            assertEquals(0, page.total(other)); assertTrue(page.snapshot(other).entries().isEmpty());
        }
        assertFalse(page.snapshot(address).toString().contains("private"));
    }
}
