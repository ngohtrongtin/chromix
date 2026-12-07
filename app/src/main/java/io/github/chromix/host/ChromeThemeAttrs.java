package io.github.chromix.host;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Pure-Java scanner for Chrome's resources.arsc that recovers obfuscated Material 3
 * theme attribute IDs by matching ThemeOverlay.Material3.DynamicColors style bags
 * against frozen public Android API 34+ android.R.color.system_* constants.
 */
public final class ChromeThemeAttrs {
    public static final String[] ROLES = {
            "colorOnSurface",
            "colorOnSurfaceVariant",
            "colorPrimary",
            "colorOnPrimary",
            "colorPrimaryContainer",
            "colorSurface",
            "colorSurfaceBright",
            "colorSurfaceContainerHigh",
            "colorSurfaceContainerHighest",
            "colorOutline",
            "colorOutlineVariant",
            "colorSecondaryContainer",
            "colorOnSecondaryContainer",
            "colorInverseSurface",
            "colorInverseOnSurface",
            "colorInversePrimary",
            "colorError",
            "colorOnError",
            "colorErrorContainer",
            "colorOnErrorContainer"
    };

    private static final int RES_TABLE_TYPE = 0x0002;
    private static final int RES_TABLE_PACKAGE_TYPE = 0x0200;
    private static final int RES_TABLE_TYPE_TYPE = 0x0201;

    private static final int TYPE_FLAG_SPARSE = 0x01;
    private static final int TYPE_FLAG_OFFSET16 = 0x02;

    private static final int ENTRY_FLAG_COMPLEX = 0x0001;
    private static final int ENTRY_FLAG_COMPACT = 0x0008;

    private static final int VAL_TYPE_REFERENCE = 0x01;
    private static final int MIN_BAG_ITEMS = 15;
    private static final int MIN_MATCHED_ROLES = 10;

    private static final Map<Integer, String> DARK_TARGETS = createDarkTargets();
    private static final Map<Integer, String> LIGHT_TARGETS = createLightTargets();

    private ChromeThemeAttrs() { }

    private static Map<Integer, String> createDarkTargets() {
        Map<Integer, String> map = new HashMap<>();
        map.put(0x01060098, "colorOnSurface");               // system_on_surface_dark
        map.put(0x010600a1, "colorOnSurfaceVariant");        // system_on_surface_variant_dark
        map.put(0x0106008b, "colorPrimary");                 // system_primary_dark
        map.put(0x0106008c, "colorOnPrimary");               // system_on_primary_dark
        map.put(0x01060089, "colorPrimaryContainer");        // system_primary_container_dark
        map.put(0x01060097, "colorSurface");                 // system_surface_dark
        map.put(0x0106009e, "colorSurfaceBright");           // system_surface_bright_dark
        map.put(0x0106009c, "colorSurfaceContainerHigh");    // system_surface_container_high_dark
        map.put(0x0106009d, "colorSurfaceContainerHighest"); // system_surface_container_highest_dark
        map.put(0x010600a2, "colorOutline");                 // system_outline_dark
        map.put(0x010600c1, "colorOutlineVariant");          // system_outline_variant_dark
        map.put(0x0106008d, "colorSecondaryContainer");      // system_secondary_container_dark
        map.put(0x0106008e, "colorOnSecondaryContainer");    // system_on_secondary_container_dark
        map.put(0x0106006c, "colorInverseSurface");          // system_surface_light
        map.put(0x0106006d, "colorInverseOnSurface");        // system_on_surface_light
        map.put(0x01060060, "colorInversePrimary");          // system_primary_light
        map.put(0x010600a3, "colorError");                   // system_error_dark
        map.put(0x010600a4, "colorOnError");                 // system_on_error_dark
        map.put(0x010600a5, "colorErrorContainer");          // system_error_container_dark
        map.put(0x010600a6, "colorOnErrorContainer");        // system_on_error_container_dark
        return Collections.unmodifiableMap(map);
    }

