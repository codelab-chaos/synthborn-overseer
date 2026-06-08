package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.scene.OverseerScript;
import com.codelabchaos.synthoverseer.scene.ScriptCatalog;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

/**
 * {@code read_script} — fetch one script's full source + metadata so the Overseer can review or
 * edit it (then call {@code save_script} to write the revised version back).
 */
public final class ReadScriptTool implements Tool {

    public static final String NAME = "read_script";

    private static final String DESCRIPTION =
            "Read one saved scene script's full Lua source and metadata (name, description, "
                    + "params). Use before editing: read it, change the lua, then save_script to "
                    + "update it.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"name\":{\"type\":\"string\",\"description\":\"The script name (see list_scripts).\"}},"
                    + "\"required\":[\"name\"]}";

    private final ScriptCatalog catalog;

    public ReadScriptTool(@Nonnull ScriptCatalog catalog) {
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
        if (name == null) return SceneToolSupport.error("missing 'name'");
        OverseerScript script = catalog.get(name);
        if (script == null) {
            return SceneToolSupport.error("no script named '" + name + "' (see list_scripts)");
        }
        return "{\"ok\":true,\"script\":" + SceneToolSupport.fullJson(script) + "}";
    }
}
