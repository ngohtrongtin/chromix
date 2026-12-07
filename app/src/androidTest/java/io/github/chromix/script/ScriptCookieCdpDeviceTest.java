package io.github.chromix.script;

import android.test.AndroidTestCase;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Map;

public final class ScriptCookieCdpDeviceTest extends AndroidTestCase {
    private final UserScript script = UserScript.parse("// ==UserScript==\n// @name Cookie CDP\n"
            + "// @match https://*.example.test/*\n// @exclude-match *://private.example.test/*\n"
            + "// @grant GM.cookie\n// ==/UserScript==");
    private JSONObject cookie(String name, String domain) throws Exception {
        return new JSONObject().put("name", name).put("value", "fixture").put("domain", domain)
                .put("path", "/").put("secure", true).put("httpOnly", false)
                .put("session", true).put("expires", -1).put("sameSite", "Lax");
    }
    public void testPermissionsPartitionAndMetadata() throws Exception {
        JSONArray input = new JSONArray().put(cookie("normal", "www.example.test"))
                .put(cookie("hidden", ".example.test").put("httpOnly", true))
                .put(cookie("partition", ".example.test").put("partitionKey", new JSONObject().put("topLevelSite", "https://example.test")))
                .put(cookie("opaque", ".example.test").put("partitionKeyOpaque", true))
                .put(cookie("expired", ".example.test").put("session", false).put("expires", 100))
                .put(cookie("other", "other.test"));
        ScriptCookieQuery query = new ScriptCookieQuery(script, "https://www.example.test/", Map.of());
        JSONArray denied = ScriptCookies.select(input, script, query, false);
        assertEquals(1, denied.length());
        JSONObject normal = denied.getJSONObject(0);
        assertEquals("normal", normal.getString("name"));
        assertTrue(normal.getBoolean("hostOnly")); assertTrue(normal.getBoolean("session"));
        assertEquals("lax", normal.getString("sameSite")); assertFalse(normal.has("expirationDate"));
        JSONArray allowed = ScriptCookies.select(input, script, query, true);
        assertEquals(2, allowed.length()); assertTrue(allowed.getJSONObject(1).getBoolean("httpOnly"));
        assertFalse(allowed.getJSONObject(1).getBoolean("hostOnly"));
    }
    public void testDomainScopeAndUnixExpiration() throws Exception {
        double expiration = System.currentTimeMillis() / 1000.0 + 3600;
        JSONArray input = new JSONArray().put(cookie("ok", ".example.test").put("session", false)
                .put("expires", expiration).put("sameSite", "None"))
                .put(cookie("excluded", "private.example.test"));
        ScriptCookieQuery query = new ScriptCookieQuery(script, "https://www.example.test/", Map.of("domain", "example.test"));
        JSONArray result = ScriptCookies.select(input, script, query, false);
        assertEquals(1, result.length());
        assertEquals(expiration, result.getJSONObject(0).getDouble("expirationDate"), 0.001);
        assertEquals("no_restriction", result.getJSONObject(0).getString("sameSite"));
    }
    public void testNetworkCookiesUseHttpOnlyWithoutGrantingScriptReadAccess() throws Exception {
        JSONArray input = new JSONArray().put(cookie("normal", "www.example.test"))
                .put(cookie("hidden", "www.example.test").put("httpOnly", true))
                .put(cookie("partition", "www.example.test").put("partitionKeyOpaque", true));
        String url = "https://www.example.test/";
        ScriptCookieQuery query = new ScriptCookieQuery(script, url, Map.of());
        assertEquals(1, ScriptCookies.select(input, script, query, false).length());
        assertEquals("normal=fixture; hidden=fixture", ScriptCookies.networkHeader(input, url, url));
        assertEquals("", ScriptCookies.networkHeader(input, url, "https://other.test/"));
        input.getJSONObject(1).put("sameSite", "None");
        assertEquals("hidden=fixture", ScriptCookies.networkHeader(input, url, "https://other.test/"));
    }
    public void testMalformedResponseAndOutputLimitsFailExplicitly() throws Exception {
        ScriptCookieQuery query = new ScriptCookieQuery(script, "https://www.example.test/", Map.of());
        JSONObject broken = cookie("broken", ".example.test"); broken.remove("httpOnly");
        try { ScriptCookies.select(new JSONArray().put(broken), script, query, false); fail(); }
        catch (org.json.JSONException expected) { }
        JSONArray input = new JSONArray();
        for (int i = 0; i < 513; i++) input.put(cookie("cookie" + i, ".example.test"));
        try { ScriptCookies.select(input, script, query, false); fail(); }
        catch (IllegalArgumentException expected) { }
    }
}
