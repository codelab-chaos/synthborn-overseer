package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.scene.LuaApiCatalog;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

/**
 * {@code lua_api} — the Overseer's live Lua SDK reference. Returns exactly which host functions
 * (with signatures + examples), standard libraries, blocked globals, and runtime limits are
 * available to scripts authored via {@code save_script} / {@code run_script}. Backed by
 * {@link LuaApiCatalog} (single source of truth, drift-tested against the real bindings).
 */
public final class LuaApiTool implements Tool {

    public static final String NAME = "lua_api";

    private static final String DESCRIPTION =
            "Get the exact Lua API available to your scene scripts: host functions with signatures "
                    + "and examples, the standard libraries you can use, what's blocked, and the "
                    + "runtime limits. Call this before authoring a script with save_script/run_script "
                    + "so you only use functions that actually exist.";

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
        StringBuilder sb = new StringBuilder("{\"ok\":true,\"functions\":[");
        List<LuaApiCatalog.Function> fns = LuaApiCatalog.FUNCTIONS;
        for (int i = 0; i < fns.size(); i++) {
            LuaApiCatalog.Function f = fns.get(i);
            if (i > 0) sb.append(",");
            sb.append("{\"name\":\"").append(Json.escape(f.name()))
                    .append("\",\"signature\":\"").append(Json.escape(f.signature()))
                    .append("\",\"summary\":\"").append(Json.escape(f.summary()))
                    .append("\",\"example\":\"").append(Json.escape(f.example())).append("\"}");
        }
        sb.append("],\"libraries\":").append(jsonStrings(LuaApiCatalog.LIBRARIES));
        sb.append(",\"blocked\":").append(jsonStrings(LuaApiCatalog.BLOCKED));
        sb.append(",\"limits\":\"").append(Json.escape(LuaApiCatalog.LIMITS)).append("\"}");
        return sb.toString();
    }

    @Nonnull
    private static String jsonStrings(@Nonnull List<String> values) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(Json.escape(values.get(i))).append("\"");
        }
        return sb.append("]").toString();
    }
}
