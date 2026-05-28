package com.codelabchaos.synthoverseer.tools.logs;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Read-only access to the Hytale server log for the current save. Same log file holds both
 * the core server entries AND every {@code LOG.info(...)} the SynthOverseer plugin emits, so
 * one tool covers "what happened on the server?" and "what did the LLM pipeline do?"
 * questions.
 *
 * <h2>Modes</h2>
 * <ul>
 *   <li>{@code tail} (default) — last {@code max_lines} lines, optionally filtered by
 *       {@code since_minutes}. Use for "what just happened?" and "show me the most recent
 *       events."</li>
 *   <li>{@code grep} — case-insensitive substring search across the most recent
 *       {@code max_lines}-bounded slice. Use for "did command X run?" or
 *       "any errors with NPC spawning?"</li>
 * </ul>
 *
 * <h2>Redaction</h2>
 *
 * Every returned line passes through {@link LogRedactor} — Bearer tokens, API keys, JWT
 * bodies, and UUIDs are stripped before the LLM sees them. Cheap insurance against secrets
 * leaking into a remote model's context if the operator swaps the model later.
 *
 * <h2>Safety</h2>
 *
 * Read-only. No file path comes from the LLM — we resolve the current log via the plugin's
 * own jar location, so there's no traversal surface. Bounded output. Default-deny via the
 * tool registry like all other tools.
 */
