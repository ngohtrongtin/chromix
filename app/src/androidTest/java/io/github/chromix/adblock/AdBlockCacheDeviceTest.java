// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;

import android.content.ContentValues;
import android.test.AndroidTestCase;
import android.test.RenamingDelegatingContext;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Multi-MiB cache regression using an isolated database; no downloads or Chrome data. */
public final class AdBlockCacheDeviceTest extends AndroidTestCase {
    // Existing cache-only fixtures have no include directives.
    private static final AdBlockLists.IncludePlanner NO_INCLUDES = new AdBlockLists.IncludePlanner() {
        public JSONArray urls(String text, String url) { return new JSONArray(); }
        public void redirect(String url, String next) { }
    };
    public void testLargeUtf8ListAvoidsCursorWindowAndFailedCommitRollsBack() throws Exception {
        RenamingDelegatingContext context = new RenamingDelegatingContext(getContext(), "adblock-case-");
        context.deleteDatabase("chrome-adblock-cache.db");
        try (AdBlockLists lists = new AdBlockLists(context)) {
            StringBuilder body = new StringBuilder();
            for (int i = 0; i < 200000; i++) body.append("! 中文广告规则缓存\n");
            String url = "https://example.com/list.txt";
            ContentValues row = new ContentValues(); row.put("url", url); row.put("final_url", url);
            row.put("body", body.toString()); row.put("checked", System.currentTimeMillis());
            lists.getWritableDatabase().insertOrThrow("lists", null, row);
            JSONObject config = AdBlockConfig.defaults().toJson().put("enabled", true).put("subscriptions", new JSONArray().put(
                    new JSONObject().put("url", url).put("title", "Case").put("enabled", true)));
            AdBlockLists.Batch loaded = lists.prepare(config, Collections.emptySet(), () -> true, NO_INCLUDES);
            assertEquals(body.toString(), loaded.lists.getJSONObject(0).getString("text"));
            AdBlockLists.Batch invalid = new AdBlockLists.Batch(); invalid.rows.add(row); invalid.rows.add(row);
            try { lists.commit(invalid); fail("duplicate rows must fail"); }
            catch (android.database.sqlite.SQLiteConstraintException expected) { }
            assertEquals(body.toString(), lists.prepare(config, Collections.emptySet(), () -> true, NO_INCLUDES).lists.getJSONObject(0).getString("text"));
        } finally { context.deleteDatabase("chrome-adblock-cache.db"); }
    }