    private static Map<Integer, String> createLightTargets() {
        Map<Integer, String> map = new HashMap<>();
        map.put(0x0106006d, "colorOnSurface");               // system_on_surface_light
        map.put(0x01060076, "colorOnSurfaceVariant");        // system_on_surface_variant_light
        map.put(0x01060060, "colorPrimary");                 // system_primary_light
        map.put(0x01060061, "colorOnPrimary");               // system_on_primary_light
        map.put(0x0106005e, "colorPrimaryContainer");        // system_primary_container_light
        map.put(0x0106006c, "colorSurface");                 // system_surface_light
        map.put(0x01060073, "colorSurfaceBright");           // system_surface_bright_light
        map.put(0x01060071, "colorSurfaceContainerHigh");    // system_surface_container_high_light
        map.put(0x01060072, "colorSurfaceContainerHighest"); // system_surface_container_highest_light
        map.put(0x01060077, "colorOutline");                 // system_outline_light
        map.put(0x010600c0, "colorOutlineVariant");          // system_outline_variant_light
        map.put(0x01060062, "colorSecondaryContainer");      // system_secondary_container_light
        map.put(0x01060063, "colorOnSecondaryContainer");    // system_on_secondary_container_light
        map.put(0x01060097, "colorInverseSurface");          // system_surface_dark
        map.put(0x01060098, "colorInverseOnSurface");        // system_on_surface_dark
        map.put(0x0106008b, "colorInversePrimary");          // system_primary_dark
        map.put(0x01060078, "colorError");                   // system_error_light
        map.put(0x01060079, "colorOnError");                 // system_on_error_light
        map.put(0x0106007a, "colorErrorContainer");          // system_error_container_light
        map.put(0x0106007b, "colorOnErrorContainer");        // system_on_error_container_light
        return Collections.unmodifiableMap(map);
    }

    private record BagItem(int attrId, int targetResId) { }

    public static Map<String, Integer> scan(List<File> apks) {
        if (apks == null || apks.isEmpty()) return Map.of();
        Map<Integer, Set<Integer>> refTargets = new HashMap<>();
        List<List<BagItem>> bags = new ArrayList<>();
        for (File apk : apks) {
            if (apk == null || !apk.isFile()) continue;
            try (ZipFile zip = new ZipFile(apk)) {
                ZipEntry entry = zip.getEntry("resources.arsc");
                if (entry == null) continue;
                byte[] arsc = readAll(zip.getInputStream(entry));
                parseTable(arsc, refTargets, bags);
            } catch (IOException | RuntimeException ignored) { }
        }
        return matchOverlays(refTargets, bags);
    }

