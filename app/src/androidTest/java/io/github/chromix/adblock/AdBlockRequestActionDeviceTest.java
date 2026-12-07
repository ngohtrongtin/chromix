// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;

import android.test.AndroidTestCase;
import org.json.JSONArray;
import org.json.JSONObject;

/** Command construction only; no socket, Chrome session or network operation. */
public final class AdBlockRequestActionDeviceTest extends AndroidTestCase {
    private JSONObject request(String url, String type) throws Exception {
        return new JSONObject().put("url", url).put("method", "GET").put("type", type);
    }
    private String header(AdBlockRequestAction action, String name) throws Exception {
        JSONArray headers = action.params.getJSONArray("responseHeaders");
        for (int i = 0; i < headers.length(); i++) {
            JSONObject header = headers.getJSONObject(i);
            if (name.equalsIgnoreCase(header.getString("name"))) return header.getString("value");
        }
        return "";
    }
    public void testQueryCleanupUsesOneContinueWithNoCopiedHeadersOrBody() throws Exception {
        JSONObject decision = new JSONObject().put("action", "rewrite").put("rewriteURL", "https://example.test/a?keep=2");
        AdBlockRequestAction action = AdBlockRequestAction.create("r1", request("https://example.test/a?track=1&keep=2", "script"), decision, "");
        assertEquals("Fetch.continueRequest", action.method); assertEquals("rewritten", action.outcome);
        assertEquals("https://example.test/a?keep=2", action.params.getString("url"));
        assertEquals(2, action.params.length());
    }
    public void testRewriteRejectsNewOriginPathValuesOrderAndPost() throws Exception {
        String before = "https://example.test/a?track=1&keep=2&last=3";
        for (String target : new String[]{"https://evil.test/a?keep=2", "https://example.test/b?keep=2", "https://example.test/a?keep=9", "https://example.test/a?last=3&keep=2"}) {
            assertFalse(AdBlockRequestAction.queryRewrite(before, target));
        }
        assertTrue(AdBlockRequestAction.queryRewrite("https://example.test/a?track=1&empty=&q=a%2Bb", "https://example.test/a?empty&q=a%2Bb"));
        JSONObject decision = new JSONObject().put("action", "rewrite").put("rewriteURL", "https://example.test/a");
        AdBlockRequestAction action = AdBlockRequestAction.create("r1", request(before, "xmlhttprequest").put("method", "POST"), decision, "");
        assertEquals("allowed", action.outcome); assertFalse(action.params.has("url"));
    }
    public void testPinnedResourceFulfillmentHasCorrectBodyMimeCorsAndHead() throws Exception {
        JSONObject decision = new JSONObject().put("action", "redirect").put("redirectResource", "noop.js");
        JSONObject request = request("https://ads.test/a.js", "script");
        AdBlockRequestAction action = AdBlockRequestAction.create("r2", request, decision, "https://site.test");
        assertEquals("Fetch.fulfillRequest", action.method); assertEquals("substituted", action.outcome);
        assertEquals("text/javascript", header(action, "Content-Type"));
        assertEquals("https://site.test", header(action, "Access-Control-Allow-Origin"));
        assertEquals("true", header(action, "Access-Control-Allow-Credentials"));
        assertEquals("no-store", header(action, "Cache-Control"));
        assertFalse(action.params.getString("body").isEmpty());
        AdBlockRequestAction head = AdBlockRequestAction.create("r3", request.put("method", "HEAD"), decision, "");
        assertEquals("", head.params.getString("body"));
        assertEquals(header(action, "Content-Length"), header(head, "Content-Length"));
    }
    public void testUnknownOrWrongTypeResourcePreservesBlock() throws Exception {
        JSONObject decision = new JSONObject().put("action", "redirect").put("redirectResource", "unknown.js");
        AdBlockRequestAction unknown = AdBlockRequestAction.create("r4", request("https://ads.test/a", "script"), decision, "");
        assertEquals("Fetch.failRequest", unknown.method); assertEquals("blocked", unknown.outcome);
        AdBlockRequestAction wrongType = AdBlockRequestAction.create("r5", request("https://ads.test/a", "image"), decision.put("redirectResource", "noop.js"), "");
        assertEquals("blocked", wrongType.outcome);
    }
    public void testOriginComesOnlyFromValidBrowserHeader() throws Exception {
        JSONObject request = new JSONObject().put("headers", new JSONObject().put("oRiGiN", "https://site.test"));
        assertEquals("https://site.test", AdBlockRequestAction.requestOrigin(request));
        request.put("headers", new JSONObject().put("Origin", "null"));
        assertEquals("null", AdBlockRequestAction.requestOrigin(request));
        for (String bad : new String[]{"https://user:pass@site.test", "https://site.test/path", "https://site.test\r\nSet-Cookie: bad", "file:///data/local/tmp"}) {
            request.put("headers", new JSONObject().put("Origin", bad));
            assertEquals("", AdBlockRequestAction.requestOrigin(request));
        }
    }
    public void testMediaRangeHeadersReachTheNativeResponseWithoutForwardingOtherHeaders() throws Exception {
        JSONObject raw = new JSONObject().put("headers", new JSONObject().put("rAnGe", "bytes=0-7")
                .put("Cookie", "private").put("Authorization", "private"));
        JSONObject request = request("https://ads.test/a.mp4", "media")
                .put("range", AdBlockRequestAction.responseControl(raw, "Range"))
                .put("ifRange", AdBlockRequestAction.responseControl(raw, "If-Range"));
        JSONObject decision = new JSONObject().put("action", "redirect").put("redirectResource", "noop-1s.mp4");
        AdBlockRequestAction action = AdBlockRequestAction.create("media", request, decision, "https://site.test");
        assertEquals(206, action.params.getInt("responseCode"));
        assertEquals("bytes 0-7/3753", header(action, "Content-Range"));
        assertEquals("8", header(action, "Content-Length"));
        assertEquals(8, android.util.Base64.decode(action.params.getString("body"), android.util.Base64.DEFAULT).length);
        assertEquals("", header(action, "Cookie")); assertEquals("", header(action, "Authorization"));
        raw.put("headers", new JSONObject().put("If-Range", "x".repeat(300)));
        assertEquals("invalid", AdBlockRequestAction.responseControl(raw, "If-Range"));
    }
    public void testExpandedCatalogueLoadsWithHtmlXmlAndMediaTypes() throws Exception {
        assertEquals("text/html", AdBlockResources.get("noop.html").mime);
        assertTrue(AdBlockResources.get("noop.html").types.contains("sub_frame"));
        assertEquals("text/xml", AdBlockResources.get("noop-vast4.xml").mime);
        assertTrue(AdBlockResources.get("noop-0.1s.mp3").types.contains("media"));
        assertNotNull(AdBlockResources.get("google-ima.js"));
        assertNull(AdBlockResources.get("google-ima-dai.js"));
    }
}
