package io.github.chromix;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

public final class HomeApplication extends Application implements XposedServiceHelper.OnServiceListener {
    private final Handler main = new Handler(Looper.getMainLooper());
    final long startedAt = android.os.SystemClock.elapsedRealtime();
    XposedService framework;
    volatile boolean everBound;
    Runnable onFrameworkChanged;

    @Override public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(this);
    }

    @Override public void onServiceBind(XposedService service) {
        main.post(() -> {
            everBound = true;
            update(service);
        });
    }

    @Override public void onServiceDied(XposedService service) {
        main.post(() -> {
            if (framework == service) update(null);
        });
    }

    private void update(XposedService service) {
        framework = service;
        if (onFrameworkChanged != null) onFrameworkChanged.run();
    }
}