    public void testManualRefreshReusesCacheAndCommitsDates() throws Exception {
        RenamingDelegatingContext context = new RenamingDelegatingContext(getContext(), "adblock-check-");
        String a = "https://example.com/a", b = "https://example.com/b";
        List<String> requests = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            String url = chain.request().url().toString();
            requests.add(url);
            assertEquals("v1", chain.request().header("If-None-Match"));
            boolean unchanged = url.equals(b);
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(unchanged ? 304 : 200).message("test")
                    .body(ResponseBody.create(null, unchanged ? "" : "||new.test^")).build();
        }).build();
        try (AdBlockLists lists = new AdBlockLists(context, client)) {
            JSONArray subscriptions = new JSONArray();
            for (String url : new String[]{a, b}) {
                ContentValues row = new ContentValues();
                row.put("url", url); row.put("final_url", url); row.put("body", "||old.test^");
                row.put("etag", "v1"); row.put("checked", 1L);
                lists.getWritableDatabase().insertOrThrow("lists", null, row);
                subscriptions.put(new JSONObject().put("url", url).put("enabled", true));
            }
            JSONObject config = AdBlockConfig.defaults().toJson().put("subscriptions", subscriptions);
            assertEquals("||old.test^", lists.prepare(config, Collections.emptySet(), () -> true, NO_INCLUDES).lists.getJSONObject(0).getString("text"));
            assertTrue(requests.isEmpty());
            AdBlockLists.Batch batch = lists.prepare(config, Collections.singleton(a), () -> true, NO_INCLUDES);
            assertEquals(Collections.singletonList(a), requests);
            assertEquals("||new.test^", batch.lists.getJSONObject(0).getString("text"));
            assertEquals("||old.test^", batch.lists.getJSONObject(1).getString("text"));
            assertEquals(1L, lists.updateDates().get(a).longValue());
            lists.commit(batch);
            long updatedA = lists.updateDates().get(a);
            assertTrue(updatedA > 1);
            assertEquals(1L, lists.updateDates().get(b).longValue());
            lists.commit(lists.prepare(config, Collections.singleton(b), () -> true, NO_INCLUDES));
            assertEquals(java.util.Arrays.asList(a, b), requests);
            assertTrue(lists.updateDates().get(b) > 1);
            assertEquals(updatedA, lists.updateDates().get(a).longValue());
        } finally { context.deleteDatabase("chrome-adblock-cache.db"); }
    }
    public void testIncludedGraphRefreshRollbackAndOfflineRestoreWithRealPlanner() throws Exception {
        RenamingDelegatingContext context = new RenamingDelegatingContext(getContext(), "adblock-includes-");
        context.deleteDatabase("chrome-adblock-cache.db");
        String root = "https://example.com/lists/root", child = "https://example.com/lists/child";
        int[] round = {0};
        List<String> requests = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            String url = chain.request().url().toString();
            requests.add(url);
            boolean parent = url.equals(root);
            int code = round[0] == 0 ? 200 : parent ? 304 : round[0] == 2 ? 503 : 200;
            String body = parent ? "!#if env_firefox\n!#include absent\n!#else\n!#include child\n!#endif"
                    : round[0] == 0 ? "||old.test^" : "||new.test^";
            if (round[0] > 0) assertNotNull(chain.request().header("If-None-Match"));
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(code).message("test").header("ETag", "v" + round[0])
                    .body(ResponseBody.create(null, code == 304 ? "" : body)).build();
        }).build();
        JSONObject config = AdBlockConfig.defaults().toJson().put("enabled", true).put("subscriptions",
                new JSONArray().put(new JSONObject().put("url", root).put("title", "Test").put("enabled", true)));
        try (AdBlockLists lists = new AdBlockLists(context, client);
             AdBlockEngine.Factory factory = new AdBlockEngine.Factory(getContext());
             AdBlockEngine candidate = factory.create()) {
            AdBlockLists.Batch initial = lists.prepare(config, Collections.singleton(root), () -> true, candidate);
            candidate.prepare(config, initial.lists);
            lists.commit(initial);
            assertEquals(java.util.Arrays.asList(root, child), requests);
            assertEquals(child, initial.lists.getJSONObject(0).getJSONArray("documents").getJSONObject(0).getString("url"));
            round[0] = 1;
            AdBlockLists.Batch changed = lists.prepare(config, Collections.singleton(root), () -> true, candidate);
            assertEquals("||new.test^", changed.lists.getJSONObject(0).getJSONArray("documents").getJSONObject(0).getString("text"));
            lists.commit(changed);
            java.util.Map<String, Long> dates = lists.updateDates();
            round[0] = 2;
            try {
                lists.prepare(config, Collections.singleton(root), () -> true, candidate);
                fail("failed child must reject the entire update");
            } catch (AdBlockLists.UpdateFailure expected) { assertEquals(root, expected.url); }
            assertEquals(dates, lists.updateDates());
            int count = requests.size();
            AdBlockLists.Batch restored = lists.prepare(config, Collections.emptySet(), () -> true, candidate);
            assertEquals(count, requests.size());
            assertEquals("||new.test^", restored.lists.getJSONObject(0).getJSONArray("documents").getJSONObject(0).getString("text"));
            JSONObject decision = new JSONObject().put("origins", new JSONArray().put(new JSONObject()
                    .put("source", root).put("title", "Test").put("resource", child).put("line", 3).put("raw", "||new.test^")));
            String details = AdBlockLogDetails.blockedDetails(decision);
            assertTrue(details.contains("Test"));
            assertTrue(details.contains("子列表　" + child));
            assertTrue(details.contains("第 3 行"));
        } finally { context.deleteDatabase("chrome-adblock-cache.db"); }
    }

}
