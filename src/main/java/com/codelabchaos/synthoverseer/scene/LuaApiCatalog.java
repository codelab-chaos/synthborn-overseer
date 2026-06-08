package com.codelabchaos.synthoverseer.scene;

import javax.annotation.Nonnull;
import java.util.List;

/**
 * The authored "Lua SDK" surface — the single source of truth for <em>what the Overseer's Lua
 * scripts can call</em>. Serialised to the model by the {@code lua_api} tool and mirrored in
 * {@code overseer-docs/lua-dsl-reference.md} §2.
 *
 * <p>Every {@link Function} listed here MUST actually be bound in the sandbox
 * ({@link com.codelabchaos.lua.LuaSandbox}). {@code LuaApiCatalogTest} compiles + runs a probe
 * that asserts each name resolves to a Lua function, so this catalog can't silently drift from the
 * real bindings. <b>When you add a host verb: add the binding AND an entry here</b> (and a
 * smoke-test case) — that's what keeps the SDK reference honest.
 */
public final class LuaApiCatalog {

    private LuaApiCatalog() {}

    /** One callable exposed to scripts. */
    public record Function(@Nonnull String name, @Nonnull String signature,
                           @Nonnull String summary, @Nonnull String example) {}

    /** Host functions scripts may call. Grows as world verbs come online. */
    public static final List<Function> FUNCTIONS = List.of(
            new Function("say", "say(text)",
                    "Emit one line of output (player chat for /os-script; returned to you for run_script).",
                    "say('hello ' .. name)"),
            new Function("wait", "wait(ms)",
                    "Pause the script for ms milliseconds. Does NOT consume the instruction budget, "
                            + "so long pauses are fine; tight infinite loops are not.",
                    "wait(500)")
    );

    /** Standard Lua libraries available in the sandbox. */
    public static final List<String> LIBRARIES = List.of(
            "string", "table", "math", "bit32",
            "base (pairs, ipairs, tostring, tonumber, type, select, pcall, error, assert, setmetatable)");

    /** Removed for safety — using these is a runtime error. */
    public static final List<String> BLOCKED = List.of(
            "io", "os", "require", "package", "load", "loadfile", "dofile",
            "print (use say)", "coroutine", "debug", "collectgarbage", "luajava");

    /** One-line description of the runtime caps. */
    public static final String LIMITS =
            "~15s wall-clock and a 20,000,000-instruction budget abort runaway/infinite loops "
                    + "(while-true is caught); runs are cancellable; declared params bind as globals.";
}
