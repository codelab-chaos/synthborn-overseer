package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.commands.CustomCommandUsage;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.codelabchaos.synthoverseer.tools.exec.ExecCommandPolicy;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.AbstractCommand;
import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Compact, prompt-visible catalog of every registered Hytale console command.
 */
public final class ConsoleCommandsPrimerProvider implements ContextProvider {

    public static final String NAME = "console-commands-primer";
    private static final Logger LOG = Logger.getLogger(ConsoleCommandsPrimerProvider.class.getName());
    private static final Pattern ANSI_PATTERN = Pattern.compile("\\u001B\\[[;\\d]*[ -/]*[@-~]");
    private static final int MAX_PURPOSE_CHARS = 140;
    private static final int MAX_USAGE_CHARS = 120;
    private static final int MAX_SUBCOMMANDS = 14;

    private final ExecCommandPolicy policy;
    private volatile String cached;

    public ConsoleCommandsPrimerProvider() {
        this(ExecCommandPolicy.DEFAULT);
    }

    public ConsoleCommandsPrimerProvider(@Nonnull ExecCommandPolicy policy) {
        this.policy = policy;
    }

    @Override
    @Nonnull
    public String name() {
        return NAME;
    }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isContextProviderEnabled(NAME, true);
    }

    @Override
    @Nullable
    public ContextSegment gather(@Nullable Ref<EntityStore> playerEntity,
                                 @Nonnull Store<EntityStore> store) {
        String body = cached;
        if (body == null) {
            body = buildCatalog();
            cached = body;
        }
        if (body == null || body.isBlank()) return null;
        return new ContextSegment(NAME, "[console-commands-primer]\n" + body);
    }

    @Nullable
    private String buildCatalog() {
        Map<String, AbstractCommand> registry;
        try {
            registry = CommandManager.get().getCommandRegistration();
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[console-commands-primer] CommandManager unavailable", t);
            return null;
        }
        if (registry == null || registry.isEmpty()) {
            return "No console commands are registered.";
        }

        TreeMap<String, AbstractCommand> sorted = new TreeMap<>(registry);
        StringBuilder b = new StringBuilder(16384);
        b.append("Registered Hytale console commands visible to exec_command. ");
        b.append("SynthOverseer-owned commands and native undo are omitted; use typed tools for those flows. ");
        b.append("Use exec_command without a leading slash. Use typed tools first when they fit. ");
        b.append("Permission groups are shown as perms.\n");
        b.append("Format: /command — purpose | usage | perms | aliases | subcommands.\n\n");

        int count = 0;
        for (Map.Entry<String, AbstractCommand> entry : sorted.entrySet()) {
            String name = entry.getKey();
            AbstractCommand cmd = entry.getValue();
            if (name == null || name.isBlank() || cmd == null) continue;
            if (policy.isProtectedCommand(name)) continue;
            count++;
            appendCommand(b, name, cmd);
        }
        b.insert(0, "Total registered commands: " + count + "\n\n");
        return b.toString();
    }

    private static void appendCommand(@Nonnull StringBuilder b,
                                      @Nonnull String name,
                                      @Nonnull AbstractCommand cmd) {
        String usage = renderMessageText(() -> cmd.getUsageString(null));
        String customUsage = CustomCommandUsage.usageFor(name);
        if (customUsage != null) usage = customUsage;
        String desc = cleanPurpose(safe(cmd::getDescription), usage, name);
        List<String> perms = safeList(cmd::getPermissionGroups);
        Set<String> aliases = safeSet(cmd::getAliases);
        Map<String, AbstractCommand> subs = safeMap(cmd::getSubCommands);

        b.append("- `/").append(name).append("`");
        if (notBlank(desc)) b.append(" - ").append(desc);
        if (notBlank(usage)) b.append(" | usage: ").append(trim(cleanOneLine(usage), MAX_USAGE_CHARS));
        b.append(" | perms: ");
        if (perms.isEmpty()) b.append("anyone");
        else b.append(String.join(",", perms));
        if (aliases != null && !aliases.isEmpty()) {
            b.append(" | aliases: ").append(String.join(",", aliases));
        }
        String subSummary = subcommandsSummary(subs);
        if (notBlank(subSummary)) b.append(" | sub: ").append(subSummary);
        b.append('\n');
    }

    @Nullable
    private static String cleanPurpose(@Nullable String desc, @Nullable String usage, @Nonnull String name) {
        String d = cleanOneLine(desc);
        if (notBlank(d) && !looksLikeLocalizationKey(d)) return trim(d, MAX_PURPOSE_CHARS);

        String u = cleanOneLine(usage);
        String prefix = name + ":";
        if (notBlank(u) && u.toLowerCase().startsWith(prefix.toLowerCase())) {
            String tail = u.substring(prefix.length()).trim();
            int slash = tail.indexOf(" /");
            if (slash >= 0) tail = tail.substring(0, slash).trim();
            int argTypes = tail.indexOf(" Argument Types:");
            if (argTypes >= 0) tail = tail.substring(0, argTypes).trim();
            if (notBlank(tail)) return trim(tail, MAX_PURPOSE_CHARS);
        }

        if (notBlank(d)) return trim(d, MAX_PURPOSE_CHARS);
        return null;
    }

    @Nullable
    private static String subcommandsSummary(@Nullable Map<String, AbstractCommand> subs) {
        if (subs == null || subs.isEmpty()) return null;
        TreeMap<String, AbstractCommand> sorted = new TreeMap<>(subs);
        StringBuilder out = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, AbstractCommand> e : sorted.entrySet()) {
            String subName = e.getKey();
            AbstractCommand sub = e.getValue();
            if (subName == null || subName.isBlank() || sub == null) continue;
            if (shown >= MAX_SUBCOMMANDS) break;
            if (shown++ > 0) out.append(", ");
            out.append(subName);
            String subDesc = cleanPurpose(safe(sub::getDescription), null, subName);
            if (notBlank(subDesc) && !subDesc.equals(subName)) {
                out.append('=').append(trim(subDesc, 48));
            }
        }
        int remaining = sorted.size() - shown;
        if (remaining > 0) out.append(", +").append(remaining).append(" more");
        return out.toString();
    }

    @Nullable
    private static String renderMessageText(@Nonnull MessageSupplier supplier) {
        Message m;
        try {
            m = supplier.get();
        } catch (Throwable t) {
            return null;
        }
        return renderMessage(m);
    }

    @Nullable
    private static String renderMessage(@Nullable Message message) {
        if (message == null) return null;
        String raw = safe(message::getRawText);
        if (notBlank(raw) && !"/".equals(raw.trim())) return raw;

        List<Message> children = safeList(message::getChildren);
        if (!children.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (Message child : children) {
                String childText = renderMessage(child);
                if (notBlank(childText)) sb.append(childText);
            }
            if (sb.length() > 0) return sb.toString();
        }

        String ansi = safe(message::getAnsiMessage);
        if (notBlank(ansi)) {
            String stripped = ANSI_PATTERN.matcher(ansi).replaceAll("");
            if (notBlank(stripped)) return stripped;
        }

        String id = safe(message::getMessageId);
        if (notBlank(id)) return id;
        return notBlank(raw) ? raw : null;
    }

    @Nullable
    private static String cleanOneLine(@Nullable String s) {
        if (s == null) return null;
        String cleaned = s.replace('\n', ' ').replace('\r', ' ').replaceAll("\\s+", " ").trim();
        return cleaned.isBlank() ? null : cleaned;
    }

    private static boolean looksLikeLocalizationKey(@Nonnull String s) {
        return s.startsWith("server.") || s.startsWith("commands.") || s.contains(".commands.");
    }

    @Nonnull
    private static String trim(@Nonnull String s, int max) {
        if (s.length() <= max) return s;
        return s.substring(0, Math.max(0, max - 3)).trim() + "...";
    }

    private static boolean notBlank(@Nullable String s) {
        return s != null && !s.isBlank();
    }

    @Nullable
    private static String safe(@Nonnull java.util.function.Supplier<String> supplier) {
        try {
            return supplier.get();
        } catch (Throwable t) {
            return null;
        }
    }

    @Nonnull
    private static <T> List<T> safeList(@Nonnull java.util.function.Supplier<List<T>> supplier) {
        try {
            List<T> v = supplier.get();
            return v == null ? List.of() : v;
        } catch (Throwable t) {
            return List.of();
        }
    }

    @Nullable
    private static <T> Set<T> safeSet(@Nonnull java.util.function.Supplier<Set<T>> supplier) {
        try {
            return supplier.get();
        } catch (Throwable t) {
            return null;
        }
    }

    @Nullable
    private static <K, V> Map<K, V> safeMap(@Nonnull java.util.function.Supplier<Map<K, V>> supplier) {
        try {
            return supplier.get();
        } catch (Throwable t) {
            return null;
        }
    }

    @FunctionalInterface
    private interface MessageSupplier {
        Message get();
    }
}
