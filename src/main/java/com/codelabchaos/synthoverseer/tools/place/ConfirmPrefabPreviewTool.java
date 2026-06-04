package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Finalize the player's pending prefab preview using the stored origin. */
public final class ConfirmPrefabPreviewTool implements Tool {
    public static final String NAME = "confirm_prefab_preview";

    private static final String DESCRIPTION =
            "Place the player's active prefab preview at its currently previewed origin. "
                    + "Clears the temporary preview outline first, calls "
                    + "place_prefab with the stored origin, then removes the pending preview. "
                    + "Use only after the player approves the preview.";

    private static final String SCHEMA = "{\"type\":\"object\",\"properties\":{},\"required\":[]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        UUID uuid = PrefabPreviewToolSupport.playerUuid(context);
        if (uuid == null) {
            return PrefabPreviewToolSupport.error("no player context — confirm_prefab_preview requires an in-game caller");
        }
        PrefabPreviewStore.Preview preview = context.plugin().prefabPreviewStore().get(uuid);
        if (preview == null) {
            return PrefabPreviewToolSupport.error("no pending prefab preview; call preview_prefab first");
        }

        PrefabPreviewGhostRenderer.Result clearGhost = PrefabPreviewToolSupport.clearGhost(context, uuid);
        PrefabPreviewToolSupport.clearHighlight(context, preview.highlightId());
        PrefabPreviewToolSupport.clearDebugOverlay(context);
        Tool place = context.plugin().toolRegistry().find(PlacePrefabTool.NAME);
        if (place == null || !place.enabled(context.plugin().config())) {
            PrefabPreviewToolSupport.sendDebugOverlay(context, preview, false);
            context.plugin().prefabPreviewStore().put(uuid, preview.movedBy(0, 0, 0, 0));
            return PrefabPreviewToolSupport.error("place_prefab is not available");
        }

        Map<String, Object> placeArgs = new HashMap<>();
        placeArgs.put("prefab_id", preview.prefabId());
        placeArgs.put("origin_x", preview.originX());
        placeArgs.put("origin_y", preview.originY());
        placeArgs.put("origin_z", preview.originZ());
        String result = place.execute(context, placeArgs);
        if (result.contains("\"error\"") || result.contains("\"ok\":false")) {
            PrefabPreviewToolSupport.sendDebugOverlay(context, preview, false);
            context.plugin().prefabPreviewStore().put(uuid, preview.movedBy(0, 0, 0, 0));
            return "{\"ok\":false,\"error\":\"place_prefab failed\",\"place_result\":"
                    + quote(result) + "}";
        }

        context.plugin().prefabPreviewStore().remove(uuid);

        String base = PrefabPreviewToolSupport.renderPreviewJson(preview, clearGhost, "confirmed");
        return base.substring(0, base.length() - 1)
                + ",\"place_result\":" + quote(result) + "}";
    }

    @Nonnull
    private static String quote(@Nonnull String value) {
        return "\"" + PrefabPreviewToolSupport.escape(value)
                .replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }
}
