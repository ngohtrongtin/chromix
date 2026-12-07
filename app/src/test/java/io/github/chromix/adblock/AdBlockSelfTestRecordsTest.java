package io.github.chromix.adblock;

import org.junit.Test;
import static org.junit.Assert.*;

public final class AdBlockSelfTestRecordsTest {
    private static final String ROOT = "http://127.0.0.1:3210/__chrome_userscripts_selftest/fixture/";
    private final AdBlockPageLog page = new AdBlockPageLog();

    private void block(String base, String path, String query, String source) {
        page.blocked("doc", base + path + query, "xmlhttprequest", "订阅来源　内置测试订阅\n子列表　"
                + source + " · 第 2 行\n命中规则　|" + base + path + "$xmlhttprequest");
    }
    private void populate(String cross, String source) {
        page.navigate("doc", ROOT + "page?armed=1");
        block(ROOT, "blocked-v2", "", source);
        block(ROOT, "frame-blocked", "?case=same", source);
        block(ROOT, "frame-blocked", "?case=nested", source);
        block(cross, "frame-blocked", "?case=cross", source);
    }
    @Test public void actualSanitizedRecordsPassWithoutQueryMarkers() {
        populate(ROOT.replace("127.0.0.1", "localhost"), ROOT + "rules/child.txt");
        assertFalse(page.snapshot().toString().contains("?case="));
        assertTrue(AdBlockSelfTestRecords.inspect(4, page.snapshot(), ROOT).passed());
    }
    @Test public void missingOrExtraCountFailsWithObservedNumbers() {
        populate(ROOT.replace("127.0.0.1", "localhost"), ROOT + "rules/child.txt");
        for (int count : new int[]{3, 5}) {
            var result = AdBlockSelfTestRecords.inspect(count, page.snapshot(), ROOT);
            assertFalse(result.passed()); assertTrue(result.detail().contains("累计拦截 " + count + "/4"));
        }
    }
    @Test public void duplicateSameOriginCannotReplaceCrossOriginEvidence() {
        populate(ROOT, ROOT + "rules/child.txt");
        var result = AdBlockSelfTestRecords.inspect(4, page.snapshot(), ROOT);
        assertFalse(result.passed()); assertTrue(result.detail().contains("跨源框架 0/1"));
    }
    @Test public void unrelatedChildListCannotCountAsCorrectSource() {
        populate(ROOT.replace("127.0.0.1", "localhost"), "http://other.test/rules/child.txt");
        var result = AdBlockSelfTestRecords.inspect(4, page.snapshot(), ROOT);
        assertFalse(result.passed()); assertTrue(result.detail().contains("来源规则 0/4"));
    }
    @Test public void extraBlocksAndPreviousDocumentsRemainFailures() {
        populate(ROOT.replace("127.0.0.1", "localhost"), ROOT + "rules/child.txt");
        block(ROOT, "unexpected", "", ROOT + "rules/child.txt");
        assertFalse(AdBlockSelfTestRecords.inspect(4, page.snapshot(), ROOT).passed());
        page.navigate("other", ROOT + "page");
        assertFalse(AdBlockSelfTestRecords.inspect(4, page.snapshot(), ROOT).passed());
    }
    @Test public void compactOriginRecordsWithoutChildListLineStillPass() {
        page.navigate("doc", ROOT + "page?armed=1");
        String cross = ROOT.replace("127.0.0.1", "localhost");
        for (String[] item : new String[][]{
                {ROOT, "blocked-v2", ""},
                {ROOT, "frame-blocked", "?case=same"},
                {ROOT, "frame-blocked", "?case=nested"},
                {cross, "frame-blocked", "?case=cross"}}) {
            page.blocked("doc", item[0] + item[1] + item[2], "xmlhttprequest",
                    "订阅来源　内置测试订阅\n命中规则　|" + item[0] + item[1] + "$xmlhttprequest");
        }
        assertTrue(AdBlockSelfTestRecords.inspect(4, page.snapshot(), ROOT).passed());
    }
}
