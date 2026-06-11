package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.LinkedHashMap;
import java.util.Map;

public final class WorldgenEnableV2Tool implements Tool {

    public static final String NAME = "worldgen_enable_v2";

    private static final String DESCRIPTION =
            "Destructive setup for Worldgen 2 experiments. Sets the caller's world generation "
                    + "type to HytaleGenerator, then optionally runs worldgen reload --clear. "
                    + "This regenerates/clears generated terrain and can destroy existing world "
                    + "changes. Only call after the user explicitly agrees to destructive V2 setup.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"confirm_destroy_world\":{\"type\":\"boolean\","
                    + "\"description\":\"Required true. Confirms the user accepted destructive terrain regeneration.\"},"
                    + "\"reload_clear\":{\"type\":\"boolean\","
                    + "\"description\":\"Run worldgen reload --clear after setting HytaleGenerator. Default true.\"}"
                    + "},\"required\":[\"confirm_destroy_world\"]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        if (!boolArg(args, "confirm_destroy_world", false)) {
            return "{\"ok\":false,\"error\":\"confirm_destroy_world=true is required because this can destroy/regenerate terrain\"}";
        }

        boolean reloadClear = boolArg(args, "reload_clear", true);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("destructive", true);
        out.put("set_worldgentype", WorldgenCommandDispatch.dispatch(
                context, "world settings worldgentype set HytaleGenerator"));
        if (reloadClear) {
            out.put("reload_clear", WorldgenCommandDispatch.dispatch(context, "worldgen reload --clear"));
        } else {
            out.put("reload_clear", "skipped");
        }
        out.put("warning", "Existing/generated chunks may be regenerated. Use this only on disposable test worlds.");
        return WorldgenJson.encode(out);
    }

    private static boolean boolArg(@Nonnull Map<String, Object> args, @Nonnull String key, boolean def) {
        Object v = args.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return def;
    }
}
