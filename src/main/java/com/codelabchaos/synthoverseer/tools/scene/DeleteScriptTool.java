package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.scene.ScriptCatalog;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

/**
 * {@code delete_script} — remove a saved script from the catalog (and its file on disk).
 */
public final class DeleteScriptTool implements Tool {

    public static final String NAME = "delete_script";

    private static final String DESCRIPTION =
            "Delete a saved scene script by name. Use when a script is obsolete or was a mistake. "
                    + "This removes it permanently from your catalog.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"name\":{\"type\":\"string\",\"description\":\"The script name to delete (see list_scripts).\"}},"
                    + "\"required\":[\"name\"]}";

    private final ScriptCatalog catalog;

    public DeleteScriptTool(@Nonnull ScriptCatalog catalog) {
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
        if (name == null) return SceneToolSupport.error("missing 'name'");
        boolean removed = catalog.delete(name);
        if (!removed) {
            return SceneToolSupport.error("no script named '" + name + "' to delete");
        }
        return "{\"ok\":true,\"name\":\"" + Json.escape(name) + "\",\"deleted\":true}";
    }
}
