package io.github.chromix.script;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ScriptDownloadStreamTest {
    private static String encode(byte[] bytes) { return Base64.getEncoder().encodeToString(bytes); }

    @Test public void largeBlobIsWrittenInOrderWithoutWholeMessageEncoding() throws Exception {
        byte[] input = new byte[300 * 1024];
        for (int i = 0; i < input.length; i++) input[i] = (byte) (i * 31 + 7);
        ScriptDownloadStream stream = new ScriptDownloadStream(input.length, 0, new ScriptNetwork.Cancellation());
        int split = ScriptDownloadStream.CHUNK_BYTES;
        stream.append(0, encode(Arrays.copyOfRange(input, 0, split)), false);
        stream.append(split, encode(Arrays.copyOfRange(input, split, input.length)), true);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ArrayList<Long> progress = new ArrayList<>();
        assertEquals(input.length, stream.transferTo(output, (loaded, total) -> {
            assertEquals(input.length, total); progress.add(loaded);
        }));
        assertArrayEquals(input, output.toByteArray());
        assertEquals(Arrays.asList((long) split, (long) input.length), progress);
        assertThrows(IOException.class, () -> stream.append(input.length, "", true));
    }

    @Test public void rejectsReplayGapsTruncationAndOversizedChunks() throws Exception {
        ScriptDownloadStream stream = new ScriptDownloadStream(3, 0, new ScriptNetwork.Cancellation());
        assertThrows(IOException.class, () -> stream.append(1, "AQ==", false));
        assertThrows(IOException.class, () -> stream.append(0, "AQ==", true));
        assertThrows(IOException.class, () -> stream.append(0, "!!!!", false));
        stream.append(0, "AQ==", false);
        assertThrows(IOException.class, () -> stream.append(0, "AQ==", false));
        assertThrows(IOException.class, () -> stream.append(1, "AgME", true));
        stream.append(1, "AgM=", true);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        stream.transferTo(output, (loaded, total) -> {});
        assertArrayEquals(new byte[]{1, 2, 3}, output.toByteArray());
        ScriptDownloadStream large = new ScriptDownloadStream(3L * 1024 * 1024 * 1024, 0, new ScriptNetwork.Cancellation());
        assertThrows(IOException.class, () -> large.append(0, encode(new byte[ScriptDownloadStream.CHUNK_BYTES + 1]), false));
        assertThrows(IllegalArgumentException.class, () -> new ScriptDownloadStream(9007199254740992L, 0, new ScriptNetwork.Cancellation()));
    }

    @Test public void queueCapacityCancellationTimeoutAndEmptyFiles() throws Exception {
        ScriptDownloadStream queued = new ScriptDownloadStream(3, 0, new ScriptNetwork.Cancellation());
        queued.append(0, "AQ==", false); queued.append(1, "Ag==", false);
        assertThrows(IOException.class, () -> queued.append(2, "Aw==", true));
        ScriptNetwork.Cancellation cancel = new ScriptNetwork.Cancellation();
        ScriptDownloadStream cancelled = new ScriptDownloadStream(1, 0, cancel);
        cancel.abort();
        assertThrows(IOException.class, () -> cancelled.append(0, "AQ==", true));
        assertThrows(IOException.class, () -> cancelled.transferTo(new ByteArrayOutputStream(), (a, b) -> {}));
        ScriptDownloadStream timed = new ScriptDownloadStream(1, 1, new ScriptNetwork.Cancellation());
        Thread.sleep(5);
        assertThrows(SocketTimeoutException.class, () -> timed.transferTo(new ByteArrayOutputStream(), (a, b) -> {}));
        ScriptDownloadStream empty = new ScriptDownloadStream(0, 0, new ScriptNetwork.Cancellation());
        empty.append(0, "", true);
        assertEquals(0, empty.transferTo(new ByteArrayOutputStream(), (a, b) -> assertEquals(0, a)));
    }
}
