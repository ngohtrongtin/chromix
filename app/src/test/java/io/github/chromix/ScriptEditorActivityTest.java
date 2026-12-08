package io.github.chromix;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class ScriptEditorActivityTest {
    @Test public void userScriptNamesAreNotTranslatedAsUiLabels() {
        assertEquals("设置", ScriptEditorActivity.displayTitle("设置"));
        assertEquals("Hello world", ScriptEditorActivity.displayTitle("Hello world"));
    }

    @Test public void blankScriptNamesUseTranslatedFallback() {
        String fallback = Vi.t("编辑脚本");
        assertEquals(fallback, ScriptEditorActivity.displayTitle(""));
        assertEquals(fallback, ScriptEditorActivity.displayTitle(null));
    }
}
