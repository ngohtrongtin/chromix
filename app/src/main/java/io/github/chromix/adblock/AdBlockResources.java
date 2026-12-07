// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;

/** Immutable, packaged uBO responses. Rule text can only select a known name. */
final class AdBlockResources {
    static final class Resource {
        final String name, mime, body;
        final int bytes;
        final byte[] content;
        final Set<String> types;
        Resource(JSONObject source) throws Exception {
            name = source.getString("name"); mime = source.getString("mime"); body = source.getString("body");
            bytes = source.getInt("bytes");
            if (!name.matches("[a-zA-Z0-9._-]+") || bytes < 0 || bytes > 65536 || body.length() > 87384
                    || !Set.of("text/javascript", "text/css", "application/json", "text/plain", "image/gif", "image/png",
                            "text/html", "text/xml", "audio/mp3", "video/mp4").contains(mime)) {
                throw new IllegalArgumentException("重定向资源格式异常");
            }
            byte[] decoded = Base64.decode(body, Base64.DEFAULT);
            if (decoded.length != bytes || !Base64.encodeToString(decoded, Base64.NO_WRAP).equals(body)) {
                throw new IllegalArgumentException("重定向资源内容异常");
            }
            content = decoded;
            Set<String> allowed = new HashSet<>();
            JSONArray array = source.getJSONArray("types");
            for (int i = 0; i < array.length(); i++) allowed.add(array.getString(i));
            if (allowed.isEmpty() || !Set.of("script", "stylesheet", "image", "xmlhttprequest", "sub_frame", "media").containsAll(allowed)) {
                throw new IllegalArgumentException("重定向资源类型异常");
            }
            types = Collections.unmodifiableSet(allowed);
        }
    }
    private static Map<String, Resource> resources;
    static synchronized void ensureLoaded() throws Exception {
        if (resources != null) return;
        JSONObject document = new JSONObject(AdBlockEngine.resource("redirect-resources.json"));
        if (document.getInt("version") != 1) throw new IllegalArgumentException("重定向资源版本异常");
        JSONArray array = document.getJSONArray("resources");
        if (array.length() > 64) throw new IllegalArgumentException("重定向资源数量异常");
        Map<String, Resource> loaded = new HashMap<>();
        for (int i = 0; i < array.length(); i++) {
            Resource resource = new Resource(array.getJSONObject(i));
            if (loaded.put(resource.name, resource) != null) throw new IllegalArgumentException("重定向资源名称重复");
        }
        resources = Collections.unmodifiableMap(loaded);
    }
    static synchronized Resource get(String name) throws Exception { ensureLoaded(); return resources.get(name); }
    private AdBlockResources() { }
}
