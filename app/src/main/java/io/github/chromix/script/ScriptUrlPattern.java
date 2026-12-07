package io.github.chromix.script;

import com.google.re2j.Pattern;
import java.util.BitSet;

/** VM /expression/i's portable ASCII subset, with linear-time matching on the Android host. */
final class ScriptUrlPattern {
    private static final int UNICODE_END = 0x110000;
    private final Pattern pattern;
    private final int[][] program;

    static boolean isRegex(String rule) {
        return rule.length() > 1 && rule.startsWith("/") && rule.endsWith("/");
    }

    ScriptUrlPattern(String rule) {
        String regex;
        if (isRegex(rule)) {
            if (rule.length() > 4096) throw new IllegalArgumentException("正则规则不能超过 4096 个字符");
            regex = new Parser(rule.substring(1, rule.length() - 1)).translate();
        } else {
            StringBuilder out = new StringBuilder("\\A");
            String[] parts = rule.split("\\*", -1);
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) out.append(".*");
                for (char c : parts[i].toCharArray()) out.append(letter(c) ? insensitive(c) : Pattern.quote(String.valueOf(c)));
            }
            regex = out.append("\\z").toString();
        }
        try {
            pattern = Pattern.compile(regex);
            program = isRegex(rule) ? com.google.re2j.UserscriptPatternProgram.encode(pattern) : null;
        }
        catch (com.google.re2j.PatternSyntaxException | StackOverflowError failure) {
            throw new IllegalArgumentException("无效或不支持的匹配规则；重复次数最多 1000");
        }
    }

    boolean matches(String url) { return pattern.matcher(url).find(); }
    int[][] program() { return program; }

    private static boolean letter(char c) { return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'; }
    private static String insensitive(char c) { return "[" + Character.toLowerCase(c) + Character.toUpperCase(c) + "]"; }
    private static String hex(int value) { return "\\x{" + Integer.toHexString(value) + "}"; }

    private static IllegalArgumentException unsupported() {
        return new IllegalArgumentException("正则仅支持 ASCII 表达式、字符类、分组和重复；不支持前后顾、反向引用或附加标志");
    }

    // RE2's /i folds Unicode differently from JS's non-u /i. Expand ASCII letters
    // ourselves. Unknown escape/group syntax must not acquire RE2-specific meaning.
    private static final class Parser {
        final String source;
        int index, depth;
        Parser(String source) { this.source = source; }

        String translate() {
            StringBuilder out = new StringBuilder();
            while (index < source.length()) {
                char c = take();
                if (c == '\\') {
                    if (index < source.length() && "bB".indexOf(source.charAt(index)) >= 0) out.append('\\').append(take());
                    else out.append(escaped().expression());
                } else if (c == '[') out.append(characterClass());
                else if (c == '(') {
                    if (++depth > 32) throw unsupported();
                    out.append(c);
                    if (index < source.length() && source.charAt(index) == '?') {
                        if (!source.startsWith("?:", index)) throw unsupported();
                        out.append("?:"); index += 2;
                    }
                } else if (c == ')') {
                    if (--depth < 0) throw unsupported();
                    out.append(c);
                } else if (c == '^') out.append("\\A");
                else if (c == '$') out.append("\\z");
                else if (c == '.') out.append("[^\\n\\r\\x{2028}\\x{2029}]");
                else if (c == '{') {
                    int end = source.indexOf('}', index);
                    if (end < 0 || !source.substring(index, end).matches("[0-9]+(?:,[0-9]*)?")) throw unsupported();
                    out.append('{').append(source, index, end + 1); index = end + 1;
                } else out.append(letter(c) ? insensitive(c) : String.valueOf(c));
            }
            if (depth != 0) throw unsupported();
            return out.toString();
        }

        private char take() {
            if (index >= source.length()) throw unsupported();
            char c = source.charAt(index++);
            if (c > 127 || c < 32) throw unsupported();
            return c;
        }

        private String characterClass() {
            boolean negative = index < source.length() && source.charAt(index) == '^';
            if (negative) index++;
            BitSet set = new BitSet();
            while (index < source.length() && source.charAt(index) != ']') {
                Atom first = classAtom();
                if (index + 1 < source.length() && source.charAt(index) == '-' && source.charAt(index + 1) != ']') {
                    index++;
                    Atom last = classAtom();
                    if (first.literal < 0 || last.literal < first.literal) throw unsupported();
                    set.set(first.literal, last.literal + 1);
                } else set.or(first.set);
            }
            if (index >= source.length()) throw unsupported();
            index++;
            fold(set);
            if (negative) set.flip(0, UNICODE_END);
            return expression(set);
        }

        private Atom classAtom() {
            char c = take();
            return c == '\\' ? escaped() : new Atom(c);
        }

        private Atom escaped() {
            char c = take();
            if (c == 'x' || c == 'u') {
                int digits = c == 'x' ? 2 : 4;
                if (index + digits > source.length()) throw unsupported();
                String code = source.substring(index, index + digits); index += digits;
                if (!code.matches("[0-9a-fA-F]+")) throw unsupported();
                int value = Integer.parseInt(code, 16);
                if (value > 127) throw unsupported();
                return new Atom(value);
            }
            if (c == 'c') {
                char control = take();
                if (!letter(control)) throw unsupported();
                return new Atom(control % 32);
            }
            if (c == '0') {
                if (index < source.length() && Character.isDigit(source.charAt(index))) throw unsupported();
                return new Atom(0);
            }
            if (c >= '1' && c <= '9') throw unsupported();
            String controls = "bfnrtv";
            int control = controls.indexOf(c);
            if (control >= 0) return new Atom(new int[]{8, 12, 10, 13, 9, 11}[control]);
            if ("dDwWsS".indexOf(c) >= 0) {
                BitSet set = new BitSet();
                switch (Character.toLowerCase(c)) {
                    case 'd': set.set('0', '9' + 1); break;
                    case 'w': set.set('0', '9' + 1); set.set('A', 'Z' + 1); set.set('a', 'z' + 1); set.set('_'); break;
                    case 's':
                        set.set(9, 14); set.set(0x2000, 0x200b);
                        for (int value : new int[]{32, 0xa0, 0x1680, 0x2028, 0x2029, 0x202f, 0x205f, 0x3000, 0xfeff}) set.set(value);
                        break;
                }
                if (Character.isUpperCase(c)) set.flip(0, UNICODE_END);
                return new Atom(set);
            }
            if (Character.isLetter(c)) throw unsupported();
            return new Atom(c);
        }
    }

    private static final class Atom {
        final int literal;
        final BitSet set;
        Atom(int value) { literal = value; set = new BitSet(); set.set(value); }
        Atom(BitSet set) { literal = -1; this.set = set; }
        String expression() { fold(set); return ScriptUrlPattern.expression(set); }
    }

    private static void fold(BitSet set) {
        for (char c = 'a'; c <= 'z'; c++) if (set.get(c) || set.get(Character.toUpperCase(c))) {
            set.set(c); set.set(Character.toUpperCase(c));
        }
    }

    private static String expression(BitSet set) {
        if (set.isEmpty()) return "[^\\x{0}-\\x{10ffff}]";
        StringBuilder out = new StringBuilder("[");
        for (int start = set.nextSetBit(0); start >= 0;) {
            int end = set.nextClearBit(start);
            out.append(hex(start));
            if (end > start + 1) out.append('-').append(hex(end - 1));
            start = set.nextSetBit(end);
        }
        return out.append(']').toString();
    }
}
