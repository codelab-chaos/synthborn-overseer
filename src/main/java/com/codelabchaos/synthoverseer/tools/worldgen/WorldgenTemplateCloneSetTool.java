package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class WorldgenTemplateCloneSetTool implements Tool {

    public static final String NAME = "worldgen_template_clone_set";

    private static final String DESCRIPTION =
            "Copy multiple worldgen templates into the scratch pack in one call. "
                    + "Each item supplies source_path and target_path. Use for biome + assignment + world-structure sets.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"templates\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{"
                    + "\"source_path\":{\"type\":\"string\"},\"target_path\":{\"type\":\"string\"}},"
                    + "\"required\":[\"source_path\",\"target_path\"]}},"
                    + "\"overwrite\":{\"type\":\"boolean\",\"description\":\"Replace existing scratch files. Default false.\"}"
                    + "},\"required\":[\"templates\"]}";

    private final WorldgenAssetCatalog catalog;

    public WorldgenTemplateCloneSetTool(@Nonnull WorldgenAssetCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Object rawTemplates = args.get("templates");
        if (!(rawTemplates instanceof List<?> list) || list.isEmpty()) {
            return "{\"ok\":false,\"error\":\"templates array is required\"}";
        }
        boolean overwrite = boolArg(args, "overwrite", false);
        List<Object> results = new ArrayList<>();
        boolean ok = true;
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) {
                ok = false;
                results.add(error("template item must be an object"));
                continue;
            }
            String source = stringVal(m.get("source_path"));
            String target = stringVal(m.get("target_path"));
            if (source == null || target == null) {
                ok = false;
                results.add(error("source_path and target_path are required"));
                continue;
            }
            Map<String, Object> result = catalog.copyTemplate(source, target, overwrite);
            if (!Boolean.TRUE.equals(result.get("ok"))) ok = false;
            results.add(result);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", ok);
        out.put("count", results.size());
        out.put("results", results);
        return WorldgenJson.encode(out);
    }

    private static boolean boolArg(@Nonnull Map<String, Object> args, @Nonnull String key, boolean def) {
        Object v = args.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return def;
    }

    private static String stringVal(Object v) {
        return v instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static Map<String, Object> error(@Nonnull String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("error", message);
        return out;
    }
}
