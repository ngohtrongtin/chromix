package io.github.chromix.script;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ScriptInstallLinkTest {
    @Test public void recognizesScriptPathsAndPreservesDownloadParameters() {
        String greasy = "https://update.greasyfork.org/scripts/123/%E4%B8%AD%E6%96%87.user.js";
        assertEquals(greasy, ScriptInstallLink.address(greasy));
        assertEquals(greasy + "?version=2&token=a%2Bb", ScriptInstallLink.address(greasy + "?version=2&token=a%2Bb#install"));
        assertEquals("http://127.0.0.1:8769/demo.user%2Ejs", ScriptInstallLink.address("http://127.0.0.1:8769/demo.user%2Ejs"));
        assertEquals("https://x.test/S.USER.JS", ScriptInstallLink.address("https://x.test/S.USER.JS"));
    }

    @Test public void rejectsNonScriptPagesResourcesAndCredentialUrls() {
        for (String address : new String[]{null, "", "https://greasyfork.org/zh-CN/scripts",
                "https://x.test/page?next=demo.user.js", "https://x.test/page#demo.user.js",
                "https://x.test/demo.user.js/", "https://x.test/demo.meta.js", "https://x.test/library.js",
                "https://x.test/demo.user.js.html", "file:///tmp/demo.user.js", "javascript:demo.user.js",
                "https://user:pass@x.test/demo.user.js", "http://x.test:0/demo.user.js", "//x.test/demo.user.js",
                "https://x.test/" + "a".repeat(4096) + ".user.js"}) {
            assertNull(address, ScriptInstallLink.address(address));
        }
    }

    @Test public void onlyInterceptsExplicitMainFrameNavigations() {
        assertTrue(ScriptInstallLink.navigation(true, false, true, true, false, false, 0));
        assertTrue(ScriptInstallLink.navigation(true, false, false, false, false, false, 1));
        assertTrue(ScriptInstallLink.navigation(true, false, true, true, false, false, 0x80000000));
        assertFalse(ScriptInstallLink.navigation(false, false, true, true, false, false, 0));
        assertFalse(ScriptInstallLink.navigation(true, true, true, true, false, false, 0));
        assertFalse(ScriptInstallLink.navigation(true, false, true, false, false, false, 0));
        assertFalse(ScriptInstallLink.navigation(true, false, true, true, true, false, 0));
        assertFalse(ScriptInstallLink.navigation(true, false, true, true, false, true, 0));
        for (int transition : new int[]{7, 8, 0x01000000, 0x81000000}) {
            assertFalse(ScriptInstallLink.navigation(true, false, false, true, false, false, transition));
        }
    }
}
