package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.lua.LuaSandbox;
import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.scene.HytaleLuaHost;
import com.codelabchaos.synthoverseer.scene.OverseerScript;
import com.codelabchaos.synthoverseer.scene.ScriptCatalog;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.awt.Color;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code /os-script} — no-LLM proving ground for the LuaJ Scene DSL (see
 * {@code overseer-docs/dsl-research.md} §12.6). Lets a dev verify the sandbox, syntax gating, and
 * thread-per-scene runtime from in-game chat before the {@code run_scene}/{@code save_scene} LLM
 * tools wrap the identical engine + catalog.
 *
 * <ul>
 *   <li>{@code /os-script eval <lua…>} — run inline Lua (fastest smoke test, no file)</li>
 *   <li>{@code /os-script run <name> [k=v…]} — run a catalog script with optional param overrides</li>
 *   <li>{@code /os-script list} — list catalog scripts + descriptions</li>
 *   <li>{@code /os-script reload} — re-scan the scripts folder from disk</li>
 * </ul>
 *
 * <p>Each run spawns a dedicated daemon scene thread; {@code say} hops back to the world thread
 * via {@code world.execute} before touching chat (mirrors {@code OsCommand}'s async-completion
 * pattern).
 */
public final class OsScriptCommand extends AbstractWorldCommand {

    public static final String NAME = "os-script";

    private static final Logger LOG = Logger.getLogger(OsScriptCommand.class.getName());

    private static final Color SCENE_COLOR = new Color(0x9AD6B8);

    private final SynthOverseerPlugin plugin;

