package com.codelabchaos.synthoverseer.tools.memory;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryScope;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;

/**
 * {@code forget} — permanently delete a memory. No soft-delete, no undo. The intent is "the
 * memory is wrong / stale / no longer relevant"; if the player or another LLM turn later
 * needs the same info, it can be {@code remember}ed afresh.
 */
public final class ForgetTool implements Tool {

    public static final String NAME = "forget";

    private static final String DESCRIPTION =
            "Permanently delete a memory by slug. Use this when the memory is wrong, "
                    + "obsolete, or the player asked you to forget it. There is no undo — "
                    + "if you might need the content again, recall + remember it under a new "
                    + "slug before forgetting.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"slug\":{\"type\":\"string\",\"description\":\"Memory slug to delete.\"},"
                    + "\"scope\":{\"type\":\"string\",\"enum\":[\"player\",\"world\"],"
                    + "\"description\":\"Scope of the memory being deleted.\"}},"
                    + "\"required\":[\"slug\",\"scope\"]}";

    private final MemoryStore store;

    public ForgetTool(@Nonnull MemoryStore store) {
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
        MemoryScope scope = MemoryScope.fromToken(scopeToken);
        if (scope == null) return MemoryToolSupport.error("missing or invalid 'scope'");

        UUID playerUuid = MemoryToolSupport.resolvePlayerUuid(context);
        if (scope == MemoryScope.PLAYER && playerUuid == null) {
            return MemoryToolSupport.error("scope=player requires a player context");
        }

        boolean deleted = store.forget(playerUuid, scope, slug);
        if (!deleted) {
            return MemoryToolSupport.error("no memory with slug '" + slug + "' in scope=" + scope.token());
        }
        return MemoryToolSupport.okMessage("slug", slug);
    }
}
