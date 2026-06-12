package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.creator.village.PlanVillageTool;
import com.codelabchaos.synthoverseer.tools.creator.village.RemoveVillagePlanTool;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.CommandSender;
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.command.system.suggestion.SuggestionResult;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.awt.Color;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Direct player/debug surface for the current village marker-net planner. */
public final class OsVillageCommand extends AbstractWorldCommand {

    public static final String NAME = "os-village";

    private static final String[] MODES = {"plan", "undo", "help"};
    private static final String[] LAYOUTS = {"tree", "rect"};
    private static final String[] DENSITIES = {"close", "normal", "spread"};
    private static final String[] UNDO_SCOPES = {"latest", "all"};
    private static final String[] BUILDINGS = {"4", "6", "8", "10", "12"};
    private static final String[] RADII = {"32", "48", "64", "80", "96"};

    private final SynthOverseerPlugin plugin;
    private final OptionalArg<String> argsArg;

    public OsVillageCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Plan or undo a village marker net at your look target");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
        this.argsArg = withOptionalArg("args", "plan args", ArgTypes.GREEDY_STRING)
                .suggest(this::suggestArgs);
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os-village requires a player context.").color(Color.YELLOW));
            return;
        }
        Ref<EntityStore> playerEntity = context.senderAsPlayerRef();
        if (playerEntity == null || !playerEntity.isValid()) {
            context.sendMessage(Message.raw("Could not resolve player reference.").color(Color.RED));
            return;
        }

        String[] args = commandArgs(context);
        if (args.length == 0 || equalsAny(args[0], "help", "?")) {
            sendUsage(context);
            return;
        }

        ToolCallContext toolCtx = new ToolCallContext(plugin, playerEntity, store, world);
        try {
            String mode = args[0].toLowerCase(Locale.ROOT);
            if (mode.equals("undo") || mode.equals("clear")) {
                runUndo(context, toolCtx, args);
            } else {
                runPlan(context, toolCtx, args);
            }
        } catch (BadArgs e) {
            context.sendMessage(Message.raw(e.getMessage()).color(Color.YELLOW));
            sendUsage(context);
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[/os-village] failed: " + safe(t.getMessage())).color(Color.RED));
        }
    }

    private void runPlan(@Nonnull CommandContext context,
                         @Nonnull ToolCallContext toolCtx,
                         @Nonnull String[] args) throws Exception {
        Tool tool = plugin.toolRegistry().find(PlanVillageTool.NAME);
        if (tool == null) {
            context.sendMessage(Message.raw("plan_village tool is not registered.").color(Color.RED));
            return;
        }
        if (!tool.enabled(plugin.config())) {
            context.sendMessage(Message.raw("plan_village is disabled by config.").color(Color.YELLOW));
            return;
        }

        Map<String, Object> toolArgs = parsePlanArgs(args);
        context.sendMessage(Message.raw("[/os-village] planning marker net...").color(Color.GRAY));
        String result = tool.execute(toolCtx, toolArgs);
        Color color = result.contains("\"ok\":true") ? Color.GREEN : Color.RED;
        context.sendMessage(Message.raw("[/os-village] " + summarizePlan(result)).color(color));
        context.sendMessage(Message.raw("[/os-village] raw: " + truncate(result, 420)).color(Color.GRAY));
    }

    private void runUndo(@Nonnull CommandContext context,
                         @Nonnull ToolCallContext toolCtx,
                         @Nonnull String[] args) throws Exception {
        Tool tool = plugin.toolRegistry().find(RemoveVillagePlanTool.NAME);
        if (tool == null) {
            context.sendMessage(Message.raw("undo_village_plan tool is not registered.").color(Color.RED));
            return;
        }
        if (!tool.enabled(plugin.config())) {
            context.sendMessage(Message.raw("undo_village_plan is disabled by config.").color(Color.YELLOW));
            return;
        }
        Map<String, Object> toolArgs = new HashMap<>();
        if (args.length >= 2) {
            String scope = args[1].toLowerCase(Locale.ROOT);
            if (!scope.equals("latest") && !scope.equals("all")) throw new BadArgs("Undo scope must be latest or all.");
            toolArgs.put("scope", scope);
        }
        String result = tool.execute(toolCtx, toolArgs);
        Color color = result.contains("\"ok\":true") ? Color.GREEN : Color.RED;
        context.sendMessage(Message.raw("[/os-village] undo: " + truncate(result, 420)).color(color));
    }

    @Nonnull
    private static Map<String, Object> parsePlanArgs(@Nonnull String[] args) throws BadArgs {
        Map<String, Object> out = new HashMap<>();
        int i = args.length > 0 && args[0].equalsIgnoreCase("plan") ? 1 : 0;

        if (i < args.length) {
            String layout = args[i].toLowerCase(Locale.ROOT);
            if (!layout.equals("tree") && !layout.equals("rect")) throw new BadArgs("Layout must be tree or rect.");
            out.put("layout", layout);
            i++;
        }
        if (i < args.length) out.put("buildings", intArg(args[i++], "buildings"));
        if (i < args.length) out.put("radius", intArg(args[i++], "radius"));
        if (i < args.length) {
            String density = args[i].toLowerCase(Locale.ROOT);
            if (!density.equals("close") && !density.equals("normal") && !density.equals("spread")) {
                throw new BadArgs("Density must be close, normal, or spread.");
            }
            out.put("density", density);
            i++;
        }
        if (i < args.length) throw new BadArgs("Too many args.");
        return out;
    }

    private void suggestArgs(@Nonnull CommandSender sender,
                             @Nonnull String input,
                             int index,
                             @Nonnull SuggestionResult result) {
        String trimmed = input.trim();
        String[] parts = trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+");
        boolean trailingSpace = !input.isEmpty() && Character.isWhitespace(input.charAt(input.length() - 1));
        int pos = trailingSpace ? parts.length : Math.max(0, parts.length - 1);
        String prefix = trailingSpace || parts.length == 0 ? "" : parts[parts.length - 1].toLowerCase(Locale.ROOT);

        String first = parts.length == 0 ? "" : parts[0].toLowerCase(Locale.ROOT);
        if (pos == 0) {
            suggestMatching(result, prefix, concat(MODES, LAYOUTS));
        } else if (first.equals("undo") || first.equals("clear")) {
            if (pos == 1) suggestMatching(result, prefix, UNDO_SCOPES);
        } else {
            int planPos = pos - (first.equals("plan") ? 1 : 0);
            if (planPos == 0) suggestMatching(result, prefix, LAYOUTS);
            else if (planPos == 1) suggestMatching(result, prefix, BUILDINGS);
            else if (planPos == 2) suggestMatching(result, prefix, RADII);
            else if (planPos == 3) suggestMatching(result, prefix, DENSITIES);
        }
    }

    private static void suggestMatching(@Nonnull SuggestionResult result,
                                        @Nonnull String prefix,
                                        @Nonnull String[] values) {
        for (String value : values) {
            if (prefix.isEmpty() || value.startsWith(prefix)) result.suggest(value);
        }
    }

    @Nonnull
    private static String[] concat(@Nonnull String[] a, @Nonnull String[] b) {
        String[] out = new String[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    @Nonnull
    private static String[] commandArgs(@Nonnull CommandContext context) {
        String input = context.getInputString() == null ? "" : context.getInputString().trim();
        if (input.isEmpty()) return new String[0];
        String[] split = input.split("\\s+");
        if (split.length <= 1) return new String[0];
        String[] out = new String[split.length - 1];
        System.arraycopy(split, 1, out, 0, out.length);
        return out;
    }

    private static int intArg(@Nonnull String raw, @Nonnull String name) throws BadArgs {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new BadArgs("Expected integer for " + name + ", got '" + raw + "'.");
        }
    }

    private static boolean equalsAny(@Nonnull String s, @Nonnull String a, @Nonnull String b) {
        return s.equalsIgnoreCase(a) || s.equalsIgnoreCase(b);
    }

    private static void sendUsage(@Nonnull CommandContext context) {
        context.sendMessage(Message.raw("Usage:").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-village plan [tree|rect] [buildings] [radius] [close|normal|spread]").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-village [tree|rect] [buildings] [radius] [close|normal|spread]").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-village undo [latest|all]").color(Color.GRAY));
    }

    @Nonnull
    private static String summarizePlan(@Nonnull String json) {
        if (!json.contains("\"ok\":true")) return truncate(json, 360);
        String buildings = extractNumber(json, "building_markers_placed");
        String support = extractNumber(json, "support_markers_placed");
        String failed = extractNumber(json, "failed");
        return "placed building markers=" + nvl(buildings, "?")
                + ", support markers=" + nvl(support, "?")
                + ", failed=" + nvl(failed, "?")
                + ". Use /os-village undo latest to remove.";
    }

    @Nullable
    private static String extractNumber(@Nonnull String json, @Nonnull String key) {
        String needle = "\"" + key + "\":";
        int start = json.indexOf(needle);
        if (start < 0) return null;
        int i = start + needle.length();
        int j = i;
        while (j < json.length() && Character.isDigit(json.charAt(j))) j++;
        return j > i ? json.substring(i, j) : null;
    }

    @Nonnull
    private static String truncate(@Nonnull String s, int max) {
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }

    @Nonnull
    private static String nvl(@Nullable String s, @Nonnull String fallback) {
        return s == null ? fallback : s;
    }

    @Nonnull
    private static String safe(@Nullable String s) {
        return s == null ? "<no message>" : s;
    }

    private static final class BadArgs extends Exception {
        BadArgs(@Nonnull String message) { super(message); }
    }
}
