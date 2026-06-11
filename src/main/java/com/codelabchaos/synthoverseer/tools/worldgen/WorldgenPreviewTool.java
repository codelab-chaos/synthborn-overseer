package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.Map;

public final class WorldgenPreviewTool implements Tool {

    public static final String NAME = "worldgen_preview";

    private static final String DESCRIPTION =
            "Refresh the live HytaleGenerator viewport for the in-game caller. Default mode is viewport, "
                    + "which runs Hytale's viewport command around the player. Instance mode "
                    + "runs instances spawn and requires a valid Server/Instances asset name.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"mode\":{\"type\":\"string\",\"enum\":[\"viewport\",\"instance\"],\"description\":\"Default viewport.\"},"
                    + "\"radius\":{\"type\":\"integer\",\"description\":\"Viewport radius. Default 10; clamped 1..32.\"},"
                    + "\"instance\":{\"type\":\"string\",\"description\":\"Instance asset name for mode=instance.\"}"
                    + "}}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String mode = stringArg(args, "mode", "viewport").toLowerCase();
        String command;
        if ("instance".equals(mode)) {
            String instance = stringArg(args, "instance", null);
            if (instance == null) return "{\"ok\":false,\"error\":\"instance is required for mode=instance\"}";
            if (!instance.matches("[A-Za-z0-9_./-]+")) {
                return "{\"ok\":false,\"error\":\"instance may only contain letters, numbers, underscore, dash, slash, or dot\"}";
            }
            command = "instances spawn " + instance;
        } else {
            int radius = intArg(args, "radius", 10);
            radius = Math.max(1, Math.min(radius, 32));
            command = "viewport --radius " + radius;
        }
        return WorldgenJson.encode(WorldgenCommandDispatch.dispatch(context, command));
    }

    private static String stringArg(@Nonnull Map<String, Object> args,
                                    @Nonnull String key,
                                    String def) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : def;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int def) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return def;
            }
        }
        return def;
    }
}
