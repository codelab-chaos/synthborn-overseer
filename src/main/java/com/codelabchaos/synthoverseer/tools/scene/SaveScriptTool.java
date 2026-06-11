package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.lua.LuaSandbox;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.scene.OverseerScript;
import com.codelabchaos.synthoverseer.scene.ScriptCatalog;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

/**
 * {@code save_script} — create or update a Lua scene script in the Overseer's catalog. Validates
 * by compiling the source first (the syntax gate): a script that doesn't compile is NOT saved and
 * the compile error is returned so the model can fix and retry. The description embeds a compact
 * authoring spec so the LLM can write valid sandboxed Lua without a separate reference fetch.
 */
public final class SaveScriptTool implements Tool {

    public static final String NAME = "save_script";

    private static final String DESCRIPTION =
            "Create or update a reusable Lua scene script (persisted to disk; run later with "
                    + "run_script). The source is compiled before saving — if it has a syntax "
                    + "error it is NOT saved and you get the error to fix.\n"
                    + "SANDBOX: standard Lua control flow + locals + the string/table/math/bit32 "
                    + "libraries. Host functions include say, wait, player, get_block, set_block, "
                    + "temp_block, fill_box, place_prefab, particle, and get_time. "
                    + "Declared params are bound as globals (param 'count' → use `count`).\n"
                    + "BLOCKED — do not use: io, os, require, package, load/loadfile/dofile, print, "
                    + "coroutine, debug.\n"
                    + "LIMITS: ~15s wall-clock and an instruction budget abort runaway/infinite "
                    + "loops; wait() is fine. Keep scripts focused. Provide `lua` as the full source.\n"
                    + "Call lua_api for the authoritative, always-current list of host functions and "
                    + "signatures before authoring. Use check_script for compile-only preflight.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"name\":{\"type\":\"string\",\"description\":\"Script name / id. Reusing an "
                    + "existing name updates it.\"},"
                    + "\"description\":{\"type\":\"string\",\"description\":\"One-line summary shown "
                    + "in list_scripts (what it does).\"},"
                    + "\"lua\":{\"type\":\"string\",\"description\":\"The full Lua source. May use "
                    + "say(), wait(ms), declared params, and the string/table/math/bit32 libs.\"},"
                    + "\"params\":{\"type\":\"array\",\"description\":\"Optional declared parameters, "
                    + "bound as globals at run time.\",\"items\":{\"type\":\"object\",\"properties\":{"
                    + "\"name\":{\"type\":\"string\"},\"type\":{\"type\":\"string\","
                    + "\"enum\":[\"int\",\"number\",\"string\",\"boolean\"]},"
                    + "\"default\":{\"description\":\"Default value used when not overridden.\"}},"
                    + "\"required\":[\"name\"]}}},"
                    + "\"required\":[\"name\",\"description\",\"lua\"]}";

    private final ScriptCatalog catalog;

    public SaveScriptTool(@Nonnull ScriptCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return SceneToolSupport.luaEnabled(config, NAME);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String name = SceneToolSupport.str(args, "name");
        String description = SceneToolSupport.str(args, "description");
        String lua = SceneToolSupport.luaBody(args, "lua");
        if (name == null) return SceneToolSupport.error("missing 'name'");
        if (description == null) return SceneToolSupport.error("missing 'description'");
        if (lua == null) return SceneToolSupport.error("missing 'lua' body");

        // Syntax gate: compile before saving. Don't persist a script that won't run.
        try {
            new LuaSandbox(message -> { }).check(name, lua);
        } catch (LuaSandbox.SyntaxException syntax) {
            return SceneToolSupport.error("script did not compile (not saved): " + syntax.getMessage());
        }

        boolean existed = catalog.get(name) != null;
        List<OverseerScript.Param> params = SceneToolSupport.parseParams(args);
        OverseerScript script = new OverseerScript(name, description, 1, List.copyOf(params), lua);
        catalog.save(script);

        return "{\"ok\":true,\"name\":\"" + com.codelabchaos.synthoverseer.llm.Json.escape(name)
                + "\",\"action\":\"" + (existed ? "updated" : "created") + "\"}";
    }
}
