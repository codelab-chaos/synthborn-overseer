package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.lua.LuaSandbox;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.scene.OverseerScript;
import com.codelabchaos.synthoverseer.scene.ScriptCatalog;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

/**
 * Compile-only preflight for Overseer-authored Lua. This catches syntax errors before saving or
 * running and verifies the sandbox can bind the advertised host API names. It intentionally does
 * not execute the script, so it cannot prove world coordinates, block ids, or prefab ids are valid.
 */
public final class CheckScriptTool implements Tool {

    public static final String NAME = "check_script";

    private static final String DESCRIPTION =
            "Preflight a Lua script without executing it. Provide inline 'lua' or a saved script "
                    + "'name'. Returns ok=true if the source compiles in the same sandbox used by "
                    + "run_script/save_script. This catches syntax errors early; it does not execute "
                    + "world calls, so semantic failures like bad block ids still surface at run time.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"name\":{\"type\":\"string\",\"description\":\"Saved script name to check.\"},"
                    + "\"lua\":{\"type\":\"string\",\"description\":\"Inline Lua source to check.\"}"
                    + "},\"required\":[]}";

    private final ScriptCatalog catalog;

    public CheckScriptTool(@Nonnull ScriptCatalog catalog) {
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
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String name = SceneToolSupport.str(args, "name");
        String lua = SceneToolSupport.luaBody(args, "lua");
        String chunkName;
        String source;

        if (lua != null) {
            chunkName = name == null ? "inline-check" : name;
            source = lua;
        } else if (name != null) {
            OverseerScript script = catalog.get(name);
            if (script == null) return SceneToolSupport.error("no script named '" + name + "'");
            chunkName = script.name();
            source = script.luaSource();
        } else {
            return SceneToolSupport.error("provide either 'lua' or 'name'");
        }

        try {
            new LuaSandbox(message -> { }).check(chunkName, source);
        } catch (LuaSandbox.SyntaxException syntax) {
            return "{\"ok\":false,\"script\":\"" + Json.escape(chunkName)
                    + "\",\"phase\":\"compile\",\"error\":\"" + Json.escape(syntax.getMessage()) + "\"}";
        }
        return "{\"ok\":true,\"script\":\"" + Json.escape(chunkName)
                + "\",\"phase\":\"compile\",\"note\":\"syntax ok; runtime world/API errors require run_script\"}";
    }
}
