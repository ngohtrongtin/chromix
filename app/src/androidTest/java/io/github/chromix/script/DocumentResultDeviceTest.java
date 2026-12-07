package io.github.chromix.script;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.test.AndroidTestCase;

public final class DocumentResultDeviceTest extends AndroidTestCase {
    public void testDataAndSingleClipDocumentResults() {
        Uri uri = Uri.parse("content://documents/test.user.js");
        assertEquals(uri, DocumentResult.singleUri(new Intent().setData(uri)));
        Intent clipsOnly = new Intent();
        clipsOnly.setClipData(ClipData.newRawUri("document", uri));
        assertEquals(uri, DocumentResult.singleUri(clipsOnly));
    }

    public void testRejectsMissingMultipleAndNonDocumentResults() {
        Intent multiple = new Intent();
        ClipData clips = ClipData.newRawUri("document", Uri.parse("content://documents/one"));
        clips.addItem(new ClipData.Item(Uri.parse("content://documents/two")));
        multiple.setClipData(clips);
        for (Intent result : new Intent[]{null, new Intent(), multiple,
                new Intent().setData(Uri.parse("https://example.test/script"))}) {
            try { DocumentResult.singleUri(result); fail("Invalid document result accepted"); }
            catch (IllegalArgumentException expected) { }
        }
    }
}
