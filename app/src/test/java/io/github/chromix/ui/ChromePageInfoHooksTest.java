package io.github.chromix.ui;

import io.github.chromix.Vi;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class ChromePageInfoHooksTest {
    @Test public void dynamicScriptCountsAreVietnamese() {
        assertEquals("Khớp 2 · Trang hiện tại đã bật",
                ChromePageInfoHooks.scriptSummary(true, true, 2).subtitle());
    }

    @Test public void dynamicAdBlockCountsAreVietnamese() {
        assertEquals("Đã chặn 3", ChromePageInfoHooks.adblockSummary(true, true, "", "3").subtitle());
    }

    @Test public void exactSummariesRemainVietnamese() {
        assertEquals("Đã bật", ChromePageInfoHooks.adblockSummary(true, true, "", "0").subtitle());
    }
}
