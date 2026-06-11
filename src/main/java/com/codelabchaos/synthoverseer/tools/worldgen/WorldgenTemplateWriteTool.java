package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

public final class WorldgenTemplateWriteTool implements Tool {

    public static final String NAME = "worldgen_template_write";

    private static final String DESCRIPTION =
            "Write a complete JSON worldgen template into the scratch pack. Validates JSON before writing. "
                    + "Prefer worldgen_template_copy plus worldgen_template_patch for normal edits.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"path\":{\"type\":\"string\",\"description\":\"Scratch template path to write.\"},"
                    + "\"json\":{\"type\":\"string\",\"description\":\"Complete JSON template text.\"},"
                    + "\"overwrite\":{\"type\":\"boolean\",\"description\":\"Replace existing scratch file. Default false.\"}"
                    + "},\"required\":[\"path\",\"json\"]}";

    private final WorldgenAssetCatalog catalog;

    public WorldgenTemplateWriteTool(@Nonnull WorldgenAssetCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String path = stringArg(args, "path");
        String json = stringArg(args, "json");
        if (path == null) return "{\"ok\":false,\"error\":\"path is required\"}";
        if (json == null) return "{\"ok\":false,\"error\":\"json is required\"}";
        boolean overwrite = boolArg(args, "overwrite", false);
        return WorldgenJson.encode(catalog.writeScratchAsset(path, json, overwrite));
    }

    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s : null;
    }

    private static boolean boolArg(@Nonnull Map<String, Object> args, @Nonnull String key, boolean def) {
        Object v = args.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return def;
    }
}
