package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.scene.ScriptTickScheduler;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

/** Stop one or all active managed {@code on_tick(event)} subscriptions. */
public final class StopTickScriptTool implements Tool {

    public static final String NAME = "stop_tick_script";

    private static final String DESCRIPTION =
            "Stop an active managed Lua on_tick subscription by id, or stop all active tick scripts.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"id\":{\"type\":\"string\",\"description\":\"Subscription id from start/list.\"},"
                    + "\"all\":{\"type\":\"boolean\",\"description\":\"When true, stop all active tick scripts.\"}}}";

    private final ScriptTickScheduler scheduler;

    public StopTickScriptTool(@Nonnull ScriptTickScheduler scheduler) {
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
        if (Boolean.TRUE.equals(args.get("all"))) {
            int count = scheduler.stopAll();
            return "{\"ok\":true,\"stopped\":" + count + "}";
        }
        String id = SceneToolSupport.str(args, "id");
        if (id == null) {
            return SceneToolSupport.error("provide id or all=true");
        }
        ScriptTickScheduler.Snapshot stopped = scheduler.stop(id);
        if (stopped == null) {
            return SceneToolSupport.error("no active tick script id '" + id + "'");
        }
        return "{\"ok\":true,\"subscription\":" + stopped.toJson() + "}";
    }
}
