package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.PrefabPlacementSonarTool;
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
import java.util.Map;

/**
 * {@code /os-prefab-sonar} — direct player/runtime-test surface for
 * {@code prefab_placement_sonar}. This lets us verify prefab fit scanning in a real world
 * without relying on an LLM to choose the tool and arguments.
 */
public final class OsPrefabSonarCommand extends AbstractWorldCommand {

    public static final String NAME = "os-prefab-sonar";

    private final SynthOverseerPlugin plugin;

    public OsPrefabSonarCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Run prefab placement sonar at your position without the LLM");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os-prefab-sonar requires a player context.")
                    .color(Color.YELLOW));
            return;
        }
        Ref<EntityStore> playerEntity = context.senderAsPlayerRef();
        if (playerEntity == null || !playerEntity.isValid()) {
            context.sendMessage(Message.raw("Could not resolve player reference.").color(Color.RED));
            return;
        }

        String[] args = commandArgs(context);
        if (args.length == 0 || args[0].equalsIgnoreCase("help") || args[0].equals("?")) {
            sendUsage(context);
            return;
        }

        Map<String, Object> toolArgs;
        try {
            toolArgs = parseArgs(args);
        } catch (BadArgs e) {
            context.sendMessage(Message.raw(e.getMessage()).color(Color.YELLOW));
            sendUsage(context);
            return;
        }

        Tool tool = plugin.toolRegistry().find(PrefabPlacementSonarTool.NAME);
        if (tool == null) {
            context.sendMessage(Message.raw("prefab_placement_sonar tool is not registered.")
                    .color(Color.RED));
            return;
        }
        if (!tool.enabled(plugin.config())) {
            context.sendMessage(Message.raw("prefab_placement_sonar is disabled by config.")
                    .color(Color.YELLOW));
            return;
        }

        context.sendMessage(Message.raw("[/os-prefab-sonar] scanning " + toolArgs.get("prefab_id") + "...")
                .color(Color.GRAY));
        String result;
        try {
            result = tool.execute(new ToolCallContext(plugin, playerEntity, store, world), toolArgs);
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[/os-prefab-sonar] failed: " + safe(t.getMessage()))
                    .color(Color.RED));
            return;
        }

        if (result.contains("\"ok\":false") || result.contains("\"error\"")) {
            context.sendMessage(Message.raw("[/os-prefab-sonar] " + truncate(result, 420))
                    .color(Color.RED));
            return;
        }

        String summary = extractString(result, "summary");
        if (summary != null) {
            context.sendMessage(Message.raw("[/os-prefab-sonar] " + summary).color(Color.GREEN));
        }
        context.sendMessage(Message.raw("[/os-prefab-sonar] top candidates:").color(Color.GRAY));
        for (String line : candidateLines(result, 3)) {
            context.sendMessage(Message.raw("  " + line).color(Color.WHITE));
        }
        context.sendMessage(Message.raw("[/os-prefab-sonar] raw: " + truncate(result, 420))
                .color(Color.GRAY));
    }

    @Nonnull
    private static Map<String, Object> parseArgs(@Nonnull String[] args) throws BadArgs {
        Map<String, Object> out = new HashMap<>();
        out.put("prefab_id", args[0]);
        if (args.length >= 2) out.put("search_radius", intArg(args[1], "radius"));
        if (args.length >= 3) out.put("margin", intArg(args[2], "margin"));
        if (args.length >= 4) out.put("candidate_step", intArg(args[3], "candidate_step"));
        if (args.length >= 5) out.put("max_candidates", intArg(args[4], "max_candidates"));
        if (args.length > 5) {
            throw new BadArgs("Too many args.");
        }
        return out;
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

    private static void sendUsage(@Nonnull CommandContext context) {
        context.sendMessage(Message.raw("Usage: /os-prefab-sonar <prefab_id> [radius] [margin] [candidate_step] [max_candidates]")
                .color(Color.GRAY));
        context.sendMessage(Message.raw("Example: /os-prefab-sonar Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_001 8 2")
                .color(Color.GRAY));
    }

    @Nonnull
    private static java.util.List<String> candidateLines(@Nonnull String json, int limit) {
        java.util.List<String> out = new java.util.ArrayList<>();
        int arrayStart = json.indexOf("\"candidates\":[");
        if (arrayStart < 0) return out;
        int cursor = arrayStart;
        for (int i = 0; i < limit; i++) {
            int objStart = json.indexOf('{', cursor);
            if (objStart < 0) break;
            int objEnd = findMatchingBrace(json, objStart);
            if (objEnd < 0) break;
            String obj = json.substring(objStart, objEnd + 1);
            String origin = extractArray(obj, "origin");
            String score = extractNumber(obj, "score");
            String decision = extractString(obj, "decision");
            String slope = extractNumber(obj, "slope_span");
            String collisions = extractNumber(obj, "collision_count");
            out.add("origin=" + nvl(origin, "?")
                    + " score=" + nvl(score, "?")
                    + " " + nvl(decision, "?")
                    + " slope=" + nvl(slope, "?")
                    + " collisions=" + nvl(collisions, "?"));
            cursor = objEnd + 1;
        }
        return out;
    }

    private static int findMatchingBrace(@Nonnull String s, int start) {
        int depth = 0;
        boolean inString = false;
        boolean escape = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (escape) {
                escape = false;
                continue;
            }
            if (c == '\\') {
                escape = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (inString) continue;
            if (c == '{') depth++;
            if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    @Nullable
    private static String extractString(@Nonnull String json, @Nonnull String key) {
        String needle = "\"" + key + "\":\"";
        int start = json.indexOf(needle);
        if (start < 0) return null;
        int i = start + needle.length();
        StringBuilder out = new StringBuilder();
        boolean escape = false;
        for (; i < json.length(); i++) {
            char c = json.charAt(i);
            if (escape) {
                out.append(c);
                escape = false;
            } else if (c == '\\') {
                escape = true;
            } else if (c == '"') {
                return out.toString();
            } else {
                out.append(c);
            }
        }
        return null;
    }

    @Nullable
    private static String extractNumber(@Nonnull String json, @Nonnull String key) {
        String needle = "\"" + key + "\":";
        int start = json.indexOf(needle);
        if (start < 0) return null;
        int i = start + needle.length();
        int j = i;
        while (j < json.length() && (Character.isDigit(json.charAt(j)) || json.charAt(j) == '-')) j++;
        return j > i ? json.substring(i, j) : null;
    }

    @Nullable
    private static String extractArray(@Nonnull String json, @Nonnull String key) {
        String needle = "\"" + key + "\":[";
        int start = json.indexOf(needle);
        if (start < 0) return null;
        int i = start + needle.length() - 1;
        int end = json.indexOf(']', i);
        return end < 0 ? null : json.substring(i, end + 1);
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
        BadArgs(@Nonnull String message) {
            super(message);
        }
    }
}
