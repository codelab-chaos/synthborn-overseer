package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;

/** Dismiss the player's active prefab preview and restore temporary markers. */
public final class CancelPrefabPreviewTool implements Tool {
    public static final String NAME = "cancel_prefab_preview";

    private static final String DESCRIPTION =
            "Cancel the player's active prefab preview without placing it. Clears the preview "
                    + "outline and removes the "
                    + "pending preview state. Use when the player says never mind, cancel, "
                    + "clear the preview, or rejects a proposed placement.";

    private static final String SCHEMA = "{\"type\":\"object\",\"properties\":{},\"required\":[]}";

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
        PrefabPreviewStore.Preview preview = context.plugin().prefabPreviewStore().remove(uuid);
        if (preview == null) {
            return "{\"ok\":true,\"action\":\"cancelled\",\"cleared\":false,\"note\":\"no pending prefab preview\"}";
        }

        PrefabPreviewGhostRenderer.Result ghost = PrefabPreviewToolSupport.clearGhost(context, uuid);
        PrefabPreviewToolSupport.clearHighlight(context, preview.highlightId());
        PrefabPreviewToolSupport.clearDebugOverlay(context);
        String base = PrefabPreviewToolSupport.renderPreviewJson(preview, ghost, "cancelled");
        return base.substring(0, base.length() - 1) + ",\"cleared\":true}";
    }
}
