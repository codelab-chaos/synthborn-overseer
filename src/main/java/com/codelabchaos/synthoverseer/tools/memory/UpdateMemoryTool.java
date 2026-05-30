package com.codelabchaos.synthoverseer.tools.memory;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryScope;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;

/**
 * {@code update_memory} — replace the body of an existing memory while preserving its
 * frontmatter metadata (slug, type, scope, description, created date). To change the
 * description as well, the LLM should {@code forget} + {@code remember}.
 */
public final class UpdateMemoryTool implements Tool {

    public static final String NAME = "update_memory";

    private static final String DESCRIPTION =
            "Replace the body of an existing memory while keeping its slug, type, scope, "
                    + "description, and created date. Use this to revise what you remembered "
                    + "(e.g. the player corrected something or you learned more). To change "
                    + "the description too, forget the memory and remember it again with the "
                    + "new description.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"slug\":{\"type\":\"string\",\"description\":\"Memory slug to update.\"},"
                    + "\"content\":{\"type\":\"string\",\"description\":\"New body content.\"},"
                    + "\"scope\":{\"type\":\"string\",\"enum\":[\"player\",\"world\"],"
                    + "\"description\":\"Scope of the memory being updated.\"}},"
                    + "\"required\":[\"slug\",\"content\",\"scope\"]}";

    private final MemoryStore store;

    public UpdateMemoryTool(@Nonnull MemoryStore store) {
        this.store = store;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String rawSlug = args.get("slug") instanceof String s ? s : null;
        String content = args.get("content") instanceof String c ? c : null;
        String scopeToken = args.get("scope") instanceof String sc ? sc : null;

        if (rawSlug == null || rawSlug.isBlank()) return MemoryToolSupport.error("missing 'slug'");
        if (content == null) return MemoryToolSupport.error("missing 'content'");
        String slug = MemoryModel.normaliseSlug(rawSlug);
        if (slug == null) return MemoryToolSupport.error("'slug' has no alphanumeric content after normalisation");

        MemoryScope scope = MemoryScope.fromToken(scopeToken);
        if (scope == null) return MemoryToolSupport.error("missing or invalid 'scope'");

        UUID playerUuid = MemoryToolSupport.resolvePlayerUuid(context);
        if (scope == MemoryScope.PLAYER && playerUuid == null) {
            return MemoryToolSupport.error("scope=player requires a player context");
        }

        boolean updated = store.updateBody(playerUuid, scope, slug, content);
        if (!updated) {
            return MemoryToolSupport.error("no memory with slug '" + slug + "' in scope=" + scope.token());
        }
        return MemoryToolSupport.okMessage("slug", slug);
    }
}
