package io.github.chromix.script;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded data URL decoding. Percent escapes are bytes; '+' is never a space. */
final class ScriptDataUrl {
    private static final Pattern BASE64 = Pattern.compile(";[ \\t]*base64$", Pattern.CASE_INSENSITIVE);
    private static final String TOKEN = "[!#$%&'*+.^_`|~0-9A-Za-z-]+";
    private static final Pattern TYPE = Pattern.compile(TOKEN + "/" + TOKEN);
    final String mime;
    final byte[] bytes;

    private ScriptDataUrl(String mime, byte[] bytes) { this.mime = mime; this.bytes = bytes; }

    static boolean isData(String value) { return value.regionMatches(true, 0, "data:", 0, 5); }

    static ScriptDataUrl decode(String address, int limit, ScriptNetwork.Cancellation cancel) throws IOException {
        cancel.check();
        if (!isData(address) || limit < 0) throw new IOException("无效的 data URL");
        int end = address.indexOf('#');
        if (end < 0) end = address.length();
        int comma = address.indexOf(',');
        if (comma < 5 || comma >= end || comma > 8192) throw new IOException("无效的 data URL 类型声明");
        String header = address.substring(5, comma).trim();
        Matcher marker = BASE64.matcher(header);
        boolean base64 = marker.find();
        if (base64) header = header.substring(0, marker.start()).trim();
        String mime = mime(header);
        // Base64 may expand the bytes by 4/3. Bound its intermediate form as well.
        int encodedLimit = base64 ? (int) Math.min(Integer.MAX_VALUE, ((long) limit + 2) / 3 * 4) : limit;
        ByteArrayOutputStream output = new ByteArrayOutputStream(Math.min(encodedLimit, 4096));
        int nextCheck = comma + 1;
        for (int i = comma + 1; i < end;) {
            if (i >= nextCheck) { cancel.check(); nextCheck = i + 4096; }
            int c = address.charAt(i++);
            // URL parsing removes literal TAB/CR/LF; encoded versions remain bytes.
            if (c == '\t' || c == '\r' || c == '\n') continue;
            if (c == '%' && i + 1 < end) {
                int a = hex(address.charAt(i)), b = hex(address.charAt(i + 1));
                if (a >= 0 && b >= 0) { append(output, a * 16 + b, encodedLimit, base64); i += 2; continue; }
            }
            if (Character.isHighSurrogate((char) c) && i < end && Character.isLowSurrogate(address.charAt(i))) {
                c = Character.toCodePoint((char) c, address.charAt(i++));
            } else if (c >= 0xd800 && c <= 0xdfff) c = 0xfffd;
            if (c < 0x80) append(output, c, encodedLimit, base64);
            else if (c < 0x800) {
                append(output, 0xc0 | c >> 6, encodedLimit, base64);
                append(output, 0x80 | c & 0x3f, encodedLimit, base64);
            } else if (c < 0x10000) {
                append(output, 0xe0 | c >> 12, encodedLimit, base64);
                append(output, 0x80 | c >> 6 & 0x3f, encodedLimit, base64);
                append(output, 0x80 | c & 0x3f, encodedLimit, base64);
            } else {
                append(output, 0xf0 | c >> 18, encodedLimit, base64);
                append(output, 0x80 | c >> 12 & 0x3f, encodedLimit, base64);
                append(output, 0x80 | c >> 6 & 0x3f, encodedLimit, base64);
                append(output, 0x80 | c & 0x3f, encodedLimit, base64);
            }
        }
        cancel.check();
        byte[] bytes = output.toByteArray();
        if (base64) {
            try { bytes = Base64.getDecoder().decode(bytes); }
            catch (IllegalArgumentException invalid) { throw new IOException("无效的 data URL Base64 内容"); }
        }
        if (bytes.length > limit) throw new IOException("内嵌依赖或资源超过大小限制");
        cancel.check();
        return new ScriptDataUrl(mime, bytes);
    }

    private static void append(ByteArrayOutputStream output, int value, int limit, boolean base64) throws IOException {
        if (base64 && (value == ' ' || value == '\t' || value == '\r' || value == '\n' || value == '\f')) return;
        if (output.size() >= limit) throw new IOException("内嵌依赖或资源超过大小限制");
        output.write(value);
    }

    private static int hex(char value) {
        return value >= '0' && value <= '9' ? value - '0'
                : value >= 'a' && value <= 'f' ? value - 'a' + 10
                : value >= 'A' && value <= 'F' ? value - 'A' + 10 : -1;
    }

    private static String mime(String header) throws IOException {
        if (header.isEmpty()) return "text/plain;charset=US-ASCII";
        if (header.startsWith(";")) header = "text/plain" + header;
        header = header.replace('\t', ' ');
        for (int i = 0; i < header.length(); i++) {
            char c = header.charAt(i);
            if (c < 0x20 || c > 0x7e) throw new IOException("无效的 data URL MIME 类型");
        }
        String type = header.split(";", 2)[0].trim();
        return TYPE.matcher(type).matches() ? header : "text/plain;charset=US-ASCII";
    }
}
