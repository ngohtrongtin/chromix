package io.github.chromix.script;


import io.github.chromix.core.ReloadWorkers;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Optional image work cannot revive a closed or replaced notification. All delivery runs on main. */
final class ScriptNotificationImages {
    interface Loader { Bitmap load(String address, ScriptNetwork.Cancellation cancel) throws Exception; }
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker;
    private final Loader loader;

    ScriptNotificationImages() {
        this(new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32), ReloadWorkers.named("Notification-image")),
                (address, cancel) -> ScriptIcons.decode(ScriptImageSource.read(address, cancel)));
    }

    ScriptNotificationImages(ThreadPoolExecutor worker, Loader loader) {
        this.worker = worker; this.loader = loader;
    }

    void close() { worker.shutdownNow(); main.removeCallbacksAndMessages(null); }

    Runnable load(String address, BooleanSupplier current, Consumer<Bitmap> ready) {
        ScriptNetwork.Cancellation cancel = new ScriptNetwork.Cancellation();
        Future<?> task;
        try {
            task = worker.submit(() -> {
                Bitmap bitmap = null;
                try { cancel.check(); bitmap = loader.load(address, cancel); } catch (Exception ignored) { }
                if (bitmap == null) return;
                Bitmap image = bitmap;
                // The worker owns the image until this callback transfers it to the notification.
                main.post(() -> {
                    boolean delivered = false;
                    try {
                        if (!cancel.cancelled && current.getAsBoolean()) { ready.accept(image); delivered = true; }
                    } catch (Exception ignored) { /* Keep the existing text notification. */ }
                    finally { if (!delivered) image.recycle(); }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) { return () -> {}; }
        return () -> {
            cancel.abort(); task.cancel(true);
            // A cancelled queued Future must not continue occupying the bounded queue.
            if (task instanceof Runnable) worker.remove((Runnable) task);
        };
    }
}
