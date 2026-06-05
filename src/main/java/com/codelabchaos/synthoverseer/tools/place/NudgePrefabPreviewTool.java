package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;

/** Move the player's stored prefab preview and redraw its visible markers. */
public final class NudgePrefabPreviewTool implements Tool {
    public static final String NAME = "nudge_prefab_preview";

    private static final String DESCRIPTION =
            "Move one of the player's active prefab previews before final placement. Use exact dx/dy/dz "
                    + "for deterministic shifts, or direction plus blocks for player-friendly "
                    + "nudges such as left/right/forward/back/up/down. Redraws all active debug wireframe "
                    + "bbox outlines so multi-preview comparisons stay visible. Does not place the prefab. "
                    + "Pass preview_id to move a specific option; omitted preview_id targets the latest preview.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"dx\":{\"type\":\"integer\",\"description\":\"Exact X delta. Use with dy and dz.\"},"
                    + "\"dy\":{\"type\":\"integer\",\"description\":\"Exact Y delta. Use with dx and dz.\"},"
                    + "\"dz\":{\"type\":\"integer\",\"description\":\"Exact Z delta. Use with dx and dy.\"},"
                    + "\"direction\":{\"type\":\"string\",\"enum\":[\"left\",\"right\",\"forward\",\"back\",\"backward\",\"up\",\"down\",\"north\",\"south\",\"east\",\"west\"],\"description\":\"Optional named direction when not using dx/dy/dz.\"},"
                    + "\"blocks\":{\"type\":\"integer\",\"description\":\"Blocks to move for direction mode. Default 1.\"},"
                    + "\"preview_id\":{\"type\":\"string\",\"description\":\"Optional preview id to move. Defaults to the latest preview.\"}"
                    + "},\"required\":[]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        UUID uuid = PrefabPreviewToolSupport.playerUuid(context);
        if (uuid == null) {
            return PrefabPreviewToolSupport.error("no player context — nudge_prefab_preview requires an in-game caller");
        }
        PrefabPreviewStore.Preview preview = PrefabPreviewToolSupport.previewArg(context, uuid, args);
        if (preview == null) {
            return PrefabPreviewToolSupport.error("no pending prefab preview; call preview_prefab first");
        }

        int[] delta = delta(context, args);
        if (delta[0] == 0 && delta[1] == 0 && delta[2] == 0) {
            return PrefabPreviewToolSupport.error("nudge delta is zero");
        }

        PrefabPreviewToolSupport.clearHighlight(context, preview.highlightId());
        PrefabPreviewStore.Preview shifted = preview.movedBy(delta[0], delta[1], delta[2], 0);
        context.plugin().prefabPreviewStore().put(uuid, shifted);
        PrefabPreviewToolSupport.redrawDebugOverlays(context, uuid, shifted.previewId(), null);

        PrefabPreviewGhostRenderer.Result ghost = PrefabPreviewToolSupport.NO_GHOST;
        String base = PrefabPreviewToolSupport.renderPreviewJson(shifted, ghost, "nudged");
        return base.substring(0, base.length() - 1)
                + ",\"delta\":[" + delta[0] + "," + delta[1] + "," + delta[2] + "]"
                + ",\"next\":\"Ask the player whether to confirm, cancel, or nudge this preview_id again.\"}";
    }

    @Nonnull
    private static int[] delta(@Nonnull ToolCallContext context,
                               @Nonnull Map<String, Object> args) throws Exception {
        Integer dx = PrefabPreviewToolSupport.optionalInt(args, "dx");
        Integer dy = PrefabPreviewToolSupport.optionalInt(args, "dy");
        Integer dz = PrefabPreviewToolSupport.optionalInt(args, "dz");
        if (dx != null || dy != null || dz != null) {
            return new int[] {
                    dx == null ? 0 : dx,
                    dy == null ? 0 : dy,
                    dz == null ? 0 : dz
            };
        }
        String direction = PrefabPreviewToolSupport.optionalString(args, "direction");
        if (direction == null) {
            return new int[] {0, 0, 0};
        }
        int blocks = PrefabPreviewToolSupport.intArg(args, "blocks", 1);
        return PrefabPreviewToolSupport.directionDelta(context, direction, blocks);
    }
}
