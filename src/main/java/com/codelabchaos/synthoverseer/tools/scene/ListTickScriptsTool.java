package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.scene.ScriptTickScheduler;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

/** List active managed {@code on_tick(event)} subscriptions. */
public final class ListTickScriptsTool implements Tool {

    public static final String NAME = "list_tick_scripts";

    private static final String DESCRIPTION =
            "List active managed Lua on_tick subscriptions started by start_tick_script.";

    private static final String SCHEMA = "{\"type\":\"object\",\"properties\":{}}";

    private final ScriptTickScheduler scheduler;

    public ListTickScriptsTool(@Nonnull ScriptTickScheduler scheduler) {
        this.scheduler = scheduler;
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
        List<ScriptTickScheduler.Snapshot> subscriptions = scheduler.list();
        StringBuilder sb = new StringBuilder("{\"ok\":true,\"subscriptions\":[");
        for (int i = 0; i < subscriptions.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(subscriptions.get(i).toJson());
        }
        return sb.append("]}").toString();
    }
}
