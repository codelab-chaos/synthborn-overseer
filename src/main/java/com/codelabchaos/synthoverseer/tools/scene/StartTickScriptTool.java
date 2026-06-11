package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.scene.OverseerScript;
import com.codelabchaos.synthoverseer.scene.ScriptCatalog;
import com.codelabchaos.synthoverseer.scene.ScriptTickScheduler;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.LinkedHashMap;
import java.util.Map;

/** Start a managed saved Lua script that defines {@code on_tick(event)}. */
public final class StartTickScriptTool implements Tool {

    public static final String NAME = "start_tick_script";

    private static final String DESCRIPTION =
            "Start a managed tick subscription for a saved Lua script. The script must define "
                    + "function on_tick(event). Each callback is a fresh bounded sandbox run; "
                    + "no overlapping callbacks; errors stop the subscription. Use this instead "
                    + "of long-running Lua loops for gaze-relative effects or periodic reactions.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"name\":{\"type\":\"string\",\"description\":\"Saved script name.\"},"
                    + "\"params\":{\"type\":\"object\",\"description\":\"Optional named param overrides.\"},"
                    + "\"interval_ticks\":{\"type\":\"integer\",\"description\":\"Run every N ticks; default 20, min 1.\"},"
                    + "\"max_ticks\":{\"type\":\"integer\",\"description\":\"Auto-stop after this event.tick; default 200.\"}},"
                    + "\"required\":[\"name\"]}";

    private final ScriptCatalog catalog;
    private final ScriptTickScheduler scheduler;

    public StartTickScriptTool(@Nonnull ScriptCatalog catalog, @Nonnull ScriptTickScheduler scheduler) {
        this.catalog = catalog;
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
        String name = SceneToolSupport.str(args, "name");
        if (name == null) {
            return SceneToolSupport.error("name is required");
        }
        OverseerScript script = catalog.get(name);
        if (script == null) {
            return SceneToolSupport.error("no script named '" + name + "' (see list_scripts)");
        }
        Map<String, Object> params = new LinkedHashMap<>();
        if (args.get("params") instanceof Map<?, ?> overrides) {
            for (Map.Entry<?, ?> e : overrides.entrySet()) {
                if (e.getKey() != null) {
                    params.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
        }
        int intervalTicks = intArg(args, "interval_ticks", 20);
        int maxTicks = intArg(args, "max_ticks", 200);
        ScriptTickScheduler.Snapshot snapshot =
                scheduler.start(context, script, params, intervalTicks, maxTicks);
        return "{\"ok\":true,\"subscription\":" + snapshot.toJson() + "}";
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException ignored) {
                // fallback
            }
        }
        return fallback;
    }
}
