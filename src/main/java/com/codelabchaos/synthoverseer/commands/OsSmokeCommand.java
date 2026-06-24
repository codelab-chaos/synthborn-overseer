package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.smoke.SmokePromptDeck;
import com.codelabchaos.synthoverseer.smoke.SmokeTestController;
import com.codelabchaos.synthoverseer.smoke.ToolTrainingCaseDeck;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.CommandSender;
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.command.system.suggestion.SuggestionResult;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.awt.Color;
import java.util.Locale;
import java.util.UUID;

/** Player command for deterministic Overseer smoke-test runs. */
public final class OsSmokeCommand extends AbstractWorldCommand {

    public static final String NAME = "os-smoke";

    private static final String[] COMMANDS = {"run", "step", "tool", "stop", "status", "reset", "cases", "help"};
    private static final String[] INTERVALS = {"5", "10", "20", "30", "60"};
    private static final String[] COUNTS = {"1", "3", "5", "10"};

    private final SynthOverseerPlugin plugin;
    private final OptionalArg<String> argsArg;

    public OsSmokeCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Run deterministic Overseer smoke-test prompts");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
        this.argsArg = withOptionalArg("args", "smoke args", ArgTypes.GREEDY_STRING)
                .suggest(this::suggestArgs);
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os-smoke requires a player context.").color(Color.YELLOW));
            return;
        }
        Ref<EntityStore> playerEntity = context.senderAsPlayerRef();
        if (playerEntity == null || !playerEntity.isValid()) {
            context.sendMessage(Message.raw("Could not resolve player reference.").color(Color.RED));
            return;
        }
        PlayerRef player = store.getComponent(playerEntity, PlayerRef.getComponentType());
        UUID uuid = player == null ? null : player.getUuid();
        if (uuid == null) {
            context.sendMessage(Message.raw("Player has no UUID.").color(Color.RED));
            return;
        }

        String[] args = commandArgs(context);
        String mode = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        try {
            switch (mode) {
                case "run", "on" -> {
                    int interval = args.length > 1 ? intArg(args[1], "interval_seconds")
                            : SmokeTestController.DEFAULT_INTERVAL_SECONDS;
                    int count = args.length > 2 ? intArg(args[2], "count")
                            : SmokeTestController.DEFAULT_COUNT;
                    sendSnapshot(context, "running", plugin.smokeTestController()
                            .run(playerEntity, store, world, interval, count));
                }
                case "step" -> sendSnapshot(context, "single step queued",
                        plugin.smokeTestController().step(playerEntity, store, world));
                case "tool" -> {
                    if (args.length < 2) throw new BadArgs("Expected tool name, e.g. /os-smoke tool query_surroundings.");
                    String toolName = args[1].toLowerCase(Locale.ROOT);
                    plugin.smokeTestController().runToolCase(playerEntity, store, world, toolName);
                    context.sendMessage(Message.raw("[os-smoke] tool case queued: " + toolName).color(Color.CYAN));
                }
                case "stop", "off" -> {
                    SmokeTestController.Snapshot snap = plugin.smokeTestController().stop(uuid);
                    context.sendMessage(Message.raw(snap == null
                            ? "[os-smoke] already off"
                            : "[os-smoke] stopped").color(Color.YELLOW));
                }
                case "reset" -> sendSnapshot(context, "reset",
                        plugin.smokeTestController().reset(playerEntity, store, world));
                case "status" -> {
                    SmokeTestController.Snapshot snap = plugin.smokeTestController().status(uuid);
                    if (snap == null) context.sendMessage(Message.raw("[os-smoke] off").color(Color.GRAY));
                    else sendSnapshot(context, "status", snap);
                }
                case "cases" -> sendCases(context);
                case "help", "?" -> sendUsage(context);
                default -> {
                    context.sendMessage(Message.raw("Unknown /os-smoke mode '" + mode + "'.").color(Color.YELLOW));
                    sendUsage(context);
                }
            }
        } catch (BadArgs | IllegalArgumentException e) {
            context.sendMessage(Message.raw("[os-smoke] " + e.getMessage()).color(Color.YELLOW));
            sendUsage(context);
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[os-smoke] failed: "
                    + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()))
                    .color(Color.RED));
        }
    }

    private static void sendSnapshot(@Nonnull CommandContext context,
                                     @Nonnull String label,
                                     @Nonnull SmokeTestController.Snapshot snap) {
        context.sendMessage(Message.raw("[os-smoke] " + label + ": " + snap.summary()).color(Color.CYAN));
        if (snap.lastPromptId() != null) {
            context.sendMessage(Message.raw("  last_case=" + snap.lastPromptId()).color(Color.GRAY));
        }
        if (snap.lastError() != null) {
            context.sendMessage(Message.raw("  last_error=" + snap.lastError()).color(Color.RED));
        }
    }

    private static void sendCases(@Nonnull CommandContext context) {
        context.sendMessage(Message.raw("Smoke cases:").color(Color.GRAY));
        int i = 1;
        for (SmokePromptDeck.Entry entry : SmokePromptDeck.entries()) {
            context.sendMessage(Message.raw("  " + i++ + ". " + entry.id()).color(Color.GRAY));
        }
        context.sendMessage(Message.raw("Tool training cases:").color(Color.GRAY));
        for (ToolTrainingCaseDeck.Entry entry : ToolTrainingCaseDeck.entries()) {
            context.sendMessage(Message.raw("  " + entry.toolName() + " -> " + entry.id()).color(Color.GRAY));
        }
    }

    private void suggestArgs(@Nonnull CommandSender sender,
                             @Nonnull String input,
                             int index,
                             @Nonnull SuggestionResult result) {
        String trimmed = input.trim();
        String[] parts = trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+");
        boolean trailingSpace = !input.isEmpty() && Character.isWhitespace(input.charAt(input.length() - 1));
        int pos = trailingSpace ? parts.length : Math.max(0, parts.length - 1);
        String prefix = trailingSpace || parts.length == 0 ? "" : parts[parts.length - 1].toLowerCase(Locale.ROOT);
        String first = parts.length == 0 ? "" : parts[0].toLowerCase(Locale.ROOT);
        if (pos == 0) suggestMatching(result, prefix, COMMANDS);
        else if (first.equals("run") || first.equals("on")) {
            if (pos == 1) suggestMatching(result, prefix, INTERVALS);
            else if (pos == 2) suggestMatching(result, prefix, COUNTS);
        } else if (first.equals("tool") && pos == 1) {
            suggestMatching(result, prefix, ToolTrainingCaseDeck.toolNames());
        }
    }

    private static void suggestMatching(@Nonnull SuggestionResult result,
                                        @Nonnull String prefix,
                                        @Nonnull String[] values) {
        for (String value : values) {
            if (prefix.isEmpty() || value.startsWith(prefix)) result.suggest(value);
        }
    }

    @Nonnull
    private static String[] commandArgs(@Nonnull CommandContext context) {
        String input = context.getInputString() == null ? "" : context.getInputString().trim();
        if (input.isEmpty()) return new String[0];
        String[] split = input.split("\\s+");
        if (split.length <= 1) return new String[0];
        String[] out = new String[split.length - 1];
        System.arraycopy(split, 1, out, 0, out.length);
        return out;
    }

    private static int intArg(@Nonnull String raw, @Nonnull String label) throws BadArgs {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new BadArgs("Expected integer for " + label + ", got '" + raw + "'.");
        }
    }

    private static void sendUsage(@Nonnull CommandContext context) {
        context.sendMessage(Message.raw("Usage:").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-smoke run [interval_seconds] [count]").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-smoke step").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-smoke tool <tool_name>").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-smoke stop").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-smoke status").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-smoke reset").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-smoke cases").color(Color.GRAY));
    }

    private static final class BadArgs extends Exception {
        BadArgs(@Nonnull String message) { super(message); }
    }
}
