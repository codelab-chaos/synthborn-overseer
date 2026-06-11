package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

public final class WorldgenAssetReadTool implements Tool {

    public static final String NAME = "worldgen_asset_read";
    private static final int DEFAULT_MAX_CHARS = 24_000;
    private static final int HARD_MAX_CHARS = 80_000;

    private static final String DESCRIPTION =
            "Read one HytaleGenerator template asset as bounded JSON text. Read-only. "
                    + "Use after worldgen_asset_list to inspect a real biome/world-structure/"
                    + "density/assignment template before planning structured template edits. "
                    + "Use worldgen_template_copy/patch/write/check/delete for scratch edits.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"path\":{\"type\":\"string\",\"description\":\"Asset path or relative path, e.g. "
                    + "Biomes/Basic, Server/HytaleGenerator/Biomes/Basic.json, "
                    + "WorldStructures/Zone1_Plains1.\"},"
                    + "\"max_chars\":{\"type\":\"integer\",\"minimum\":1000,\"maximum\":" + HARD_MAX_CHARS
                    + ",\"description\":\"Max text chars returned. Default " + DEFAULT_MAX_CHARS + ".\"}"
                    + "},\"required\":[\"path\"]}";

    private final WorldgenAssetCatalog catalog;

    public WorldgenAssetReadTool(@Nonnull WorldgenAssetCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String path = stringArg(args, "path", null);
        if (path == null) return "{\"ok\":false,\"error\":\"path is required\"}";
        int maxChars = clamp(intArg(args, "max_chars", DEFAULT_MAX_CHARS), 1_000, HARD_MAX_CHARS);
        return WorldgenJson.encode(catalog.read(path, maxChars));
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
