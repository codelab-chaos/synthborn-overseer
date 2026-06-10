package com.codelabchaos.synthoverseer.scene;

import com.codelabchaos.lua.LuaSandbox;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Locks the {@link LuaApiCatalog} (the advertised "Lua SDK") to the sandbox's real bindings: every
 * function the {@code lua_api} tool advertises must actually resolve to a Lua function at run time,
 * and every name on the BLOCKED list must actually be absent. If someone adds a catalog entry
 * without binding it (or removes a binding without updating the catalog), this fails — so the SDK
 * reference the Overseer reads can't lie.
 */
class LuaApiCatalogTest {

    @Test
    void everyAdvertisedFunctionIsBound() {
        StringBuilder probe = new StringBuilder();
        for (LuaApiCatalog.Function f : LuaApiCatalog.FUNCTIONS) {
            probe.append("assert(type(").append(f.name()).append(") == 'function', '")
                    .append(f.name()).append(" advertised but not bound')\n");
        }
        LuaSandbox.RunResult r = run(probe.toString());
        assertTrue(r.ok(), () -> "catalog/binding mismatch: " + r.message());
    }

    @Test
    void everyBlockedNameIsAbsent() {
        for (String blocked : LuaApiCatalog.BLOCKED) {
            String name = blocked.split(" ")[0]; // strip parenthetical notes like "print (use say)"
            LuaSandbox.RunResult r = run("assert(" + name + " == nil, '" + name + " should be blocked')");
            assertTrue(r.ok(), () -> "'" + name + "' is reachable but listed as blocked: " + r.message());
        }
    }

    @Test
    void blockedAccessFailsAtRuntime() {
        LuaSandbox.RunResult r = run("io.open('x')");
        assertFalse(r.ok(), "io must not be callable");
    }

    private static LuaSandbox.RunResult run(String src) {
        try {
            return new LuaSandbox(msg -> { }).run("catalog-test", src, Map.of(),
                    new AtomicBoolean(false), 5_000, 5_000_000);
        } catch (LuaSandbox.SyntaxException e) {
            throw new AssertionError("probe failed to compile: " + e.getMessage(), e);
        }
    }
}
