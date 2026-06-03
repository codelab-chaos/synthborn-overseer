package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Server-authored context dropbox. Operators can place {@code .md}, {@code .txt}, or
 * {@code .json} files under {@code <save>/mods/synthoverseer/context/}; every prompt turn
 * reads the current files and injects them as one bounded context segment.
 *
 * <p>This is intentionally simple and data-driven: no restart, no jar rebuild, no Java class
 * for every preference. Use it for placement rules, prefab curation notes, village style
 * briefs, local naming conventions, and other server-specific guidance that should steer the
 * model before it chooses tools.
 */
public final class RuntimeContextProvider implements ContextProvider {

    public static final String NAME = "runtime-context";

    private static final Logger LOG = Logger.getLogger(RuntimeContextProvider.class.getName());
    private static final int MAX_FILES = 12;
    private static final int MAX_TOTAL_CHARS = 12_000;
    private static final int MAX_FILE_CHARS = 4_000;

    private final Path contextDir;

    public RuntimeContextProvider(@Nonnull Path contextDir) {
        this.contextDir = contextDir;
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
        List<Path> files = contextFiles();
        if (files.isEmpty()) return null;

        StringBuilder b = new StringBuilder(512);
        b.append("[runtime-context]\n");
        b.append("Server-authored context files; refreshed every prompt turn. ")
                .append("Prefer these notes over generic assumptions when choosing prefabs, ")
                .append("placement, style, and local project behavior.\n");

        int used = b.length();
        int included = 0;
        for (Path file : files) {
            if (included >= MAX_FILES || used >= MAX_TOTAL_CHARS) break;
            String body = readFile(file);
            if (body == null || body.isBlank()) continue;

            String normalized = normalize(body);
            boolean truncated = false;
            if (normalized.length() > MAX_FILE_CHARS) {
                normalized = normalized.substring(0, MAX_FILE_CHARS);
                truncated = true;
            }
            int remaining = MAX_TOTAL_CHARS - used;
            if (remaining <= 64) break;
            String header = "\n[file: " + file.getFileName() + "]\n";
            if (header.length() + normalized.length() > remaining) {
                normalized = normalized.substring(0, Math.max(0, remaining - header.length() - 32));
                truncated = true;
            }
            if (normalized.isBlank()) break;

            b.append(header).append(normalized);
            if (truncated) b.append("\n[truncated]");
            if (b.charAt(b.length() - 1) != '\n') b.append('\n');
            used = b.length();
            included++;
        }

        if (included == 0) return null;
        return new ContextSegment(NAME, b.toString().trim());
    }

    @Nonnull
    private List<Path> contextFiles() {
        if (!Files.isDirectory(contextDir)) return List.of();
        List<Path> out = new ArrayList<>();
        try (var stream = Files.list(contextDir)) {
            stream.filter(Files::isRegularFile)
                    .filter(RuntimeContextProvider::isSupportedFile)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .forEach(out::add);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[runtime-context] failed to list " + contextDir, e);
        }
        return out;
    }

    private static boolean isSupportedFile(@Nonnull Path path) {
        String name = path.getFileName().toString();
        if (name.startsWith(".") || name.endsWith(".tmp")) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".md") || lower.endsWith(".txt") || lower.endsWith(".json");
    }

    @Nullable
    private static String readFile(@Nonnull Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[runtime-context] failed to read " + file, e);
            return null;
        }
    }

    @Nonnull
    private static String normalize(@Nonnull String body) {
        return body.replace("\r\n", "\n").replace('\r', '\n').trim();
    }
}
