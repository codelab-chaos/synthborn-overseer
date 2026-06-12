package com.codelabchaos.synthoverseer.ui;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Per-player conversation history shared by /os chat, /os ui, and PromptPipeline.
 *
 * <p>Persistence is intentionally simple: one tab-separated, base64-encoded line file per
 * player under {@code <save>/mods/synthoverseer/conversations/}. The file is small and
 * rewritten on append after trimming to {@link #MAX_ENTRIES}. This gives the LLM continuity
 * across UI reopens and server restarts without introducing a heavier JSON model yet.
 */
public final class ConversationStore {

    private static final Logger LOG = Logger.getLogger(ConversationStore.class.getName());
    private static final int MAX_ENTRIES = 80;
    private static final int PROMPT_TURNS = 8;

    public enum Role { USER, YOLO, ASSISTANT, STATUS, SYSTEM }

    public record Entry(@Nonnull Role role,
                        @Nonnull String text,
                        @Nonnull List<String> tools,
                        long createdAtMillis) {
        public Entry {
            tools = List.copyOf(tools);
        }
    }

    private final Path dir;
    private final Map<UUID, List<Entry>> cache = new HashMap<>();

    public ConversationStore(@Nonnull Path dir) {
        this.dir = dir;
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[conversation-store] failed to create " + dir, e);
        }
    }

    public synchronized void appendUser(@Nonnull UUID playerUuid, @Nonnull String text) {
        append(playerUuid, new Entry(Role.USER, text, List.of(), System.currentTimeMillis()));
    }

    public synchronized void appendYolo(@Nonnull UUID playerUuid, @Nonnull String text) {
        append(playerUuid, new Entry(Role.YOLO, text, List.of(), System.currentTimeMillis()));
    }

    public synchronized void appendAssistant(@Nonnull UUID playerUuid,
                                             @Nonnull String text,
                                             @Nonnull List<String> tools) {
        append(playerUuid, new Entry(Role.ASSISTANT, text, tools, System.currentTimeMillis()));
    }

    public synchronized void appendStatus(@Nonnull UUID playerUuid, @Nonnull String text) {
        append(playerUuid, new Entry(Role.STATUS, text, List.of(), System.currentTimeMillis()));
    }

    public synchronized void appendSystem(@Nonnull UUID playerUuid, @Nonnull String text) {
        append(playerUuid, new Entry(Role.SYSTEM, text, List.of(), System.currentTimeMillis()));
    }

    @Nonnull
    public synchronized List<Entry> recent(@Nonnull UUID playerUuid, int limit) {
        List<Entry> entries = load(playerUuid);
        int n = Math.max(0, Math.min(limit, entries.size()));
        return List.copyOf(entries.subList(entries.size() - n, entries.size()));
    }

    @Nonnull
    public synchronized String renderForPrompt(@Nonnull UUID playerUuid) {
        List<Entry> entries = recent(playerUuid, PROMPT_TURNS * 2);
        if (entries.isEmpty()) return "";
        StringBuilder b = new StringBuilder(512);
        b.append("[conversation-history]\n");
        b.append("Recent prior exchanges with this player. Use for follow-ups; live world context still wins.\n");
        for (Entry e : entries) {
            if (e.role() == Role.SYSTEM) continue;
            String role = switch (e.role()) {
                case USER -> "player";
                case YOLO -> "yolo";
                case ASSISTANT -> "overseer";
                case STATUS -> "status";
                case SYSTEM -> "system";
            };
            if (e.role() == Role.STATUS) continue;
            b.append(role).append(": ").append(compact(e.text(), 360)).append('\n');
            if (e.role() == Role.ASSISTANT && !e.tools().isEmpty()) {
                b.append("tools used: ").append(String.join(", ", e.tools())).append('\n');
            }
        }
        return b.toString().trim();
    }

    private void append(@Nonnull UUID playerUuid, @Nonnull Entry entry) {
        List<Entry> entries = load(playerUuid);
        entries.add(entry);
        while (entries.size() > MAX_ENTRIES) {
            entries.remove(0);
        }
        persist(playerUuid, entries);
    }

    @Nonnull
    private List<Entry> load(@Nonnull UUID playerUuid) {
        List<Entry> cached = cache.get(playerUuid);
        if (cached != null) return cached;
        List<Entry> entries = new ArrayList<>();
        Path file = file(playerUuid);
        if (Files.isRegularFile(file)) {
            try {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    Entry e = parseLine(line);
                    if (e != null) entries.add(e);
                }
            } catch (IOException e) {
                LOG.log(Level.WARNING, "[conversation-store] failed to load " + file, e);
            }
        }
        cache.put(playerUuid, entries);
        return entries;
    }

    private void persist(@Nonnull UUID playerUuid, @Nonnull List<Entry> entries) {
        Path file = file(playerUuid);
        List<String> lines = new ArrayList<>(entries.size());
        for (Entry e : entries) lines.add(formatLine(e));
        try {
            Files.createDirectories(dir);
            Files.write(file, lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[conversation-store] failed to persist " + file, e);
        }
    }

    @Nonnull
    private Path file(@Nonnull UUID playerUuid) {
        return dir.resolve(playerUuid + ".tsv");
    }

    @Nonnull
    private static String formatLine(@Nonnull Entry e) {
        return e.createdAtMillis() + "\t"
                + e.role().name() + "\t"
                + enc(e.text()) + "\t"
                + enc(String.join(",", e.tools()));
    }

    @Nullable
    private static Entry parseLine(@Nonnull String line) {
        String[] parts = line.split("\t", -1);
        if (parts.length < 4) return null;
        try {
            long createdAt = Long.parseLong(parts[0]);
            Role role = Role.valueOf(parts[1]);
            String text = dec(parts[2]);
            String rawTools = dec(parts[3]);
            List<String> tools = new ArrayList<>();
            if (!rawTools.isBlank()) {
                for (String tool : rawTools.split(",")) {
                    String t = tool.trim();
                    if (!t.isEmpty()) tools.add(t);
                }
            }
            return new Entry(role, text, tools, createdAt);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Nonnull
    private static String enc(@Nonnull String text) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    @Nonnull
    private static String dec(@Nonnull String text) {
        if (text.isEmpty()) return "";
        return new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8);
    }

    @Nonnull
    private static String compact(@Nonnull String text, int max) {
        String oneLine = text.replace('\n', ' ').replace('\r', ' ').trim();
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max - 3) + "...";
    }
}
