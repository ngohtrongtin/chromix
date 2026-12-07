// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.adblock;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** HTTP representation of immutable bundled bytes. No original server headers or validators. */
final class AdBlockResourceResponse {
    private static final Pattern RANGE = Pattern.compile("bytes=([0-9]*)-([0-9]*)", Pattern.CASE_INSENSITIVE);
    record Response(int status, String body, Map<String, String> headers) { }

    static Response create(String mime, byte[] content, String method, String origin, String range, String ifRange) {
        boolean head = "HEAD".equalsIgnoreCase(method);
        int status = 200, first = 0, length = content.length;
        // Range is only defined for GET. Without a matching validator, If-Range means full response.
        Matcher match = RANGE.matcher(range.trim());
        if (!head && "GET".equalsIgnoreCase(method) && ifRange.isEmpty() && range.length() <= 256
                && match.matches() && !(match.group(1).isEmpty() && match.group(2).isEmpty())) {
            BigInteger total = BigInteger.valueOf(content.length);
            BigInteger start = match.group(1).isEmpty() ? null : new BigInteger(match.group(1));
            BigInteger end = match.group(2).isEmpty() ? null : new BigInteger(match.group(2));
            if (start == null) {
                length = end.min(total).intValue(); first = content.length - length;
                status = length == 0 ? 416 : 206;
            } else if (end == null || end.compareTo(start) >= 0) {
                if (start.compareTo(total) >= 0) { status = 416; length = 0; }
                else {
                    first = start.intValue();
                    int last = end == null ? content.length - 1 : end.min(total.subtract(BigInteger.ONE)).intValue();
                    length = last - first + 1; status = 206;
                }
            }
            // Invalid/reversed or multipart ranges may be ignored; return the complete representation.
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", mime);
        headers.put("Content-Length", String.valueOf(length));
        headers.put("Accept-Ranges", "bytes");
        headers.put("Cache-Control", "no-store");
        headers.put("X-Content-Type-Options", "nosniff");
        headers.put("Cross-Origin-Resource-Policy", "cross-origin");
        if (status == 206) headers.put("Content-Range", "bytes " + first + "-" + (first + length - 1) + "/" + content.length);
        if (status == 416) headers.put("Content-Range", "bytes */" + content.length);
        // Origin has already been validated against the browser request, never subscription text.
        if (!origin.isEmpty()) {
            headers.put("Access-Control-Allow-Origin", origin);
            headers.put("Access-Control-Allow-Credentials", "true");
            headers.put("Access-Control-Expose-Headers", "Content-Range, Accept-Ranges");
            headers.put("Vary", "Origin");
        }
        String body = head || length == 0 ? "" : Base64.getEncoder().encodeToString(
                first == 0 && length == content.length ? content : Arrays.copyOfRange(content, first, first + length));
        return new Response(status, body, Collections.unmodifiableMap(headers));
    }
    private AdBlockResourceResponse() { }
}
