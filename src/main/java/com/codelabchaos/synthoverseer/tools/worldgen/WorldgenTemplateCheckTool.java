package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

public final class WorldgenTemplateCheckTool implements Tool {

    public static final String NAME = "worldgen_template_check";

    private static final String DESCRIPTION =
            "Validate that a stock or scratch worldgen template exists and parses as JSON. "
                    + "Returns basic Type/Name metadata when present. This is a syntax/shape check, not a live reload.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"path\":{\"type\":\"string\",\"description\":\"Template path to validate.\"}"
                    + "},\"required\":[\"path\"]}";

    private final WorldgenAssetCatalog catalog;

    public WorldgenTemplateCheckTool(@Nonnull WorldgenAssetCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String path = stringArg(args, "path");
        if (path == null) return "{\"ok\":false,\"error\":\"path is required\"}";
        return WorldgenJson.encode(catalog.checkAsset(path));
    }

    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : null;
    }
}
