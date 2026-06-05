package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.highlight.ClearHighlightTool;
import com.codelabchaos.synthoverseer.tools.place.PlacePrefabTool;
import com.codelabchaos.synthoverseer.tools.place.PrefabPlacementSonarTool;
import com.codelabchaos.synthoverseer.tools.place.PrefabPreviewDebugOverlay;
import com.codelabchaos.synthoverseer.tools.place.PrefabPreviewStore;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.awt.Color;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Direct runtime-test/player command for finalizing a prefab preview or placing a prefab at
 * an explicit world origin.
 */
public final class OsPrefabPlaceCommand extends AbstractWorldCommand {

    public static final String NAME = "os-prefab-place";

    private final SynthOverseerPlugin plugin;

    public OsPrefabPlaceCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Place a prefab from preview or exact origin");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os-prefab-place requires a player context.")
                    .color(Color.YELLOW));
            return;
        }
        Ref<EntityStore> playerEntity = context.senderAsPlayerRef();
        if (playerEntity == null || !playerEntity.isValid()) {
            context.sendMessage(Message.raw("Could not resolve player reference.").color(Color.RED));
            return;
        }
        PlayerRef player = store.getComponent(playerEntity, PlayerRef.getComponentType());
        UUID uuid = player == null ? null : player.getUuid();
        if (uuid == null) {
            context.sendMessage(Message.raw("Player has no UUID.").color(Color.RED));
            return;
        }

        String[] args = commandArgs(context);
        if (args.length == 0 || args[0].equalsIgnoreCase("help") || args[0].equals("?")) {
            sendUsage(context);
            return;
        }

        ToolCallContext toolCtx = new ToolCallContext(plugin, playerEntity, store, world);
        String sub = args[0].toLowerCase(java.util.Locale.ROOT);
        try {
            switch (sub) {
                case "confirm" -> confirmPreview(context, toolCtx, uuid, player);
                case "cancel", "clear", "dismiss" -> cancelPreview(context, toolCtx, uuid, player);
                case "nudge", "move", "adjust" -> nudgePreview(context, toolCtx, uuid, player, args);
                case "up", "down", "north", "south", "east", "west",
                        "left", "right", "forward", "back", "backward" ->
                        nudgePreview(context, toolCtx, uuid, player, args);
                case "auto" -> placeAuto(context, toolCtx, args);
                default -> placeDirect(context, toolCtx, args);
            }
        } catch (BadArgs e) {
            context.sendMessage(Message.raw(e.getMessage()).color(Color.YELLOW));
            sendUsage(context);
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[/os-prefab-place] failed: " + safe(t.getMessage()))
                    .color(Color.RED));
        }
    }

    private void placeAuto(@Nonnull CommandContext context,
                           @Nonnull ToolCallContext toolCtx,
                           @Nonnull String[] args) throws Exception {
        AutoArgs parsed = parseAutoArgs(args);
        Tool sonar = plugin.toolRegistry().find(PrefabPlacementSonarTool.NAME);
        if (sonar == null) {
            context.sendMessage(Message.raw("[/os-prefab-place auto] prefab_placement_sonar tool is not registered.")
                    .color(Color.RED));
            return;
        }
        if (!sonar.enabled(plugin.config())) {
            context.sendMessage(Message.raw("[/os-prefab-place auto] prefab_placement_sonar is disabled by config.")
                    .color(Color.YELLOW));
            return;
        }

        Map<String, Object> sonarArgs = new HashMap<>();
        sonarArgs.put("prefab_id", parsed.prefabId());
        sonarArgs.put("search_radius", parsed.radius());
        sonarArgs.put("margin", parsed.margin());
        sonarArgs.put("candidate_step", parsed.candidateStep());
        sonarArgs.put("max_candidates", Math.max(parsed.candidateIndex() + 1, 3));

        context.sendMessage(Message.raw("[/os-prefab-place auto] scanning " + parsed.prefabId() + "...")
                .color(Color.GRAY));
        String sonarJson = sonar.execute(toolCtx, sonarArgs);
        AutoCandidate candidate = selectAutoCandidate(sonarJson, parsed.candidateIndex());
        if (!parsed.force() && candidate.score() < parsed.minScore()) {
            context.sendMessage(Message.raw("[/os-prefab-place auto] refused candidate "
                    + parsed.candidateIndex() + ": score=" + candidate.score()
                    + " decision=" + candidate.decision()
                    + " below min_score=" + parsed.minScore()
                    + ". Run preview first or append 'force'.")
                    .color(Color.YELLOW));
            return;
        }
        if (!parsed.force() && !"good_fit".equals(candidate.decision())) {
            context.sendMessage(Message.raw("[/os-prefab-place auto] refused candidate "
                    + parsed.candidateIndex() + ": decision=" + candidate.decision()
                    + ". Run preview first or append 'force'.")
                    .color(Color.YELLOW));
            return;
        }

        String result = executePlace(toolCtx, placementArgs(parsed.prefabId(),
                candidate.originX(), candidate.originY(), candidate.originZ()));
        if (isError(result)) {
            context.sendMessage(Message.raw("[/os-prefab-place auto] " + truncate(result, 520))
                    .color(Color.RED));
            return;
        }
        context.sendMessage(Message.raw("[/os-prefab-place auto] placed candidate "
                + parsed.candidateIndex() + " at ("
                + candidate.originX() + "," + candidate.originY() + "," + candidate.originZ()
                + ") score=" + candidate.score() + " " + candidate.decision() + ". "
                + summarizePlacement(result)).color(Color.GREEN));
    }

    private void confirmPreview(@Nonnull CommandContext context,
                                @Nonnull ToolCallContext toolCtx,
                                @Nonnull UUID uuid,
                                @Nonnull PlayerRef player) throws Exception {
        PrefabPreviewStore.Preview preview = plugin.prefabPreviewStore().get(uuid);
        if (preview == null) {
            context.sendMessage(Message.raw("[/os-prefab-place] no pending preview. Run /os-prefab-preview first.")
                    .color(Color.YELLOW));
            return;
        }
        Map<String, Object> args = placementArgs(preview.prefabId(),
                preview.originX(), preview.originY(), preview.originZ());
        plugin.prefabPreviewGhostRenderer().clear(uuid, toolCtx.world());
        clearHighlight(toolCtx, preview.highlightId());
        String result = executePlace(toolCtx, args);
        if (isError(result)) {
            PrefabPreviewDebugOverlay.sendPreviews(player, plugin.prefabPreviewStore().all(uuid),
                    preview.previewId(), preview.previewId());
            plugin.prefabPreviewStore().put(uuid, preview.movedBy(0, 0, 0, 0));
            context.sendMessage(Message.raw("[/os-prefab-place] " + truncate(result, 420))
                    .color(Color.RED));
            return;
        }

        plugin.prefabPreviewStore().remove(uuid, preview.previewId());
        PrefabPreviewDebugOverlay.sendPreviews(player, plugin.prefabPreviewStore().all(uuid), null, null);
        context.sendMessage(Message.raw("[/os-prefab-place] placed " + preview.previewId() + " at ("
                + preview.originX() + "," + preview.originY() + "," + preview.originZ() + "). "
                + summarizePlacement(result)).color(Color.GREEN));
    }

    private void cancelPreview(@Nonnull CommandContext context,
                               @Nonnull ToolCallContext toolCtx,
                               @Nonnull UUID uuid,
                               @Nonnull PlayerRef player) throws Exception {
        PrefabPreviewStore.Preview preview = plugin.prefabPreviewStore().remove(uuid);
        if (preview == null) {
            context.sendMessage(Message.raw("[/os-prefab-place] no pending preview to cancel.")
                    .color(Color.GRAY));
            return;
        }
        plugin.prefabPreviewGhostRenderer().clear(uuid, toolCtx.world());
        clearHighlight(toolCtx, preview.highlightId());
        PrefabPreviewDebugOverlay.sendPreviews(player, plugin.prefabPreviewStore().all(uuid), null, null);
        context.sendMessage(Message.raw("[/os-prefab-place] cancelled " + preview.previewId()
                        + " for " + preview.prefabId() + ".")
                .color(Color.GRAY));
    }

    private void nudgePreview(@Nonnull CommandContext context,
                              @Nonnull ToolCallContext toolCtx,
                              @Nonnull UUID uuid,
                              @Nonnull PlayerRef player,
                              @Nonnull String[] args) throws Exception {
        PrefabPreviewStore.Preview preview = plugin.prefabPreviewStore().get(uuid);
        if (preview == null) {
            context.sendMessage(Message.raw("[/os-prefab-place] no pending preview. Run /os-prefab-preview first.")
                    .color(Color.YELLOW));
            return;
        }
        int[] delta = parseNudgeDelta(toolCtx, args);
        if (delta[0] == 0 && delta[1] == 0 && delta[2] == 0) {
            context.sendMessage(Message.raw("[/os-prefab-place] nudge delta is zero.").color(Color.YELLOW));
            return;
        }

        clearHighlight(toolCtx, preview.highlightId());
        PrefabPreviewStore.Preview shifted = preview.movedBy(delta[0], delta[1], delta[2], 0);
        plugin.prefabPreviewStore().put(uuid, shifted);
        PrefabPreviewDebugOverlay.sendPreviews(player, plugin.prefabPreviewStore().all(uuid),
                shifted.previewId(), null);

        context.sendMessage(Message.raw("[/os-prefab-place] nudged " + shifted.previewId() + " by ("
                + delta[0] + "," + delta[1] + "," + delta[2] + ") to origin=("
                + shifted.originX() + "," + shifted.originY() + "," + shifted.originZ()
                + "), debug outline.")
                .color(Color.GREEN));
    }

    private void placeDirect(@Nonnull CommandContext context,
                             @Nonnull ToolCallContext toolCtx,
                             @Nonnull String[] args) throws Exception {
        if (args.length != 1 && args.length != 4) {
            throw new BadArgs("Direct placement expects <prefab_id> or <prefab_id> <origin_x> <origin_y> <origin_z>.");
        }
        Map<String, Object> placeArgs = new HashMap<>();
        placeArgs.put("prefab_id", args[0]);
        if (args.length == 4) {
            placeArgs.put("origin_x", intArg(args[1], "origin_x"));
            placeArgs.put("origin_y", intArg(args[2], "origin_y"));
            placeArgs.put("origin_z", intArg(args[3], "origin_z"));
        }
        String result = executePlace(toolCtx, placeArgs);
        Color color = isError(result) ? Color.RED : Color.GREEN;
        context.sendMessage(Message.raw("[/os-prefab-place] " + truncate(result, 520)).color(color));
    }

    @Nonnull
    private String executePlace(@Nonnull ToolCallContext toolCtx,
                                @Nonnull Map<String, Object> args) throws Exception {
        Tool tool = plugin.toolRegistry().find(PlacePrefabTool.NAME);
        if (tool == null) return "{\"error\":\"place_prefab tool is not registered\"}";
        if (!tool.enabled(plugin.config())) return "{\"error\":\"place_prefab is disabled by config\"}";
        return tool.execute(toolCtx, args);
    }

    private void clearHighlight(@Nonnull ToolCallContext toolCtx, int highlightId) throws Exception {
        if (highlightId <= 0) return;
        Tool clear = plugin.toolRegistry().find(ClearHighlightTool.NAME);
        if (clear == null || !clear.enabled(plugin.config())) return;
        Map<String, Object> args = new HashMap<>();
        args.put("id", highlightId);
        clear.execute(toolCtx, args);
    }

    @Nonnull
    private static Map<String, Object> placementArgs(@Nonnull String prefabId, int x, int y, int z) {
        Map<String, Object> out = new HashMap<>();
        out.put("prefab_id", prefabId);
        out.put("origin_x", x);
        out.put("origin_y", y);
        out.put("origin_z", z);
        return out;
    }

    private static boolean isError(@Nonnull String json) {
        return json.contains("\"error\"") || json.contains("\"ok\":false");
    }

    @Nonnull
    private static String summarizePlacement(@Nonnull String json) {
        String journal = extractNumber(json, "journal_id");
        String restorable = extractBoolean(json, "restorable");
        return "journal_id=" + (journal == null ? "?" : journal)
                + " restorable=" + (restorable == null ? "?" : restorable);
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
        context.sendMessage(Message.raw("Usage: /os-prefab-place confirm | cancel")
                .color(Color.GRAY));
        context.sendMessage(Message.raw("   or: /os-prefab-place nudge <dx> <dy> <dz>")
                .color(Color.GRAY));
        context.sendMessage(Message.raw("   or: /os-prefab-place left|right|forward|back|up|down [blocks]")
                .color(Color.GRAY));
        context.sendMessage(Message.raw("   or: /os-prefab-place <prefab_id> [origin_x origin_y origin_z]")
                .color(Color.GRAY));
        context.sendMessage(Message.raw("   or: /os-prefab-place auto <prefab_id> [radius] [margin] [candidate_index] [candidate_step] [min_score] [force]")
                .color(Color.GRAY));
    }

    @Nonnull
    private static int[] parseNudgeDelta(@Nonnull ToolCallContext toolCtx,
                                         @Nonnull String[] args) throws BadArgs {
        if (args.length == 4 && ("nudge".equalsIgnoreCase(args[0])
                || "move".equalsIgnoreCase(args[0]) || "adjust".equalsIgnoreCase(args[0]))) {
            return new int[] {
                    intArg(args[1], "dx"),
                    intArg(args[2], "dy"),
                    intArg(args[3], "dz")
            };
        }
        if (args.length == 1 || args.length == 2) {
            String dir = args[0].toLowerCase(java.util.Locale.ROOT);
            int amount = args.length == 2 ? intArg(args[1], "blocks") : 1;
            if (amount < 0) {
                amount = -amount;
                dir = opposite(dir);
            }
            return switch (dir) {
                case "up" -> new int[] { 0, amount, 0 };
                case "down" -> new int[] { 0, -amount, 0 };
                case "north" -> new int[] { 0, 0, -amount };
                case "south" -> new int[] { 0, 0, amount };
                case "east" -> new int[] { amount, 0, 0 };
                case "west" -> new int[] { -amount, 0, 0 };
                case "forward" -> scale(horizontalForward(toolCtx), amount);
                case "back", "backward" -> scale(horizontalForward(toolCtx), -amount);
                case "right" -> scale(horizontalRight(toolCtx), amount);
                case "left" -> scale(horizontalRight(toolCtx), -amount);
                default -> throw new BadArgs("Unknown nudge direction '" + args[0] + "'.");
            };
        }
        throw new BadArgs("Nudge expects: nudge <dx> <dy> <dz> or left|right|forward|back|up|down [blocks].");
    }

    @Nonnull
    private static String opposite(@Nonnull String dir) {
        return switch (dir.toLowerCase(java.util.Locale.ROOT)) {
            case "up" -> "down";
            case "down" -> "up";
            case "north" -> "south";
            case "south" -> "north";
            case "east" -> "west";
            case "west" -> "east";
            case "left" -> "right";
            case "right" -> "left";
            case "forward" -> "back";
            case "back", "backward" -> "forward";
            default -> dir;
        };
    }

    @Nonnull
    private static int[] horizontalForward(@Nonnull ToolCallContext toolCtx) throws BadArgs {
        double yawDeg = playerYaw(toolCtx);
        double yawRad = Math.toRadians(yawDeg);
        return dominantCardinal(-Math.sin(yawRad), -Math.cos(yawRad));
    }

    @Nonnull
    private static int[] horizontalRight(@Nonnull ToolCallContext toolCtx) throws BadArgs {
        double yawDeg = playerYaw(toolCtx);
        double yawRad = Math.toRadians(yawDeg);
        return dominantCardinal(Math.cos(yawRad), -Math.sin(yawRad));
    }

    private static double playerYaw(@Nonnull ToolCallContext toolCtx) throws BadArgs {
        Ref<EntityStore> playerEntity = toolCtx.playerEntity();
        if (playerEntity == null) throw new BadArgs("Relative nudges require a player context.");
        TransformComponent transform = toolCtx.store().getComponent(playerEntity, TransformComponent.getComponentType());
        if (transform == null || transform.getRotation() == null) {
            throw new BadArgs("Player has no rotation; use nudge <dx> <dy> <dz> instead.");
        }
        return transform.getRotation().yaw();
    }

    @Nonnull
    private static int[] dominantCardinal(double x, double z) {
        if (Math.abs(x) >= Math.abs(z)) return new int[] { x >= 0 ? 1 : -1, 0, 0 };
        return new int[] { 0, 0, z >= 0 ? 1 : -1 };
    }

    @Nonnull
    private static int[] scale(@Nonnull int[] unit, int amount) {
        return new int[] { unit[0] * amount, unit[1] * amount, unit[2] * amount };
    }

    @Nonnull
    private static AutoArgs parseAutoArgs(@Nonnull String[] args) throws BadArgs {
        if (args.length < 2) {
            throw new BadArgs("Auto placement expects: auto <prefab_id> [radius] [margin] [candidate_index] [candidate_step] [min_score] [force].");
        }
        boolean force = false;
        int numericEnd = args.length;
        if (args[args.length - 1].equalsIgnoreCase("force")) {
            force = true;
            numericEnd--;
        }
        if (numericEnd > 7) {
            throw new BadArgs("Too many args for auto placement.");
        }
        String prefabId = args[1];
        int radius = numericEnd >= 3 ? intArg(args[2], "radius") : 8;
        int margin = numericEnd >= 4 ? intArg(args[3], "margin") : 2;
        int candidateIndex = numericEnd >= 5 ? intArg(args[4], "candidate_index") : 0;
        int candidateStep = numericEnd >= 6 ? intArg(args[5], "candidate_step") : 2;
        int minScore = numericEnd >= 7 ? intArg(args[6], "min_score") : 80;
        if (candidateIndex < 0) throw new BadArgs("candidate_index must be >= 0.");
        if (minScore < 0 || minScore > 100) throw new BadArgs("min_score must be 0..100.");
        return new AutoArgs(prefabId, radius, margin, candidateIndex, candidateStep, minScore, force);
    }

    @Nonnull
    private static AutoCandidate selectAutoCandidate(@Nonnull String json, int candidateIndex) {
        Object parsed = Json.parse(json);
        if (!(parsed instanceof Map<?, ?> root)) throw new IllegalArgumentException("sonar did not return an object");
        if (root.containsKey("error")) throw new IllegalArgumentException(String.valueOf(root.get("error")));
        Object candidatesNode = root.get("candidates");
        if (!(candidatesNode instanceof List<?> candidates) || candidateIndex >= candidates.size()) {
            throw new IllegalArgumentException("candidate " + candidateIndex + " is not available");
        }
        Object rawCandidate = candidates.get(candidateIndex);
        if (!(rawCandidate instanceof Map<?, ?> candidate)) {
            throw new IllegalArgumentException("candidate " + candidateIndex + " is malformed");
        }
        int[] origin = intArray(candidate.get("origin"), "candidate.origin");
        int score = intField(candidate, "score", 0);
        String decision = stringField(candidate, "decision");
        return new AutoCandidate(origin[0], origin[1], origin[2], score, decision);
    }

    @Nonnull
    private static int[] intArray(Object node, @Nonnull String name) {
        if (!(node instanceof List<?> list) || list.size() != 3) {
            throw new IllegalArgumentException("missing " + name);
        }
        return new int[]{ intOf(list.get(0)), intOf(list.get(1)), intOf(list.get(2)) };
    }

    private static int intField(Object obj, @Nonnull String key, int fallback) {
        if (!(obj instanceof Map<?, ?> map)) return fallback;
        Object v = map.get(key);
        return v == null ? fallback : intOf(v);
    }

    @Nonnull
    private static String stringField(@Nonnull Map<?, ?> map, @Nonnull String key) {
        Object v = map.get(key);
        if (v instanceof String s) return s;
        throw new IllegalArgumentException("missing " + key);
    }

    private static int intOf(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) return Integer.parseInt(s.trim());
        throw new IllegalArgumentException("expected integer, got " + v);
    }

    private static String extractNumber(@Nonnull String json, @Nonnull String key) {
        String needle = "\"" + key + "\":";
        int start = json.indexOf(needle);
        if (start < 0) return null;
        int i = start + needle.length();
        int j = i;
        while (j < json.length() && (Character.isDigit(json.charAt(j)) || json.charAt(j) == '-')) j++;
        return j > i ? json.substring(i, j) : null;
    }

    private static String extractBoolean(@Nonnull String json, @Nonnull String key) {
        String needle = "\"" + key + "\":";
        int start = json.indexOf(needle);
        if (start < 0) return null;
        int i = start + needle.length();
        if (json.startsWith("true", i)) return "true";
        if (json.startsWith("false", i)) return "false";
        return null;
    }

    @Nonnull
    private static String truncate(@Nonnull String s, int max) {
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }

    @Nonnull
    private static String safe(String s) {
        return s == null ? "<no message>" : s;
    }

    private static final class BadArgs extends Exception {
        BadArgs(String message) { super(message); }
    }

    private record AutoArgs(@Nonnull String prefabId, int radius, int margin,
                            int candidateIndex, int candidateStep, int minScore,
                            boolean force) {}

    private record AutoCandidate(int originX, int originY, int originZ,
                                 int score, @Nonnull String decision) {}
}
