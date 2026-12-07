package io.github.chromix.script;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Natural version ordering: dotted/date numbers, optional v, and prerelease labels. */
final class ScriptVersion {
    private static final Pattern PART = Pattern.compile("[0-9]+|[a-z]+");
    static int compare(String left, String right) {
        String[] a = split(left), b = split(right);
        int main = parts(a[0], b[0]);
        if (main != 0) return main;
        if (a[1].isEmpty() != b[1].isEmpty()) return a[1].isEmpty() ? 1 : -1;
        return parts(a[1], b[1]);
    }
    private static String[] split(String version) {
        String value = version.trim().toLowerCase(Locale.ROOT).replaceFirst("^v(?=[0-9])", "").split("\\+", 2)[0];
        Matcher suffix = Pattern.compile("[-a-z]").matcher(value);
        if (!suffix.find()) return new String[]{value, ""};
        int index = suffix.start();
        return new String[]{value.substring(0, index), value.substring(index).replaceFirst("^-", "")};
    }
    private static int parts(String left, String right) {
        List<String> a = tokens(left), b = tokens(right);
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            String x = i < a.size() ? a.get(i) : "0", y = i < b.size() ? b.get(i) : "0";
            boolean xn = Character.isDigit(x.charAt(0)), yn = Character.isDigit(y.charAt(0));
            int result = xn && yn ? new BigInteger(x).compareTo(new BigInteger(y))
                    : xn != yn ? (xn ? -1 : 1) : x.compareTo(y);
            if (result != 0) return result;
        }
        return 0;
    }
    private static List<String> tokens(String value) {
        List<String> tokens = new ArrayList<>(); Matcher matcher = PART.matcher(value);
        while (matcher.find()) tokens.add(matcher.group());
        return tokens;
    }
}
