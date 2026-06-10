package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.scene.OverseerScript;
import com.codelabchaos.synthoverseer.scene.ScriptCatalog;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

/**
 * {@code list_scripts} — browse the Overseer's reusable Lua scene scripts (name + description +
 * params). The catalog-first move: check what already exists before authoring a new one.
 */
public final class ListScriptsTool implements Tool {

    public static final String NAME = "list_scripts";

    private static final String DESCRIPTION =
            "List your saved Lua scene scripts with their descriptions and parameters. Call this "
                    + "to see what's already reusable before writing a new one. Pair with "
                    + "read_script to see a script's full source, run_script to execute it.";

    private final ScriptCatalog catalog;

    public ListScriptsTool(@Nonnull ScriptCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return "{}"; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return SceneToolSupport.luaEnabled(config, NAME);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        List<OverseerScript> scripts = catalog.all();
        StringBuilder sb = new StringBuilder("{\"ok\":true,\"count\":")
                .append(scripts.size()).append(",\"scripts\":[");
        for (int i = 0; i < scripts.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(SceneToolSupport.summaryJson(scripts.get(i)));
        }
        return sb.append("]}").toString();
    }
}
