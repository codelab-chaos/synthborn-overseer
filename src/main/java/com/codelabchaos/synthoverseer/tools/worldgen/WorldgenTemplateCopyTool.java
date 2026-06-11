package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

public final class WorldgenTemplateCopyTool implements Tool {

    public static final String NAME = "worldgen_template_copy";

    private static final String DESCRIPTION =
            "Copy one existing HytaleGenerator template into the worldgen scratch pack. "
                    + "Use this before editing: source_path is read from stock or scratch assets; "
                    + "target_path is always written under the scratch root. Does not reload or promote.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"source_path\":{\"type\":\"string\",\"description\":\"Existing template path, e.g. Biomes/Plains1/Plains1_Oak.\"},"
                    + "\"target_path\":{\"type\":\"string\",\"description\":\"Scratch target path, e.g. Biomes/Scratch/RollingDeepwood_Plains1_Oak.\"},"
                    + "\"overwrite\":{\"type\":\"boolean\",\"description\":\"Replace existing scratch file. Default false.\"}"
                    + "},\"required\":[\"source_path\",\"target_path\"]}";

    private final WorldgenAssetCatalog catalog;

    public WorldgenTemplateCopyTool(@Nonnull WorldgenAssetCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String source = stringArg(args, "source_path");
        String target = stringArg(args, "target_path");
        if (source == null) return "{\"ok\":false,\"error\":\"source_path is required\"}";
        if (target == null) return "{\"ok\":false,\"error\":\"target_path is required\"}";
        boolean overwrite = boolArg(args, "overwrite", false);
        return WorldgenJson.encode(catalog.copyTemplate(source, target, overwrite));
    }

    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static boolean boolArg(@Nonnull Map<String, Object> args, @Nonnull String key, boolean def) {
        Object v = args.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return def;
    }
}
