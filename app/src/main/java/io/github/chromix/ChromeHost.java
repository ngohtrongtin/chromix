package io.github.chromix;

import android.app.Activity;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Stable contracts and bindings discovered from the installed APK. Missing capabilities fail independently. */
final class ChromeHost {
    private ChromeHost() { }
    // Resolution is cached per actual host class/loader; no repeated scans in GM polling.
    private static final Map<Class<?>, Map<String, Method>> methods = new ConcurrentHashMap<>();

    static Class<?> type(Object owner, String name) throws ClassNotFoundException {
        return Class.forName(name, false, owner.getClass().getClassLoader());
    }

    private static Method method(Class<?> type, String[] names, Class<?>... parameters) throws NoSuchMethodException {
        String key = String.join("/", names) + Arrays.toString(parameters);
        Map<String, Method> cache = methods.computeIfAbsent(type, ignored -> new ConcurrentHashMap<>());
        Method resolved = cache.get(key);
        if (resolved != null) return resolved;
        for (String name : names) for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name, parameters); method.setAccessible(true);
                cache.put(key, method); return method;
            } catch (NoSuchMethodException ignored) { }
        }
        throw new NoSuchMethodException(type.getName() + ": " + String.join("/", names));
    }

    static boolean destroyed(Object contents) { return (Boolean) HostReflection.callMethod(contents, "isDestroyed"); }
    static boolean incognito(Object contents) { return (Boolean) HostReflection.callMethod(contents, "isIncognito"); }
    static Object mainFrame(Object contents) throws Exception { return ChromeHostResolver.call("main_frame", contents); }
    static long nativePointer(Object frame) throws Exception { return ((Number) method(frame.getClass(),
            new String[]{"getNativePointer", "getNativePtr"}).invoke(frame)).longValue(); }
    static boolean active(Object frame) throws Exception { return ((Number) ChromeHostResolver.call("frame_lifecycle", frame)).intValue() == 1; }

    static String urlSpec(Object url) { return url == null ? null : (String) ChromeHostResolver.get("url_spec", url); }
    static boolean urlValid(Object url) { return url != null && Boolean.TRUE.equals(ChromeHostResolver.get("url_valid", url)); }
    static String frameUrl(Object frame) { return urlSpec(ChromeHostResolver.call("frame_url", frame)); }

    static boolean matchesFrame(Object frame, int process, int routing) throws Exception {
        Object actual = ChromeHostResolver.call("frame_id", frame);
        if (actual == null) return false;
        Object event = actual.getClass().getConstructor(int.class, int.class).newInstance(process, routing);
        return event.equals(actual);
    }

    static boolean committedNavigation(Object navigation) {
        return Boolean.TRUE.equals(ChromeHostResolver.get("nav_primary", navigation))
                && Boolean.TRUE.equals(ChromeHostResolver.get("nav_committed", navigation))
                && !Boolean.TRUE.equals(ChromeHostResolver.get("nav_error", navigation));
    }
    static Object committedPage(Object navigation) { return ChromeHostResolver.get("nav_page", navigation); }

    static Object observerOwner(Object observer) {
        Object result = null;
        Object observers = ChromeHostResolver.get("observer_list", observer);
        if (!(observers instanceof Iterable<?>)) return null;
        for (Object registered : (Iterable<?>) observers) {
            if (registered == null) continue;
            Object owner = ChromeHostResolver.get("observer_contents", registered);
            if (owner != null && ChromeHostResolver.call("observer_proxy", null, owner) == observer) result = owner;
            // Exhaust Chromium's iterator so its active-iteration counter is released.
        }
        return result;
    }

    static void evaluate(Object frame, String source, Object callback) {
        ChromeHostResolver.call("frame_evaluate", frame, source, callback);
    }

    static Activity activity(Object contents) throws Exception {
        Activity activity = (Activity) ChromeHostResolver.call("activity_from_contents", null, contents);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) throw new IllegalStateException("Chrome 窗口已关闭");
        return activity;
    }

    static Object model(Activity activity) throws Exception {
        Object selector = ChromeHostResolver.call("tab_selector", activity);
        return ChromeHostResolver.call("selector_model", selector, false);
    }

    static Object activeTab(Activity activity) throws Exception {
        return ChromeHostResolver.call("activity_tab", activity);
    }

    static boolean foreground(Activity activity, Object contents) throws Exception {
        Object tab = activeTab(activity);
        return activity.hasWindowFocus() && tab != null && !ScriptBrowser.closed(tab)
                && HostReflection.callMethod(tab, "getWebContents") == contents;
    }

    static Object open(Activity activity, String url, Object parent, int position, boolean active) throws Exception {
        Object creator = ChromeHostResolver.call("tab_creator", activity, false);
        Class<?> params = type(activity, "org.chromium.content_public.browser.LoadUrlParams");
        Object load = params.getConstructor(String.class, int.class).newInstance(url, 0);
        // tab_model.h: FROM_LONGPRESS_FOREGROUND=4, FROM_LONGPRESS_BACKGROUND=5.
        return ChromeHostResolver.call("create_tab", creator, load, active ? 4 : 5, parent, position);
    }

    static int tabId(Object tab) { return (Integer) HostReflection.callMethod(tab, "getId"); }
    static void selectTab(Object model, int index) throws Exception {
        // TabModelJniBridge's @CalledByNative setIndex(int) preserves the source contract
        // and selects with FROM_USER, without resolving the obfuscated implementation.
        method(model.getClass(), new String[]{"setIndex"}, int.class).invoke(model, index);
    }
    static void closeTab(Object tab) throws Exception {
        method(type(tab, "org.chromium.chrome.browser.tab.TabImpl"), new String[]{"closeTabFromNative"},
                type(tab, "org.chromium.chrome.browser.tab.Tab")).invoke(null, tab);
    }
}
