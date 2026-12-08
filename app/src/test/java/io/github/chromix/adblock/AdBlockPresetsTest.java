package io.github.chromix.adblock;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;

public class AdBlockPresetsTest {
    @Test public void catalogHasAllBuiltInPresetsWithExpectedGroupsAndTrust() throws Exception {
        assertEquals(14, AdBlockPresets.ALL.size());
        assertEquals(5, AdBlockPresets.byGroup(AdBlockPresets.GROUP_UBO_CORE).size());
        assertEquals(5, AdBlockPresets.byGroup(AdBlockPresets.GROUP_GENERAL).size());
        assertEquals(3, AdBlockPresets.byGroup(AdBlockPresets.GROUP_MOBILE_CN).size());
        assertEquals(1, AdBlockPresets.byGroup(AdBlockPresets.GROUP_VI).size());

        Set<String> urls = new HashSet<>();
        JSONArray subs = new JSONArray();
        int trustedCount = 0;
        for (AdBlockPresets.Preset preset : AdBlockPresets.ALL) {
            assertTrue("Duplicate URL: " + preset.url(), urls.add(preset.url()));
            assertTrue("Preset must use https: " + preset.url(), preset.url().startsWith("https://"));
            for (String mirror : preset.mirrors()) {
                assertTrue("Mirror must use https: " + mirror, mirror.startsWith("https://"));
                assertFalse("Mirror must differ from primary URL", mirror.equals(preset.url()));
            }
            assertFalse("Preset summary missing: " + preset.id(), preset.summary().isBlank());
            assertTrue(AdBlockPresets.isPreset(preset.url()));
            if (preset.group().equals(AdBlockPresets.GROUP_UBO_CORE)) {
                assertTrue(preset.trusted());
                assertTrue(AdBlockPresets.isBuiltinTrusted(preset.url()));
                trustedCount++;
            } else {
                assertFalse(preset.trusted());
                assertFalse(AdBlockPresets.isBuiltinTrusted(preset.url()));
            }
            JSONObject obj = AdBlockPresets.toSubscriptionJson(preset, false);
            assertFalse(obj.getBoolean("enabled"));
            subs.put(obj);
        }
        assertEquals(5, trustedCount);
        AdBlockConfig parsed = AdBlockConfig.parse(AdBlockConfig.defaults().toJson().put("subscriptions", subs));
        assertEquals(14, parsed.subscriptionCount);
        assertFalse(AdBlockPresets.isPreset("https://example.com/custom.txt"));
        assertFalse(AdBlockPresets.isBuiltinTrusted("https://example.com/custom.txt"));
    }

    @Test public void recommendedMobileDefaultsEnableTwelveWithoutRemovingCustomSources() throws Exception {
        assertEquals(12, AdBlockPresets.mobileRecommended().size());
        JSONArray sources = new JSONArray();
        sources.put(new JSONObject().put("url", "https://example.com/my-custom.txt")
                .put("title", "Custom").put("enabled", true));
        sources.put(AdBlockPresets.toSubscriptionJson(AdBlockPresets.ALL.get(11), true));
        int count = AdBlockPresets.enableRecommended(sources);
        assertEquals(12, count);
        assertEquals(14, sources.length());
        assertEquals("https://example.com/my-custom.txt", sources.getJSONObject(0).getString("url"));
        assertTrue(sources.getJSONObject(0).getBoolean("enabled"));
        assertEquals("adguard-mobile-app-banners", AdBlockPresets.find(sources.getJSONObject(1).getString("url")).id());
        assertTrue(sources.getJSONObject(1).getBoolean("enabled"));
        // Calling again updates in-place instead of duplicating presets.
        AdBlockPresets.enableRecommended(sources);
        assertEquals(14, sources.length());
        assertFalse(AdBlockPresets.mirrors("https://filters.adtidy.org/extension/ublock/filters/11.txt").isEmpty());
        assertFalse(AdBlockPresets.mirrors("https://filters.adtidy.org/extension/ublock/filters/224.txt").isEmpty());
        assertFalse(AdBlockPresets.mirrors("https://filters.adtidy.org/extension/ublock/filters/20.txt").isEmpty());
        assertFalse(AdBlockPresets.mirrors("https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=1&mimetype=plaintext").isEmpty());
        assertTrue(AdBlockPresets.mirrors("https://example.com/custom.txt").isEmpty());
    }

    @Test public void defaultsEnableRecommendedMobileSubscriptionsWithGlobalOff() throws Exception {
        AdBlockConfig defaults = AdBlockConfig.defaults();
        JSONObject json = defaults.toJson();
        assertFalse(json.getBoolean("enabled"));
        assertEquals(14, defaults.subscriptionCount);
        JSONArray subs = json.getJSONArray("subscriptions");
        int enabledCount = 0;
        for (int i = 0; i < subs.length(); i++) {
            JSONObject sub = subs.getJSONObject(i);
            AdBlockPresets.Preset preset = AdBlockPresets.find(sub.getString("url"));
            assertNotNull(preset);
            assertEquals(preset.mobileDefault(), sub.getBoolean("enabled"));
            if (sub.getBoolean("enabled")) enabledCount++;
        }
        assertEquals(12, enabledCount);
    }
}
