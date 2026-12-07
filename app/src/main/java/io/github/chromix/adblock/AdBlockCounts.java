// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;


import io.github.chromix.core.ReloadWorkers;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Coalesces confirmed blocks into atomic database additions, off request and UI threads. */
final class AdBlockCounts implements AutoCloseable {
    interface Store extends AutoCloseable {
        long add(long delta);
        @Override void close();
    }
    private final Store store;
    private final Consumer<RuntimeException> failure;
    private final ScheduledThreadPoolExecutor writer = new ScheduledThreadPoolExecutor(1,
            ReloadWorkers.named("Adblock-statistics"));
    private long saved, pending;
    private boolean loaded, queued, closing;

    AdBlockCounts(Store store, Consumer<RuntimeException> failure) {
        this.store = store; this.failure = failure;
        writer.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        schedule(0);
    }
    synchronized long total() { return saved > Long.MAX_VALUE - pending ? Long.MAX_VALUE : saved + pending; }
    synchronized boolean loaded() { return loaded; }

    private synchronized void schedule(long delay) {
        if (closing || queued) return;
        queued = true;
        writer.schedule(() -> {
            boolean failed = false;
            try { persist(); }
            catch (RuntimeException error) { failed = true; failure.accept(error); }
            finally {
                synchronized (this) {
                    queued = false;
                    if (failed || pending != 0) schedule(failed ? 1000 : 0);
                }
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    private void persist() {
        long delta;
        synchronized (this) { delta = pending; }
        long total = store.add(delta);
        synchronized (this) {
            saved = total; pending -= delta; loaded = true;
        }
    }

    /** Call after request sessions have stopped, on a cleanup thread. Drains before returning. */
    @Override public void close() {
        synchronized (this) {
            if (!closing) {
                closing = true;
                writer.execute(() -> {
                    try { persist(); }
                    catch (RuntimeException error) { failure.accept(error); }
                    finally { store.close(); }
                });
                writer.shutdown();
            }
        }
        boolean interrupted = false;
        try {
            for (;;) {
                try { if (writer.awaitTermination(1, TimeUnit.SECONDS)) return; }
                catch (InterruptedException ignored) { interrupted = true; }
            }
        } finally { if (interrupted) Thread.currentThread().interrupt(); }
    }

    // The service retains this counter across filter reconnects for the same tab.
    final class Tab {
        private final AtomicLong blocked = new AtomicLong();
        long blocked() { return blocked.get(); }
        void completed(String outcome) {
            if ("blocked".equals(outcome)) {
                synchronized (AdBlockCounts.this) {
                    if (closing) return;
                    blocked.incrementAndGet();
                    if (pending < Long.MAX_VALUE) pending++;
                    schedule(0);
                }
            }
        }
    }
}
