package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

public final class WorldgenReloadTool implements Tool {

    public static final String NAME = "worldgen_reload";

    private static final String DESCRIPTION =
            "Run Hytale's core worldgen reload command as the in-game caller. This can clear "
                    + "generated chunks, but it is not the authoritative HytaleGenerator asset "
                    + "visibility check. Use worldgen_asset_status after promote/restart to verify "
                    + "promoted templates are in live asset stores.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"clear_loaded_chunks\":{\"type\":\"boolean\","
                    + "\"description\":\"Pass the worldgen reload clear flag. Default false.\"}"
                    + "}}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        boolean clear = boolArg(args, "clear_loaded_chunks", false);
        String command = clear ? "worldgen reload --clear" : "worldgen reload";
        return WorldgenJson.encode(WorldgenCommandDispatch.dispatch(context, command));
    }

    private static boolean boolArg(@Nonnull Map<String, Object> args, @Nonnull String key, boolean def) {
        Object v = args.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return def;
    }
}
