package io.github.chromix.script;

import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Only examines URIs observed from this isolated test engine's successful downloads. */
final class ScriptDownloadDiagnostics implements AutoCloseable {
    private final Context context;
    private final String prefix;
    private final boolean savePicker;
    private final boolean heavy;
    private final Map<String, String> files = new LinkedHashMap<>();

    ScriptDownloadDiagnostics(Context context, String prefix, boolean savePicker) {
        this(context, prefix, savePicker, true);
    }
    ScriptDownloadDiagnostics(Context context, String prefix, boolean savePicker, boolean heavy) {
        this.context = context; this.prefix = prefix; this.savePicker = savePicker; this.heavy = heavy;
    }
    synchronized void record(String name, String uri) { files.put(uri, name); }

    void verify() throws Exception {
        Map<String, byte[]> expected = new LinkedHashMap<>();
        byte[] binary = new byte[300 * 1024];
        for (int i = 0; i < binary.length; i++) binary[i] = (byte) (i * 31 + 7);
        expected.put(prefix + "-direct.bin", binary);
        expected.put(prefix + "-object.txt", "网页 Blob 下载 😀".getBytes(StandardCharsets.UTF_8));
        expected.put(prefix + "-data.txt", "data 下载 中文 😀".getBytes(StandardCharsets.UTF_8));
        expected.put(prefix + "-http.json", "{\"ok\":true,\"source\":\"builtin\"}".getBytes(StandardCharsets.UTF_8));
        if (savePicker) expected.put(prefix + "-saveas.txt", "保存位置 中文 😀".getBytes(StandardCharsets.UTF_8));
        Map<String, String> observed;
        synchronized (this) { observed = new LinkedHashMap<>(files); }
        try {
            if (android.os.Build.VERSION.SDK_INT < 29) throw new IOException("下载验证需要 Android 10 或更高版本");
            boolean largeFound = false;
            for (Map.Entry<String, String> entry : observed.entrySet()) {
                if (entry.getValue().equals(prefix + "-capacity.bin")) {
                    if (largeFound) throw new IOException("重复的大文件测试下载");
                    largeFound = true;
                    try (InputStream input = context.getContentResolver().openInputStream(Uri.parse(entry.getKey()))) {
                        if (input == null) throw new IOException("无法读取大文件测试下载");
                        byte[] buffer = new byte[32768]; long offset = 0; int count;
                        while ((count = input.read(buffer)) >= 0) {
                            for (int i = 0; i < count; i++) if (buffer[i] != (byte) ((offset + i) * 31 + 7))
                                throw new IOException("大文件内容不一致");
                            offset += count;
                        }
                        if (offset != 33L * 1024 * 1024 + 1) throw new IOException("大文件长度不一致");
                    }
                    continue;
                }
                byte[] bytes = expected.remove(entry.getValue());
                if (bytes == null) throw new IOException("出现非预期或重复的测试下载");
                try (InputStream input = context.getContentResolver().openInputStream(Uri.parse(entry.getKey()))) {
                    if (input == null) throw new IOException("无法读取测试下载文件");
                    byte[] buffer = new byte[8192]; int offset = 0, size;
                    while ((size = input.read(buffer)) != -1) {
                        if (offset + size > bytes.length) throw new IOException("测试下载文件长度错误");
                        for (int i = 0; i < size; i++) if (buffer[i] != bytes[offset + i])
                            throw new IOException("测试下载文件内容错误");
                        offset += size;
                    }
                    if (offset != bytes.length) throw new IOException("测试下载文件不完整");
                }
            }
            if (!expected.isEmpty()) throw new IOException("未收到全部测试下载文件：" + expected.size());
            if (heavy && !largeFound) throw new IOException("未收到超过 32 MiB 的测试下载");
            String[] staged = savePicker ? new String[]{"-abort.bin", "-saveas.txt", "-saveas-cancel.txt"} : new String[]{"-abort.bin"};
            for (String suffix : staged) try (android.database.Cursor cursor = context.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Downloads._ID}, MediaStore.Downloads.DISPLAY_NAME + "=?"
                            + (suffix.equals("-saveas.txt") ? " AND " + MediaStore.Downloads.IS_PENDING + "=1" : ""),
                    new String[]{prefix + suffix}, null)) {
                if (cursor == null || cursor.moveToFirst()) throw new IOException("测试下载的临时或取消文件仍有残留");
            }
        } finally { close(); }
    }

    @Override public void close() throws IOException {
        ArrayList<String> uris;
        synchronized (this) {
            uris = new ArrayList<>();
            files.forEach((uri, name) -> {
                // Never delete a user-selected target, including an accidentally confirmed cancellation case.
                if (!name.equals(prefix + "-saveas.txt") && !name.equals(prefix + "-saveas-cancel.txt")) uris.add(uri);
            });
        }
        IOException failure = null;
        for (String uri : uris) try {
            context.getContentResolver().delete(Uri.parse(uri), null, null);
            synchronized (this) { files.remove(uri); }
        } catch (Exception error) { failure = new IOException("清理测试下载失败", error); }
        if (failure != null) throw failure;
    }
}
