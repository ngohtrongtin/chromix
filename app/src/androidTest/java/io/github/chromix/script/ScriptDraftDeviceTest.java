package io.github.chromix.script;

import android.test.AndroidTestCase;

/** Verify a detached editor can reopen large UTF-8 source without passing it through a Bundle. */
@SuppressWarnings("deprecation")
public final class ScriptDraftDeviceTest extends AndroidTestCase {
    public void testReopenAndDiscardKeepsOriginal() throws Exception {
        String source = "// 中文脚本\n" + "x".repeat(250000);
        ScriptDraft first = ScriptDraft.create(getContext(), source);
        try {
            first.write(source + "\n// 修改");
            ScriptDraft recreated = new ScriptDraft(getContext(), first.token);
            assertEquals(source, recreated.original());
            assertEquals(source + "\n// 修改", recreated.read());
            recreated.delete();
            try { first.read(); fail("Discard should delete source"); }
            catch (java.io.IOException expected) { /* Deleted. */ }
        } finally { first.delete(); }
    }
    public void testRejectPathInsteadOfToken() {
        try { new ScriptDraft(getContext(), "../outside"); fail("Expected token validation"); }
        catch (IllegalArgumentException expected) { /* No path traversal. */ }
    }
}
