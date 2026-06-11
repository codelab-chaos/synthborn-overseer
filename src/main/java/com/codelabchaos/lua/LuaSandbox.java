package com.codelabchaos.lua;

import org.luaj.vm2.Globals;
import org.luaj.vm2.LoadState;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.BaseLib;
import org.luaj.vm2.lib.Bit32Lib;
import org.luaj.vm2.lib.DebugLib;
import org.luaj.vm2.lib.MathLib;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.PackageLib;
import org.luaj.vm2.lib.StringLib;
import org.luaj.vm2.lib.TableLib;
import org.luaj.vm2.lib.VarArgFunction;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A portable, sandboxed LuaJ runner. Depends only on LuaJ ({@code org.luaj:luaj-jse}) and
 * {@link LuaHost} — no host-application types — so the whole {@code com.codelabchaos.lua}
 * package can be lifted into another plugin by copying it and adding the LuaJ dependency.
 *
 * <h2>Threading</h2>
 * {@link #run} executes synchronously on the <em>calling</em> thread, expected to be a dedicated
 * per-script daemon thread — never a shared/event thread. The program runs top-to-bottom;
 * {@code wait(ms)} is a sliced sleep on that thread. All side effects go through {@link LuaHost}.
 *
 * <h2>Sandbox</h2>
 * Globals are assembled by hand from {@code base/package/table/string/math/bit32} only — never
 * {@code JsePlatform.standardGlobals()} (which exposes {@code luajava} = arbitrary Java
 * reflection). {@code PackageLib} is required: the other stdlibs register themselves into
 * {@code package.loaded} at load time, so omitting it throws "attempt to index ? (a nil value)".
 * Code-loading / filesystem / process entries (and {@code package}/{@code require} themselves)
 * are nil'd out after load. A {@link DebugLib#onInstruction} override aborts on instruction
 * budget, wall-clock deadline, or cancel — the only way to stop a pure-CPU loop. Compilation
 * errors surface as {@link SyntaxException} (the syntax gate).
 */
public final class LuaSandbox {

    /** Default wall-clock cap for a single run. */
    public static final long DEFAULT_MAX_MS = 15_000L;
    /** Default instruction budget — the infinite-loop backstop. */
    public static final long DEFAULT_MAX_INSTRUCTIONS = 20_000_000L;

    /** How many VM instructions between watchdog checks. Must be a power of two (used as a mask). */
    private static final int INSTR_PER_CHECK = 1_024;

    /** Globals removed after stdlib load: code loading, filesystem, process, module system, debug. */
    private static final String[] BANNED_GLOBALS = {
            "load", "loadfile", "dofile", "loadstring",
            "require", "package", "module",
            "os", "io", "print", "collectgarbage", "newproxy", "debug"
    };

    /** Outcome of a run. {@code ok=false} carries the Lua error / abort reason in {@code message}. */
    public record RunResult(boolean ok, @Nonnull String message) {}

    /** A script that failed to compile. Thrown by {@link #run} before any execution. */
    public static final class SyntaxException extends Exception {
        public SyntaxException(@Nonnull String message) {
            super(message);
        }
    }

    private final LuaHost host;

    public LuaSandbox(@Nonnull LuaHost host) {
        this.host = host;
    }

    /**
     * Compile and run {@code luaSource} synchronously on the calling thread.
     *
     * @param chunkName       label used in compile/runtime error messages
     * @param luaSource       the Lua program
     * @param params          globals to pre-bind (name → Integer/Double/Boolean/String/null)
     * @param cancelled       cooperative cancel flag, polled by the watchdog and {@code wait}
     * @param maxMs           wall-clock cap
     * @param maxInstructions instruction budget
     * @throws SyntaxException if the source does not compile (the syntax gate)
     */
    @Nonnull
    public RunResult run(@Nonnull String chunkName,
                         @Nonnull String luaSource,
                         @Nonnull Map<String, Object> params,
                         @Nonnull AtomicBoolean cancelled,
                         long maxMs,
                         long maxInstructions) throws SyntaxException {
        long deadlineNanos = System.nanoTime() + Math.max(1L, maxMs) * 1_000_000L;
        Globals globals = sandbox(cancelled, deadlineNanos, maxInstructions);

        for (Map.Entry<String, Object> entry : params.entrySet()) {
            globals.set(entry.getKey(), toLua(entry.getValue()));
        }

        LuaValue chunk;
        try {
            chunk = globals.load(luaSource, chunkName);
        } catch (LuaError compileError) {
            throw new SyntaxException(cleanMessage(compileError));
        }

        try {
            chunk.call();
            return new RunResult(true, "ok");
        } catch (LuaError runtimeError) {
            return new RunResult(false, cleanMessage(runtimeError));
        } catch (Throwable t) {
            return new RunResult(false, t.getClass().getSimpleName()
                    + ": " + String.valueOf(t.getMessage()));
        }
    }

    /**
     * Compile-only validation — the syntax gate, without executing. Builds the same sandbox the
     * runtime uses (so "compiles here" ⇒ "compiles at run") and attempts to load the chunk.
     *
     * @throws SyntaxException if the source does not compile
     */
    public void check(@Nonnull String chunkName, @Nonnull String luaSource) throws SyntaxException {
        Globals globals = sandbox(new AtomicBoolean(false),
                System.nanoTime() + 1_000_000_000L, DEFAULT_MAX_INSTRUCTIONS);
        try {
            globals.load(luaSource, chunkName);
        } catch (LuaError compileError) {
            throw new SyntaxException(cleanMessage(compileError));
        }
    }

    @Nonnull
    private Globals sandbox(@Nonnull AtomicBoolean cancelled, long deadlineNanos, long maxInstructions) {
        Globals globals = new Globals();
        // base + package FIRST — the stdlibs AND DebugLib register into package.loaded on load,
        // so package must exist or they throw "attempt to index ? (a nil value)".
        globals.load(new BaseLib());
        globals.load(new PackageLib());
        globals.load(new Bit32Lib());
        globals.load(new TableLib());
        globals.load(new StringLib());
        globals.load(new MathLib());
        installWatchdog(globals, cancelled, deadlineNanos, maxInstructions); // loads DebugLib; needs package
        LoadState.install(globals);
        LuaC.install(globals);

        // Strip dangerous globals ONLY after every lib has registered itself (package, debug, …).
        for (String banned : BANNED_GLOBALS) {
            globals.set(banned, LuaValue.NIL);
        }

        installHostApi(globals, cancelled, deadlineNanos);
        return globals;
    }

    private void installHostApi(@Nonnull Globals globals,
                               @Nonnull AtomicBoolean cancelled,
                               long deadlineNanos) {
        globals.set("say", new OneArgFunction() {
            @Override
            public LuaValue call(LuaValue arg) {
                host.say(arg.isnil() ? "nil" : arg.tojstring());
                return LuaValue.NIL;
            }
        });
        globals.set("wait", new OneArgFunction() {
            @Override
            public LuaValue call(LuaValue arg) {
                slicedSleep((long) arg.optdouble(0.0), cancelled, deadlineNanos);
                return LuaValue.NIL;
            }
        });
        globals.set("player", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> toLua(host.player()));
            }
        });
        globals.set("get_block", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> LuaValue.valueOf(host.getBlock(
                        args.checkint(1), args.checkint(2), args.checkint(3))));
            }
        });
        globals.set("ground_y", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> toLua(host.groundY(args.checkint(1), args.checkint(2))));
            }
        });
        globals.set("ray_scan", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> toLua(host.rayScan(
                        args.checkdouble(1), args.checkdouble(2), args.checkdouble(3),
                        args.checkdouble(4), args.checkdouble(5), args.checkdouble(6),
                        args.checkdouble(7))));
            }
        });
        globals.set("look_target", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> toLua(host.lookTarget(args.optdouble(1, 80.0D))));
            }
        });
        globals.set("marker_stack", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> toLua(host.markerStack(
                        args.checkint(1), args.checkint(2), args.checkint(3),
                        args.optjstring(4, "Build_Lightsource_Cyan"),
                        args.optint(5, 3))));
            }
        });
        globals.set("set_block", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> LuaValue.valueOf(host.setBlock(
                        args.checkint(1), args.checkint(2), args.checkint(3), args.checkjstring(4))));
            }
        });
        globals.set("temp_block", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> toLua(host.tempBlock(
                        args.checkint(1), args.checkint(2), args.checkint(3), args.checkjstring(4))));
            }
        });
        globals.set("fill_box", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> LuaValue.valueOf(host.fillBox(
                        args.checkint(1), args.checkint(2), args.checkint(3),
                        args.checkint(4), args.checkint(5), args.checkint(6),
                        args.checkjstring(7))));
            }
        });
        globals.set("place_prefab", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> toLua(host.placePrefab(
                        args.checkjstring(1), args.checkint(2), args.checkint(3), args.checkint(4))));
            }
        });
        globals.set("particle", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> LuaValue.valueOf(host.particle(
                        args.checkjstring(1), args.checkdouble(2), args.checkdouble(3), args.checkdouble(4))));
            }
        });
        globals.set("get_time", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return callHost(() -> toLua(host.getTime()));
            }
        });
    }

    @Nonnull
    private static LuaValue callHost(@Nonnull HostCall call) {
        try {
            return call.call();
        } catch (LuaError e) {
            throw e;
        } catch (Throwable t) {
            String message = t.getMessage();
            throw new LuaError(message == null || message.isBlank()
                    ? t.getClass().getSimpleName()
                    : message);
        }
    }

    @FunctionalInterface
    private interface HostCall {
        @Nonnull LuaValue call();
    }

    /**
     * Install the loop / time / cancel guard by overriding {@link DebugLib#onInstruction}, which
     * the VM calls on every instruction once a {@code DebugLib} is loaded ({@code globals.debuglib}
     * is set). This is the canonical LuaJ CPU-bound-loop guard and, unlike {@code debug.sethook},
     * doesn't depend on the Lua-level debug API. We check every {@link #INSTR_PER_CHECK}
     * instructions to keep overhead negligible. Loading sets {@code globals.debuglib} (the field
     * the VM reads), so the override keeps firing even after the {@code debug} table is later nil'd
     * by the {@code BANNED_GLOBALS} sweep. Must run while {@code package} still exists — DebugLib
     * registers into {@code package.loaded} on load.
     */
    private void installWatchdog(@Nonnull Globals globals,
                                @Nonnull AtomicBoolean cancelled,
                                long deadlineNanos,
                                long maxInstructions) {
        final long mask = INSTR_PER_CHECK - 1; // INSTR_PER_CHECK is a power of two
        globals.load(new DebugLib() {
            private long instructions = 0L;

            @Override
            public void onInstruction(int pc, Varargs v, int top) {
                if ((++instructions & mask) == 0L) {
                    if (cancelled.get()) {
                        throw new LuaError("scene cancelled");
                    }
                    if (instructions > maxInstructions) {
                        throw new LuaError("instruction budget exceeded (possible infinite loop)");
                    }
                    if (System.nanoTime() > deadlineNanos) {
                        throw new LuaError("time budget exceeded");
                    }
                }
            }
        });
    }

    /**
     * Sleep {@code ms} in ≤100ms slices, aborting promptly on cancel or deadline. Runs on the
     * calling (scene) thread so blocking here is safe. Throws {@link LuaError} on abort so it
     * unwinds the script exactly like the instruction guard does.
     */
    private static void slicedSleep(long ms, @Nonnull AtomicBoolean cancelled, long deadlineNanos) {
        if (ms <= 0) {
            return;
        }
        long endNanos = System.nanoTime() + ms * 1_000_000L;
        while (System.nanoTime() < endNanos) {
            if (cancelled.get()) {
                throw new LuaError("scene cancelled");
            }
            if (System.nanoTime() > deadlineNanos) {
                throw new LuaError("time budget exceeded");
            }
            long remainingMs = (endNanos - System.nanoTime()) / 1_000_000L;
            long nap = Math.min(100L, Math.max(1L, remainingMs));
            try {
                Thread.sleep(nap);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new LuaError("scene interrupted");
            }
        }
    }

    @Nonnull
    private static LuaValue toLua(Object value) {
        if (value == null) return LuaValue.NIL;
        if (value instanceof Number n) return LuaValue.valueOf(n.doubleValue());
        if (value instanceof Boolean b) return LuaValue.valueOf(b);
        if (value instanceof Map<?, ?> m) {
            LuaTable table = new LuaTable();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getKey() != null) table.set(String.valueOf(e.getKey()), toLua(e.getValue()));
            }
            return table;
        }
        if (value instanceof List<?> list) {
            LuaTable table = new LuaTable();
            for (int i = 0; i < list.size(); i++) {
                table.set(i + 1, toLua(list.get(i)));
            }
            return table;
        }
        return LuaValue.valueOf(String.valueOf(value));
    }

    @Nonnull
    private static String cleanMessage(@Nonnull LuaError error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? "lua error" : message;
    }
}
