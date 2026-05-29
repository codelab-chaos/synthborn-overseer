package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Mutate a saved prefab's rating and optionally append a comment (Story 4.8). Together with
 * {@code list_saved_prefabs} this gives the player a way to curate the catalog — Story 4.9's
 * catalog-primed generation will surface only highly-rated entries to the LLM when
 * proposing new variants of a style.
 *
 * <h2>Semantics</h2>
 *
 * <ul>
 *   <li>{@code rating} replaces (not averages) — the latest rating wins. v0 doesn't track
 *       per-player ratings; "the player rated it 5" is a single-author fact.</li>
 *   <li>{@code comment} is optional. When present it's appended to the entry's comment
 *       list with the caller's username + the current ISO timestamp.</li>
 *   <li>At least one of {@code rating} or {@code comment} must be supplied — a tool call
 *       with neither does nothing and returns an error so the LLM doesn't think it
 *       succeeded.</li>
 * </ul>
 *
 * <p>Result shape:
 *
 * <pre>{@code
 * { "ok": true,
 *   "summary": "Rated 'tudor_garden_shed' 5/5; added comment by Gigantomancer.",
 *   "id": "tudor_garden_shed",
 *   "rating": 5,
 *   "comment_count": 2 }
 * }</pre>
 *
 * Unknown id returns {@code {"ok": false, "error": "not found", "id": "..."}}.
 */
public final class RatePrefabTool implements Tool {

    private static final Logger LOG = Logger.getLogger(RatePrefabTool.class.getName());

    public static final String NAME = "rate_prefab";

    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    private static final String DESCRIPTION =
            "Rate a saved prefab and/or attach a comment. Rating is 1-5; latest rating wins "
                    + "(no averaging in v0). Comments accumulate with the caller's username "
                    + "and a timestamp. At least one of rating or comment is required. "
                    + "Story 4.9 catalog-primed generation surfaces high-rated entries to "
                    + "future propose_building calls.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"id\":{\"type\":\"string\",\"description\":\"Saved prefab id as "
                    + "returned by list_saved_prefabs (e.g. 'tudor_garden_shed').\"},"
                    + "\"rating\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":5,"
                    + "\"description\":\"New rating, 1 (worst) to 5 (best). Replaces the "
                    + "current rating; not averaged.\"},"
                    + "\"comment\":{\"type\":\"string\",\"description\":\"Optional one-line "
                    + "comment to append to the entry's comment list. Tagged with the "
                    + "calling player's username + ISO timestamp.\"}"
                    + "},"
                    + "\"required\":[\"id\"]}";

    private final SavedPrefabCatalog catalog;

    public RatePrefabTool(@Nonnull SavedPrefabCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return error("no player context — rate_prefab requires an in-game caller", null);
        }

        Object rawId = args.get("id");
        if (!(rawId instanceof String idStr) || idStr.isBlank()) {
            return error("missing or empty 'id' argument", null);
        }
        String id = PrefabHelper.normaliseName(idStr);

        Object rawRating = args.get("rating");
        Integer rating = (rawRating instanceof Number n) ? n.intValue() : null;
        if (rating != null) rating = clampRating(rating);

        String comment = strArg(args, "comment");

        if (rating == null && (comment == null || comment.isBlank())) {
            return error("supply at least one of rating or comment", id);
        }

        if (catalog.get(id) == null) {
            return error("not found", id);
        }

        // Resolve username for the comment author. We only need it if a comment is being
        // added; for rating-only updates we skip the world-hop entirely.
        String username = "<unknown>";
        if (comment != null && !comment.isBlank()) {
            try {
                username = resolveUsername(context, playerEntity);
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[rate_prefab] world-hop for username failed", t);
                username = "<unknown>";
            }
        }
        final String finalUsername = username;
        final Integer finalRating = rating;
        final String finalComment = comment;

        SavedPrefabCatalog.Entry updated = catalog.update(id, entry -> {
            SavedPrefabCatalog.Entry mutated = entry;
            if (finalRating != null) mutated = mutated.withRating(finalRating);
            if (finalComment != null && !finalComment.isBlank()) {
                mutated = mutated.withComment(new SavedPrefabCatalog.Comment(
                        finalUsername, SavedPrefabCatalog.nowIso(), finalComment.trim()));
            }
            return mutated;
        });
        if (updated == null) {
            // Concurrency-safe: someone deleted the entry between our get and update.
            return error("not found", id);
        }

        StringBuilder parts = new StringBuilder();
        if (rating != null) parts.append("Rated '").append(id).append("' ").append(rating).append("/5");
        if (comment != null && !comment.isBlank()) {
            if (parts.length() > 0) parts.append("; ");
            parts.append("added comment by ").append(username);
        }
        parts.append('.');

        StringBuilder b = new StringBuilder(192);
        b.append('{');
        b.append("\"ok\":true,");
        b.append("\"summary\":\"").append(esc(parts.toString())).append("\",");
        b.append("\"id\":\"").append(esc(id)).append("\",");
        b.append("\"rating\":").append(updated.rating()).append(',');
        b.append("\"comment_count\":").append(updated.comments().size());
        b.append('}');
        return b.toString();
    }

    private static String resolveUsername(@Nonnull ToolCallContext ctx,
                                          @Nonnull Ref<EntityStore> playerEntity) throws Exception {
        CompletableFuture<String> f = new CompletableFuture<>();
        ctx.world().execute(() -> {
            try {
                PlayerRef sender = ctx.store().getComponent(playerEntity, PlayerRef.getComponentType());
                if (sender == null) { f.complete("<unknown>"); return; }
                String name;
                try { name = sender.getUsername(); } catch (Throwable t) { name = "<unknown>"; }
                f.complete(name == null ? "<unknown>" : name);
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    private static String strArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s : null;
    }

    private static int clampRating(int r) {
        if (r < 1) return 1;
        if (r > 5) return 5;
        return r;
    }

    @Nonnull
    private static String error(@Nonnull String message, String id) {
        StringBuilder b = new StringBuilder(128);
        b.append("{\"ok\":false,\"error\":\"").append(esc(message)).append('"');
        if (id != null) b.append(",\"id\":\"").append(esc(id)).append('"');
        b.append('}');
        return b.toString();
    }

    @Nonnull
    private static String esc(@Nonnull String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n', '\r' -> out.append(' ');
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
