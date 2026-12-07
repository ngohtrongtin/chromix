package io.github.chromix.core;

import io.github.chromix.adblock.AdBlockConfig;
import io.github.chromix.script.ScriptStore;
import org.junit.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;
import static io.github.chromix.core.BackupArchive.Part.*;

public final class BackupArchiveTest {
    @Test public void zipContainsOnlySelectedSeparateFilesAndPreservesUnicode() throws Exception {
        Map<BackupArchive.Part, String> selected = Map.of(USERSCRIPTS, "{\"name\":\"中文脚本😀\"}", CHROME, "{}");
        byte[] data = BackupArchive.write(selected);
        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) names.add(entry.getName());
        }
        assertEquals(List.of("userscripts.json", "chrome.json"), names);
        BackupArchive.Contents contents = BackupArchive.read(new ByteArrayInputStream(data));
        assertNull(contents.legacy());
        assertEquals(selected, contents.sections());
        assertFalse(contents.sections().containsKey(ADBLOCK));
    }

    @Test public void everyNonemptyCombinationRoundTrips() throws Exception {
        for (int mask = 1; mask < 8; mask++) {
            Map<BackupArchive.Part, String> selected = new EnumMap<>(BackupArchive.Part.class);
            for (BackupArchive.Part part : BackupArchive.Part.values()) {
                if ((mask & (1 << part.ordinal())) != 0) selected.put(part, "{\"section\":\"" + part.key + "\"}");
            }
            assertEquals(selected, BackupArchive.read(new ByteArrayInputStream(BackupArchive.write(selected))).sections());
        }
        assertThrows(IllegalArgumentException.class, () -> BackupArchive.write(Map.of()));
    }

    @Test public void recognizesLegacyUtf8JsonEvenWithShortReadsAndBom() throws Exception {
        String json = " {\"format\":\"chrome-enhancements\",\"version\":2}";
        InputStream input = new ByteArrayInputStream(("\uFEFF" + json).getBytes(StandardCharsets.UTF_8)) {
            @Override public int read(byte[] b, int off, int len) { return super.read(b, off, Math.min(1, len)); }
        };
        BackupArchive.Contents contents = BackupArchive.read(input);
        assertEquals(json, contents.legacy());
        assertTrue(contents.sections().isEmpty());
    }

    @Test public void boundsCombinedExpandedContentIncludingHighlyCompressedData() throws Exception {
        byte[] zip = BackupArchive.write(Map.of(USERSCRIPTS, "a".repeat(800), ADBLOCK, "b".repeat(800)));
        assertEquals(2, BackupArchive.read(new ByteArrayInputStream(zip), 1600).sections().size());
        assertThrows(IOException.class, () -> BackupArchive.read(new ByteArrayInputStream(zip), 1599));
    }

    @Test public void rejectsUnknownPathsDirectoriesEmptyAndInvalidUtf8() throws Exception {
        for (String path : List.of("../userscripts.json", "/userscripts.json", "dir/userscripts.json", "chrome.json/", "extra.json")) {
            assertThrows(IOException.class, () -> read(archive(path, "{}".getBytes(StandardCharsets.UTF_8))));
        }
        assertThrows(IOException.class, () -> read(archive("chrome.json", new byte[]{(byte) 0xc3, 0x28})));
        assertThrows(IOException.class, () -> read(archive("chrome.json", new byte[0])));
        assertThrows(IOException.class, () -> read(archive(null, null)));
        assertThrows(IOException.class, () -> read(new byte[0]));
    }

    @Test public void rejectsDuplicateSectionsCorruptionAndTruncatedEntry() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (String name : List.of("chrome.json", "chromx.json")) {
                zip.putNextEntry(new ZipEntry(name)); zip.write("{}".getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
            }
        }
        byte[] duplicates = bytes.toByteArray();
        byte[] name = "chromx.json".getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i <= duplicates.length - name.length; i++) {
            if (Arrays.equals(name, Arrays.copyOfRange(duplicates, i, i + name.length))) duplicates[i + 5] = 'e';
        }
        assertThrows(IOException.class, () -> read(duplicates));
        byte[] valid = archive("chrome.json", "{\"hello\":true}".getBytes(StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> read(Arrays.copyOf(valid, 44)));
        valid[42] ^= 0x42;
        assertThrows(IOException.class, () -> read(valid));
    }

    private static BackupArchive.Contents read(byte[] bytes) throws IOException {
        return BackupArchive.read(new ByteArrayInputStream(bytes));
    }
    private static byte[] archive(String name, byte[] data) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            if (name != null) { zip.putNextEntry(new ZipEntry(name)); zip.write(data); zip.closeEntry(); }
        }
        return bytes.toByteArray();
    }

    @Test public void manifestRoundTripsAndInspectBackupReadsMetadataAndChromeEntryFlags() throws Exception {
        String manifest = "{\"format\":\"chromix-backup-manifest\",\"version\":1,\"exportedAt\":1765000000000,\"moduleVersion\":\"0.4.104\"}";
        String chromeSection = "{\"format\":\"chrome-enhancements-section\",\"version\":1,\"section\":\"chrome\","
                + "\"data\":{\"disableWebRtc\":true,\"externalDownloader\":\"\",\"externalDownloaderEnabled\":false,"
                + "\"pageInfoEntry\":true,\"appMenuEntry\":false}}";
        byte[] zip = BackupArchive.write(Map.of(CHROME, chromeSection), manifest);
        BackupArchive.Contents contents = read(zip);
        assertEquals(manifest, contents.manifest());
        assertEquals(1, contents.sections().size());

        ScriptStore.BackupPreview preview = ScriptStore.inspectBackup(new ByteArrayInputStream(zip));
        assertEquals(1765000000000L, preview.exportedAt);
        assertEquals("0.4.104", preview.moduleVersion);
        assertEquals(EnumSet.of(CHROME), preview.availableParts());
        assertTrue(preview.includesChrome);
        assertFalse(preview.includesScripts);
        assertFalse(preview.includesAdBlock);

        // Manifest alone without any data section must be rejected.
        assertThrows(IOException.class, () -> read(archive("manifest.json", manifest.getBytes(StandardCharsets.UTF_8))));
        assertTrue(BackupArchive.exportFileName().matches("^chromix-backup-\\d{8}-\\d{4}\\.zip$"));
    }

    @Test public void adBlockConfigMergeDeduplicatesAndNeverElevatesTrust() throws Exception {
        org.json.JSONObject baseJson = new org.json.JSONObject()
                .put("version", 1).put("enabled", false)
                .put("subscriptions", new org.json.JSONArray()
                        .put(new org.json.JSONObject().put("url", "https://example.org/a.txt").put("title", "A").put("enabled", true).put("trusted", true)))
                .put("customRules", "||ads.a^\n||banner.a^")
                .put("disabledSites", new org.json.JSONArray().put("keep.example"));
        org.json.JSONObject incomingJson = new org.json.JSONObject()
                .put("version", 1).put("enabled", true)
                .put("subscriptions", new org.json.JSONArray()
                        .put(new org.json.JSONObject().put("url", "https://example.org/a.txt").put("title", "A dup").put("enabled", false))
                        .put(new org.json.JSONObject().put("url", "https://example.org/b.txt").put("title", "B").put("enabled", true).put("trusted", true)))
                .put("customRules", "||banner.a^\n||ads.b^")
                .put("disabledSites", new org.json.JSONArray().put("keep.example").put("new.example"));

        AdBlockConfig merged = AdBlockConfig.merge(AdBlockConfig.parse(baseJson), AdBlockConfig.parseForBackup(incomingJson));
        org.json.JSONObject out = merged.toJson();
        assertTrue(out.getBoolean("enabled"));
        assertEquals(2, out.getJSONArray("subscriptions").length());
        assertTrue(out.getJSONArray("subscriptions").getJSONObject(0).optBoolean("trusted"));
        assertFalse(out.getJSONArray("subscriptions").getJSONObject(1).optBoolean("trusted"));
        assertEquals("||ads.a^\n||banner.a^\n||ads.b^", out.getString("customRules"));
        assertEquals(2, out.getJSONArray("disabledSites").length());
    }
}