    static Map<String, Integer> scanTable(byte[] arsc) {
        if (arsc == null || arsc.length < 12) return Map.of();
        Map<Integer, Set<Integer>> refTargets = new HashMap<>();
        List<List<BagItem>> bags = new ArrayList<>();
        try {
            parseTable(arsc, refTargets, bags);
        } catch (RuntimeException ignored) {
            return Map.of();
        }
        return matchOverlays(refTargets, bags);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = stream.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static void parseTable(byte[] data, Map<Integer, Set<Integer>> refTargets, List<List<BagItem>> bags) {
        if (data.length < 12) return;
        int rootType = u16(data, 0);
        int rootHeaderSize = u16(data, 2);
        long rootSize = u32(data, 4);
        if (rootType != RES_TABLE_TYPE || rootHeaderSize < 12 || rootHeaderSize > data.length) return;
        int tableEnd = (int) Math.min(data.length, rootSize);
        int pos = rootHeaderSize;
        while (pos + 8 <= tableEnd) {
            int chunkType = u16(data, pos);
            int chunkHeaderSize = u16(data, pos + 2);
            long chunkSize = u32(data, pos + 4);
            if (chunkSize < 8 || chunkHeaderSize < 8 || pos + chunkSize > tableEnd) break;
            int chunkEnd = pos + (int) chunkSize;
            if (chunkType == RES_TABLE_PACKAGE_TYPE && chunkHeaderSize >= 12 && pos + chunkHeaderSize <= chunkEnd) {
                int pkgId = i32(data, pos + 8);
                parsePackage(data, pos + chunkHeaderSize, chunkEnd, pkgId, refTargets, bags);
            }
            pos = chunkEnd;
        }
    }

    private static void parsePackage(byte[] data, int start, int end, int pkgId,
                                     Map<Integer, Set<Integer>> refTargets, List<List<BagItem>> bags) {
        int pos = start;
        while (pos + 8 <= end) {
            int subType = u16(data, pos);
            int subHeaderSize = u16(data, pos + 2);
            long subSize = u32(data, pos + 4);
            if (subSize < 8 || subHeaderSize < 8 || pos + subSize > end) break;
            int subEnd = pos + (int) subSize;
            if (subType == RES_TABLE_TYPE_TYPE && pos + 20 <= subEnd && pos + subHeaderSize <= subEnd) {
                parseType(data, pos, subHeaderSize, subEnd, pkgId, refTargets, bags);
            }
            pos = subEnd;
        }
    }

    private static void parseType(byte[] data, int p, int headerSize, int subEnd, int pkgId,
                                  Map<Integer, Set<Integer>> refTargets, List<List<BagItem>> bags) {
        int typeId = data[p + 8] & 0xFF;
        int flags = data[p + 9] & 0xFF;
        long entryCountLong = u32(data, p + 12);
        long entriesStartLong = u32(data, p + 16);
        if (entriesStartLong < headerSize || p + entriesStartLong > subEnd) return;
        int offsetsPos = p + headerSize;
        int base = p + (int) entriesStartLong;
        boolean sparse = (flags & TYPE_FLAG_SPARSE) != 0;
        boolean offset16 = !sparse && (flags & TYPE_FLAG_OFFSET16) != 0;
        int entryStride = (sparse || offset16) ? (sparse ? 4 : 2) : 4;
        long maxEntries = (base - offsetsPos) / entryStride;
        int entryCount = (int) Math.min(entryCountLong, maxEntries);

        for (int i = 0; i < entryCount; i++) {
            int idx;
            long off;
            if (sparse) {
                int op = offsetsPos + i * 4;
                idx = u16(data, op);
                off = ((long) u16(data, op + 2)) * 4L;
            } else if (offset16) {
                int off16 = u16(data, offsetsPos + i * 2);
                if (off16 == 0xFFFF) continue;
                idx = i;
                off = ((long) off16) * 4L;
            } else {
                long rawOff = u32(data, offsetsPos + i * 4);
                if (rawOff == 0xFFFFFFFFL) continue;
                idx = i;
                off = rawOff;
            }
            if (off < 0 || base + off + 8 > subEnd) continue;
            int ep = base + (int) off;
            int esz = u16(data, ep);
            int eflags = u16(data, ep + 2);
            int rid = (pkgId << 24) | (typeId << 16) | idx;

            if ((eflags & ENTRY_FLAG_COMPACT) != 0) {
                int vtype = (eflags >> 8) & 0xFF;
                int vdata = i32(data, ep + 4);
                if (vtype == VAL_TYPE_REFERENCE && vdata != 0) {
                    refTargets.computeIfAbsent(rid, ignored -> new LinkedHashSet<>()).add(vdata);
                }
            } else if ((eflags & ENTRY_FLAG_COMPLEX) != 0) {
                if (esz < 16 || ep + esz > subEnd) continue;
                long countLong = u32(data, ep + 12);
                int mp = ep + esz;
                long maxCount = (subEnd - mp) / 12L;
                int count = (int) Math.min(countLong, maxCount);
                List<BagItem> items = count >= MIN_BAG_ITEMS ? new ArrayList<>() : null;
                for (int j = 0; j < count; j++) {
                    if (mp + 12 > subEnd) break;
                    int nameId = i32(data, mp);
                    int vsz = u16(data, mp + 4);
                    int vtype = data[mp + 7] & 0xFF;
                    int vdata = i32(data, mp + 8);
                    int step = 4 + Math.max(8, vsz);
                    if (mp + step > subEnd) break;
                    mp += step;
                    if (items != null && (nameId >>> 24) == 0x7F && vtype == VAL_TYPE_REFERENCE && vdata != 0) {
                        items.add(new BagItem(nameId, vdata));
                    }
                }
                if (items != null && !items.isEmpty()) {
                    bags.add(items);
                }
            } else {
                if (esz < 8 || ep + esz + 8 > subEnd) continue;
                int vp = ep + esz;
                int vtype = data[vp + 3] & 0xFF;
                int vdata = i32(data, vp + 4);
                if (vtype == VAL_TYPE_REFERENCE && vdata != 0) {
                    refTargets.computeIfAbsent(rid, ignored -> new LinkedHashSet<>()).add(vdata);
                }
            }
        }
    }

    private static Map<String, Integer> matchOverlays(Map<Integer, Set<Integer>> refTargets, List<List<BagItem>> bags) {
        if (bags.isEmpty() || refTargets.isEmpty()) return Map.of();
        Map<Integer, Set<Integer>> androidCache = new HashMap<>();
        Map<String, Integer> darkMatch = bestMatch(DARK_TARGETS, refTargets, bags, androidCache);
        Map<String, Integer> lightMatch = bestMatch(LIGHT_TARGETS, refTargets, bags, androidCache);

        if (darkMatch.isEmpty() && lightMatch.isEmpty()) return Map.of();
        if (darkMatch.isEmpty()) return Collections.unmodifiableMap(lightMatch);
        if (lightMatch.isEmpty()) return Collections.unmodifiableMap(darkMatch);

        Map<String, Integer> merged = new LinkedHashMap<>();
        Map<String, Integer> primary = darkMatch.size() >= lightMatch.size() ? darkMatch : lightMatch;
        Map<String, Integer> secondary = primary == darkMatch ? lightMatch : darkMatch;
        for (String role : ROLES) {
            Integer pVal = primary.get(role);
            Integer sVal = secondary.get(role);
            if (pVal != null && sVal != null) {
                if (pVal.equals(sVal)) merged.put(role, pVal);
            } else if (pVal != null) {
                merged.put(role, pVal);
            } else if (sVal != null) {
                merged.put(role, sVal);
            }
        }
        return Collections.unmodifiableMap(merged);
    }

    private static Map<String, Integer> bestMatch(Map<Integer, String> targets,
                                                  Map<Integer, Set<Integer>> refTargets,
                                                  List<List<BagItem>> bags,
                                                  Map<Integer, Set<Integer>> androidCache) {
        Map<String, Integer> best = Map.of();
        for (List<BagItem> bag : bags) {
            Map<String, Integer> found = new LinkedHashMap<>();
            Set<String> ambiguous = new HashSet<>();
            for (BagItem item : bag) {
                Set<Integer> androidIds = resolveAndroidColors(item.targetResId, refTargets, androidCache);
                for (int androidId : androidIds) {
                    String role = targets.get(androidId);
                    if (role == null || ambiguous.contains(role)) continue;
                    Integer existing = found.get(role);
                    if (existing == null) {
                        found.put(role, item.attrId);
                    } else if (!existing.equals(item.attrId)) {
                        found.remove(role);
                        ambiguous.add(role);
                    }
                }
            }
            if (found.size() >= MIN_MATCHED_ROLES && found.size() > best.size()) {
                best = found;
            }
        }
        return best;
    }

    private static Set<Integer> resolveAndroidColors(int rid, Map<Integer, Set<Integer>> refTargets,
                                                     Map<Integer, Set<Integer>> cache) {
        Set<Integer> cached = cache.get(rid);
        if (cached != null) return cached;
        Set<Integer> result = new LinkedHashSet<>();
        Set<Integer> visited = new HashSet<>();
        collectAndroidColors(rid, 0, refTargets, visited, result);
        cache.put(rid, result);
        return result;
    }

    private static void collectAndroidColors(int rid, int depth, Map<Integer, Set<Integer>> refTargets,
                                             Set<Integer> visited, Set<Integer> out) {
        if ((rid >>> 24) == 0x01) {
            out.add(rid);
            return;
        }
        if (depth >= 4 || !visited.add(rid)) return;
        Set<Integer> targets = refTargets.get(rid);
        if (targets == null) return;
        for (int next : targets) {
            collectAndroidColors(next, depth + 1, refTargets, visited, out);
        }
    }

    private static int u16(byte[] data, int pos) {
        return (data[pos] & 0xFF) | ((data[pos + 1] & 0xFF) << 8);
    }

    private static int i32(byte[] data, int pos) {
        return (data[pos] & 0xFF)
                | ((data[pos + 1] & 0xFF) << 8)
                | ((data[pos + 2] & 0xFF) << 16)
                | ((data[pos + 3] & 0xFF) << 24);
    }

    private static long u32(byte[] data, int pos) {
        return i32(data, pos) & 0xFFFFFFFFL;
    }
}
