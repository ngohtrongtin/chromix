package io.github.chromix;






import io.github.chromix.ui.ChromeUiHooks;
import io.github.chromix.ui.NativeScriptUi;
import io.github.chromix.script.ScriptEngine;
import io.github.chromix.script.ScriptNetwork;
import io.github.chromix.script.ScriptSelfTest;
import io.github.chromix.script.ScriptStore;
import io.github.chromix.script.ScriptTestServer;
import io.github.chromix.script.UserScript;
import io.github.chromix.adblock.AdBlockService;
import io.github.chromix.host.ChromeHost;
import io.github.chromix.host.ChromeHostResolver;
import io.github.chromix.host.ChromeNetworkPolicy;
import io.github.chromix.host.HookInstaller;
import io.github.chromix.host.HookStatus;
import io.github.chromix.host.HostReflection;
import io.github.chromix.host.NativeDevToolsBridge;
import io.github.chromix.host.StartupScriptNavigation;
import io.github.chromix.core.ChromixPolicy;
import io.github.chromix.core.ModuleLog;
import io.github.chromix.core.ModuleLogStore;
import io.github.chromix.core.ReloadWorkers;
import io.github.chromix.core.ScriptDevTools;
import android.app.Application;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedInterface.HookHandle;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class ChromixModule extends XposedModule {
    private static final String TAG = ChromixPolicy.LOG_TAG;
    private static final String OBSERVER =
            "org.chromium.content.browser.webcontents.WebContentsObserverProxy";
    // Public RenderFrameHost::LifecycleState, not the internal C++ lifecycle enum.
    private static final int ACTIVE = 1;
    private final AtomicBoolean hookAttempted = new AtomicBoolean();
    private final AtomicInteger events = new AtomicInteger();
    private final List<HookHandle> loaderHooks = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final java.util.Map<Object, ScriptEngine> engines = new WeakHashMap<>();
    private ScriptSelfTest selfTest;
    private ScriptStore store;
    private final ModuleLog moduleLog = new ModuleLog();
    private ScriptEngine userscripts;
    private AdBlockService adblock;
    private Application application;
    private Class<?> observerType;
    private NativeScriptUi ui;
    private StartupScriptNavigation startupNavigation;
    private Application.ActivityLifecycleCallbacks lifecycle;
    private Object[] reloadTabs = new Object[0];
    private boolean reloadingHost;
    private record PendingDocument(java.lang.ref.WeakReference<Object> page, int process, int routing) { }
    // Only the latest completed document for a live observer may be replayed after DEX discovery.
    private final WeakHashMap<Object, PendingDocument> pendingDocuments = new WeakHashMap<>();

    private boolean targetProcess;
    private final AtomicBoolean packageReady = new AtomicBoolean();
    private final AtomicBoolean attached = new AtomicBoolean();
    private volatile HookHandle attachHook;

    @Override public void onModuleLoaded(ModuleLoadedParam param) {
        initializeProcess(param, false);
    }

    private void initializeProcess(ModuleLoadedParam param, boolean reloaded) {
        targetProcess = ChromixPolicy.PACKAGE.equals(param.getProcessName());
        if (!targetProcess) return;
        HookInstaller.initialize(this);
        HookStatus.runtime(getFrameworkName(), getFrameworkVersion(), getApiVersion(),
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, param.getProcessName(), Process.myPid(), reloaded);
        log("MODULE_LOAD pid=" + Process.myPid() + " api=" + getApiVersion()
                + " module=" + BuildConfig.VERSION_NAME + " code=" + BuildConfig.VERSION_CODE + " reload=" + reloaded);
    }

    @Override public void onPackageReady(PackageReadyParam param) {
        if (!targetProcess || !param.isFirstPackage() || !ChromixPolicy.PACKAGE.equals(param.getPackageName())
                || !packageReady.compareAndSet(false, true)) return;
        attachHook = HookInstaller.find(Application.class, "attach", Context.class,
                new HookInstaller.Callback("attach") {
                    @Override protected void afterCall(HookInstaller.Call hook) {
                        if (hook.hasThrowable()) return;
                        try {
                            Context context = (Context) hook.args[0];
                            if (!ChromixPolicy.PACKAGE.equals(context.getPackageName())
                                    || !attached.compareAndSet(false, true)) return;
                            HookHandle handle = attachHook;
                            attachHook = null;
                            if (handle != null) {
                                try { handle.unhook(); } catch (Throwable ignored) { }
                            }
                            HookStatus.removed("attach");
                            initializeHost((Application) hook.thisObject, null);
                        } catch (Throwable failure) {
                            error("ATTACH", failure);
                        }
                    }
                });
    }

    private void initializeHost(Application app, Class<?> knownObserver) throws Exception {
        application = app;
        moduleLog.attach(new ModuleLogStore(app), failure -> error("MODULE_LOG_STORE", failure));
        NativeDevToolsBridge.attachLog(moduleLog);
        logVersion(app);
        store = new ScriptStore(app);
        userscripts = new ScriptEngine(app, store, moduleLog);
        NativeDevToolsBridge.prepareAndActivate(getModuleApplicationInfo());
        if (knownObserver == null) {
            startupNavigation = new StartupScriptNavigation(new StartupScriptNavigation.Delegate() {
                @Override public boolean isWebUrl(String url) { return UserScript.webUri(url) != null; }
                @Override public boolean hasDocumentStartScript(String url) {
                    return store.allowed("global")
                            && store.all().stream().anyMatch(e -> e.script.runAt.equals("document-start") && store.runnable(e, url));
                }
                @Override public boolean earlyReady(Object contents) { return userscripts.earlyReady(contents); }
                @Override public void prepareNavigation(Object contents, int tabId, long deadline) {
                    userscripts.prepareNavigation(contents, tabId, deadline);
                }
            });
            try { startupNavigation.watchLaunch(); }
            catch (RuntimeException failure) { error("STARTUP_INTENT", failure); }
        }
        adblock = new AdBlockService(app, store, moduleLog);
        selfTest = new ScriptSelfTest(app);
        if (knownObserver != null) {
            install(knownObserver);
        } else {
            watchClassLoading();
            Class<?> type = HostReflection.findClassIfExists(OBSERVER, app.getClassLoader());
            if (type != null) install(type);
        }
    }

    @Override public boolean onHotReloading(HotReloadingParam param) {
        // Non-target Chrome child processes (e.g. privileged_process0) stay idle and accept no-op reload
        // instead of calling detach(), which would cause LSPosed auto hot reload to report failure.
        if (!targetProcess) return true;
        // A framework invoking this on the UI thread cannot drain workers waiting for that thread.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            HookStatus.reloadDeferred();
            moduleLog.foldedWarn(ModuleLog.Source.MODULE, "hot_reload_deferred",
                    Vi.t("热重载已推迟"), Vi.t("待重启"), Vi.t("原因：回调发生在主线程，请重启 Chrome 生效"));
            log("HOT_RELOAD_DEFERRED reason=main_thread");
            return false;
        }
        boolean accepted = onMain(() -> {
            synchronized (this) {
                if (observerType == null || ChromeHostResolver.preparing() || NativeDevToolsBridge.isPreparing()
                        || (startupNavigation != null && startupNavigation.pending())
                        || selfTest.busyForReload() || adblock.preparing() || adblock.selfTest.busy()
                        || (ui != null && ui.busyForReload())) {
                    HookStatus.reloadDeferred();
                    moduleLog.foldedWarn(ModuleLog.Source.MODULE, "hot_reload_deferred",
                            Vi.t("热重载已推迟"), Vi.t("待重启"), Vi.t("原因：模块正忙或停留在设置页，请重启 Chrome 生效"));
                    log("HOT_RELOAD_DEFERRED reason=initializing_or_busy");
                    return false;
                }
                Object[] tabs = adblock.observedTabs().toArray();
                param.setSavedInstanceState(new Object[]{application, observerType, tabs});
                NativeDevToolsBridge.uninstallOnUiThread();
                ChromeNetworkPolicy.reset();
                HookInstaller.retire();
                if (lifecycle != null) application.unregisterActivityLifecycleCallbacks(lifecycle);
                if (ui != null) ui.close();
                selfTest.close();
                adblock.close();
                userscripts.close();
                engines.clear();
                return true;
            }
        });
        if (accepted) {
            ReloadWorkers.awaitStopped();
            ScriptNetwork.releaseConnections();
            ScriptDevTools.stopDeadlines();
            // Deliver final, already invalidated Android callbacks before releasing the generation.
            onMain(() -> true);
            moduleLog.close();
        }
        return accepted;
    }

    @Override public void onHotReloaded(HotReloadedParam param) {
        if (!ChromixPolicy.PACKAGE.equals(param.getProcessName())) {
            targetProcess = false;
            return;
        }
        onMain(() -> {
            for (HookHandle handle : param.getOldHookHandles()) handle.unhook();
            initializeProcess(param, true);
            Object[] state = (Object[]) param.getSavedInstanceState();
            packageReady.set(true);
            attached.set(true);
            reloadTabs = (Object[]) state[2];
            reloadingHost = true;
            initializeHost((Application) state[0], (Class<?>) state[1]);
            HookStatus.removed("attach");
            HookStatus.removed("loader");
            HookStatus.removed("startup_view");
            HookStatus.removed("startup_tab_load");
            log("HOT_RELOAD_RESOLVING module=" + BuildConfig.VERSION_NAME);
            return true;
        });
    }

    private static <T> T onMain(java.util.concurrent.Callable<T> action) {
        java.util.concurrent.FutureTask<T> task = new java.util.concurrent.FutureTask<>(action);
        if (Looper.myLooper() == Looper.getMainLooper()) task.run();
        else if (!new android.os.Handler(Looper.getMainLooper()).post(task))
            throw new IllegalStateException("Chrome main looper stopped");
        boolean interrupted = false;
        try {
            for (;;) {
                try { return task.get(); }
                catch (InterruptedException ignored) { interrupted = true; }
                catch (java.util.concurrent.ExecutionException failure) {
                    throw new IllegalStateException("Chrome module lifecycle failed", failure.getCause());
                }
            }
        } finally { if (interrupted) Thread.currentThread().interrupt(); }
    }

    private static void logVersion(Context context) {
        // Version information is diagnostic only; loading depends on available host entry points.
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(ChromixPolicy.PACKAGE, 0);
            log("VERSION version=" + info.versionName + " code=" + info.getLongVersionCode() + " gate=disabled");
        } catch (Exception failure) {
            log("VERSION unavailable gate=disabled");
        }
    }

    private void watchClassLoading() {
        loaderHooks.addAll(HookInstaller.all(ClassLoader.class, "loadClass",
                new HookInstaller.Callback("loader") {
                    @Override protected void afterCall(HookInstaller.Call hook) {
                        if (hookAttempted.get() || hook.hasThrowable() || hook.args.length == 0
                                || !OBSERVER.equals(hook.args[0])) return;
                        if (hook.getResult() instanceof Class<?>) install((Class<?>) hook.getResult());
                    }
                }));
        // A matching class can load while the overload hooks are being registered.
        if (hookAttempted.get()) {
            for (HookHandle hook : loaderHooks) hook.unhook();
            loaderHooks.clear(); HookStatus.removed("loader");
        } else log("WAITING_FOR_SPLIT_CLASS");
    }

    private synchronized void install(Class<?> type) {
        if (!hookAttempted.compareAndSet(false, true)) return;
        observerType = type;
        NativeDevToolsBridge.prepareAndActivate(getModuleApplicationInfo());
        List<HookHandle> added = new ArrayList<>();
        ClassLoader loader = type.getClassLoader();
        if (startupNavigation != null) try {
            startupNavigation.install(loader);
        } catch (Exception | LinkageError unavailable) {
            error("STARTUP_NAVIGATION", unavailable);
        }
        try {
            Class<?> page = Class.forName("org.chromium.content_public.browser.Page", false, loader);
            Method dom = type.getDeclaredMethod("documentLoadedInPrimaryMainFrame",
                    page, int.class, int.class, int.class);
            added.add(HookInstaller.method(dom, new HookInstaller.Callback("document_dom") {
                @Override protected void afterCall(HookInstaller.Call hook) {
                    if (hook.hasThrowable()) return;
                    int count = events.incrementAndGet();
                    if (count <= 10) log("DOM_CALLBACK count=" + count + " lifecycle=" + hook.args[3]);
                    if (((Integer) hook.args[3]) != ACTIVE) return;
                    if (Looper.myLooper() != Looper.getMainLooper()) {
                        log("SKIP_NOT_UI_THREAD");
                        return;
                    }
                    try {
                        inject(hook.thisObject, hook.args[0], (Integer) hook.args[1],
                                (Integer) hook.args[2]);
                    } catch (Throwable failure) {
                        error("INJECT", failure);
                    }
                }
            }));
            added.add(HookInstaller.method(type.getDeclaredMethod("primaryPageChanged", page), new HookInstaller.Callback("document_page") {
                @Override protected void afterCall(HookInstaller.Call hook) {
                    if (hook.hasThrowable()) return;
                    try {
                        pendingDocuments.remove(hook.thisObject);
                        Object contents = owner(hook.thisObject);
                        if (contents != null) {
                            ChromeNetworkPolicy.syncIfPending(store);
                            ScriptEngine engine = engine(contents);
                            if (engine != null) engine.primaryPage(contents, hook.args[0]);
                        }
                    } catch (Throwable failure) { error("US_PAGE_CHANGED", failure); }
                }
            }));
            Class<?> navigation = Class.forName("org.chromium.content_public.browser.NavigationHandle", false, loader);
            added.add(HookInstaller.method(type.getDeclaredMethod("didFinishNavigationInPrimaryMainFrame", navigation), new HookInstaller.Callback("document_navigation") {
                @Override protected void afterCall(HookInstaller.Call hook) {
                    if (hook.hasThrowable()) return;
                    try {
                        Object contents = owner(hook.thisObject);
                        if (contents != null) {
                            ScriptEngine engine = engine(contents);
                            if (engine != null) engine.navigation(contents, hook.args[0]);
                        }
                    } catch (Throwable failure) { error("US_NAVIGATION", failure); }
                }
            }));
            log("HOOKS_READY loader=" + loader);
        } catch (Throwable failure) {
            for (HookHandle hook : added) hook.unhook();
            HookStatus.unavailable("网页", failure, true);
            error("HOOK_INSTALL", failure);
        } finally {
            // An incompatible host must not retry partial installation on every class lookup.
            for (HookHandle hook : loaderHooks) hook.unhook();
            loaderHooks.clear();
            HookStatus.removed("loader");
        }
        // System callbacks must not wait for DEX discovery or any optional UI mapping.
        try {
            ui = new NativeScriptUi(loader, store, userscripts, selfTest, adblock, moduleLog);
            lifecycle = ChromeUiHooks.installLifecycle(ui, userscripts, adblock);
            application.registerActivityLifecycleCallbacks(lifecycle);
        } catch (Throwable failure) {
            HookStatus.unavailable("系统回调", failure, false);
            error("UI_LIFECYCLE", failure);
        }
        ChromeHostResolver.prepare(application, loader, () -> {
            ChromeNetworkPolicy.installAndSync(loader, store, moduleLog);
            installUi(loader);
            android.app.Activity resumed = ChromeUiHooks.lastResumedActivity();
            if (resumed != null) {
                adblock.observeActivity(resumed);
                userscripts.observeActivity(resumed);
            }
            for (Object contents : reloadTabs) {
                adblock.observe(contents);
                userscripts.observeTab(contents);
            }
            reloadTabs = new Object[0];
            var pending = new java.util.HashMap<>(pendingDocuments);
            pendingDocuments.clear();
            for (var entry : pending.entrySet()) {
                PendingDocument document = entry.getValue();
                Object page = document.page().get();
                if (page != null) try { inject(entry.getKey(), page, document.process(), document.routing()); }
                catch (Exception failure) { error("RESOLVED_DOCUMENT", failure); }
            }
            log((reloadingHost ? "HOT_RELOAD_COMPLETE" : "HOST_BINDINGS_READY") + " module=" + BuildConfig.VERSION_NAME);
            reloadingHost = false;
        });
    }

    private void installUi(ClassLoader loader) {
        try {
            // Optional UI mappings must not undo compatible document hooks (or vice versa).
            if (ui == null) throw new IllegalStateException("UI initialization unavailable");
            ChromeUiHooks.install(loader, ui);
        } catch (Throwable failure) {
            for (String group : ChromeUiHooks.GROUPS) HookStatus.unavailable(group, failure, false);
            error("UI_INSTALL", failure);
        }
    }

    private Object owner(Object observer) { return ChromeHostResolver.ready() ? ChromeHost.observerOwner(observer) : null; }

    private void inject(Object observer, Object page, int processId, int routingId) throws Exception {
        if (!ChromeHostResolver.ready()) {
            pendingDocuments.put(observer, new PendingDocument(new java.lang.ref.WeakReference<>(page), processId, routingId));
            return;
        }
        Object contents = owner(observer);
        if (contents == null || ChromeHost.destroyed(contents)) return;
        Object frame = ChromeHost.mainFrame(contents);
        if (frame == null || ChromeHost.nativePointer(frame) == 0 || !ChromeHost.matchesFrame(frame, processId, routingId)) return;
        String url = ChromeHost.frameUrl(frame);
        if (UserScript.webUri(url) == null) return;
        // User-installed scripts share the verified main-frame execution path.
        try {
            ScriptEngine engine = engine(contents);
            if (engine != null) engine.document(contents, page, frame, url);
        } catch (Throwable failure) {
            error("US_DOCUMENT", failure);
        }
    }

    private ScriptEngine engine(Object contents) throws Exception {
        if (!ChromeHostResolver.ready()) return null;
        if (adblock != null) adblock.observe(contents);
        Object frame = ChromeHost.mainFrame(contents);
        String url = frame == null ? null : ChromeHost.frameUrl(frame);
        ScriptEngine selected = ScriptTestServer.reserved(url) ? selfTest.engine(contents, url) : userscripts;
        ScriptEngine previous = engines.get(contents);
        if (previous != selected) {
            if (previous != null) previous.release(contents);
            if (selected == null) engines.remove(contents); else engines.put(contents, selected);
        }
        return selected;
    }

    private static void error(String stage, Throwable failure) {
        HookInstaller.error(failure);
        log("ERROR stage=" + stage + " type=" + failure.getClass().getName());
        // Stack frames aid mapping failures without exposing URLs or page content.
        for (StackTraceElement frame : failure.getStackTrace()) {
            if (frame.getClassName().startsWith("io.github.chromix")) log("AT " + frame);
        }
    }

    private static void log(String message) {
        Log.i(TAG, message);
        HookInstaller.log(message);
    }
}
