package com.codelabchaos.synthoverseer.tools.memory;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryEntry;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryScope;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;

/**
 * {@code recall} — read the full body of a single memory by slug. If scope is omitted,
 * checks player scope first, then falls back to world (most player-facing memories live in
 * the player scope; the LLM shouldn't have to remember which side a memory lives on).
 */
public final class RecallTool implements Tool {

    public static final String NAME = "recall";

    private static final String DESCRIPTION =
            "Read the full content of a memory by slug. The always-on memory-index segment "
                    + "lists the slugs you can recall — call this only after you've decided "
                    + "the indexed description is relevant to the player's current question. "
                    + "Omitting scope checks the player's memories first, then world memories; "
                    + "pass scope explicitly if a slug exists in both (rare but possible).";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"slug\":{\"type\":\"string\",\"description\":\"Memory slug to read.\"},"
                    + "\"scope\":{\"type\":\"string\",\"enum\":[\"player\",\"world\"],"
                    + "\"description\":\"Optional. Omit to search player scope first then world.\"}},"
                    + "\"required\":[\"slug\"]}";

    private final MemoryStore store;

    public RecallTool(@Nonnull MemoryStore store) {
        this.store = store;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String rawSlug = args.get("slug") instanceof String s ? s : null;
        String scopeToken = args.get("scope") instanceof String sc ? sc : null;
        if (rawSlug == null || rawSlug.isBlank()) return MemoryToolSupport.error("missing 'slug'");
        String slug = MemoryModel.normaliseSlug(rawSlug);
        if (slug == null) return MemoryToolSupport.error("'slug' has no alphanumeric content after normalisation");

        UUID playerUuid = MemoryToolSupport.resolvePlayerUuid(context);
        MemoryScope explicit = MemoryScope.fromToken(scopeToken);

        MemoryEntry hit = null;
        MemoryScope hitScope = null;
        if (explicit != null) {
            if (explicit == MemoryScope.PLAYER && playerUuid == null) {
                return MemoryToolSupport.error("scope=player requires a player context");
            }
            hit = store.recall(playerUuid, explicit, slug);
            hitScope = explicit;
        } else {
            if (playerUuid != null) {
                hit = store.recall(playerUuid, MemoryScope.PLAYER, slug);
                if (hit != null) hitScope = MemoryScope.PLAYER;
            }
            if (hit == null) {
                hit = store.recall(null, MemoryScope.WORLD, slug);
                if (hit != null) hitScope = MemoryScope.WORLD;
            }
        }
        if (hit == null) {
            return MemoryToolSupport.error("no memory with slug '" + slug + "'"
                    + (explicit == null ? " in player or world scope" : " in scope=" + explicit.token()));
        }
        return "{\"ok\":true,\"slug\":\"" + MemoryToolSupport.escape(hit.slug())
                + "\",\"type\":\"" + hit.type().token()
                + "\",\"scope\":\"" + hitScope.token()
                + "\",\"description\":\"" + MemoryToolSupport.escape(hit.description())
                + "\",\"created\":\"" + MemoryToolSupport.escape(hit.createdIso())
                + "\",\"content\":\"" + MemoryToolSupport.escape(hit.body()) + "\"}";
    }
}
