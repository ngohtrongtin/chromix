package io.github.chromix;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Fixed-name JSON sections in a ZIP; entries are never extracted to filesystem paths. */
final class BackupArchive {
    static final String MANIFEST_FILE = "manifest.json";

    enum Part {
        USERSCRIPTS("userscripts", "用户脚本"), ADBLOCK("adblock", "广告拦截配置"), CHROME("chrome", "Chrome 设置");
        final String key, title, file;
        Part(String key, String title) { this.key = key; this.title = title; file = key + ".json"; }
    }

    record Contents(String legacy, Map<Part, String> sections, String manifest) {
        Contents(String legacy, Map<Part, String> sections) {
            this(legacy, sections, null);
        }
    }

    private BackupArchive() { }

    static byte[] write(Map<Part, String> sections) throws IOException {
        return write(sections, null);
    }

    static byte[] write(Map<Part, String> sections, String manifestJson) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        write(bytes, sections, manifestJson);
        return bytes.toByteArray();
    }

    static void write(OutputStream out, Map<Part, String> sections, String manifestJson) throws IOException {
        if (sections.isEmpty()) throw new IllegalArgumentException("请至少勾选一项备份内容");
        long total = 0;
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            if (manifestJson != null && !manifestJson.isEmpty()) {
                byte[] data = manifestJson.getBytes(StandardCharsets.UTF_8);
                total += data.length;
                if (total > ScriptStore.MAX_BACKUP_BYTES) throw new IOException("备份内容超过 64 MiB");
                zip.putNextEntry(new ZipEntry(MANIFEST_FILE));
                zip.write(data);
                zip.closeEntry();
            }
            for (Part part : Part.values()) {
                if (!sections.containsKey(part)) continue;
                byte[] data = sections.get(part).getBytes(StandardCharsets.UTF_8);
                total += data.length;
                if (total > ScriptStore.MAX_BACKUP_BYTES) throw new IOException("备份内容超过 64 MiB");
                zip.putNextEntry(new ZipEntry(part.file));
                zip.write(data);
                zip.closeEntry();
            }
        }
    }

    static Contents read(InputStream stream) throws IOException {
        return read(stream, ScriptStore.MAX_BACKUP_BYTES);
    }

    // The limit applies to all uncompressed entries combined, including unselected sections and manifest.
    static Contents read(InputStream stream, int limit) throws IOException {
        if (stream == null) throw new IOException("无法读取文件");
        InputStream bounded = new FilterInputStream(stream) {
            long consumed;
            private void count(int size) throws IOException {
                if (size > 0 && (consumed += size) > (long) limit + 1024 * 1024) {
                    throw new IOException("备份文件超过大小限制");
                }
            }
            @Override public int read() throws IOException {
                int value = in.read(); count(value < 0 ? 0 : 1); return value;
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int size = in.read(b, off, len); count(size); return size;
            }
        };
        try (PushbackInputStream input = new PushbackInputStream(bounded, 2)) {
            byte[] header = new byte[2];
            int length = 0, next;
            while (length < header.length && (next = input.read()) != -1) header[length++] = (byte) next;
            input.unread(header, 0, length);
            if (length != 2 || header[0] != 'P' || header[1] != 'K') {
                return new Contents(ScriptFile.read(input, limit), Map.of(), null);
            }
            Map<Part, String> sections = new EnumMap<>(Part.class);
            String manifest = null;
            int remaining = limit;
            try (ZipInputStream zip = new ZipInputStream(input, StandardCharsets.UTF_8)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.isDirectory()) throw new IOException("ZIP 包含不支持的备份文件");
                    boolean isManifest = MANIFEST_FILE.equals(entry.getName());
                    Part part = null;
                    if (!isManifest) {
                        for (Part candidate : Part.values()) if (candidate.file.equals(entry.getName())) part = candidate;
                        if (part == null) throw new IOException("ZIP 包含不支持的备份文件");
                        if (sections.containsKey(part)) throw new IOException("ZIP 中存在重复的备份内容");
                    } else if (manifest != null) {
                        throw new IOException("ZIP 中存在重复的备份清单");
                    }
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = zip.read(buffer)) != -1) {
                        if (read > remaining) throw new IOException("备份解压内容超过大小限制");
                        remaining -= read; bytes.write(buffer, 0, read);
                    }
                    String text = ScriptFile.read(new java.io.ByteArrayInputStream(bytes.toByteArray()), limit);
                    if (isManifest) manifest = text;
                    else sections.put(part, text);
                    zip.closeEntry();
                }
            }
            if (sections.isEmpty()) throw new IOException("ZIP 中没有可恢复的备份内容");
            return new Contents(null, sections, manifest);
        }
    }
}
