package io.github.chromix.script;


import io.github.chromix.core.ModuleLog;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public final class ScriptBrowserDiagnosticsTest {
    private List<ModuleLog.Entry> recorded() {
        ModuleLog log = new ModuleLog();
        log.scriptOutput("内置自动测试", "https://test.invalid/", "selftest-plain");
        log.scriptOutput("内置自动测试", "https://test.invalid/", "{\"selftest\":\"中文😀\"}");
        log.scriptOutput("内置自动测试", "https://test.invalid/", "selftest-large " + "x".repeat(10000));
        return log.recent(ModuleLog.Source.SCRIPT);
    }
    @Test public void acceptsActualNativeOutputIncludingTruncation() {
        assertTrue(ScriptBrowserDiagnostics.validLogs(recorded()));
    }
    @Test public void missingDuplicatedAndIncorrectlySerializedLogsCannotPass() {
        List<ModuleLog.Entry> entries = recorded();
        assertFalse(ScriptBrowserDiagnostics.validLogs(entries.subList(0, 2)));
        List<ModuleLog.Entry> duplicate = new ArrayList<>(entries); duplicate.add(entries.get(0));
        assertFalse(ScriptBrowserDiagnostics.validLogs(duplicate));
        ModuleLog bad = new ModuleLog();
        bad.scriptOutput("test", "", "selftest-plain");
        bad.scriptOutput("test", "", "[object Object]");
        bad.scriptOutput("test", "", "selftest-large " + "x".repeat(10000));
        assertFalse(ScriptBrowserDiagnostics.validLogs(bad.recent(ModuleLog.Source.SCRIPT)));
    }
}
