package com.codelabchaos.synthoverseer.tools.memory;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryEntry;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryScope;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryType;

import javax.annotation.Nonnull;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * {@code remember} — create a new memory the Overseer can recall in future turns.
 *
 * <p>Refuses duplicate slugs (caller is told to use {@code update_memory} instead). Type
 * determines default scope ({@code feedback} → world, everything else → player) unless the
 * caller passes scope explicitly.
 */
public final class RememberTool implements Tool {

    public static final String NAME = "remember";

    private static final String DESCRIPTION =
            "Save a new memory you can recall later. Use this when the player tells you "
                    + "something worth keeping across conversations — a preference (\"I like "
                    + "Tudor builds\"), a named location, an in-progress project, or "
                    + "feedback you should apply next time (\"village placements look bad on "
                    + "uneven ground\"). Memories survive server restarts. Refuses duplicate "
                    + "slugs — use update_memory to revise an existing entry. Types: preference, "
                    + "location, project (default scope=player), feedback (default scope=world), "
                    + "reference, note (caller picks scope). The always-on memory-index segment "
                    + "shows you which slugs exist so you can pick recall() targets without "
                    + "calling list_memories every turn.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"slug\":{\"type\":\"string\",\"description\":\"Short stable identifier "
                    + "for the memory; lowercase-hyphenated (auto-normalised). Used as the "
                    + "filename and as the lookup key for recall/update/forget.\"},"
                    + "\"description\":{\"type\":\"string\",\"description\":\"One-line "
                    + "summary shown in the always-on index segment. Keep it useful for "
                    + "deciding whether to recall the full content (≤120 chars).\"},"
                    + "\"content\":{\"type\":\"string\",\"description\":\"The memory body. "
                    + "Markdown is fine. Be specific enough that future-you can act on it.\"},"
                    + "\"type\":{\"type\":\"string\",\"enum\":[\"preference\",\"location\","
                    + "\"project\",\"feedback\",\"reference\",\"note\"],\"description\":"
                    + "\"Memory category. preference/location/project default to player scope; "
                    + "feedback defaults to world scope (shared across players for the "
                    + "Overseer to learn from). reference/note take whatever scope you pass.\"},"
                    + "\"scope\":{\"type\":\"string\",\"enum\":[\"player\",\"world\"],"
                    + "\"description\":\"Optional. player = visible only when this player is "
                    + "the caller; world = visible across all players on this save. Omit to "
                    + "use the type's default.\"}},"
                    + "\"required\":[\"slug\",\"description\",\"content\",\"type\"]}";

    private final MemoryStore store;

    public RememberTool(@Nonnull MemoryStore store) {
        this.store = store;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String rawSlug = args.get("slug") instanceof String s ? s : null;
        String description = args.get("description") instanceof String d ? d : null;
        String content = args.get("content") instanceof String c ? c : null;
        String typeToken = args.get("type") instanceof String t ? t : null;
        String scopeToken = args.get("scope") instanceof String sc ? sc : null;

        if (rawSlug == null || rawSlug.isBlank()) return MemoryToolSupport.error("missing 'slug'");
        if (description == null || description.isBlank()) return MemoryToolSupport.error("missing 'description'");
        if (content == null || content.isBlank()) return MemoryToolSupport.error("missing 'content'");

        String slug = MemoryModel.normaliseSlug(rawSlug);
        if (slug == null) return MemoryToolSupport.error("'slug' has no alphanumeric content after normalisation");

        MemoryType type = MemoryType.fromToken(typeToken);
        if (type == null) return MemoryToolSupport.error("unknown type '" + typeToken + "'");

        MemoryScope scope = MemoryScope.fromToken(scopeToken);
        if (scope == null) scope = type.defaultScope();

        UUID playerUuid = MemoryToolSupport.resolvePlayerUuid(context);
        if (scope == MemoryScope.PLAYER && playerUuid == null) {
            return MemoryToolSupport.error("scope=player requires a player context (no UUID resolved)");
        }

        MemoryEntry entry = new MemoryEntry(slug, description.trim(), type, scope,
                LocalDate.now().toString(), content);
        boolean created = store.create(playerUuid, entry);
        if (!created) {
            return MemoryToolSupport.error("memory '" + slug + "' already exists in scope=" + scope.token()
                    + " — use update_memory to change its content");
        }
        return "{\"ok\":true,\"slug\":\"" + MemoryToolSupport.escape(slug)
                + "\",\"type\":\"" + type.token()
                + "\",\"scope\":\"" + scope.token() + "\"}";
    }
}
