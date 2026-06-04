package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.highlight.ClearHighlightTool;
import com.codelabchaos.synthoverseer.tools.highlight.HighlightVolumeTool;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.awt.Color;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /os-mark} — direct player/runtime-test surface for {@code highlight_volume}.
 *
 * <p>Why this exists: marker/confirmation needs to be operable without an LLM. A dev can
 * run one command to verify particles in the live world, and a player can ask "mark this
 * exact block/footprint/placement" without paying for a model round-trip.
 */
public final class OsMarkCommand extends AbstractWorldCommand {

    public static final String NAME = "os-mark";

    private final SynthOverseerPlugin plugin;

    public OsMarkCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Mark a cube, rectangle, volume, or placement bbox without the LLM");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os-mark requires a player context.").color(Color.YELLOW));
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

        String sub = args[0].toLowerCase(Locale.ROOT);
        ToolCallContext toolCtx = new ToolCallContext(plugin, playerEntity, store, world);
        try {
            switch (sub) {
                case "cube" -> runHighlight(context, toolCtx, parseCube(args));
                case "rect", "rectangle" -> runHighlight(context, toolCtx, parseRect(args, store, playerEntity));
                case "volume", "vol" -> runHighlight(context, toolCtx, parseVolume(args));
                case "placement", "journal" -> runHighlight(context, toolCtx, parsePlacement(args));
                case "clear" -> runClear(context, toolCtx, parseClear(args));
                default -> {
                    context.sendMessage(Message.raw("Unknown /os-mark mode '" + args[0] + "'.")
                            .color(Color.YELLOW));
                    sendUsage(context);
                }
            }
        } catch (BadArgs e) {
            context.sendMessage(Message.raw(e.getMessage()).color(Color.YELLOW));
            sendUsage(context);
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[/os-mark] failed: " + safe(t.getMessage()))
                    .color(Color.RED));
        }
    }

    private void runHighlight(@Nonnull CommandContext context,
                              @Nonnull ToolCallContext toolCtx,
                              @Nonnull Map<String, Object> args) throws Exception {
        Tool tool = plugin.toolRegistry().find(HighlightVolumeTool.NAME);
        if (tool == null) {
            context.sendMessage(Message.raw("highlight_volume tool is not registered.").color(Color.RED));
            return;
        }
        if (!tool.enabled(plugin.config())) {
            context.sendMessage(Message.raw("highlight_volume is disabled by config.").color(Color.YELLOW));
            return;
        }
        String result = tool.execute(toolCtx, args);
        Color color = result.contains("\"ok\":true") ? Color.GREEN : Color.RED;
        String id = extractNumber(result, "highlight_id");
        String label = args.get("label") instanceof String s ? " " + s : "";
        String suffix = id == null ? "" : " #" + id;
        context.sendMessage(Message.raw("[/os-mark] marked" + suffix + label + ": " + truncate(result))
                .color(color));
    }

    private void runClear(@Nonnull CommandContext context,
                          @Nonnull ToolCallContext toolCtx,
                          @Nonnull Map<String, Object> args) throws Exception {
        Tool tool = plugin.toolRegistry().find(ClearHighlightTool.NAME);
        if (tool == null) {
            context.sendMessage(Message.raw("clear_highlight tool is not registered.").color(Color.RED));
            return;
        }
        if (!tool.enabled(plugin.config())) {
            context.sendMessage(Message.raw("clear_highlight is disabled by config.").color(Color.YELLOW));
            return;
        }
        String result = tool.execute(toolCtx, args);
        Color color = result.contains("\"ok\":true") ? Color.GREEN : Color.RED;
        context.sendMessage(Message.raw("[/os-mark] clear: " + truncate(result)).color(color));
    }

    @Nonnull
    private static Map<String, Object> parseCube(@Nonnull String[] args) throws BadArgs {
        if (args.length < 4) throw new BadArgs("Usage: /os-mark cube <x> <y> <z> [color] [duration]");
        int x = intArg(args[1], "x");
        int y = intArg(args[2], "y");
        int z = intArg(args[3], "z");
        Map<String, Object> out = bbox(x, y, z, x, y, z);
        out.put("label", "cube");
        parseColorDuration(args, 4, out);
        return out;
    }

    @Nonnull
    private static Map<String, Object> parseRect(@Nonnull String[] args,
                                                 @Nonnull Store<EntityStore> store,
                                                 @Nonnull Ref<EntityStore> playerEntity) throws BadArgs {
        if (args.length < 5) {
            throw new BadArgs("Usage: /os-mark rect <x1> <z1> <x2> <z2> [y] [color] [duration]");
        }
        int x1 = intArg(args[1], "x1");
        int z1 = intArg(args[2], "z1");
        int x2 = intArg(args[3], "x2");
        int z2 = intArg(args[4], "z2");

        int idx = 5;
        int y = playerFloorY(store, playerEntity);
        if (idx < args.length && isInt(args[idx])) {
            y = intArg(args[idx], "y");
            idx++;
        }

        Map<String, Object> out = bbox(x1, y, z1, x2, y, z2);
        out.put("label", "rectangle");
        parseColorDuration(args, idx, out);
        return out;
    }

    @Nonnull
    private static Map<String, Object> parseVolume(@Nonnull String[] args) throws BadArgs {
        if (args.length < 7) {
            throw new BadArgs("Usage: /os-mark volume <min_x> <min_y> <min_z> <max_x> <max_y> <max_z> [color] [duration]");
        }
        Map<String, Object> out = bbox(
                intArg(args[1], "min_x"), intArg(args[2], "min_y"), intArg(args[3], "min_z"),
                intArg(args[4], "max_x"), intArg(args[5], "max_y"), intArg(args[6], "max_z"));
        out.put("label", "volume");
        parseColorDuration(args, 7, out);
        return out;
    }

    @Nonnull
    private static Map<String, Object> parsePlacement(@Nonnull String[] args) throws BadArgs {
        if (args.length < 2) throw new BadArgs("Usage: /os-mark placement <journal_id> [color] [duration]");
        Map<String, Object> out = new HashMap<>();
        out.put("journal_id", intArg(args[1], "journal_id"));
        out.put("label", "placement " + args[1]);
        parseColorDuration(args, 2, out);
        return out;
    }

    @Nonnull
    private static Map<String, Object> parseClear(@Nonnull String[] args) throws BadArgs {
        Map<String, Object> out = new HashMap<>();
        if (args.length >= 2 && !args[1].equalsIgnoreCase("all")) {
            out.put("id", intArg(args[1], "id"));
        }
        return out;
    }

    @Nonnull
    private static Map<String, Object> bbox(int x1, int y1, int z1, int x2, int y2, int z2) {
        Map<String, Object> out = new HashMap<>();
        out.put("min_x", Math.min(x1, x2));
        out.put("min_y", Math.min(y1, y2));
        out.put("min_z", Math.min(z1, z2));
        out.put("max_x", Math.max(x1, x2));
        out.put("max_y", Math.max(y1, y2));
        out.put("max_z", Math.max(z1, z2));
        return out;
    }

    private static void parseColorDuration(@Nonnull String[] args, int idx,
                                           @Nonnull Map<String, Object> out) throws BadArgs {
        if (idx >= args.length) return;
        if (isInt(args[idx])) {
            out.put("duration_seconds", intArg(args[idx], "duration"));
            return;
        }
        out.put("color", args[idx]);
        idx++;
        if (idx < args.length) {
            out.put("duration_seconds", intArg(args[idx], "duration"));
        }
    }

    private static int playerFloorY(@Nonnull Store<EntityStore> store,
                                    @Nonnull Ref<EntityStore> playerEntity) throws BadArgs {
        var transform = store.getComponent(playerEntity,
                com.hypixel.hytale.server.core.modules.entity.component.TransformComponent.getComponentType());
        if (transform == null) throw new BadArgs("Player has no TransformComponent; supply y explicitly.");
        return (int) Math.floor(transform.getPosition().y);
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

    private static int intArg(@Nonnull String raw, @Nonnull String name) throws BadArgs {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new BadArgs("Expected integer for " + name + ", got '" + raw + "'.");
        }
    }

    private static boolean isInt(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return false;
        try {
            Integer.parseInt(raw.trim());
            return true;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static boolean equalsAny(@Nonnull String s, @Nonnull String a, @Nonnull String b) {
        return s.equalsIgnoreCase(a) || s.equalsIgnoreCase(b);
    }

    private static void sendUsage(@Nonnull CommandContext context) {
        context.sendMessage(Message.raw("Usage:").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-mark cube <x> <y> <z> [color] [duration]").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-mark rect <x1> <z1> <x2> <z2> [y] [color] [duration]").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-mark volume <min_x> <min_y> <min_z> <max_x> <max_y> <max_z> [color] [duration]").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-mark placement <journal_id> [color] [duration]").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-mark clear [id|all]").color(Color.GRAY));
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
    private static String truncate(@Nonnull String s) {
        return s.length() > 220 ? s.substring(0, 220) + "..." : s;
    }

    @Nonnull
    private static String safe(@Nullable String s) {
        return s == null ? "<no message>" : s;
    }

    private static final class BadArgs extends Exception {
        BadArgs(@Nonnull String message) {
            super(message);
        }
    }
}
