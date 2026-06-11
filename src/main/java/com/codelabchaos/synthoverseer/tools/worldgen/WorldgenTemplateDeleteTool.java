package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

public final class WorldgenTemplateDeleteTool implements Tool {

    public static final String NAME = "worldgen_template_delete";

    private static final String DESCRIPTION =
            "Delete one worldgen template from the scratch pack. Cannot delete stock game assets.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"path\":{\"type\":\"string\",\"description\":\"Scratch template path to delete.\"}"
                    + "},\"required\":[\"path\"]}";

    private final WorldgenAssetCatalog catalog;

    public WorldgenTemplateDeleteTool(@Nonnull WorldgenAssetCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String path = stringArg(args, "path");
        if (path == null) return "{\"ok\":false,\"error\":\"path is required\"}";
        return WorldgenJson.encode(catalog.deleteScratchAsset(path));
    }

    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : null;
    }
}
