package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

public final class WorldgenTemplatePatchTool implements Tool {

    public static final String NAME = "worldgen_template_patch";

    private static final String DESCRIPTION =
            "Apply a JSON merge patch to a worldgen template and write the result into the scratch pack. "
                    + "Object fields merge recursively; null deletes a field; arrays/scalars replace. "
                    + "Use target_path to clone-and-patch from stock into scratch, or omit it to patch an existing scratch file.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"source_path\":{\"type\":\"string\",\"description\":\"Template to read from stock or scratch.\"},"
                    + "\"target_path\":{\"type\":\"string\",\"description\":\"Optional scratch output path. Defaults to source_path.\"},"
                    + "\"patch_json\":{\"type\":\"string\",\"description\":\"JSON merge patch object.\"},"
                    + "\"overwrite\":{\"type\":\"boolean\",\"description\":\"Replace existing scratch file. Default true.\"}"
                    + "},\"required\":[\"source_path\",\"patch_json\"]}";

    private final WorldgenAssetCatalog catalog;

    public WorldgenTemplatePatchTool(@Nonnull WorldgenAssetCatalog catalog) {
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
        String patch = stringArg(args, "patch_json");
        if (source == null) return "{\"ok\":false,\"error\":\"source_path is required\"}";
        if (patch == null) return "{\"ok\":false,\"error\":\"patch_json is required\"}";
        boolean overwrite = boolArg(args, "overwrite", true);
        return WorldgenJson.encode(catalog.patchScratchAsset(source, target, patch, overwrite));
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
