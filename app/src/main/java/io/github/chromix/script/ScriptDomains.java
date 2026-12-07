package io.github.chromix.script;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Registrable domains, including private suffixes, from the bundled Mozilla PSL. */
public final class ScriptDomains {
    private static final class Rules {
        static final Set<String> ALL = load();
        private static Set<String> load() {
            Set<String> result = new HashSet<>();
            try (InputStream input = ScriptDomains.class.getResourceAsStream("/io/github/chromix/public_suffix_list.dat")) {
                if (input == null) return result;
                BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
                for (String line; (line = reader.readLine()) != null;) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("//")) continue;
                    String prefix = line.startsWith("!") ? "!" : line.startsWith("*.") ? "*." : "";
                    result.add(prefix + ascii(line.substring(prefix.length())));
                }
            } catch (Exception ignored) { result.clear(); }
            return result;
        }
    }

    static String ascii(String host) {
        return IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES | IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
    }

    static boolean ip(String host) { return host.contains(":") || host.matches("[0-9.]+"); }

    /** Empty means no safe domain-wide shortcut (IP, localhost, public suffix, or missing data). */
    public static String registrable(String input) {
        if (input == null || ip(input)) return "";
        String host;
        try { host = ascii(input); } catch (IllegalArgumentException invalid) { return ""; }
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        String[] labels = host.split("\\.");
        Set<String> rules = Rules.ALL;
        if (labels.length < 2 || rules.isEmpty()) return "";
        int suffix = 1;
        for (int i = 0; i < labels.length; i++) {
            String candidate = String.join(".", java.util.Arrays.copyOfRange(labels, i, labels.length));
            if (rules.contains("!" + candidate)) { suffix = labels.length - i - 1; break; }
            if (rules.contains(candidate)) suffix = Math.max(suffix, labels.length - i);
            if (i > 0 && rules.contains("*." + candidate)) suffix = Math.max(suffix, labels.length - i + 1);
        }
        return labels.length <= suffix ? "" : String.join(".",
                java.util.Arrays.copyOfRange(labels, labels.length - suffix - 1, labels.length));
    }
}
