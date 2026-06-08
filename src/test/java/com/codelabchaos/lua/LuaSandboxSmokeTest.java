package com.codelabchaos.lua;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Smoke test for the isolated Lua sandbox ({@link LuaSandbox}) — the deterministic, server-free
 * mirror of the in-game {@code /os-script} checks. Covers the five things the feature must get
 * right: basic output + control flow, param binding, the stdlib actually loading (the
 * {@code PackageLib} regression), the infinite-loop guard, the sandbox blocking host escapes,
 * and the syntax gate. Runs in {@code ./gradlew test}; no Hytale server required.
 */
class LuaSandboxSmokeTest {

    /** Result of a run plus everything {@code say()} emitted and any compile error. */
    private record Outcome(boolean ok, String message, List<String> out,
                           LuaSandbox.SyntaxException syntax) {}

    private static Outcome run(String src, Map<String, Object> params, long maxMs, long maxInstr) {
        List<String> out = new ArrayList<>();
        LuaHost host = out::add;
        LuaSandbox engine = new LuaSandbox(host);
        try {
            LuaSandbox.RunResult r = engine.run("test", src, params,
                    new AtomicBoolean(false), maxMs, maxInstr);
            return new Outcome(r.ok(), r.message(), out, null);
        } catch (LuaSandbox.SyntaxException e) {
            return new Outcome(false, e.getMessage(), out, e);
        }
    }

    private static Outcome run(String src) {
        return run(src, Map.of(), LuaSandbox.DEFAULT_MAX_MS, LuaSandbox.DEFAULT_MAX_INSTRUCTIONS);
    }

    @Test
    void basicSayAndControlFlow() {
        Outcome o = run("say('hi'); for i = 1, 3 do say(i) end");
        assertTrue(o.ok(), () -> "expected ok, got: " + o.message());
        assertEquals(List.of("hi", "1", "2", "3"), o.out());
    }

    @Test
    void paramsBindAsGlobals() {
        Outcome o = run("for i = 1, times do say('tick ' .. i) end",
                Map.of("times", 2), LuaSandbox.DEFAULT_MAX_MS, LuaSandbox.DEFAULT_MAX_INSTRUCTIONS);
        assertTrue(o.ok(), () -> "expected ok, got: " + o.message());
        assertEquals(List.of("tick 1", "tick 2"), o.out());
    }

    @Test
    void stdlibLoads() {
        // Regression lock: without PackageLib these stdlibs fail to load with
        // "attempt to index ? (a nil value)" and nothing runs.
        Outcome o = run("say(string.upper('ab')); say(string.rep('x', 3)); say(#({10, 20, 30}))");
        assertTrue(o.ok(), () -> "expected ok, got: " + o.message());
        assertEquals(List.of("AB", "xxx", "3"), o.out());
    }

    @Test
    void infiniteLoopHitsInstructionBudget() {
        Outcome o = run("while true do end", Map.of(), 5_000, 200_000);
        assertFalse(o.ok(), "infinite loop must not report ok");
        assertTrue(o.message().toLowerCase().contains("instruction budget"),
                () -> "expected instruction-budget abort, got: " + o.message());
    }

    @Test
    void sandboxBlocksIo() {
        Outcome o = run("say(io.open('x'))");
        assertFalse(o.ok(), "io access must fail");
        assertTrue(o.message().toLowerCase().contains("nil"),
                () -> "expected nil-index error (io removed), got: " + o.message());
        assertNull(o.syntax(), "this is a runtime error, not a compile error");
    }

    @Test
    void syntaxErrorIsGated() {
        Outcome o = run("for i = 1 do");
        assertNotNull(o.syntax(), "malformed source must throw SyntaxException");
        assertTrue(o.out().isEmpty(), "a non-compiling script must not run");
    }

    @Test
    void waitActuallySleeps() {
        long startNanos = System.nanoTime();
        Outcome o = run("wait(60); say('done')");
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        assertTrue(o.ok(), () -> "expected ok, got: " + o.message());
        assertEquals(List.of("done"), o.out());
        assertTrue(elapsedMs >= 40L, () -> "wait(60) returned too fast: " + elapsedMs + "ms");
    }
}
