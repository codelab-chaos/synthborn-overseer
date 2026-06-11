package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class WorldgenTemplateCheckSetTool implements Tool {

    public static final String NAME = "worldgen_template_check_set";

    private static final String DESCRIPTION =
            "Validate several stock or scratch worldgen templates in one call. "
                    + "Use after clone/patch/write operations to verify the edited set parses as JSON.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"paths\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},\"description\":\"Template paths to validate.\"}"
                    + "},\"required\":[\"paths\"]}";

    private final WorldgenAssetCatalog catalog;

    public WorldgenTemplateCheckSetTool(@Nonnull WorldgenAssetCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Object rawPaths = args.get("paths");
        if (!(rawPaths instanceof List<?> list) || list.isEmpty()) {
            return "{\"ok\":false,\"error\":\"paths array is required\"}";
        }
        List<Object> results = new ArrayList<>();
        boolean ok = true;
        for (Object item : list) {
            String path = item instanceof String s && !s.isBlank() ? s.trim() : null;
            if (path == null) {
                Map<String, Object> err = new LinkedHashMap<>();
                err.put("ok", false);
                err.put("error", "path item must be a non-empty string");
                results.add(err);
                ok = false;
                continue;
            }
            Map<String, Object> result = catalog.checkAsset(path);
            if (!Boolean.TRUE.equals(result.get("ok"))) ok = false;
            results.add(result);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", ok);
        out.put("count", results.size());
        out.put("results", results);
        return WorldgenJson.encode(out);
    }
}
