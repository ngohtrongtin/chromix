package io.github.chromix.script;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.test.AndroidTestCase;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises bitmap ownership and main-thread delivery without posting real system notifications. */
public final class ScriptNotificationImagesDeviceTest extends AndroidTestCase {
    private interface Action { void run() throws Exception; }
    private void main(Action action) throws Exception {
        FutureTask<Void> task = new FutureTask<>(() -> { action.run(); return null; });
        new Handler(Looper.getMainLooper()).post(task); task.get(5, TimeUnit.SECONDS);
    }
    private ThreadPoolExecutor worker(int queued) {
        return new ThreadPoolExecutor(1, 1, 1, TimeUnit.SECONDS, new ArrayBlockingQueue<>(queued));
    }
    private void drain(ThreadPoolExecutor worker) throws Exception {
        worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
        main(() -> {});
    }

    public void testRasterDecodeBoundsAndNonImageFallback() {
        for (int width : new int[]{512, 513}) {
            Bitmap input = Bitmap.createBitmap(width, 257, Bitmap.Config.ARGB_8888);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            assertTrue(input.compress(Bitmap.CompressFormat.PNG, 100, bytes));
            Bitmap result = ScriptIcons.decode(bytes.toByteArray());
            assertNotNull(result); assertTrue(result.getWidth() <= 128); assertTrue(result.getHeight() <= 128);
            input.recycle(); result.recycle();
        }
        assertNull(ScriptIcons.decode("<svg/>".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertNull(ScriptIcons.decode(new byte[]{1, 2, 3}));
    }

    public void testSuccessfulDeliveryUsesMainAndTransfersBitmapOwnership() throws Exception {
        ThreadPoolExecutor worker = worker(4);
        AtomicReference<Bitmap> loaded = new AtomicReference<>(), delivered = new AtomicReference<>();
        AtomicBoolean onMain = new AtomicBoolean();
        try {
            ScriptNotificationImages images = new ScriptNotificationImages(worker, (url, cancel) -> {
                Bitmap bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888); loaded.set(bitmap); return bitmap;
            });
            main(() -> images.load("image", () -> true, bitmap -> {
                onMain.set(Looper.myLooper() == Looper.getMainLooper()); delivered.set(bitmap);
            }));
            drain(worker);
            assertTrue(onMain.get()); assertSame(loaded.get(), delivered.get()); assertFalse(delivered.get().isRecycled());
        } finally {
            worker.shutdownNow();
            if (delivered.get() != null) delivered.get().recycle();
        }
    }

    public void testCancelledOrReplacedImagesCannotDeliverEvenAfterDecode() throws Exception {
        for (boolean cancelRequest : new boolean[]{true, false}) {
            ThreadPoolExecutor worker = worker(4);
            AtomicReference<Bitmap> loaded = new AtomicReference<>();
            AtomicBoolean current = new AtomicBoolean(true);
            AtomicInteger deliveries = new AtomicInteger();
            CountDownLatch decoded = new CountDownLatch(1);
            try {
                ScriptNotificationImages images = new ScriptNotificationImages(worker, (url, cancel) -> {
                    Bitmap bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
                    loaded.set(bitmap); decoded.countDown(); return bitmap;
                });
                main(() -> {
                    Runnable stop = images.load("old", current::get, bitmap -> deliveries.incrementAndGet());
                    assertTrue(decoded.await(2, TimeUnit.SECONDS));
                    // Keep main occupied until the already-decoded bitmap is queued for delivery.
                    worker.submit(() -> {}).get(2, TimeUnit.SECONDS);
                    if (cancelRequest) { stop.run(); stop.run(); } else current.set(false);
                });
                drain(worker);
                assertEquals(0, deliveries.get()); assertTrue(loaded.get().isRecycled());
            } finally { worker.shutdownNow(); }
        }
    }

    public void testCancelledQueuedImageFreesCapacityAndFailuresKeepFallback() throws Exception {
        ThreadPoolExecutor worker = worker(1);
        CountDownLatch busy = new CountDownLatch(1), release = new CountDownLatch(1), done = new CountDownLatch(1), failed = new CountDownLatch(1);
        AtomicReference<String> fetched = new AtomicReference<>();
        AtomicReference<Bitmap> delivered = new AtomicReference<>();
        AtomicInteger unexpected = new AtomicInteger();
        try {
            worker.submit(() -> { busy.countDown(); try { release.await(); } catch (InterruptedException ignored) { } });
            assertTrue(busy.await(2, TimeUnit.SECONDS));
            ScriptNotificationImages images = new ScriptNotificationImages(worker, (url, cancel) -> {
                fetched.set(url);
                if (url.equals("failure")) { failed.countDown(); throw new java.io.IOException("image unavailable"); }
                return Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
            });
            main(() -> {
                Runnable stop = images.load("removed", () -> true, bitmap -> { unexpected.incrementAndGet(); bitmap.recycle(); });
                images.load("over-capacity", () -> true, bitmap -> { unexpected.incrementAndGet(); bitmap.recycle(); });
                stop.run();
                images.load("replacement", () -> true, bitmap -> { delivered.set(bitmap); done.countDown(); });
            });
            release.countDown(); assertTrue(done.await(3, TimeUnit.SECONDS));
            assertEquals("replacement", fetched.get());
            main(() -> images.load("failure", () -> true, bitmap -> { unexpected.incrementAndGet(); bitmap.recycle(); }));
            assertTrue(failed.await(2, TimeUnit.SECONDS));
            drain(worker);
            assertEquals("failure", fetched.get()); assertEquals(0, unexpected.get());
        } finally {
            release.countDown(); worker.shutdownNow();
            if (delivered.get() != null) delivered.get().recycle();
        }
    }
}
