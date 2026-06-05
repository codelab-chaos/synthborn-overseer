package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** LLM-facing version of {@code /os-prefab-preview}. */
public final class PreviewPrefabTool implements Tool {
    public static final String NAME = "preview_prefab";

    private static final String DESCRIPTION =
            "Preview a prefab placement for the player instead of immediately placing it. "
                    + "Runs prefab_placement_sonar, stores the selected candidate as a named "
                    + "per-player prefab preview, redraws all active debug wireframe bbox outlines, "
                    + "and returns preview_id plus origin/bbox. Multi-preview comparison is supported: "
                    + "call preview_prefab repeatedly without preview_id to create preview_1, preview_2, "
                    + "etc. for side-by-side visible options. Pass preview_id to replace one option. "
                    + "Follow with nudge_prefab_preview, confirm_prefab_preview, or cancel_prefab_preview "
                    + "using preview_id when the player chooses a specific option.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"prefab_id\":{\"type\":\"string\",\"description\":\"Prefab id from search_prefabs/prefab_details.\"},"
                    + "\"search_radius\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":24,\"description\":\"Search radius around player/center. Default 8.\"},"
                    + "\"margin\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":6,\"description\":\"Extra terrain margin to inspect. Default 2.\"},"
                    + "\"candidate_index\":{\"type\":\"integer\",\"minimum\":0,\"description\":\"Which ranked candidate to preview. Default 0.\"},"
                    + "\"candidate_step\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":8,\"description\":\"Candidate spacing. Default 2.\"},"
                    + "\"center_x\":{\"type\":\"integer\",\"description\":\"Optional world X search center.\"},"
                    + "\"center_z\":{\"type\":\"integer\",\"description\":\"Optional world Z search center.\"},"
                    + "\"preview_id\":{\"type\":\"string\",\"description\":\"Optional stable id to replace, such as preview_1. If omitted, creates the next preview id.\"}"
                    + "},\"required\":[\"prefab_id\"]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        UUID uuid = PrefabPreviewToolSupport.playerUuid(context);
        if (uuid == null) {
            return PrefabPreviewToolSupport.error("no player context — preview_prefab requires an in-game caller");
        }
        String prefabId = PrefabPreviewToolSupport.optionalString(args, "prefab_id");
        if (prefabId == null) {
            return PrefabPreviewToolSupport.error("missing prefab_id");
        }

        int candidateIndex = Math.max(0, PrefabPreviewToolSupport.intArg(args, "candidate_index", 0));

        Tool sonar = context.plugin().toolRegistry().find(PrefabPlacementSonarTool.NAME);
        if (sonar == null || !sonar.enabled(context.plugin().config())) {
            return PrefabPreviewToolSupport.error("prefab_placement_sonar is not available");
        }
        Map<String, Object> sonarArgs = new HashMap<>();
        sonarArgs.put("prefab_id", prefabId);
        sonarArgs.put("search_radius", PrefabPreviewToolSupport.intArg(args, "search_radius", 8));
        sonarArgs.put("margin", PrefabPreviewToolSupport.intArg(args, "margin", 2));
        sonarArgs.put("candidate_step", PrefabPreviewToolSupport.intArg(args, "candidate_step", 2));
        sonarArgs.put("max_candidates", Math.max(candidateIndex + 1, 3));
        Integer centerX = PrefabPreviewToolSupport.optionalInt(args, "center_x");
        Integer centerZ = PrefabPreviewToolSupport.optionalInt(args, "center_z");
        if (centerX != null) sonarArgs.put("center_x", centerX);
        if (centerZ != null) sonarArgs.put("center_z", centerZ);

        String sonarJson = sonar.execute(context, sonarArgs);
        PreviewSelection selection = selectCandidate(sonarJson, candidateIndex);

        String previewId = PrefabPreviewToolSupport.previewIdArg(args);
        if (previewId == null) {
            previewId = context.plugin().prefabPreviewStore().nextId(uuid);
        }
        PrefabPreviewStore.Preview existing = context.plugin().prefabPreviewStore().remove(uuid, previewId);
        if (existing != null) {
            PrefabPreviewToolSupport.clearHighlight(context, existing.highlightId());
            PrefabPreviewToolSupport.clearGhost(context, uuid);
        }

        PrefabPreviewStore.Preview preview = new PrefabPreviewStore.Preview(
                previewId,
                selection.prefabId(),
                selection.originX(), selection.originY(), selection.originZ(),
                selection.minX(), selection.minY(), selection.minZ(),
                selection.maxX(), selection.maxY(), selection.maxZ(),
                0,
                System.currentTimeMillis());
        context.plugin().prefabPreviewStore().put(uuid, preview);
        PrefabPreviewToolSupport.redrawDebugOverlays(context, uuid, preview.previewId(), null);

        PrefabPreviewGhostRenderer.Result ghost = PrefabPreviewToolSupport.NO_GHOST;
        String base = PrefabPreviewToolSupport.renderPreviewJson(preview, ghost, "previewed");
        return base.substring(0, base.length() - 1)
                + ",\"candidate_index\":" + candidateIndex
                + ",\"candidate_score\":" + selection.score()
                + ",\"candidate_decision\":\"" + PrefabPreviewToolSupport.escape(selection.decision()) + "\""
                + ",\"preview_count\":" + context.plugin().prefabPreviewStore().all(uuid).size()
                + ",\"next\":\"For comparison, you may call preview_prefab again to add another visible box. Otherwise ask the player whether to confirm, cancel, or nudge this preview_id.\"}";
    }

    @Nonnull
    private static PreviewSelection selectCandidate(@Nonnull String json, int candidateIndex) {
        Object parsed = Json.parse(json);
        if (!(parsed instanceof Map<?, ?> root)) throw new IllegalArgumentException("sonar did not return an object");
        if (root.containsKey("error")) throw new IllegalArgumentException(String.valueOf(root.get("error")));
        String prefabId = PrefabPreviewToolSupport.stringField(root, "prefab_id");
        Map<String, Object> footprint = PrefabPreviewToolSupport.mapField(root, "prefab_footprint");
        int[] min = PrefabPreviewToolSupport.intArray(footprint.get("min"), "prefab_footprint.min");
        int[] max = PrefabPreviewToolSupport.intArray(footprint.get("max"), "prefab_footprint.max");
        Object candidatesNode = root.get("candidates");
        if (!(candidatesNode instanceof List<?> candidates) || candidateIndex >= candidates.size()) {
            throw new IllegalArgumentException("candidate " + candidateIndex + " is not available");
        }
        Object rawCandidate = candidates.get(candidateIndex);
        if (!(rawCandidate instanceof Map<?, ?> candidate)) {
            throw new IllegalArgumentException("candidate " + candidateIndex + " is malformed");
        }
        int[] origin = PrefabPreviewToolSupport.intArray(candidate.get("origin"), "candidate.origin");
        int score = PrefabPreviewToolSupport.intField(candidate, "score", 0);
        String decision = PrefabPreviewToolSupport.stringField(candidate, "decision");
        return new PreviewSelection(prefabId,
                origin[0], origin[1], origin[2],
                origin[0] + min[0], origin[1] + min[1], origin[2] + min[2],
                origin[0] + max[0], origin[1] + max[1], origin[2] + max[2],
                score, decision);
    }

    private record PreviewSelection(
            @Nonnull String prefabId,
            int originX, int originY, int originZ,
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ,
            int score,
            @Nonnull String decision) {}
}
