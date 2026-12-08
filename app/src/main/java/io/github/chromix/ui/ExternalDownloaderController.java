package io.github.chromix.ui;






import io.github.chromix.Vi;
import io.github.chromix.script.ScriptInstallLink;
import io.github.chromix.script.ScriptStore;
import io.github.chromix.host.ChromeHost;
import io.github.chromix.core.DownloadRequest;
import io.github.chromix.core.ExternalDownloader;
import io.github.chromix.core.ModuleLog;
import io.github.chromix.core.SystemDownloader;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;

/** Handles Chrome's custom/system downloader preference and download handoff. */
final class ExternalDownloaderController {
    private final NativeScriptUi ui;
    private final ScriptStore store;
    private final ExecutorService network;
    private final ModuleLog log;

    ExternalDownloaderController(NativeScriptUi ui, ScriptStore store, ExecutorService network, ModuleLog log) {
        this.ui = ui;
        this.store = store;
        this.network = network;
        this.log = log;
    }

    final class Choice {
        final ChromeSettingsPages.Page page;
        final NativePreferences.DropDown dropdown;
        final List<ExternalDownloader.App> apps = new ArrayList<>();
        final java.util.Map<String, android.graphics.drawable.Drawable> icons = new java.util.HashMap<>();
        boolean loading;

        Choice(ChromeSettingsPages.Page page, NativePreferences prefs, Object parent) {
            this.page = page;
            apps.add(new ExternalDownloader.App(page.activity.getPackageName(), "Chrome"));
            apps.add(new ExternalDownloader.App("", "系统下载器"));
            dropdown = prefs.dropdown(parent, "自定义下载器", position -> {
                if (position < 0 || position >= apps.size()) return;
                String target = apps.get(position).packageName();
                boolean enabled = !page.activity.getPackageName().equals(target);
                ui.attempt(page.activity, () -> store.selectDownloader(enabled ? target : "", enabled));
                sync();
            });
            dropdown.dialogSubtitle("选择接管网页下载任务的应用");
        }

        void sync() {
            List<NativePreferences.DropDown.Option> options = new ArrayList<>();
            String chromePkg = page.activity.getPackageName();
            String selected = store.externalDownloaderEnabled()
                    ? ExternalDownloader.effectiveTarget(page.activity, store.externalDownloader())
                    : chromePkg;
            int index = selected.equals(chromePkg) ? 0 : 1;
            for (int i = 0; i < apps.size(); i++) {
                ExternalDownloader.App app = apps.get(i);
                String pkg = app.packageName();
                String subtitle = chromePkg.equals(pkg) ? "使用 Chrome 内置下载"
                        : pkg.isEmpty() ? "交由系统默认下载应用处理"
                        : pkg;
                options.add(new NativePreferences.DropDown.Option(app.name(), subtitle, icons.get(pkg)));
                if (selected.equals(pkg)) index = i;
            }
            dropdown.options(options, index);
        }

        void refresh() {
            sync();
            if (loading) return;
            loading = true;
            ui.runFile(() -> {
                try {
                    List<ExternalDownloader.App> found = ExternalDownloader.applications(page.activity);
                    android.content.pm.PackageManager pm = page.activity.getPackageManager();
                    java.util.Map<String, android.graphics.drawable.Drawable> loadedIcons = new java.util.HashMap<>();
                    for (ExternalDownloader.App app : found) {
                        String pkg = app.packageName();
                        if (pkg.isEmpty()) continue;
                        try { loadedIcons.put(pkg, pm.getApplicationIcon(pkg)); }
                        catch (Exception ignored) { }
                    }
                    ui.post(() -> {
                        loading = false;
                        if (!ui.alive(page.activity) || page.leaving) return;
                        apps.clear();
                        apps.addAll(found);
                        icons.clear();
                        icons.putAll(loadedIcons);
                        sync();
                    });
                } catch (RuntimeException failure) {
                    log.failure(ModuleLog.Source.MODULE, "download_apps", "读取下载器列表失败", "", failure);
                    ui.post(() -> loading = false);
                }
            });
        }
    }

    boolean openDownloaderDownloads(Activity activity) {
        if (!ui.alive(activity)) return false;
        try {
            if (!store.externalDownloaderEnabled()) return false;
            String target = ExternalDownloader.effectiveTarget(activity, store.externalDownloader());
            Intent intent = ExternalDownloader.launchIntent(activity, target);
            if (intent == null) {
                ui.toast(activity, Vi.t("下载器没有可用的打开入口，显示 Chrome 下载内容"));
                return false;
            }
            activity.startActivity(intent);
        } catch (RuntimeException failure) {
            log.failure(ModuleLog.Source.MODULE, "download_home", "下载器打开失败，显示 Chrome 下载内容", "", failure);
            return false;
        }
        // Launch accepted: later diagnostics must not also open Chrome's download manager.
        return true;
    }

