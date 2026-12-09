// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pinned built-in mobile filter lists matching upstream uBlock Origin assets.json. */
public final class AdBlockPresets {
    public static final String GROUP_UBO_CORE = "uBO 核心规则";
    public static final String GROUP_GENERAL = "通用基础拦截";
    public static final String GROUP_MOBILE_CN = "移动端与中文区域";
    public static final String GROUP_VI = "Vietnamese regional";
    public static final String GROUP_CUSTOM = "自定义订阅";
    public static final String ABPVN_URL = "https://raw.githubusercontent.com/abpvn/abpvn/master/filter/abpvn.txt";
    public static final String ACCEPTABLE_ADS_URL = "https://easylist-downloads.adblockplus.org/exceptionrules.txt";
    public static final List<String> PRESET_GROUPS = List.of(GROUP_UBO_CORE, GROUP_GENERAL, GROUP_MOBILE_CN, GROUP_VI);

    public record Preset(String id, String title, String url, String group, boolean trusted,
                         boolean mobileDefault, String summary, List<String> mirrors) {}

    public static final List<Preset> ALL = List.of(
            new Preset("ublock-filters", "uBlock filters – Ads",
                    "https://ublockorigin.github.io/uAssets/filters/filters.txt", GROUP_UBO_CORE, true,
                    true, "uBO 官方综合广告过滤与反弹窗规则", List.of()),
            new Preset("ublock-badware", "uBlock filters – Badware risks",
                    "https://ublockorigin.github.io/uAssets/filters/badware.txt", GROUP_UBO_CORE, true,
                    true, "拦截恶意软件、诈骗页与诱导下载站点", List.of()),
            new Preset("ublock-privacy", "uBlock filters – Privacy",
                    "https://ublockorigin.github.io/uAssets/filters/privacy.txt", GROUP_UBO_CORE, true,
                    true, "阻止跟踪器、遥测上报与隐私收集脚本", List.of()),
            new Preset("ublock-quick-fixes", "uBlock filters – Quick fixes",
                    "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", GROUP_UBO_CORE, true,
                    true, "uBO 官方热修复补丁，及时缓解网站兼容问题", List.of()),
            new Preset("ublock-unbreak", "uBlock filters – Unbreak",
                    "https://ublockorigin.github.io/uAssets/filters/unbreak.txt", GROUP_UBO_CORE, true,
                    true, "修复误杀站点功能与页面排版破损", List.of()),

            new Preset("easylist", "EasyList",
                    "https://ublockorigin.github.io/uAssets/thirdparties/easylist.txt", GROUP_GENERAL, false,
                    true, "国际通用基础广告拦截列表（uBO 官方镜像）", List.of()),
            new Preset("easyprivacy", "EasyPrivacy",
                    "https://ublockorigin.github.io/uAssets/thirdparties/easyprivacy.txt", GROUP_GENERAL, false,
                    true, "国际通用隐私追踪防护列表（uBO 官方镜像）", List.of()),
            new Preset("urlhaus-1", "Online Malicious URL Blocklist",
                    "https://malware-filter.gitlab.io/urlhaus-filter/urlhaus-filter-vivaldi-online.txt", GROUP_GENERAL, false,
                    true, "URLhaus 恶意网址与钓鱼域名拦截列表", List.of()),
            new Preset("plowe-0", "Peter Lowe’s Ad and tracking server list",
                    "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=1&mimetype=plaintext", GROUP_GENERAL, false,
                    true, "Peter Lowe 精简广告与追踪服务器域名列表",
                    List.of("https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/thirdparties/pgl.yoyo.org/as/serverlist")),

            new Preset("adguard-mobile", "AdGuard – Mobile Ads",
                    "https://filters.adtidy.org/extension/ublock/filters/11.txt", GROUP_MOBILE_CN, false,
                    true, "专门针对移动网页横幅、悬浮与跳转广告",
                    List.of("https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/platforms/extension/ublock/filters/11.txt")),
            new Preset("CHN-0", "AdGuard Chinese (中文)",
                    "https://filters.adtidy.org/extension/ublock/filters/224.txt", GROUP_MOBILE_CN, false,
                    true, "覆盖中文网站常见广告与推广元素",
                    List.of("https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/platforms/extension/ublock/filters/224.txt",
                            "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/platforms/extension/ublock/filters/224.txt")),
            new Preset("adguard-mobile-app-banners", "AdGuard – Mobile App Banners",
                    "https://filters.adtidy.org/extension/ublock/filters/20.txt", GROUP_MOBILE_CN, false,
                    false, "屏蔽移动端「打开 App / 下载应用」提示条",
                    List.of("https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/platforms/extension/ublock/filters/20.txt",
                            "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/platforms/extension/ublock/filters/20.txt")),
            new Preset("abpvn", "ABPVN List", ABPVN_URL, GROUP_VI, false,
                    true, "Vietnamese regional ads, popups, malicious links, and tracking", List.of()),
            new Preset("acceptable-ads", "Acceptable Ads", ACCEPTABLE_ADS_URL, GROUP_GENERAL, false,
                    false, "Opt-in exception list for non-intrusive ads; keeps built-in exception rules", List.of())
    );

