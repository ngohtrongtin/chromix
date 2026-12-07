package io.github.chromix.script;

import java.io.IOException;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.util.Base64;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Bounded renderer-to-native file transfer; never accumulates a whole Blob in Java. */
final class ScriptDownloadStream {
    static final int CHUNK_BYTES = 192 * 1024;
    private record Chunk(byte[] bytes, boolean last) {}
    private final ArrayBlockingQueue<Chunk> chunks = new ArrayBlockingQueue<>(2);
    private final ScriptNetwork.Cancellation cancellation;
    private final long size, deadline;
    private long accepted;
    private boolean ended;

    ScriptDownloadStream(long size, int timeout, ScriptNetwork.Cancellation cancellation) {
        if (size < 0 || size > 9007199254740991L) throw new IllegalArgumentException("无效的本地下载大小");
        if (timeout < 0) throw new IllegalArgumentException("无效的本地下载超时");
        this.size = size; this.cancellation = cancellation;
        deadline = timeout == 0 ? Long.MAX_VALUE : System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
    }

    private void check() throws IOException {
        cancellation.check();
        if (System.nanoTime() >= deadline) throw new SocketTimeoutException("本地下载传输超时");
    }

    synchronized void append(long offset, String encoded, boolean last) throws IOException {
        check();
        if (ended || offset != accepted) throw new IOException("下载数据重复或顺序错误");
        if (encoded.length() > ((CHUNK_BYTES + 2) / 3) * 4) throw new IOException("下载分块过大");
        byte[] bytes;
        try { bytes = Base64.getDecoder().decode(encoded); }
        catch (IllegalArgumentException failure) { throw new IOException("下载分块编码错误", failure); }
        long end = accepted + bytes.length;
        if (bytes.length > CHUNK_BYTES || end > size || last != (end == size) || bytes.length == 0 && !last)
            throw new IOException("下载数据长度不匹配");
        if (!chunks.offer(new Chunk(bytes, last))) throw new IOException("下载分块队列已满");
        accepted = end; ended = last;
    }

    long transferTo(OutputStream output, ScriptNetwork.Progress progress) throws IOException {
        long written = 0;
        for (;;) {
            check();
            Chunk chunk;
            try { chunk = chunks.poll(250, TimeUnit.MILLISECONDS); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); throw new IOException("下载已取消", interrupted);
            }
            if (chunk == null) continue;
            check(); output.write(chunk.bytes()); written += chunk.bytes().length;
            progress.update(written, size);
            if (chunk.last()) {
                if (written != size) throw new IOException("下载数据不完整");
                return written;
            }
        }
    }
}
