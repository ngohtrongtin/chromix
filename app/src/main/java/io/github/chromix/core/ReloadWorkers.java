package io.github.chromix.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadFactory;

/** Each module class loader owns a separate worker registry. Join only after closing its producers. */
public final class ReloadWorkers {
    private static final Set<Thread> threads = Collections.newSetFromMap(new WeakHashMap<>());
    private ReloadWorkers() {}

    public static synchronized Thread thread(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        threads.add(thread);
        return thread;
    }

    public static ThreadFactory named(String name) { return task -> thread(task, name); }

    public static void awaitStopped() {
        boolean interrupted = false;
        try {
            for (;;) {
                ArrayList<Thread> live;
                synchronized (ReloadWorkers.class) {
                    live = new ArrayList<>(threads);
                    live.removeIf(thread -> !thread.isAlive());
                }
                if (live.isEmpty()) return;
                for (Thread thread : live) {
                    try { thread.join(); }
                    catch (InterruptedException ignored) { interrupted = true; }
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