    boolean externalDownload(Object contents, String url, String method) {
        if (ui.isClosed()) return false;
        String address = DownloadRequest.address(url, method);
        if (address == null || ScriptInstallLink.address(address) != null) return false;
        try {
            if (!store.externalDownloaderEnabled()) return false;
            String configured = store.externalDownloader();
            if (contents == null || ChromeHost.destroyed(contents) || ChromeHost.incognito(contents)) return false;
            Activity activity = ChromeHost.activity(contents);
            if (activity == null) return false;
            String target = ExternalDownloader.effectiveTarget(activity, configured);
            String detail = "目标应用　" + (target.isEmpty() ? "系统下载器" : target) + "\n请求地址　" + ModuleLog.safeUrl(address)
                    + "\n请求方法　" + method + "\n传递内容　原始链接（保留编码及查询参数）；不附加 Cookie 或请求头";
            if (!ui.foregroundContents(activity, contents) || !activity.hasWindowFocus()) {
                log.diagnostic(ModuleLog.Source.MODULE, "外部下载器", "使用 Chrome", detail + "\n原因　来源标签页不在前台或窗口没有焦点");
                return false;
            }
            if (!configured.isEmpty() && target.isEmpty() && !ExternalDownloader.systemTarget(configured)) {
                detail += "\n回退原因　所选应用已卸载或停用";
            }
            if (target.isEmpty()) return enqueueSystemDownload(activity, address, detail);
            Intent intent = ExternalDownloader.resolve(activity, target, address);
            if (intent == null) return enqueueSystemDownload(activity, address,
                    detail + "\n回退原因　所选应用没有可用的链接接收入口");
            detail += "\n接收入口　" + intent.getComponent().flattenToShortString()
                    + "\nMIME　" + (intent.getType() == null ? "未指定" : intent.getType());
            try { activity.startActivity(intent); }
            catch (android.content.ActivityNotFoundException removed) {
                return enqueueSystemDownload(activity, address, detail + "\n回退原因　所选应用已不可用");
            }
            catch (RuntimeException failure) {
                log.warnFailure(ModuleLog.Source.MODULE, "external_download", "外部下载器启动失败，使用 Chrome", detail, failure);
                ui.toast(activity, Vi.t("无法打开下载器，继续使用 Chrome 下载"));
                return false;
            }
            // Delivery already succeeded; logging failure must not also start Chrome's download.
            try {
                log.diagnostic(ModuleLog.Source.MODULE, "外部下载器", "已交付链接", detail
                        + "\n结果　Android 已接受启动；下载是否成功由目标应用处理");
            } catch (RuntimeException ignored) { }
            return true;
        } catch (Exception failure) {
            log.warnFailure(ModuleLog.Source.MODULE, "external_download", "下载转交失败，保留 Chrome 下载", "", failure);
            return false;
        }
    }

    private boolean enqueueSystemDownload(Activity activity, String address, String detail) {
        if (!SystemDownloader.available(activity)) {
            log.warnFailure(ModuleLog.Source.MODULE, "system_download", "系统下载服务不可用，使用 Chrome", detail,
                    new IllegalStateException("系统下载服务不可用"));
            ui.toast(activity, Vi.t("系统下载器不可用，继续使用 Chrome 下载"));
            return false;
        }
        Context appContext = activity.getApplicationContext();
        if (!SystemDownloader.needsMetadataProbe(address)) {
            SystemDownloader.Task task;
            try {
                task = SystemDownloader.enqueue(appContext, address, SystemDownloader.Metadata.empty(address));
            } catch (RuntimeException failure) {
                log.warnFailure(ModuleLog.Source.MODULE, "system_download", "系统下载任务创建失败，使用 Chrome", detail, failure);
                ui.toast(activity, Vi.t("系统下载任务创建失败，继续使用 Chrome 下载"));
                return false;
            }
            try {
                log.diagnostic(ModuleLog.Source.MODULE, "系统下载器", "已创建任务", detail
                        + "\n下载服务　Android DownloadManager\n任务编号　" + task.id()
                        + "\n保存文件　Download/" + task.filename());
                ui.toast(activity, "已添加到系统下载器：" + task.filename());
            } catch (RuntimeException ignored) { }
            return true;
        }
        WeakReference<Activity> activityRef = new WeakReference<>(activity);
        try {
            network.execute(() -> {
                SystemDownloader.Metadata metadata = SystemDownloader.probeMetadata(address);
                SystemDownloader.Task task;
                try {
                    task = SystemDownloader.enqueue(appContext, address, metadata);
                } catch (RuntimeException failure) {
                    log.failure(ModuleLog.Source.MODULE, "system_download", "系统下载任务创建失败", detail, failure);
                    ui.post(() -> {
                        Activity host = activityRef.get();
                        ui.toast(host != null && ui.alive(host) ? host : appContext, Vi.t("系统下载任务创建失败"));
                    });
                    return;
                }
                // Once enqueue succeeds, presentation/logging must never fail the download.
                try {
                    String extra = "\n下载服务　Android DownloadManager\n任务编号　" + task.id()
                            + "\n保存文件　Download/" + task.filename();
                    if (metadata.contentDisposition() != null && !metadata.contentDisposition().isEmpty()) {
                        extra += "\n文件头　已解析 Content-Disposition";
                    }
                    log.diagnostic(ModuleLog.Source.MODULE, "系统下载器", "已创建任务", detail + extra);
                    ui.post(() -> {
                        Activity host = activityRef.get();
                        ui.toast(host != null && ui.alive(host) ? host : appContext, "已添加到系统下载器：" + task.filename());
                    });
                } catch (RuntimeException ignored) { }
            });
        } catch (RuntimeException failure) {
            log.warnFailure(ModuleLog.Source.MODULE, "system_download", "系统下载任务调度失败，使用 Chrome", detail, failure);
            ui.toast(activity, Vi.t("系统下载器不可用，继续使用 Chrome 下载"));
            return false;
        }
        return true;
    }
}
