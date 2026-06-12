package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.yolo.YoloModeController;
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
import javax.annotation.Nullable;
import java.awt.Color;
import java.util.Locale;
import java.util.UUID;

/** Player command for opt-in autonomous YOLO mode. */
public final class OsYoloCommand extends AbstractWorldCommand {

    public static final String NAME = "os-yolo";

    private static final String[] COMMANDS = {"on", "off", "status", "step", "interval", "max", "mode", "help"};
    private static final String[] YOLO_MODES = {"guided", "random"};
    private static final String[] INTERVALS = {"30", "60", "120", "300", "600"};
    private static final String[] MAXES = {"0", "10", "25", "50", "100"};

    private final SynthOverseerPlugin plugin;
    private final OptionalArg<String> argsArg;

    public OsYoloCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Enable or test autonomous Overseer YOLO mode");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
        this.argsArg = withOptionalArg("args", "yolo args", ArgTypes.GREEDY_STRING)
                .suggest(this::suggestArgs);
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os-yolo requires a player context for now.").color(Color.YELLOW));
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
                case "on" -> {
                    OnArgs on = parseOnArgs(args);
                    sendSnapshot(context, "enabled", plugin.yoloModeController()
                            .enable(playerEntity, store, world, on.intervalSeconds(), on.maxConsecutive(),
                                    on.mode(), on.firstPrompt()));
                }
                case "off" -> {
                    YoloModeController.Snapshot snap = plugin.yoloModeController().disable(uuid);
                    context.sendMessage(Message.raw(snap == null
                            ? "[os-yolo] already off"
                            : "[os-yolo] disabled").color(Color.YELLOW));
                }
                case "step" -> sendSnapshot(context, "single step queued",
                        plugin.yoloModeController().step(playerEntity, store, world));
                case "interval" -> {
                    if (args.length < 2) throw new BadArgs("Usage: /os-yolo interval <seconds>");
                    sendSnapshot(context, "updated", plugin.yoloModeController()
                            .configure(uuid, intArg(args[1], "seconds"), null, null));
                }
                case "max" -> {
                    if (args.length < 2) throw new BadArgs("Usage: /os-yolo max <count>; zero means unlimited");
                    sendSnapshot(context, "updated", plugin.yoloModeController()
                            .configure(uuid, null, intArg(args[1], "count"), null));
                }
                case "mode" -> {
                    if (args.length < 2) throw new BadArgs("Usage: /os-yolo mode <guided|random>");
                    sendSnapshot(context, "updated", plugin.yoloModeController()
                            .configure(uuid, null, null, YoloModeController.Mode.parse(args[1])));
                }
                case "status" -> {
                    YoloModeController.Snapshot snap = plugin.yoloModeController().status(uuid);
                    if (snap == null) context.sendMessage(Message.raw("[os-yolo] off").color(Color.GRAY));
                    else sendSnapshot(context, "status", snap);
                }
                case "help", "?" -> sendUsage(context);
                default -> {
                    context.sendMessage(Message.raw("Unknown /os-yolo mode '" + mode + "'.").color(Color.YELLOW));
                    sendUsage(context);
                }
            }
        } catch (BadArgs | IllegalArgumentException e) {
            context.sendMessage(Message.raw("[os-yolo] " + e.getMessage()).color(Color.YELLOW));
            sendUsage(context);
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[os-yolo] failed: " + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()))
                    .color(Color.RED));
        }
    }

    private static void sendSnapshot(@Nonnull CommandContext context,
                                     @Nonnull String label,
                                     @Nonnull YoloModeController.Snapshot snap) {
        context.sendMessage(Message.raw("[os-yolo] " + label + ": " + snap.summary()).color(Color.CYAN));
        if (!snap.nextOptions().isEmpty()) {
            for (int i = 0; i < snap.nextOptions().size(); i++) {
                context.sendMessage(Message.raw("  " + (i + 1) + ". " + snap.nextOptions().get(i).text())
                        .color(Color.GRAY));
            }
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
        else if (first.equals("on")) {
            String second = parts.length > 1 ? parts[1].toLowerCase(Locale.ROOT) : "";
            if (pos == 1) suggestMatching(result, prefix, concat(YOLO_MODES, INTERVALS));
            else if (pos == 2 && isMode(second)) suggestMatching(result, prefix, INTERVALS);
            else if ((pos == 2 && !isMode(second)) || (pos == 3 && isMode(second))) suggestMatching(result, prefix, MAXES);
        } else if (first.equals("interval")) {
            if (pos == 1) suggestMatching(result, prefix, INTERVALS);
        } else if (first.equals("max")) {
            if (pos == 1) suggestMatching(result, prefix, MAXES);
        } else if (first.equals("mode")) {
            if (pos == 1) suggestMatching(result, prefix, YOLO_MODES);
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
    private static String[] concat(@Nonnull String[] a, @Nonnull String[] b) {
        String[] out = new String[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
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

    @Nonnull
    private static OnArgs parseOnArgs(@Nonnull String[] args) throws BadArgs {
        YoloModeController.Mode mode = YoloModeController.DEFAULT_MODE;
        int index = 1;
        if (args.length > index && isMode(args[index])) {
            mode = YoloModeController.Mode.parse(args[index]);
            index++;
        }
        int interval = YoloModeController.DEFAULT_INTERVAL_SECONDS;
        if (args.length > index && isInt(args[index])) {
            interval = intArg(args[index++], "interval_seconds");
        }
        int max = YoloModeController.DEFAULT_MAX_CONSECUTIVE;
        if (args.length > index && isInt(args[index])) {
            max = intArg(args[index++], "max_consecutive");
        }
        String firstPrompt = args.length > index ? joinTail(args, index) : null;
        return new OnArgs(mode, interval, max, firstPrompt);
    }

    private static boolean isInt(@Nonnull String raw) {
        if (raw.isBlank()) return false;
        int i = raw.charAt(0) == '-' ? 1 : 0;
        if (i == raw.length()) return false;
        for (; i < raw.length(); i++) {
            if (!Character.isDigit(raw.charAt(i))) return false;
        }
        return true;
    }

    @Nullable
    private static String joinTail(@Nonnull String[] args, int index) {
        if (index >= args.length) return null;
        StringBuilder b = new StringBuilder();
        for (int i = index; i < args.length; i++) {
            if (i > index) b.append(' ');
            b.append(args[i]);
        }
        String s = b.toString().trim();
        return s.isBlank() ? null : s;
    }

    private static boolean isMode(@Nonnull String raw) {
        String s = raw.toLowerCase(Locale.ROOT);
        return s.equals("guided") || s.equals("guide") || s.equals("random") || s.equals("rand");
    }

    private static void sendUsage(@Nonnull CommandContext context) {
        context.sendMessage(Message.raw("Usage:").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-yolo on [guided|random] [interval_seconds] [max_consecutive] [first prompt...]").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-yolo off").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-yolo step").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-yolo interval <seconds>").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-yolo max <count>   (0 = unlimited)").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-yolo mode <guided|random>").color(Color.GRAY));
        context.sendMessage(Message.raw("  /os-yolo status").color(Color.GRAY));
    }

    private record OnArgs(@Nonnull YoloModeController.Mode mode,
                          int intervalSeconds,
                          int maxConsecutive,
                          @Nullable String firstPrompt) {}

    private static final class BadArgs extends Exception {
        BadArgs(@Nonnull String message) { super(message); }
    }
}
