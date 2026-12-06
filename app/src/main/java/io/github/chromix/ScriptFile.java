package io.github.chromix;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

/** Bounded UTF-8 input; never silently replace damaged source characters. */
final class ScriptFile {
    private ScriptFile() {}

    static UserScript script(String source) {
        if (source.trim().startsWith("{")) {
            throw new IllegalArgumentException("此文件是数据备份，请前往“模块设置 → 备份与恢复”导入");
        }
        return UserScript.parse(source);
    }

    static String read(InputStream stream) throws IOException {
        return read(stream, ScriptStore.MAX_BACKUP_BYTES);
    }

    static String read(InputStream stream, int limit) throws IOException {
        if (stream == null) throw new IOException("无法读取文件");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = stream.read(buffer)) != -1) {
            if (bytes.size() + read > limit) throw new IOException("内容超过大小限制（" + limit / 1024 + " KiB）");
            bytes.write(buffer, 0, read);
        }
        String source;
        try { source = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString(); }
        catch (CharacterCodingException failure) { throw new IOException("文件不是有效的 UTF-8 文本，请转换编码后重试", failure); }
        if (source.startsWith("\uFEFF")) source = source.substring(1);
        if (source.trim().isEmpty()) throw new IOException("文件为空，请选择 .user.js 脚本或 JSON 备份");
        return source;
    }
}
