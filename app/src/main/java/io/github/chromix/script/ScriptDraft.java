package io.github.chromix.script;

import android.content.Context;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Small private files keep source out of Fragment Bundles and the Binder size limit. */
public final class ScriptDraft {
    private final AtomicFile content;
    private final File original;
    public final String token;
    public ScriptDraft(Context context, String token) {
        this.token = UUID.fromString(token).toString();
        File directory = new File(context.getCacheDir(), "userscript-drafts");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("无法创建草稿目录");
        content = new AtomicFile(new File(directory, this.token + ".user.js"));
        original = new File(directory, this.token + ".original");
    }
    public static ScriptDraft create(Context context, String source) throws IOException {
        ScriptDraft draft = new ScriptDraft(context, UUID.randomUUID().toString());
        draft.write(source);
        try (FileOutputStream stream = new FileOutputStream(draft.original)) {
            stream.write(source.getBytes(StandardCharsets.UTF_8));
        }
        return draft;
    }
    public String read() throws IOException { return new String(content.readFully(), StandardCharsets.UTF_8); }
    public File contentFile() { return content.getBaseFile(); }
    public String original() throws IOException { return new String(java.nio.file.Files.readAllBytes(original.toPath()), StandardCharsets.UTF_8); }
    public void write(String source) throws IOException {
        FileOutputStream stream = content.startWrite();
        try { stream.write(source.getBytes(StandardCharsets.UTF_8)); content.finishWrite(stream); }
        catch (IOException failure) { content.failWrite(stream); throw failure; }
    }
    public void delete() { content.delete(); original.delete(); }
}
