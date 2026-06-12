package com.codelabchaos.synthoverseer.tools.overseer;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.yolo.YoloModeController;
import com.codelabchaos.synthoverseer.yolo.YoloPromptDeck;
import com.hypixel.hytale.server.core.universe.PlayerRef;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Lets the Overseer choose which of the three offered YOLO prompts should run next. */
public final class SetYoloNextPromptTool implements Tool {

    public static final String NAME = "set_yolo_next_prompt";

    private static final String DESCRIPTION =
            "YOLO mode only: choose the next autonomous prompt from the 3 numbered choices "
                    + "shown in the current YOLO prompt. Use choice=1, 2, or 3.";
    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{\"choice\":{\"type\":\"integer\","
                    + "\"minimum\":1,\"maximum\":3,\"description\":\"The numbered YOLO next-prompt choice.\"}},"
                    + "\"required\":[\"choice\"]}";

    private final YoloModeController controller;

    public SetYoloNextPromptTool(@Nonnull YoloModeController controller) {
        this.controller = controller;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isToolEnabled(NAME, true);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        int choice = intArg(args.get("choice"));
        if (choice < 1 || choice > 3) return "{\"ok\":false,\"error\":\"choice must be 1, 2, or 3\"}";
        UUID uuid = resolvePlayerUuid(context);
        if (uuid == null) return "{\"ok\":false,\"error\":\"no player context\"}";
        YoloModeController.SetNextResult result = controller.setNextChoice(uuid, choice);
        StringBuilder b = new StringBuilder(240);
        b.append("{\"ok\":").append(result.ok());
        b.append(",\"message\":\"").append(escape(result.message())).append('"');
        if (result.selected() != null) {
            b.append(",\"selected\":{\"id\":\"").append(escape(result.selected().id())).append("\",")
                    .append("\"text\":\"").append(escape(result.selected().text())).append("\"}");
        }
        b.append(",\"options\":[");
        for (int i = 0; i < result.options().size(); i++) {
            YoloPromptDeck.Entry e = result.options().get(i);
            if (i > 0) b.append(',');
            b.append("{\"choice\":").append(i + 1)
                    .append(",\"id\":\"").append(escape(e.id())).append("\",")
                    .append("\"text\":\"").append(escape(e.text())).append("\"}");
        }
        b.append("]}");
        return b.toString();
    }

    private static int intArg(Object raw) {
        if (raw instanceof Number n) return n.intValue();
        if (raw instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }
        return -1;
    }

    private static UUID resolvePlayerUuid(@Nonnull ToolCallContext context) throws Exception {
        if (context.playerEntity() == null || !context.playerEntity().isValid()) return null;
        CompletableFuture<UUID> f = new CompletableFuture<>();
        context.world().execute(() -> {
            PlayerRef pr = context.store().getComponent(context.playerEntity(), PlayerRef.getComponentType());
            f.complete(pr == null ? null : pr.getUuid());
        });
        return f.get(5, TimeUnit.SECONDS);
    }

    @Nonnull
    private static String escape(@Nonnull String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
