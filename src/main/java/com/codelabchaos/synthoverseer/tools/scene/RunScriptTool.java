package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.lua.LuaHost;
import com.codelabchaos.lua.LuaSandbox;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.scene.HytaleLuaHost;
import com.codelabchaos.synthoverseer.scene.OverseerScript;
import com.codelabchaos.synthoverseer.scene.ScriptCatalog;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;

import javax.annotation.Nonnull;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@code run_script} — execute a saved script by name (with optional param overrides) or run
 * inline Lua. Runs on a dedicated daemon scene thread, joins under the wall-clock cap, and
 * returns the script's {@code say()} output plus final status so the model can report back.
 */
public final class RunScriptTool implements Tool {

    public static final String NAME = "run_script";

    /** Max say() output returned to the model (keeps the tool reply bounded). */
    private static final int MAX_OUTPUT_LINES = 40;
    private static final int MAX_OUTPUT_LINE_CHARS = 1_000;
    private static final int MAX_OUTPUT_TOTAL_CHARS = 6_000;

    private static final String DESCRIPTION =
            "Run a saved scene script by name (optionally overriding its params), OR run inline "
                    + "Lua via the 'lua' arg for a quick test. Returns the script's say() output "
                    + "and final status. Host API includes say, wait, player, get_block, "
                    + "look_target, set_block, temp_block, fill_box, place_prefab, particle, and get_time; call lua_api "
                    + "for signatures/examples. For recurring behavior define on_tick(event) "
                    + "and use start_tick_script. Long/infinite loops are aborted by the time + "
                    + "instruction caps.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"name\":{\"type\":\"string\",\"description\":\"Name of a saved script to run "
                    + "(see list_scripts). Omit if providing 'lua'.\"},"
                    + "\"lua\":{\"type\":\"string\",\"description\":\"Inline Lua source to run "
                    + "directly without saving. Use instead of 'name' for a one-off test.\"},"
                    + "\"params\":{\"type\":\"object\",\"description\":\"Optional param overrides for "
                    + "a named script, e.g. {\\\"count\\\":5}. Values bind as globals.\"}}}";

    private final ScriptCatalog catalog;
    private final PlacementJournal journal;

    public RunScriptTool(@Nonnull ScriptCatalog catalog, @Nonnull PlacementJournal journal) {
        this.catalog = catalog;
        this.journal = journal;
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
        String inlineLua = SceneToolSupport.luaBody(args, "lua");

        String chunkName;
        String source;
        Map<String, Object> params = new LinkedHashMap<>();

        if (name != null) {
            OverseerScript script = catalog.get(name);
            if (script == null) {
                return SceneToolSupport.error("no script named '" + name + "' (see list_scripts)");
            }
            chunkName = script.name();
            source = script.luaSource();
            for (OverseerScript.Param p : script.params()) {
                params.put(p.name(), p.defaultValue());
            }
            if (args.get("params") instanceof Map<?, ?> overrides) {
                for (Map.Entry<?, ?> e : overrides.entrySet()) {
                    params.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
        } else if (inlineLua != null) {
            chunkName = "inline";
            source = inlineLua;
        } else {
            return SceneToolSupport.error("provide either 'name' (a saved script) or 'lua' (inline source)");
        }

        List<String> out = Collections.synchronizedList(new java.util.ArrayList<>());
        LuaHost host = new HytaleLuaHost(context, journal, line -> {
            if (out.size() >= MAX_OUTPUT_LINES) return;
            int used = 0;
            synchronized (out) {
                for (String existing : out) used += existing.length();
                if (used >= MAX_OUTPUT_TOTAL_CHARS) return;
                out.add(truncate(line, Math.min(MAX_OUTPUT_LINE_CHARS, MAX_OUTPUT_TOTAL_CHARS - used)));
            }
        });
        LuaSandbox engine = new LuaSandbox(host);
        AtomicBoolean cancelled = new AtomicBoolean(false);

        final LuaSandbox.RunResult[] result = new LuaSandbox.RunResult[1];
        final Throwable[] failure = new Throwable[1];
        Thread thread = new Thread(() -> {
            try {
                result[0] = engine.run(chunkName, source, params, cancelled,
                        LuaSandbox.DEFAULT_MAX_MS, LuaSandbox.DEFAULT_MAX_INSTRUCTIONS);
            } catch (Throwable t) {
                failure[0] = t;
            }
        }, "Overseer-Scene-" + chunkName);
        thread.setDaemon(true);
        thread.start();
        thread.join(LuaSandbox.DEFAULT_MAX_MS + 2_000L);

        if (thread.isAlive()) {
            cancelled.set(true);
            thread.join(1_000L);
            return resultJson(chunkName, false, "scene exceeded time budget and was cancelled", out);
        }
        if (failure[0] instanceof LuaSandbox.SyntaxException syntax) {
            return SceneToolSupport.error("script did not compile: " + syntax.getMessage());
        }
        if (failure[0] != null) {
            return resultJson(chunkName, false,
                    failure[0].getClass().getSimpleName() + ": " + failure[0].getMessage(), out);
        }
        LuaSandbox.RunResult r = result[0];
        return resultJson(chunkName, r.ok(), r.message(), out);
    }

    @Nonnull
    private static String resultJson(@Nonnull String chunkName, boolean ok, @Nonnull String message,
                                     @Nonnull List<String> out) {
        StringBuilder sb = new StringBuilder("{\"ok\":").append(ok)
                .append(",\"script\":\"").append(Json.escape(chunkName))
                .append("\",\"message\":\"").append(Json.escape(message))
                .append("\",\"output\":[");
        int n;
        boolean truncated;
        synchronized (out) {
            n = Math.min(out.size(), MAX_OUTPUT_LINES);
            truncated = out.size() > MAX_OUTPUT_LINES;
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append(",");
                sb.append("\"").append(Json.escape(out.get(i))).append("\"");
            }
        }
        sb.append("]");
        if (truncated) sb.append(",\"output_truncated\":true");
        return sb.append("}").toString();
    }

    @Nonnull
    private static String truncate(@Nonnull String text, int maxChars) {
        if (text.length() <= maxChars) return text;
        if (maxChars <= 24) return text.substring(0, Math.max(0, maxChars));
        return text.substring(0, maxChars - 24) + "... [truncated]";
    }
}
