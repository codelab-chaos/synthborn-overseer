package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;

/** Dismiss one or all active prefab previews. */
public final class CancelPrefabPreviewTool implements Tool {
    public static final String NAME = "cancel_prefab_preview";

    private static final String DESCRIPTION =
            "Cancel one active prefab preview without placing it, or cancel all active previews. "
                    + "After removal, redraws any remaining debug wireframe boxes. Pass preview_id to "
                    + "cancel a specific visible option; omitted preview_id targets the latest preview. "
                    + "Use all=true for 'clear every preview', 'clear the boxes', or a rejected comparison set.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"preview_id\":{\"type\":\"string\",\"description\":\"Optional preview id to cancel. Defaults to the latest preview.\"},"
                    + "\"all\":{\"type\":\"boolean\",\"description\":\"If true, cancel all active prefab previews.\"}"
                    + "},\"required\":[]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        UUID uuid = PrefabPreviewToolSupport.playerUuid(context);
        if (uuid == null) {
            return PrefabPreviewToolSupport.error("no player context — cancel_prefab_preview requires an in-game caller");
        }
        boolean all = Boolean.TRUE.equals(args.get("all"));
        if (all) {
            java.util.List<PrefabPreviewStore.Preview> removed = context.plugin().prefabPreviewStore().removeAll(uuid);
            PrefabPreviewGhostRenderer.Result ghost = PrefabPreviewToolSupport.clearGhost(context, uuid);
            for (PrefabPreviewStore.Preview preview : removed) {
                PrefabPreviewToolSupport.clearHighlight(context, preview.highlightId());
            }
            PrefabPreviewToolSupport.clearDebugOverlay(context);
            return "{\"ok\":true,\"action\":\"cancelled\",\"cleared\":" + !removed.isEmpty()
                    + ",\"preview_count\":" + removed.size()
                    + ",\"ghost_markers\":" + ghost.placedOrRestored()
                    + ",\"ghost_failed\":" + ghost.failed() + "}";
        }

        String previewId = PrefabPreviewToolSupport.previewIdArg(args);
        PrefabPreviewStore.Preview preview = previewId == null
                ? context.plugin().prefabPreviewStore().remove(uuid)
                : context.plugin().prefabPreviewStore().remove(uuid, previewId);
        if (preview == null) {
            return "{\"ok\":true,\"action\":\"cancelled\",\"cleared\":false,\"note\":\"no pending prefab preview\"}";
        }

        PrefabPreviewGhostRenderer.Result ghost = PrefabPreviewToolSupport.clearGhost(context, uuid);
        PrefabPreviewToolSupport.clearHighlight(context, preview.highlightId());
        PrefabPreviewToolSupport.redrawDebugOverlays(context, uuid, null, null);
        String base = PrefabPreviewToolSupport.renderPreviewJson(preview, ghost, "cancelled");
        return base.substring(0, base.length() - 1) + ",\"cleared\":true}";
    }
}
