package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class WorldgenPromoteTool implements Tool {

    public static final String NAME = "worldgen_promote";

    private static final String DESCRIPTION =
            "Promote checked scratch HytaleGenerator templates into the SynthOverseerWorldgen "
                    + "loose asset pack. This publishes data only; call worldgen_reload after "
                    + "promotion before expecting generated terrain to change.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"paths\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},"
                    + "\"description\":\"Scratch template paths to promote, e.g. [\\\"Biomes/Scratch/MyBiome\\\"].\"},"
                    + "\"path\":{\"type\":\"string\",\"description\":\"Convenience single scratch template path.\"},"
                    + "\"overwrite\":{\"type\":\"boolean\",\"description\":\"Replace existing promoted files. Default true.\"}"
                    + "}}";

    private final WorldgenAssetCatalog catalog;

    public WorldgenPromoteTool(@Nonnull WorldgenAssetCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        List<String> paths = pathsArg(args);
        if (paths.isEmpty()) return "{\"ok\":false,\"error\":\"paths or path is required\"}";
        boolean overwrite = boolArg(args, "overwrite", true);
        return WorldgenJson.encode(catalog.promoteScratchAssets(paths, overwrite));
    }

    @Nonnull
    private static List<String> pathsArg(@Nonnull Map<String, Object> args) {
        List<String> out = new ArrayList<>();
        Object paths = args.get("paths");
        if (paths instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String s && !s.isBlank()) out.add(s.trim());
            }
        }
        Object path = args.get("path");
        if (path instanceof String s && !s.isBlank()) out.add(s.trim());
        return out;
    }

    private static boolean boolArg(@Nonnull Map<String, Object> args, @Nonnull String key, boolean def) {
        Object v = args.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return def;
    }
}
