package com.codelabchaos.synthoverseer.tools.memory;

import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryEntry;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryScope;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryType;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * File-backed memory store. Memories live as YAML-frontmatter markdown files under the save's
 * {@code synthoverseer/memory/} directory, scoped either to a player UUID or the shared
 * {@code world/} namespace:
 *
 * <pre>
 * &lt;save&gt;/synthoverseer/memory/
 * ├── &lt;playerUuid&gt;/
 * │   ├── prefers-tudor-builds.md
 * │   └── main-base-coords.md
 * └── world/
 *     └── village-needs-flat-ground.md
 * </pre>
 *
 * <h2>Frontmatter format</h2>
 *
 * <pre>
 * ---
 * name: prefers-tudor-builds
 * description: Player prefers Tudor / English country aesthetic
 * type: preference
 * scope: player
 * created: 2026-05-29
 * ---
 *
 * Body content goes here. Markdown is fine.
 * </pre>
 *
 * <h2>Concurrency + atomicity</h2>
 *
 * v1 assumes single-server access (each save has at most one process touching its memory dir).
 * Writes go to a {@code .tmp} sibling then {@link Files#move} ATOMIC_MOVE into place, so a
 * crashed write can't leave a half-baked file. Reads are best-effort; a malformed file logs
 * a warning and is skipped.
 *
 * <h2>Why scan-on-demand instead of a sticky cache</h2>
 *
 * v1 reads the directory each time {@link #list} or {@link #recall} is called. Most players
 * will have &lt; 50 memories, and one disk scan + frontmatter parse is &lt; 5 ms in that range.
 * A cache adds invalidation complexity (the player could hand-edit a memory file outside the
 * tool surface and we'd want that to be visible). Re-evaluate if we see latency.
 */
public final class MemoryStore {

    private static final Logger LOG = Logger.getLogger(MemoryStore.class.getName());

    private static final String FRONTMATTER_DELIM = "---";
    private static final String WORLD_NAMESPACE = "world";

    private final Path memoryRoot;

    public MemoryStore(@Nonnull Path memoryRoot) {
        this.memoryRoot = memoryRoot;
    }

    @Nonnull
    public Path memoryRoot() {
        return memoryRoot;
    }

    /** Save a new memory. Fails if a memory with the same slug already exists in that scope. */
    public boolean create(@Nullable UUID playerUuid, @Nonnull MemoryEntry entry) throws IOException {
        Path dir = scopeDir(playerUuid, entry.scope());
        Files.createDirectories(dir);
        Path target = dir.resolve(entry.slug() + ".md");
        if (Files.exists(target)) {
            return false;
        }
        writeAtomic(target, render(entry));
        return true;
    }

    /** Replace an existing memory's body, preserving frontmatter metadata. Returns false if no such memory. */
    public boolean updateBody(@Nullable UUID playerUuid, @Nonnull MemoryScope scope,
                              @Nonnull String slug, @Nonnull String newBody) throws IOException {
        MemoryEntry existing = recall(playerUuid, scope, slug);
        if (existing == null) return false;
        MemoryEntry updated = new MemoryEntry(
                existing.slug(),
                existing.description(),
                existing.type(),
                existing.scope(),
                existing.createdIso(),
                newBody);
        Path target = scopeDir(playerUuid, scope).resolve(slug + ".md");
        writeAtomic(target, render(updated));
        return true;
    }

    /** Read a single memory by slug. Returns null if not present or malformed. */
    @Nullable
    public MemoryEntry recall(@Nullable UUID playerUuid, @Nonnull MemoryScope scope, @Nonnull String slug) {
        Path target = scopeDir(playerUuid, scope).resolve(slug + ".md");
        if (!Files.exists(target)) return null;
        try {
            String raw = Files.readString(target, StandardCharsets.UTF_8);
            return parse(raw, scope);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[memory-store] read failed for " + target, e);
            return null;
        }
    }

    /** Delete a memory. Returns false if it didn't exist. */
    public boolean forget(@Nullable UUID playerUuid, @Nonnull MemoryScope scope, @Nonnull String slug) throws IOException {
        Path target = scopeDir(playerUuid, scope).resolve(slug + ".md");
        return Files.deleteIfExists(target);
    }

    /**
     * List entries in a scope, optionally filtered by type and/or substring match on slug or
     * description. Sorted by slug ascending so output is stable across calls.
     */
    @Nonnull
    public List<MemoryEntry> list(@Nullable UUID playerUuid, @Nonnull MemoryScope scope,
                                  @Nullable MemoryType typeFilter, @Nullable String nameSubstring) {
        Path dir = scopeDir(playerUuid, scope);
        if (!Files.isDirectory(dir)) return List.of();
        List<MemoryEntry> out = new ArrayList<>();
        String needle = nameSubstring == null ? null : nameSubstring.toLowerCase();
        try (var stream = Files.list(dir)) {
            stream.filter(p -> p.getFileName().toString().endsWith(".md"))
                    .forEach(p -> {
                        try {
                            String raw = Files.readString(p, StandardCharsets.UTF_8);
                            MemoryEntry e = parse(raw, scope);
                            if (e == null) return;
                            if (typeFilter != null && e.type() != typeFilter) return;
                            if (needle != null
                                    && !e.slug().toLowerCase().contains(needle)
                                    && !e.description().toLowerCase().contains(needle)) {
                                return;
                            }
                            out.add(e);
                        } catch (IOException ex) {
                            LOG.log(Level.WARNING, "[memory-store] list-read failed for " + p, ex);
                        }
                    });
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[memory-store] list failed for " + dir, e);
        }
        out.sort(Comparator.comparing(MemoryEntry::slug));
        return out;
    }

    @Nonnull
    private Path scopeDir(@Nullable UUID playerUuid, @Nonnull MemoryScope scope) {
        if (scope == MemoryScope.WORLD) {
            return memoryRoot.resolve(WORLD_NAMESPACE);
        }
        if (playerUuid == null) {
            throw new IllegalArgumentException("player scope requires a non-null UUID");
        }
        return memoryRoot.resolve(playerUuid.toString());
    }

    private void writeAtomic(@Nonnull Path target, @Nonnull String body) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName().toString() + ".tmp");
        Files.writeString(tmp, body, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Nonnull
    static String render(@Nonnull MemoryEntry entry) {
        StringBuilder b = new StringBuilder(256 + entry.body().length());
        b.append(FRONTMATTER_DELIM).append('\n');
        b.append("name: ").append(entry.slug()).append('\n');
        b.append("description: ").append(entry.description()).append('\n');
        b.append("type: ").append(entry.type().token()).append('\n');
        b.append("scope: ").append(entry.scope().token()).append('\n');
        b.append("created: ").append(entry.createdIso()).append('\n');
        b.append(FRONTMATTER_DELIM).append('\n');
        b.append('\n');
        b.append(entry.body());
        if (!entry.body().endsWith("\n")) b.append('\n');
        return b.toString();
    }

    /**
     * Parse the YAML-like frontmatter + markdown body. Accepts both the same scope it was
     * stored under (defensive — frontmatter wins if present and parseable). Returns null on
     * any structural issue; caller logs.
     */
    @Nullable
    static MemoryEntry parse(@Nonnull String raw, @Nonnull MemoryScope contextScope) {
        String trimmed = raw.replace("\r\n", "\n");
        if (!trimmed.startsWith(FRONTMATTER_DELIM)) return null;
        int second = trimmed.indexOf('\n' + FRONTMATTER_DELIM, FRONTMATTER_DELIM.length());
        if (second < 0) return null;
        String header = trimmed.substring(FRONTMATTER_DELIM.length(), second).trim();
        String body = trimmed.substring(second + 1 + FRONTMATTER_DELIM.length());
        if (body.startsWith("\n")) body = body.substring(1);

        Map<String, String> fields = new HashMap<>();
        for (String line : header.split("\n")) {
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            fields.put(line.substring(0, colon).trim().toLowerCase(),
                    line.substring(colon + 1).trim());
        }
        String slug = fields.get("name");
        String description = fields.get("description");
        if (slug == null || slug.isEmpty() || description == null) return null;
        MemoryType type = MemoryType.fromToken(fields.get("type"));
        if (type == null) type = MemoryType.NOTE;
        MemoryScope scope = MemoryScope.fromToken(fields.get("scope"));
        if (scope == null) scope = contextScope;
        String createdIso = fields.getOrDefault("created", LocalDate.now().toString());
        return new MemoryEntry(slug, description, type, scope, createdIso, body);
    }
}
