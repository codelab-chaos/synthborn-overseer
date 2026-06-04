package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.highlight.HighlightVolumeTool;
import com.codelabchaos.synthoverseer.tools.place.PrefabPlacementSonarTool;
import com.codelabchaos.synthoverseer.tools.place.PrefabPreviewStore;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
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
 * Direct runtime-test/player command for the prefab preview step. It runs
 * {@code prefab_placement_sonar}, highlights one candidate bbox, and stores it so
 * {@code /os-prefab-place confirm} can commit exactly that origin.
 */
public final class OsPrefabPreviewCommand extends AbstractWorldCommand {

    public static final String NAME = "os-prefab-preview";

    private final SynthOverseerPlugin plugin;

    public OsPrefabPreviewCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Preview a sonar-ranked prefab placement bbox");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os-prefab-preview requires a player context.")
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

        PreviewArgs parsed;
        try {
            parsed = parseArgs(args);
        } catch (BadArgs e) {
            context.sendMessage(Message.raw(e.getMessage()).color(Color.YELLOW));
            sendUsage(context);
            return;
        }

        Tool sonar = plugin.toolRegistry().find(PrefabPlacementSonarTool.NAME);
        Tool highlight = plugin.toolRegistry().find(HighlightVolumeTool.NAME);
        if (sonar == null || highlight == null) {
            context.sendMessage(Message.raw("Required preview tools are not registered.").color(Color.RED));
            return;
        }
        if (!sonar.enabled(plugin.config()) || !highlight.enabled(plugin.config())) {
            context.sendMessage(Message.raw("Required preview tools are disabled by config.").color(Color.YELLOW));
            return;
        }

        ToolCallContext toolCtx = new ToolCallContext(plugin, playerEntity, store, world);
        Map<String, Object> sonarArgs = new HashMap<>();
        sonarArgs.put("prefab_id", parsed.prefabId());
        sonarArgs.put("search_radius", parsed.radius());
        sonarArgs.put("margin", parsed.margin());
        sonarArgs.put("candidate_step", parsed.candidateStep());
        sonarArgs.put("max_candidates", Math.max(parsed.candidateIndex() + 1, 3));

        String sonarJson;
        try {
            context.sendMessage(Message.raw("[/os-prefab-preview] scanning " + parsed.prefabId() + "...")
                    .color(Color.GRAY));
            sonarJson = sonar.execute(toolCtx, sonarArgs);
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[/os-prefab-preview] sonar failed: " + safe(t.getMessage()))
                    .color(Color.RED));
            return;
        }

        PreviewSelection selection;
        try {
            selection = selectCandidate(sonarJson, parsed.candidateIndex());
        } catch (RuntimeException e) {
            context.sendMessage(Message.raw("[/os-prefab-preview] no usable candidate: " + safe(e.getMessage()))
                    .color(Color.RED));
            context.sendMessage(Message.raw(truncate(sonarJson, 360)).color(Color.GRAY));
            return;
        }

        Map<String, Object> highlightArgs = new HashMap<>();
        highlightArgs.put("min_x", selection.minX());
        highlightArgs.put("min_y", selection.minY());
        highlightArgs.put("min_z", selection.minZ());
        highlightArgs.put("max_x", selection.maxX());
        highlightArgs.put("max_y", selection.maxY());
        highlightArgs.put("max_z", selection.maxZ());
        highlightArgs.put("duration_seconds", parsed.durationSeconds());
        highlightArgs.put("label", "preview " + selection.prefabId());

        String highlightJson;
        try {
            highlightJson = highlight.execute(toolCtx, highlightArgs);
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[/os-prefab-preview] highlight failed: " + safe(t.getMessage()))
                    .color(Color.RED));
            return;
        }
        int highlightId = intField(Json.parse(highlightJson), "highlight_id", 0);
        plugin.prefabPreviewStore().put(uuid, new PrefabPreviewStore.Preview(
                selection.prefabId(),
                selection.originX(), selection.originY(), selection.originZ(),
                selection.minX(), selection.minY(), selection.minZ(),
                selection.maxX(), selection.maxY(), selection.maxZ(),
                highlightId,
                System.currentTimeMillis()));

        context.sendMessage(Message.raw("[/os-prefab-preview] candidate " + parsed.candidateIndex()
                + " origin=(" + selection.originX() + "," + selection.originY() + "," + selection.originZ() + ")"
                + " score=" + selection.score() + " " + selection.decision())
                .color(Color.GREEN));
        context.sendMessage(Message.raw("[/os-prefab-preview] bbox=("
                + selection.minX() + "," + selection.minY() + "," + selection.minZ() + ")..("
                + selection.maxX() + "," + selection.maxY() + "," + selection.maxZ()
                + "), highlight #" + highlightId + ". Run /os-prefab-place confirm or /os-prefab-place cancel.")
                .color(Color.WHITE));
    }

    @Nonnull
    private static PreviewArgs parseArgs(@Nonnull String[] args) throws BadArgs {
        if (args.length > 6) throw new BadArgs("Too many args.");
        String prefabId = args[0];
        int radius = args.length >= 2 ? intArg(args[1], "radius") : 8;
        int margin = args.length >= 3 ? intArg(args[2], "margin") : 2;
        int candidateIndex = args.length >= 4 ? intArg(args[3], "candidate_index") : 0;
        int candidateStep = args.length >= 5 ? intArg(args[4], "candidate_step") : 2;
        int duration = args.length >= 6 ? intArg(args[5], "duration_seconds") : 90;
        if (candidateIndex < 0) throw new BadArgs("candidate_index must be >= 0.");
        return new PreviewArgs(prefabId, radius, margin, candidateIndex, candidateStep, duration);
    }

    @Nonnull
    @SuppressWarnings("unchecked")
    private static PreviewSelection selectCandidate(@Nonnull String json, int candidateIndex) {
        Object parsed = Json.parse(json);
        if (!(parsed instanceof Map<?, ?> root)) throw new IllegalArgumentException("sonar did not return an object");
        if (root.containsKey("error")) throw new IllegalArgumentException(String.valueOf(root.get("error")));
        String prefabId = stringField(root, "prefab_id");
        Map<String, Object> footprint = mapField(root, "prefab_footprint");
        int[] min = intArray(footprint.get("min"), "prefab_footprint.min");
        int[] max = intArray(footprint.get("max"), "prefab_footprint.max");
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
        return new PreviewSelection(prefabId,
                origin[0], origin[1], origin[2],
                origin[0] + min[0], origin[1] + min[1], origin[2] + min[2],
                origin[0] + max[0], origin[1] + max[1], origin[2] + max[2],
                score, decision);
    }

    @Nonnull
    private static Map<String, Object> mapField(@Nonnull Map<?, ?> root, @Nonnull String key) {
        Object v = root.get(key);
        if (!(v instanceof Map<?, ?> map)) throw new IllegalArgumentException("missing " + key);
        Map<String, Object> out = new HashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (e.getKey() instanceof String s) out.put(s, e.getValue());
        }
        return out;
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
        context.sendMessage(Message.raw("Usage: /os-prefab-preview <prefab_id> [radius] [margin] [candidate_index] [candidate_step] [duration_seconds]")
                .color(Color.GRAY));
        context.sendMessage(Message.raw("Then: /os-prefab-place confirm  OR  /os-prefab-place cancel")
                .color(Color.GRAY));
    }

    @Nonnull
    private static String truncate(@Nonnull String s, int max) {
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }

    @Nonnull
    private static String safe(String s) {
        return s == null ? "<no message>" : s;
    }

    private record PreviewArgs(@Nonnull String prefabId, int radius, int margin,
                               int candidateIndex, int candidateStep, int durationSeconds) {}

    private record PreviewSelection(
            @Nonnull String prefabId,
            int originX, int originY, int originZ,
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ,
            int score,
            @Nonnull String decision) {}

    private static final class BadArgs extends Exception {
        BadArgs(String message) { super(message); }
    }
}
