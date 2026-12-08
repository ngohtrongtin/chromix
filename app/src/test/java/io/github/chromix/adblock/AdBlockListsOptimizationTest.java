// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;

import org.junit.Test;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class AdBlockListsOptimizationTest {
    @Test public void downloadSizeAccepts32MiBAndReportsLimitOnOverflow() throws Exception {
        int limit = 32 * 1024 * 1024;
        AdBlockLists.checkDownloadSize(-1); // Unknown Content-Length.
        AdBlockLists.checkDownloadSize(limit);
        IOException error = assertThrows(IOException.class, () -> AdBlockLists.checkDownloadSize(limit + 1));
        assertEquals("单个订阅超过 32 MiB", error.getMessage());
    }

    @Test public void candidateUrlsPrioritizesRememberedMirrorWithoutDuplicates() {
        String primary = "https://filters.adtidy.org/extension/ublock/filters/11.txt";
        String mirror = "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/platforms/extension/ublock/filters/11.txt";

        assertEquals(List.of(primary, mirror), AdBlockLists.candidateUrls(primary, null));
        assertEquals(List.of(primary, mirror), AdBlockLists.candidateUrls(primary, primary));
        assertEquals(List.of(mirror, primary), AdBlockLists.candidateUrls(primary, mirror));
        assertEquals(List.of(primary, mirror), AdBlockLists.candidateUrls(primary, "https://other.example/unrelated.txt"));

        String chn = "https://filters.adtidy.org/extension/ublock/filters/224.txt";
        List<String> chnMirrors = AdBlockPresets.mirrors(chn);
        String secondMirror = chnMirrors.get(1);
        List<String> reordered = AdBlockLists.candidateUrls(chn, secondMirror);
        assertEquals(secondMirror, reordered.get(0));
        assertEquals(chn, reordered.get(1));
        assertEquals(3, reordered.size());

        String custom = "https://example.com/custom.txt";
        assertEquals(List.of(custom), AdBlockLists.candidateUrls(custom, null));
    }

    @Test public void mayContainIncludeDetectsDirectiveQuickly() {
        assertFalse(AdBlockLists.mayContainInclude(null));
        assertFalse(AdBlockLists.mayContainInclude(""));
        assertFalse(AdBlockLists.mayContainInclude("||ads.example^\n! normal comment\nexample.org##.ad"));
        assertTrue(AdBlockLists.mayContainInclude("! Title\n!#include child.txt\n||ads.example^"));
        assertTrue(AdBlockLists.mayContainInclude("!#if env_chromium\n!#include filters-2025.txt\n!#endif"));
    }

    @Test public void raceDownloadFastPrimarySkipsMirror() throws Exception {
        AtomicInteger mirrorCalls = new AtomicInteger();
        String result = AdBlockLists.raceDownload(
                List.of("https://primary.test/list.txt", "https://mirror.test/list.txt"),
                500,
                (url, canceller) -> {
                    if (url.contains("mirror")) mirrorCalls.incrementAndGet();
                    return "ok:" + url;
                },
                () -> true);
        assertEquals("ok:https://primary.test/list.txt", result);
        assertEquals(0, mirrorCalls.get());
    }

    @Test public void raceDownloadImmediatePrimaryFailureFallsBackWithoutHedgeDelay() throws Exception {
        long startNs = System.nanoTime();
        String result = AdBlockLists.raceDownload(
                List.of("https://primary.test/list.txt", "https://mirror.test/list.txt"),
                5000,
                (url, canceller) -> {
                    if (url.contains("primary")) throw new IOException("TLS handshake failed");
                    return "mirror-ok";
                },
                () -> true);
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        assertEquals("mirror-ok", result);
        assertTrue("Expected immediate fallback < 1000ms, was " + elapsedMs + "ms", elapsedMs < 1000L);
    }

    @Test public void raceDownloadStalledPrimaryCancelsLoserAndReturnsFastMirror() throws Exception {
        AtomicBoolean primaryCancelled = new AtomicBoolean();
        long startNs = System.nanoTime();
        String result = AdBlockLists.raceDownload(
                List.of("https://slow-primary.test/list.txt", "https://fast-mirror.test/list.txt"),
                60,
                (url, canceller) -> {
                    if (url.contains("slow-primary")) {
                        canceller.set(() -> primaryCancelled.set(true));
                        try {
                            Thread.sleep(4000);
                        } catch (InterruptedException e) {
                            primaryCancelled.set(true);
                            throw e;
                        }
                        return "slow-ok";
                    }
                    Thread.sleep(10);
                    return "fast-mirror-ok";
                },
                () -> true);
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        assertEquals("fast-mirror-ok", result);
        assertTrue("Mirror race should finish well under 1s, took " + elapsedMs + "ms", elapsedMs < 1000L);
        assertTrue("Slow primary should have been cancelled", primaryCancelled.get());
    }
}
