package com.codelabchaos.synthoverseer.scene;

import javax.annotation.Nonnull;
import java.util.List;

/**
 * The authored "Lua SDK" surface — the single source of truth for <em>what the Overseer's Lua
 * scripts can call</em>. Serialised to the model by the {@code lua_api} tool and mirrored in the
 * source-owned reference at {@code src/main/resources/synthoverseer/lua-sdk-reference.md}.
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
                    "wait(500)"),
            new Function("player", "player() -> table",
                    "Return the calling player's name, uuid, integer position, exact position, yaw, and pitch. "
                            + "Requires an in-game player context.",
                    "local p = player(); say(p.name .. ' at ' .. p.x .. ',' .. p.y .. ',' .. p.z)"),
            new Function("get_block", "get_block(x, y, z) -> block_id",
                    "Read one voxel. Returns a Hytale block id/display key, 'EMPTY', or 'UNLOADED'.",
                    "say('underfoot=' .. get_block(p.x, p.y - 1, p.z))"),
            new Function("set_block", "set_block(x, y, z, block_id) -> boolean",
                    "Place one block by Hytale block id. Journaled for later placement listing/removal.",
                    "set_block(p.x + 1, p.y, p.z, 'Rock_Stone')"),
            new Function("fill_box", "fill_box(x1, y1, z1, x2, y2, z2, block_id) -> count",
                    "Fill an axis-aligned box with one block id. Capped at 512 voxels and journaled.",
                    "local n = fill_box(p.x, p.y, p.z, p.x + 2, p.y, p.z + 2, 'Rock_Stone')"),
            new Function("place_prefab", "place_prefab(prefab_id, x, y, z) -> table",
                    "Place an asset or server prefab at an exact origin using Hytale's BlockSelection.place. "
                            + "Requires an in-game player context and journals the placement when possible.",
                    "local r = place_prefab('Trees/Wisteria/Stage_1/Wisteria_Stage1_001', p.x + 4, p.y, p.z)"),
            new Function("particle", "particle(particle_id, x, y, z) -> boolean",
                    "Emit a small particle marker visible to the calling player.",
                    "particle('Blue_Beam', p.x, p.y + 2, p.z)"),
            new Function("get_time", "get_time() -> table",
                    "Read structured world time: hour, day_progress, moon_phase, sunlight_factor, date_time.",
                    "local t = get_time(); say('hour=' .. t.hour)")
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
