package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Read-only tool that surfaces the hand-seeded {@link BlockRoleCatalog} (Story 4.2) to the
 * LLM. Without it, BuildingSpec authors would have to memorise the live block registry or
 * guess — both bad. With it, the LLM asks "what blocks function as walls?" and gets a small
 * curated palette grouped by structural slot.
 *
 * <p>Result shape, calling with no args (full dump):
 *
 * <pre>{@code
 * {
 *   "version": 1,
 *   "role_count": 6,
 *   "roles": [
 *     {
 *       "role": "wall_blocks",
 *       "purpose": "Vertical wall material — opaque, stack-stable, fills the bulk of the structure.",
 *       "blocks": ["Rock_Stone", "Wood_Softwood_Planks", "..."]
 *     },
 *     ...
 *   ]
 * }
 * }</pre>
 *
 * <p>Calling with {@code {"role":"wall_blocks"}} narrows to one bucket (same entry shape,
 * single-element array). Unknown role returns {@code {"error":"unknown role","role":"...",
 * "available":[...]}} so the LLM can recover.
 *
 * <p>Default-enabled (no write effects, no player-private data exposed). Operators can opt
 * out via {@code overseer.tool.list_block_roles.enabled=false} if they don't want this tool
 * advertised — for example, if they've already taught the LLM a fixed palette via the system
 * prompt and don't want catalog churn to leak in.
 */
public final class ListBlockRolesTool implements Tool {

    public static final String NAME = "list_block_roles";

    private static final String DESCRIPTION =
            "List the block ids available for each structural role (wall, floor, roof, door, "
                    + "window, fence, decorative). Use this when authoring a BuildingSpec so material "
                    + "choices come from the live catalog rather than guessing block ids. "
                    + "Optionally pass a single role to narrow the result; otherwise all roles "
                    + "are returned. The catalog is small (a few dozen ids total) — safe to "
                    + "list all every time.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"role\":{\"type\":\"string\",\"description\":\"Optional. One of "
                    + "wall_blocks, floor_blocks, roof_blocks, door_blocks, window_blocks, "
                    + "fence_blocks, decorative_blocks. If omitted, every role is returned.\"}"
                    + "},"
                    + "\"required\":[]}";

    /**
     * Short purpose lines the LLM sees alongside each bucket. Kept in code (not in the JSON
     * catalog file) because they're presentation, not data — tweaking the phrasing shouldn't
     * require regenerating the seed file or breaking Story 4.10's auto-harvest assumptions.
     */
    private static final Map<String, String> ROLE_PURPOSE = Map.of(
            "wall_blocks",
                    "Vertical wall material — opaque, stack-stable, fills the bulk of the structure.",
            "floor_blocks",
                    "Horizontal ground layer under the structure. Walkable, often a smooth-topped block.",
            "roof_blocks",
                    "Top covering. Includes flat-roof options and pitched/gabled covers (cloth, wood, thatch).",
            "door_blocks",
                    "Single-block entryway placed on the south/north/east/west wall at floor level.",
            "window_blocks",
                    "Single-block opening placed on a wall above floor level — translucent or framed.",
            "fence_blocks",
                    "Low boundary material for yards, farms, pens, railings, and outdoor edges.",
            "decorative_blocks",
                    "Interior accent: lights, furniture, storage. Not load-bearing — placed last, optional."
    );

    private final BlockRoleCatalog catalog;

    public ListBlockRolesTool(@Nonnull BlockRoleCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String requestedRole = stringArg(args, "role");
        Map<String, List<String>> roles = catalog.roles();

        if (requestedRole != null) {
            String normalised = requestedRole.toLowerCase(Locale.ROOT);
            List<String> ids = roles.get(normalised);
            if (ids == null) {
                return buildUnknownRoleError(normalised, roles);
            }
            return buildResponse(catalog.version(), Map.of(normalised, ids));
        }

        return buildResponse(catalog.version(), roles);
    }

    @Nonnull
    private static String buildResponse(int version, @Nonnull Map<String, List<String>> roles) {
        StringBuilder b = new StringBuilder(256 + roles.size() * 192);
        b.append('{');
        b.append("\"version\":").append(version).append(',');
        b.append("\"role_count\":").append(roles.size()).append(',');
        b.append("\"roles\":[");
        boolean first = true;
        for (Map.Entry<String, List<String>> e : roles.entrySet()) {
            if (!first) b.append(',');
            first = false;
            appendRoleEntry(b, e.getKey(), e.getValue());
        }
        b.append("]}");
        return b.toString();
    }

    private static void appendRoleEntry(@Nonnull StringBuilder b,
                                        @Nonnull String role,
                                        @Nonnull List<String> blocks) {
        b.append('{');
        b.append("\"role\":\"").append(escape(role)).append('"');
        String purpose = ROLE_PURPOSE.get(role);
        if (purpose != null) {
            b.append(",\"purpose\":\"").append(escape(purpose)).append('"');
        }
        b.append(",\"count\":").append(blocks.size());
        b.append(",\"blocks\":[");
        for (int i = 0; i < blocks.size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(escape(blocks.get(i))).append('"');
        }
        b.append("]}");
    }

    @Nonnull
    private static String buildUnknownRoleError(@Nonnull String requested,
                                                @Nonnull Map<String, List<String>> roles) {
        StringBuilder b = new StringBuilder(128 + roles.size() * 24);
        b.append("{\"error\":\"unknown role\",\"role\":\"").append(escape(requested)).append('"');
        b.append(",\"available\":[");
        boolean first = true;
        for (String key : roles.keySet()) {
            if (!first) b.append(',');
            first = false;
            b.append('"').append(escape(key)).append('"');
        }
        b.append("]}");
        return b.toString();
    }

    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (!(v instanceof String s)) return null;
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : trimmed;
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
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
