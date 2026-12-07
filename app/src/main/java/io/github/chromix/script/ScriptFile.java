package io.github.chromix.script;


import io.github.chromix.core.BackupArchive;
import java.io.IOException;
import java.io.InputStream;

/** Bounded UTF-8 input; never silently replace damaged source characters. */
public final class ScriptFile {
    private ScriptFile() {}

    public static UserScript script(String source) {
        if (source.trim().startsWith("{")) {
            throw new IllegalArgumentException("此文件是数据备份，请前往“模块设置 → 备份与恢复”导入");
        }
        return UserScript.parse(source);
    }

    public static String read(InputStream stream) throws IOException {
        return read(stream, ScriptStore.MAX_BACKUP_BYTES);
    }

    public static String read(InputStream stream, int limit) throws IOException {
        return BackupArchive.readUtf8(stream, limit);
    }
}
