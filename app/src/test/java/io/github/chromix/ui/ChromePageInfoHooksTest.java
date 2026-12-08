package io.github.chromix.ui;

import io.github.chromix.Vi;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class ChromePageInfoHooksTest {
    @Test public void dynamicScriptCountsAreVietnamese() {
        String expected = Vi.t("匹配") + " 2 · " + Vi.t("当前页面已启用");
        assertEquals(expected, ChromePageInfoHooks.scriptSummary(true, true, 2).subtitle());
    }

    @Test public void dynamicAdBlockCountsAreVietnamese() {
        String expected = Vi.t("已拦截") + " 3";
        assertEquals(expected, ChromePageInfoHooks.adblockSummary(true, true, "", "3").subtitle());
    }

    @Test public void exactSummariesRemainVietnamese() {
        assertEquals(Vi.t("已启用"), ChromePageInfoHooks.adblockSummary(true, true, "", "0").subtitle());
    }
}
