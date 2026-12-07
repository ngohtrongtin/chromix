// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.mcp;


import io.github.chromix.host.ChromeHost;
import io.github.chromix.host.ChromeHostResolver;
import io.github.chromix.host.HostReflection;
import io.github.chromix.host.ScriptBrowser;
import android.app.Activity;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Bridges BrowserMcpBridge.Host to Chrome's foreground tabbed Activity and normal TabModel. */
public final class ChromeMcpHost implements BrowserMcpBridge.Host {
    private final Supplier<Iterable<Object>> knownContents;
    private final Runnable onChanged;
    private WeakReference<Activity> chromeActivity = new WeakReference<>(null);

    public ChromeMcpHost(Supplier<Iterable<Object>> knownContents, Runnable onChanged) {
        this.knownContents = knownContents;
        this.onChanged = onChanged;
    }

    public void remember(Activity activity) {
        chromeActivity = new WeakReference<>(activity);
    }

    private Activity findActivity() {
        Activity cached = chromeActivity.get();
        if (cached != null && !cached.isFinishing() && !cached.isDestroyed()) return cached;
        for (Object contents : knownContents.get()) {
            try {
                if (contents != null && !ChromeHost.destroyed(contents) && !ChromeHost.incognito(contents)) {
                    Activity owner = ChromeHost.activity(contents);
                    chromeActivity = new WeakReference<>(owner);
                    return owner;
                }
            } catch (Throwable ignored) { }
        }
        return null;
    }

    private Activity requireActivity() {
        Activity owner = findActivity();
        if (owner == null) throw new IllegalStateException("请先回到 Chrome 普通浏览窗口");
        return owner;
    }

    private static boolean isTabIncognito(Object tab) {
        try {
            if (Boolean.TRUE.equals(HostReflection.callMethod(tab, "isIncognito"))) return true;
            Object contents = HostReflection.callMethod(tab, "getWebContents");
            return contents != null && ChromeHost.incognito(contents);
        } catch (Throwable error) { return true; }
    }

    private static String readTabTitle(Object tab) {
        try {
            Object raw = HostReflection.callMethod(tab, "getTitle");
            return raw == null ? "" : raw.toString();
        } catch (Throwable ignored) { return ""; }
    }

    private record LocatedTab(Object model, Object tab, int index) {}

    private LocatedTab findNormalTab(int tabId) throws Exception {
        Activity owner = requireActivity();
        Object model = ChromeHost.model(owner);
        int count = (Integer) HostReflection.callMethod(model, "getCount");
        for (int i = 0; i < count; i++) {
            Object tab = HostReflection.callMethod(model, "getTabAt", i);
            if (tab == null || ScriptBrowser.closed(tab) || isTabIncognito(tab)) continue;
            if (ChromeHost.tabId(tab) == tabId) return new LocatedTab(model, tab, i);
        }
        throw new IllegalArgumentException("标签页不存在或为无痕模式");
    }

    @Override public List<BrowserMcpBridge.TabInfo> listNormalTabs() throws Exception {
        Activity owner = findActivity();
        if (owner == null || !ChromeHostResolver.ready()) return List.of();
        Object model = ChromeHost.model(owner);
        Object activeTab = ChromeHost.activeTab(owner);
        int count = (Integer) HostReflection.callMethod(model, "getCount");
        List<BrowserMcpBridge.TabInfo> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Object tab = HostReflection.callMethod(model, "getTabAt", i);
            if (tab == null || ScriptBrowser.closed(tab) || isTabIncognito(tab)) continue;
            String url = ChromeHost.urlSpec(HostReflection.callMethod(tab, "getUrl"));
            result.add(new BrowserMcpBridge.TabInfo(ChromeHost.tabId(tab), i, tab == activeTab,
                    readTabTitle(tab), url == null ? "" : url));
        }
        return result;
    }

    @Override public BrowserMcpBridge.TabInfo openTab(String url, boolean active) throws Exception {
        Activity owner = requireActivity();
        Object model = ChromeHost.model(owner);
        int count = (Integer) HostReflection.callMethod(model, "getCount");
        Object tab = ChromeHost.open(owner, url, null, count, active);
        if (tab == null) throw new IllegalStateException("Chrome 未创建标签页");
        int id = ChromeHost.tabId(tab);
        String title = readTabTitle(tab);
        String loadedUrl = ChromeHost.urlSpec(HostReflection.callMethod(tab, "getUrl"));
        onChanged.run();
        return new BrowserMcpBridge.TabInfo(id, count, active, title, loadedUrl == null ? url : loadedUrl);
    }

    @Override public void activateTab(int tabId) throws Exception {
        LocatedTab located = findNormalTab(tabId);
        ChromeHost.selectTab(located.model, located.index);
        onChanged.run();
    }

    @Override public void closeTab(int tabId) throws Exception {
        LocatedTab located = findNormalTab(tabId);
        ScriptBrowser.close(located.tab);
        onChanged.run();
    }

    @Override public boolean isNormalTab(int tabId) throws Exception {
        for (BrowserMcpBridge.TabInfo tab : listNormalTabs()) {
            if (tab.tabId() == tabId) return true;
        }
        return false;
    }
}