    public OsScriptCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Run / list Overseer Lua scene scripts (no LLM)");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!plugin.config().isLuaScriptEnabled()) {
            context.sendMessage(Message.raw(
                    "[/os-script] Lua scripting is disabled (set overseer.luascript.enabled=true).")
                    .color(Color.YELLOW));
            return;
        }
        String[] args = commandArgs(context);
        if (args.length == 0) {
            sendUsage(context);
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "list" -> doList(context);
            case "reload" -> doReload(context);
            case "run" -> doRun(context, world, store, args);
            case "eval" -> doEval(context, world, store, args);
            default -> sendUsage(context);
        }
    }

    private void doList(@Nonnull CommandContext context) {
        List<OverseerScript> scripts = plugin.scriptCatalog().all();
        if (scripts.isEmpty()) {
            context.sendMessage(Message.raw("[/os-script] no scripts in "
                    + plugin.scriptCatalog().dir()).color(Color.YELLOW));
            return;
        }
        context.sendMessage(Message.raw("=== Overseer scripts (" + scripts.size() + ") ===")
                .color(Color.CYAN));
        for (OverseerScript s : scripts) {
            String params = s.params().isEmpty() ? "" : " " + paramSignature(s);
            context.sendMessage(Message.raw("  " + s.name() + params + " — " + s.description())
                    .color(Color.WHITE));
        }
    }

    private void doReload(@Nonnull CommandContext context) {
        plugin.scriptCatalog().reload();
        context.sendMessage(Message.raw("[/os-script] reloaded — "
                + plugin.scriptCatalog().all().size() + " script(s).").color(Color.GREEN));
    }

    private void doRun(@Nonnull CommandContext context, @Nonnull World world,
                       @Nonnull Store<EntityStore> store, @Nonnull String[] args) {
        if (args.length < 2) {
            context.sendMessage(Message.raw("Usage: /os-script run <name> [key=value …]")
                    .color(Color.YELLOW));
            return;
        }
        String name = args[1];
        OverseerScript script = plugin.scriptCatalog().get(name);
        if (script == null) {
            context.sendMessage(Message.raw("[/os-script] no script named '" + name
                    + "'. Try /os-script list.").color(Color.RED));
            return;
        }
        Map<String, Object> params = resolveParams(script, args, 2);
        launch(context, world, store, script.name(), script.luaSource(), params);
    }

    private void doEval(@Nonnull CommandContext context, @Nonnull World world,
                        @Nonnull Store<EntityStore> store, @Nonnull String[] args) {
        if (args.length < 2) {
            context.sendMessage(Message.raw("Usage: /os-script eval <lua source …>")
                    .color(Color.YELLOW));
            return;
        }
        // Re-join everything after "eval" from the raw input so quotes/spaces survive.
        String raw = context.getInputString().trim();
        int evalIdx = raw.toLowerCase(Locale.ROOT).indexOf("eval");
        String source = evalIdx >= 0 ? raw.substring(evalIdx + "eval".length()).trim() : "";
        if (source.isEmpty()) {
            context.sendMessage(Message.raw("Usage: /os-script eval <lua source …>")
                    .color(Color.YELLOW));
            return;
        }
        launch(context, world, store, "eval", source, new LinkedHashMap<>());
    }

    /** Spawn a dedicated daemon scene thread, run the engine, report results back on the world thread. */
    private void launch(@Nonnull CommandContext context, @Nonnull World world,
                        @Nonnull Store<EntityStore> store,
                        @Nonnull String chunkName, @Nonnull String luaSource,
                        @Nonnull Map<String, Object> params) {
        Ref<EntityStore> senderRef = context.senderAsPlayerRef();
        if (senderRef != null && !senderRef.isValid()) senderRef = null;
        ToolCallContext toolContext = new ToolCallContext(plugin, senderRef, store, world);
        HytaleLuaHost host = new HytaleLuaHost(toolContext, plugin.placementJournal(), message -> world.execute(() ->
                context.sendMessage(Message.raw("[scene] " + message).color(SCENE_COLOR))));
        LuaSandbox engine = new LuaSandbox(host);
        AtomicBoolean cancelled = new AtomicBoolean(false);

        context.sendMessage(Message.raw("[/os-script] running '" + chunkName + "'…").color(Color.GRAY));
        LOG.info("[scene] run start chunk='" + chunkName + "' params=" + params
                + " source=" + oneLine(luaSource));

        Thread thread = new Thread(() -> {
            LuaSandbox.RunResult result;
            try {
                result = engine.run(chunkName, luaSource, params, cancelled,
                        LuaSandbox.DEFAULT_MAX_MS, LuaSandbox.DEFAULT_MAX_INSTRUCTIONS);
            } catch (LuaSandbox.SyntaxException syntax) {
                LOG.warning("[scene] syntax error chunk='" + chunkName + "': " + syntax.getMessage());
                world.execute(() -> context.sendMessage(
                        Message.raw("[/os-script] syntax error: " + syntax.getMessage()).color(Color.RED)));
                return;
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[scene] run threw chunk='" + chunkName + "'", t);
                world.execute(() -> context.sendMessage(
                        Message.raw("[/os-script] failed: " + t.getMessage()).color(Color.RED)));
                return;
            }
            boolean ok = result.ok();
            if (ok) {
                LOG.info("[scene] run ok chunk='" + chunkName + "'");
            } else {
                LOG.warning("[scene] run error chunk='" + chunkName + "': " + result.message());
            }
            String line = ok ? "[/os-script] done." : "[/os-script] error: " + result.message();
            world.execute(() -> context.sendMessage(
                    Message.raw(line).color(ok ? Color.GREEN : Color.RED)));
        }, "Overseer-Scene-" + chunkName);
        thread.setDaemon(true);
        thread.start();
    }

    @Nonnull
    private static Map<String, Object> resolveParams(@Nonnull OverseerScript script,
                                                     @Nonnull String[] args, int from) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (OverseerScript.Param p : script.params()) {
            out.put(p.name(), p.defaultValue());
        }
        for (int i = from; i < args.length; i++) {
            int eq = args[i].indexOf('=');
            if (eq <= 0) continue;
            out.put(args[i].substring(0, eq), coerce(args[i].substring(eq + 1)));
        }
        return out;
    }

    @Nonnull
    private static Object coerce(@Nonnull String raw) {
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException ignored) {
            // not an int
        }
        try {
            return Double.valueOf(raw);
        } catch (NumberFormatException ignored) {
            // not a double
        }
        if (raw.equalsIgnoreCase("true") || raw.equalsIgnoreCase("false")) {
            return Boolean.valueOf(raw);
        }
        return raw;
    }

    @Nonnull
    private static String paramSignature(@Nonnull OverseerScript s) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < s.params().size(); i++) {
            OverseerScript.Param p = s.params().get(i);
            if (i > 0) sb.append(", ");
            sb.append(p.name());
            if (p.defaultValue() != null) sb.append("=").append(p.defaultValue());
        }
        return sb.append(")").toString();
    }

    @Nonnull
    private static String oneLine(@Nonnull String source) {
        String flat = source.replaceAll("\\s+", " ").trim();
        return flat.length() > 300 ? flat.substring(0, 300) + "…" : flat;
    }

    @Nonnull
    private static String[] commandArgs(@Nonnull CommandContext context) {
        String input = context.getInputString().trim();
        if (input.isEmpty()) return new String[0];
        String[] split = input.split("\\s+");
        if (split.length <= 1) return new String[0];
        String[] out = new String[split.length - 1];
        System.arraycopy(split, 1, out, 0, out.length);
        return out;
    }

    private static void sendUsage(@Nonnull CommandContext context) {
        context.sendMessage(Message.raw("Usage:").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-script eval <lua source …>   run inline Lua").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-script run <name> [k=v …]    run a catalog script").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-script list                  list catalog scripts").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-script reload                re-scan the scripts folder").color(Color.GRAY));
    }
}