    private static final Map<String, Preset> BY_URL;
    static {
        Map<String, Preset> map = new LinkedHashMap<>();
        for (Preset preset : ALL) map.put(preset.url(), preset);
        BY_URL = Collections.unmodifiableMap(map);
    }

    private AdBlockPresets() {}

    public static Preset find(String url) {
        return url == null ? null : BY_URL.get(url);
    }

    public static boolean isPreset(String url) {
        return find(url) != null;
    }

    public static boolean isBuiltinTrusted(String url) {
        Preset preset = find(url);
        return preset != null && preset.trusted();
    }

    public static List<String> mirrors(String url) {
        Preset preset = find(url);
        return preset == null ? List.of() : preset.mirrors();
    }

    public static List<Preset> byGroup(String group) {
        List<Preset> list = new ArrayList<>();
        for (Preset preset : ALL) if (preset.group().equals(group)) list.add(preset);
        return list;
    }

    static List<Preset> mobileRecommended() {
        List<Preset> list = new ArrayList<>();
        for (Preset preset : ALL) if (preset.mobileDefault()) list.add(preset);
        return list;
    }

    static JSONArray defaultSubscriptions() throws JSONException {
        JSONArray sources = new JSONArray();
        for (Preset preset : ALL) sources.put(toSubscriptionJson(preset, preset.mobileDefault()));
        return sources;
    }

    static int enableRecommended(JSONArray sources) throws JSONException {
        Map<String, Integer> indexByUrl = new LinkedHashMap<>();
        for (int i = 0; i < sources.length(); i++) {
            JSONObject source = sources.optJSONObject(i);
            if (source != null) indexByUrl.put(source.optString("url"), i);
        }
        int enabled = 0;
        for (Preset preset : mobileRecommended()) {
            JSONObject item = toSubscriptionJson(preset, true);
            Integer index = indexByUrl.get(preset.url());
            if (index != null) sources.put(index, item);
            else sources.put(item);
            enabled++;
        }
        return enabled;
    }

    /** Enable CocCoc-lite: recommended filters + Vietnamese list + tracking/malicious protection. */
    public static void enableCocCocMode(JSONArray sources) throws JSONException {
        enableRecommended(sources);
        setSubscriptionEnabled(sources, ABPVN_URL, true);
        if (!hasSubscription(sources, ACCEPTABLE_ADS_URL)) {
            sources.put(toSubscriptionJson(find(ACCEPTABLE_ADS_URL), false));
        }
    }

    /** Toggle a known preset without disturbing custom sources, custom rules, or site exceptions. */
    public static void setSubscriptionEnabled(JSONArray sources, String url, boolean enabled) throws JSONException {
        for (int i = 0; i < sources.length(); i++) {
            JSONObject source = sources.optJSONObject(i);
            if (source != null && url.equals(source.optString("url"))) {
                source.put("enabled", enabled);
                return;
            }
        }
        Preset preset = find(url);
        if (preset != null) sources.put(toSubscriptionJson(preset, enabled));
    }

    private static boolean hasSubscription(JSONArray sources, String url) {
        for (int i = 0; i < sources.length(); i++) {
            JSONObject source = sources.optJSONObject(i);
            if (source != null && url.equals(source.optString("url"))) return true;
        }
        return false;
    }

    static JSONObject toSubscriptionJson(Preset preset, boolean enabled) throws JSONException {
        JSONObject item = new JSONObject()
                .put("url", preset.url())
                .put("title", preset.title())
                .put("enabled", enabled);
        if (preset.trusted()) item.put("trusted", true);
        return item;
    }
}
