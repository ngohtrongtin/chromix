package io.github.chromix.script;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ScriptUrlPatternTest {
    @Test public void portableSyntaxPreservesJavaScriptMeaning() {
        for (String[] sample : new String[][]{
                {"/ab|cd/", "xxCDxx", "yes"}, {"/^ab$/", "AB", "yes"}, {"/^ab$/", "AB\n", "no"},
                {"/^[a-z]+$/", "AZ", "yes"}, {"/^[^a-z]+$/", "AZ", "no"},
                {"/^[A-z]+$/", "[_]", "yes"}, {"/^[a-]+$/", "A-", "yes"},
                {"/^[a&&b]+$/", "A&B", "yes"}, {"/^[[a]+$/", "[A", "yes"},
                {"/^\\x61\\u0042$/", "Ab", "yes"}, {"/^\\d+$/", "42", "yes"}, {"/^\\d+$/", "٤٢", "no"},
                {"/^\\w+$/", "abc_42", "yes"}, {"/^\\w+$/", "é", "no"},
                {"/^\\s$/", "\ufeff", "yes"}, {"/^\\s$/", "\u0085", "no"},
                {"/^.$/", "\u0085", "yes"}, {"/^.$/", "\u2028", "no"},
                {"/\\bcat\\b/", "éCAT!", "yes"}, {"/\\bcat\\b/", "cats", "no"},
                {"/c\\Bat/", "cat", "yes"}, {"/^(ab|cd){2,3}?$/", "ABcd", "yes"},
                {"/^k$/", "K", "no"}, {"/^s$/", "ſ", "no"},
                {"/[]/", "a", "no"}, {"/^[^]$/", "\n", "yes"}, {"//", "anything", "yes"}}) {
            ScriptUrlPattern compiled = new ScriptUrlPattern(sample[0]);
            assertEquals(sample[0] + " : " + sample[1], sample[2].equals("yes"), compiled.matches(sample[1]));
            assertNotNull(compiled.program());
        }
    }

    @Test(timeout = 3000) public void nestedRepetitionDoesNotBacktrackExponentially() {
        assertFalse(new ScriptUrlPattern("/^(a+)+$/").matches("a".repeat(20000) + "!"));
        assertFalse(new ScriptUrlPattern("/^(a|aa)*b$/").matches("a".repeat(20000)));
    }

    @Test public void rejectsForeignSyntaxInsteadOfChangingItsMeaning() {
        for (String rule : new String[]{"/\\Qabc\\E/", "/\\A/", "/\\p{L}/", "/\\8/", "/\\u006/", "/\\xZZ/",
                "/(?i:a)/", "/a*+/", "/[z-a]/", "/[a-\\d]/", "/a{,3}/", "/\\u00e9/"}) {
            assertThrows(rule, IllegalArgumentException.class, () -> new ScriptUrlPattern(rule));
        }
        assertThrows(IllegalArgumentException.class, () -> new ScriptUrlPattern("/" + "a".repeat(4095) + "/"));
        assertThrows(IllegalArgumentException.class, () -> new ScriptUrlPattern("/" + "(".repeat(33) + "a" + ")".repeat(33) + "/"));
    }
}