public final class ReadServerLogTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ReadServerLogTool.class.getName());

    public static final String NAME = "read_server_log";

    /** Directory the tool scans for current log files. Supplied at plugin setup time. */
    private final Path logsDir;

    public ReadServerLogTool(@Nonnull Path logsDir) {
        this.logsDir = logsDir;
    }

    private static final int DEFAULT_MAX_LINES = 50;
    private static final int HARD_MAX_LINES = 300;
    private static final int HARD_MAX_SINCE_MINUTES = 240;
    private static final long FILE_READ_TIMEOUT_MS = 3_000L;
    /** Cap to avoid loading a multi-MB log into memory for one query. */
    private static final long HARD_MAX_FILE_BYTES = 8L * 1024 * 1024;

    // Hytale log timestamp format: "[2026/05/28 11:11:34   INFO] ..."
    private static final DateTimeFormatter LOG_TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");

    private static final String DESCRIPTION =
            "Read recent entries from the Hytale server log for the current save. The same "
                    + "log file contains both core server events and SynthOverseer plugin "
                    + "events (LLM pipeline activity, tool dispatch, etc.). Use this when the "
                    + "player asks 'what happened?', 'why did X fail?', 'show me recent errors', "
                    + "'did my last command run?', or for any diagnostic question. Tokens / "
                    + "UUIDs / API keys are stripped before the LLM sees them. Bounded to "
                    + HARD_MAX_LINES + " lines per call; prefer focused filters over broad tails.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"mode\":{\"type\":\"string\",\"enum\":[\"tail\",\"grep\"],"
                    + "\"description\":\"tail = last N lines (default); grep = substring search.\"},"
                    + "\"max_lines\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + HARD_MAX_LINES
                    + ",\"description\":\"Max lines returned. Default " + DEFAULT_MAX_LINES + ".\"},"
                    + "\"filter\":{\"type\":\"string\",\"description\":\"Substring to match in "
                    + "each line (case-insensitive). Required when mode='grep'; optional for "
                    + "tail (post-filters the tail).\"},"
                    + "\"since_minutes\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":"
                    + HARD_MAX_SINCE_MINUTES + ",\"description\":\"Only return lines whose "
                    + "timestamp is within the last N minutes. Optional.\"}"
                    + "},"
                    + "\"required\":[]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isToolEnabled(NAME, false);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String mode = stringArg(args, "mode", "tail").toLowerCase();
        if (!"tail".equals(mode) && !"grep".equals(mode)) {
            return "{\"error\":\"mode must be 'tail' or 'grep'\"}";
        }
        int maxLines = clamp(intArg(args, "max_lines", DEFAULT_MAX_LINES), 1, HARD_MAX_LINES);
        String filterRaw = stringArg(args, "filter", null);
        String filter = (filterRaw == null || filterRaw.isBlank()) ? null : filterRaw.toLowerCase();
        Integer sinceMinutes = optionalIntArg(args, "since_minutes");
        if (sinceMinutes != null) {
            sinceMinutes = clamp(sinceMinutes, 1, HARD_MAX_SINCE_MINUTES);
        }
        if ("grep".equals(mode) && filter == null) {
            return "{\"error\":\"mode='grep' requires a 'filter' substring\"}";
        }

        Path logFile = locateCurrentLogFile();
        if (logFile == null) {
            return "{\"error\":\"no log file found in the save's Logs/ directory\"}";
        }
        long fileSize;
        try {
            fileSize = Files.size(logFile);
        } catch (IOException e) {
            return "{\"error\":\"could not stat log file: " + escape(e.getMessage()) + "\"}";
        }
        if (fileSize > HARD_MAX_FILE_BYTES) {
            // Read only the last HARD_MAX_FILE_BYTES of the file to keep memory bounded.
            // For tail mode this is the typical hot path anyway; for grep we accept losing
            // older history.
            return readBoundedRegion(logFile, fileSize, mode, maxLines, filter, sinceMinutes);
        }

        // Small/medium files: slurp + iterate. Simpler than seek+scan.
        List<String> all;
        try {
            all = Files.readAllLines(logFile, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "{\"error\":\"log read failed: " + escape(e.getMessage()) + "\"}";
        }

        return buildResponse(logFile, all.size(), filter(all, mode, maxLines, filter, sinceMinutes), maxLines);
    }

    /**
     * For oversized log files, read only the trailing window (~8 MB) so we don't allocate
     * the whole file. Loses earliest history; documented in the response.
     */
    @Nonnull
    private static String readBoundedRegion(@Nonnull Path logFile, long fileSize,
                                            @Nonnull String mode, int maxLines,
                                            @Nullable String filter, @Nullable Integer sinceMinutes) {
        long start = fileSize - HARD_MAX_FILE_BYTES;
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(logFile.toFile(), "r")) {
            raf.seek(start);
            // Discard the partial line at the seek position.
            raf.readLine();
            List<String> lines = new ArrayList<>(2048);
            String line;
            while ((line = raf.readLine()) != null) {
                // RandomAccessFile.readLine reads ISO-8859-1; re-encode to UTF-8.
                lines.add(new String(line.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8));
            }
            return buildResponse(logFile, -1 /* unknown total */, filter(lines, mode, maxLines, filter, sinceMinutes), maxLines);
        } catch (IOException e) {
            return "{\"error\":\"bounded log read failed: " + escape(e.getMessage()) + "\"}";
        }
    }

    @Nonnull
    private static List<String> filter(@Nonnull List<String> all, @Nonnull String mode, int maxLines,
                                       @Nullable String filter, @Nullable Integer sinceMinutes) {
        Instant cutoff = (sinceMinutes == null) ? null
                : Instant.now().minusSeconds(sinceMinutes * 60L);
        Deque<String> kept = new ArrayDeque<>(maxLines + 8);
        for (String raw : all) {
            if (raw == null) continue;
            if (cutoff != null) {
                Instant t = parseTimestamp(raw);
                if (t != null && t.isBefore(cutoff)) continue;
            }
            if (filter != null && !raw.toLowerCase().contains(filter)) continue;
            // For both modes we just append; tail naturally picks up the trailing entries
            // because we iterate forward and the trailing maxLines is what we keep.
            kept.add(LogRedactor.redact(raw));
            if (kept.size() > maxLines) kept.removeFirst();
        }
        return new ArrayList<>(kept);
    }

    @Nonnull
    private static String buildResponse(@Nonnull Path file, long totalInFile, @Nonnull List<String> kept, int maxLines) {
        StringBuilder b = new StringBuilder(512 + kept.size() * 160);
        b.append('{');
        b.append("\"log_file\":\"").append(escape(file.getFileName().toString())).append('"');
        b.append(",\"lines_returned\":").append(kept.size());
        if (totalInFile >= 0) {
            b.append(",\"lines_total_in_file\":").append(totalInFile);
        } else {
            b.append(",\"note\":\"file was large; only the trailing window was scanned\"");
        }
        b.append(",\"hit_max\":").append(kept.size() >= maxLines);
        b.append(",\"entries\":[");
        for (int i = 0; i < kept.size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(escape(kept.get(i))).append('"');
        }
        b.append("]}");
        LOG.info("[read_server_log] lines_returned=" + kept.size() + " from=" + file.getFileName());
        return b.toString();
    }

    @Nullable
    private Path locateCurrentLogFile() {
        if (!Files.isDirectory(logsDir)) return null;
        try (Stream<Path> s = Files.list(logsDir)) {
            return s.filter(p -> p.getFileName().toString().endsWith("_server.log"))
                    .max(Comparator.comparingLong(p -> p.toFile().lastModified()))
                    .orElse(null);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[read_server_log] could not list Logs/ dir", e);
            return null;
        }
    }

    @Nullable
    private static Instant parseTimestamp(@Nonnull String line) {
        // Format: "[2026/05/28 11:11:34   INFO] ..."
        if (line.length() < 21 || line.charAt(0) != '[') return null;
        try {
            String ts = line.substring(1, 20); // "2026/05/28 11:11:34"
            return LocalDateTime.parse(ts, LOG_TIMESTAMP)
                    .atZone(ZoneId.systemDefault())
                    .toInstant();
        } catch (Throwable t) {
            return null;
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(v, hi));
    }

    @Nonnull
    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key, String fallback) {
        Object v = args.get(key);
        if (v instanceof String s) return s;
        return fallback == null ? "" : fallback;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    @Nullable
    private static Integer optionalIntArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s && !s.isBlank()) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    @Nonnull
    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n', '\r' -> out.append(' ');
                case '\t' -> out.append(' ');
                default -> {
                    if (c < 0x20) out.append(' ');
                    else out.append(c);
                }
            }
        }
        return out.toString();
    }
}
