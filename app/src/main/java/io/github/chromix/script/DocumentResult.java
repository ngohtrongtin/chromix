package io.github.chromix.script;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;

/** Some system pickers return even a single document through ClipData. */
public final class DocumentResult {
    private DocumentResult() {}

    public static Uri singleUri(Intent data) {
        if (data == null) throw new IllegalArgumentException("文件选择器未返回文件，请重新选择");
        ClipData clips = data.getClipData();
        if (clips != null && clips.getItemCount() > 1) {
            throw new IllegalArgumentException("每次只能选择一个脚本或备份文件，请重新选择");
        }
        Uri uri = data.getData();
        if (uri == null && clips != null && clips.getItemCount() == 1) uri = clips.getItemAt(0).getUri();
        if (uri == null) throw new IllegalArgumentException("文件选择器未返回文件，请重新选择");
        if (!"content".equals(uri.getScheme())) throw new IllegalArgumentException("请选择系统文件选择器提供的文档");
        return uri;
    }
}
