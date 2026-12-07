package io.github.chromix.script;

import java.io.IOException;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Backpressure bounds native XHR buffering, independently of the total response size. */
final class ScriptResponseStream extends OutputStream {
    static final int CHUNK_BYTES = 384 * 1024;
    private final ArrayBlockingQueue<byte[]> chunks = new ArrayBlockingQueue<>(2);
    private final ScriptNetwork.Cancellation cancel;
    private final long deadline;
    private final byte[] buffer = new byte[CHUNK_BYTES];
    private final boolean immediate;
    private final Runnable onReady;
    private int size;
    volatile ScriptNetwork.Response result;
    volatile Exception failure;
    volatile boolean done;
    ScriptResponseStream(ScriptNetwork.Cancellation cancel, int timeout) {
        this(cancel, timeout, false, null);
    }
    ScriptResponseStream(ScriptNetwork.Cancellation cancel, int timeout, boolean immediate) {
        this(cancel, timeout, immediate, null);
    }
    ScriptResponseStream(ScriptNetwork.Cancellation cancel, int timeout, boolean immediate, Runnable onReady) {
        this.cancel = cancel;
        this.immediate = immediate;
        this.onReady = onReady;
        deadline = timeout <= 0 ? Long.MAX_VALUE : System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
    }
    private void signalReady() {
        if (onReady != null) onReady.run();
    }
    private void check() throws IOException {
        cancel.check();
        if (System.nanoTime() >= deadline) throw new SocketTimeoutException("响应传输超时");
    }
    @Override public void write(int value) throws IOException { write(new byte[]{(byte) value}); }
    @Override public void write(byte[] bytes, int offset, int count) throws IOException {
        while (count > 0) {
            check();
            int amount = Math.min(count, buffer.length - size);
            System.arraycopy(bytes, offset, buffer, size, amount);
            size += amount; offset += amount; count -= amount;
            if (size == buffer.length) flush();
        }
        if (immediate && size > 0) flush();
    }
    @Override public void flush() throws IOException {
        if (size == 0) return;
        byte[] part = Arrays.copyOf(buffer, size);
        try {
            for (;;) {
                check();
                if (chunks.offer(part, 100, TimeUnit.MILLISECONDS)) { size = 0; signalReady(); return; }
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt(); throw new IOException("响应传输已取消", failure);
        }
    }
    void complete(ScriptNetwork.Response response) throws IOException { flush(); result = response; done = true; signalReady(); }
    void fail(Exception error) { failure = error; chunks.clear(); done = true; signalReady(); }
    byte[] poll() { return chunks.poll(); }

    // A completed download may still be awaiting file publication or the save picker.
    boolean ready(boolean allowCompletion) {
        return !chunks.isEmpty() || done && allowCompletion;
    }

    /** File write and renderer response consume the same bytes, with bounded native buffering. */
    OutputStream tee(OutputStream file) {
        return new OutputStream() {
            @Override public void write(int value) throws IOException { write(new byte[]{(byte) value}); }
            @Override public void write(byte[] bytes, int offset, int count) throws IOException {
                file.write(bytes, offset, count);
                ScriptResponseStream.this.write(bytes, offset, count);
            }
            @Override public void flush() throws IOException { file.flush(); ScriptResponseStream.this.flush(); }
        };
    }
}
