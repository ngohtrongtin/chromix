package io.github.chromix;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class MainActivityActionTest {
    @Test public void heroActionFollowsActivationScopeAndChromeState() {
        assertEquals(MainActivity.HeroAction.ACTIVATE_MODULE,
                MainActivity.resolveHeroAction(false, false, false));
        assertEquals(MainActivity.HeroAction.ACTIVATE_MODULE,
                MainActivity.resolveHeroAction(false, true, false));
        assertEquals(MainActivity.HeroAction.NONE,
                MainActivity.resolveHeroAction(true, false, false));
        assertEquals(MainActivity.HeroAction.NONE,
                MainActivity.resolveHeroAction(true, false, true));
        assertEquals(MainActivity.HeroAction.REQUEST_SCOPE,
                MainActivity.resolveHeroAction(true, true, false));
        assertEquals(MainActivity.HeroAction.OPEN_CHROME,
                MainActivity.resolveHeroAction(true, true, true));
    }

    @Test public void moduleDeepLinkEncodesPackageAndUserId() {
        assertEquals("module://io.github.sa_yuyu.chromix:0",
                MainActivity.moduleDeepLink("io.github.sa_yuyu.chromix", 10234));
        assertEquals("module://io.github.sa_yuyu.chromix:10",
                MainActivity.moduleDeepLink("io.github.sa_yuyu.chromix", 1010234));
        assertEquals("module://io.github.sa_yuyu.chromix:0",
                MainActivity.moduleDeepLink("io.github.sa_yuyu.chromix", -1));
    }
}
