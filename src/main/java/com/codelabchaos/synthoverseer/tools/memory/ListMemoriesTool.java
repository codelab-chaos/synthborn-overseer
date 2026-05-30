package com.codelabchaos.synthoverseer.tools.memory;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryEntry;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryScope;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryType;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@code list_memories} — explicit listing tool. Usually unnecessary because the always-on
 * memory-index context segment surfaces the same data automatically, but useful when:
 * <ul>
 *   <li>The LLM wants to filter by type or substring without parsing the index segment.</li>
 *   <li>An RCON/console caller wants a fresh listing.</li>
 *   <li>The memory index segment was suppressed (e.g. by token-budget pruning).</li>
 * </ul>
 */
public final class ListMemoriesTool implements Tool {

    public static final String NAME = "list_memories";

    private static final String DESCRIPTION =
            "List saved memories. Returns slug + description + type + scope per entry, "
                    + "sorted by slug. Filter by type (preference/location/project/feedback/"
                    + "reference/note) or by substring match on slug/description. Omit filters "
                    + "and scope to get everything visible to the caller (player memories + "
                    + "world memories).";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"scope\":{\"type\":\"string\",\"enum\":[\"player\",\"world\"],"
                    + "\"description\":\"Optional. Omit to list both scopes.\"},"
                    + "\"type\":{\"type\":\"string\",\"enum\":[\"preference\",\"location\","
                    + "\"project\",\"feedback\",\"reference\",\"note\"],"
                    + "\"description\":\"Optional filter by memory type.\"},"
                    + "\"name_substring\":{\"type\":\"string\",\"description\":\"Optional "
                    + "case-insensitive substring match against slug or description.\"}},"
                    + "\"required\":[]}";

    private final MemoryStore store;

    public ListMemoriesTool(@Nonnull MemoryStore store) {
        this.store = store;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String scopeToken = args.get("scope") instanceof String sc ? sc : null;
        String typeToken = args.get("type") instanceof String t ? t : null;
        String needle = args.get("name_substring") instanceof String s ? s : null;
        MemoryScope explicit = MemoryScope.fromToken(scopeToken);
        MemoryType typeFilter = MemoryType.fromToken(typeToken);
        if (typeToken != null && typeFilter == null) {
            return MemoryToolSupport.error("unknown type '" + typeToken + "'");
        }

        UUID playerUuid = MemoryToolSupport.resolvePlayerUuid(context);

        StringBuilder b = new StringBuilder(256);
        b.append("{\"ok\":true,\"entries\":[");
        boolean first = true;
        if (explicit == null || explicit == MemoryScope.PLAYER) {
            if (playerUuid != null) {
                List<MemoryEntry> player = store.list(playerUuid, MemoryScope.PLAYER, typeFilter, needle);
                first = appendEntries(b, player, MemoryScope.PLAYER, first);
            }
        }
        if (explicit == null || explicit == MemoryScope.WORLD) {
            List<MemoryEntry> world = store.list(null, MemoryScope.WORLD, typeFilter, needle);
            first = appendEntries(b, world, MemoryScope.WORLD, first);
        }
        b.append("]}");
        return b.toString();
    }

    private static boolean appendEntries(@Nonnull StringBuilder b, @Nonnull List<MemoryEntry> entries,
                                         @Nonnull MemoryScope scope, boolean first) {
        for (MemoryEntry e : entries) {
            if (!first) b.append(',');
            first = false;
            b.append("{\"slug\":\"").append(MemoryToolSupport.escape(e.slug()))
                    .append("\",\"type\":\"").append(e.type().token())
                    .append("\",\"scope\":\"").append(scope.token())
                    .append("\",\"description\":\"").append(MemoryToolSupport.escape(e.description()))
                    .append("\"}");
        }
        return first;
    }
}
