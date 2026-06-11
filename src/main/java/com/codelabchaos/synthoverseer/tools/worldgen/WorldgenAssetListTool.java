package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.LinkedHashMap;
import java.util.Map;

public final class WorldgenAssetListTool implements Tool {

    public static final String NAME = "worldgen_asset_list";
    private static final int DEFAULT_LIMIT = 80;
    private static final int HARD_LIMIT = 300;

    private static final String DESCRIPTION =
            "List HytaleGenerator worldgen template assets from the game assets. Read-only. "
                    + "Use before authoring template operations so you can inspect real "
                    + "Biomes, WorldStructures, Density, Assignments, Props, PropDistributions, "
                    + "Positions, Settings, Graphs, or BlockMasks instead of guessing paths. "
                    + "Use worldgen_template_copy/patch/write/check/delete for scratch edits.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"kind\":{\"type\":\"string\",\"enum\":[\"all\",\"biomes\",\"world_structures\","
                    + "\"density\",\"assignments\",\"props\",\"prop_distributions\",\"positions\","
                    + "\"settings\",\"graphs\",\"block_masks\"],\"description\":\"Asset family to list. "
                    + "Default all.\"},"
                    + "\"prefix\":{\"type\":\"string\",\"description\":\"Optional case-insensitive substring "
                    + "filter against the path under Server/HytaleGenerator.\"},"
                    + "\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + HARD_LIMIT
                    + ",\"description\":\"Max results. Default " + DEFAULT_LIMIT + ".\"}"
                    + "},\"required\":[]}";

    private final WorldgenAssetCatalog catalog;

    public WorldgenAssetListTool(@Nonnull WorldgenAssetCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String kind = stringArg(args, "kind", "all");
        String prefix = stringArg(args, "prefix", null);
        int limit = clamp(intArg(args, "limit", DEFAULT_LIMIT), 1, HARD_LIMIT);
        var results = catalog.list(kind, prefix, limit);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", catalog.available());
        out.put("mode", "read_plus_scratch");
        out.put("source", catalog.describeSource());
        out.put("kind", kind);
        if (prefix != null) out.put("prefix", prefix);
        out.put("shown", results.size());
        out.put("results", results);
        if (!catalog.available()) {
            out.put("hint", "Set " + WorldgenAssetCatalog.PROP_ASSETS_ROOT + " or "
                    + WorldgenAssetCatalog.ENV_ASSETS_ROOT + " to extracted _Assets or Assets.zip.");
        }
        return WorldgenJson.encode(out);
    }

    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key, String def) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : def;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int def) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
