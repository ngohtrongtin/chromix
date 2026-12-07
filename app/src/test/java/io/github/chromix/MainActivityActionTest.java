package io.github.chromix;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class MainActivityActionTest {
    @Test public void heroActionFollowsActivationScopeAndChromeState() {
        assertEquals(MainActivity.HeroAction.NONE,
                MainActivity.resolveHeroAction(false, false, false));
        assertEquals(MainActivity.HeroAction.NONE,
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
}
