package io.github.chromix.adblock;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public final class AdBlockCocCocModeTest {
    @Test public void cocCocLiteIncludesVietnameseAndAcceptableAdsPresets() throws Exception {
        AdBlockPresets.Preset abpvn = AdBlockPresets.find(AdBlockPresets.ABPVN_URL);
        AdBlockPresets.Preset acceptable = AdBlockPresets.find(AdBlockPresets.ACCEPTABLE_ADS_URL);

        assertNotNull("ABPVN Vietnamese filter list", abpvn);
        assertNotNull("Acceptable Ads exception list", acceptable);
        assertEquals(AdBlockPresets.GROUP_VI, abpvn.group());
        assertTrue("CocCoc-lite enables Vietnamese filters", abpvn.mobileDefault());
        assertFalse("Acceptable Ads is opt-in", acceptable.mobileDefault());
        assertEquals("ABPVN List", abpvn.title());
    }

    @Test public void enablingCocCocModeEnablesRecommendedListsWithoutDroppingCustomSources() throws Exception {
        JSONArray sources = new JSONArray();
        sources.put(new JSONObject().put("url", "https://example.com/my-custom.txt")
                .put("title", "Custom").put("enabled", true));
        sources.put(AdBlockPresets.toSubscriptionJson(
                AdBlockPresets.find(AdBlockPresets.ACCEPTABLE_ADS_URL), false));

        AdBlockPresets.enableCocCocMode(sources);

        assertTrue(subscription(sources, "https://example.com/my-custom.txt").getBoolean("enabled"));
        assertTrue(subscription(sources, AdBlockPresets.ABPVN_URL).getBoolean("enabled"));
        assertTrue(subscription(sources, "https://ublockorigin.github.io/uAssets/filters/filters.txt").getBoolean("enabled"));
        assertFalse("Acceptable Ads remains a separate choice",
                subscription(sources, AdBlockPresets.ACCEPTABLE_ADS_URL).getBoolean("enabled"));
        int acceptableCopies = count(sources, AdBlockPresets.ACCEPTABLE_ADS_URL);
        assertEquals(1, acceptableCopies);

        AdBlockPresets.setSubscriptionEnabled(sources, AdBlockPresets.ACCEPTABLE_ADS_URL, true);
        assertTrue(subscription(sources, AdBlockPresets.ACCEPTABLE_ADS_URL).getBoolean("enabled"));
        AdBlockPresets.setSubscriptionEnabled(sources, AdBlockPresets.ACCEPTABLE_ADS_URL, false);
        assertFalse(subscription(sources, AdBlockPresets.ACCEPTABLE_ADS_URL).getBoolean("enabled"));
    }

    @Test public void freshConfigsKeepAdBlockingOptInWithRecommendedMobileLists() throws Exception {
        AdBlockConfig defaults = AdBlockConfig.defaults();
        JSONObject json = defaults.toJson();

        assertFalse(json.getBoolean("enabled"));
        assertTrue(subscription(json.getJSONArray("subscriptions"), AdBlockPresets.ABPVN_URL).getBoolean("enabled"));
        assertTrue(subscription(json.getJSONArray("subscriptions"), AdBlockPresets.ACCEPTABLE_ADS_URL) != null);
        assertFalse(subscription(json.getJSONArray("subscriptions"), AdBlockPresets.ACCEPTABLE_ADS_URL).getBoolean("enabled"));
    }

    private static JSONObject subscription(JSONArray sources, String url) throws Exception {
        for (int i = 0; i < sources.length(); i++) {
            JSONObject item = sources.getJSONObject(i);
            if (url.equals(item.getString("url"))) return item;
        }
        return null;
    }

    private static int count(JSONArray sources, String url) throws Exception {
        int count = 0;
        for (int i = 0; i < sources.length(); i++) {
            if (url.equals(sources.getJSONObject(i).getString("url"))) count++;
        }
        return count;
    }
}
