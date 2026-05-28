package com.codelabchaos.synthoverseer.tools.npc;

import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * On-demand reader for a single NPC's source JSON file. Called by {@code NpcDetailsTool}
 * when the LLM has a confirmed id and wants the stats. Reads + parses fresh each invocation
 * — there's no in-process cache of details, only of the name→path index in
 * {@link NpcSearchIndex}.
 *
 * <p>Per the user's explicit request: "create a terse index of npcs as a lookup and then a
 * tool for getting their details from the index key." This is the second half.
 *
 * <p>File I/O on each call is ~10 ms for a typical NPC JSON. Sequential cost is fine because
 * the LLM only requests details for ids it's actively reasoning about. If we ever see the
 * same id repeatedly per session, a tiny LRU here would be a cheap optimization — but for v0
 * a fresh read keeps the architecture clean.
 *
 * <p>Threading: called from the tool's executor thread (off the world thread). File I/O on
 * that thread is fine — it doesn't block the game.
 */
public final class NpcDetailReader {

    private static final Logger LOG = Logger.getLogger(NpcDetailReader.class.getName());

    /** Result record returned to the tool. All fields except id may be null. */
    public record Details(@Nonnull String id,
                          @Nullable String category,
                          @Nullable String attitude,
                          @Nullable String reference,
                          @Nullable Long maxHealth,
                          @Nullable String dropList,
                          @Nullable String appearance,
                          @Nullable String pathHint) {}

    @Nullable
    public Details read(@Nonnull String id, @Nullable Path path) {
        if (path == null) {
            // Path-less entry — we know the id exists in the live index but can't reach the JSON.
            return new Details(id, null, null, null, null, null, null, null);
        }
        try {
            if (!Files.isRegularFile(path)) {
                LOG.warning("[npc-detail-reader] path is not a regular file: " + path);
                return new Details(id, null, null, null, null, null, null, path.toString());
            }
            String body = Files.readString(path);
            Object root = Json.parse(body);
            if (!(root instanceof Map<?, ?> top)) {
                return new Details(id, null, null, null, null, null, null, path.toString());
            }
            Object modify = top.get("Modify");
            Map<?, ?> modifyMap = (modify instanceof Map<?, ?> m) ? m : Map.of();

            String pathStr = path.toString().replace('\\', '/');
            String category = pathCategory(pathStr);
            String attitude = attitudeFor(category == null ? "" : category.toLowerCase(Locale.ROOT));

            return new Details(
                    id,
                    category,
                    attitude,
                    stringOf(top.get("Reference")),
                    longOf(modifyMap.get("MaxHealth")),
                    stringOf(modifyMap.get("DropList")),
                    stringOf(modifyMap.get("Appearance")),
                    pathStr
            );
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[npc-detail-reader] failed to read " + path + ": " + e.getMessage());
            return new Details(id, null, null, null, null, null, null, path.toString());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "[npc-detail-reader] failed to parse " + path + ": " + e.getMessage());
            return new Details(id, null, null, null, null, null, null, path.toString());
        }
    }

    @Nullable
    private static String pathCategory(@Nonnull String path) {
        int rolesIdx = path.lastIndexOf("/NPC/Roles/");
        if (rolesIdx < 0) return null;
        String after = path.substring(rolesIdx + "/NPC/Roles/".length());
        int lastSlash = after.lastIndexOf('/');
        if (lastSlash < 0) return null;
        return after.substring(0, lastSlash);
    }

    @Nonnull
    private static String attitudeFor(@Nonnull String categoryLower) {
        if (categoryLower.contains("aggressive") || categoryLower.contains("undead")
                || categoryLower.contains("elemental")) return "hostile";
        if (categoryLower.contains("livestock") || categoryLower.contains("critter")) return "passive";
        if (categoryLower.contains("intelligent") && !categoryLower.contains("aggressive")) return "neutral";
        return "unknown";
    }

    @Nullable
    private static String stringOf(@Nullable Object v) { return v instanceof String s ? s : null; }

    @Nullable
    private static Long longOf(@Nullable Object v) { return v instanceof Number n ? n.longValue() : null; }
}
