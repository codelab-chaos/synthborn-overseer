package com.codelabchaos.synthoverseer.tools.builder;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.builder.BuilderCommandsCatalog.Command;
import com.codelabchaos.synthoverseer.tools.builder.BuilderCommandsCatalog.Param;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

/**
 * {@code list_builder_commands} — browse the curated BuilderTools catalog. Returns every
 * known command with its category, description, and arg shape so the LLM can pick the right
 * tool + format args correctly for {@code run_builder_command}.
 *
 * <p>Optional filters: {@code category} (selection / write / clipboard / transform / history
 * / shape) and {@code substring} (case-insensitive match on name or description).
 */
public final class ListBuilderCommandsTool implements Tool {

    public static final String NAME = "list_builder_commands";

    private static final String DESCRIPTION =
            "List the catalog of Hytale block, BuilderTools, and creator-mode console commands you can dispatch via "
                    + "run_builder_command. Each entry shows name, category, description, "
                    + "and the args it accepts. Filter by category or substring to narrow "
                    + "results. Call this before dispatching to confirm arg shapes — the "
                    + "dispatcher refuses unknown args, but reading the catalog avoids the "
                    + "round-trip.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"category\":{\"type\":\"string\",\"description\":\"Optional filter: "
                    + "blocks, buildertools, warp, weather, player, stats, effects, or sound.\"},"
                    + "\"tag\":{\"type\":\"string\",\"description\":\"Optional capability "
                    + "filter. Common: requires-selection (needs pos1+pos2 first), "
                    + "writes-blocks (modifies world), reversible-via-undo (/undo reverts), "
                    + "destructive (overwrites significant state), affects-clipboard, "
                    + "selection-op, history-op, block-command, bulk, experimental, no-args.\"},"
                    + "\"substring\":{\"type\":\"string\",\"description\":\"Optional "
                    + "case-insensitive substring match against name or description.\"}},"
                    + "\"required\":[]}";

    private final BuilderCommandsCatalog catalog;

    public ListBuilderCommandsTool(@Nonnull BuilderCommandsCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String category = args.get("category") instanceof String c ? c : null;
        String substring = args.get("substring") instanceof String s ? s : null;
        String tag = args.get("tag") instanceof String t ? t : null;
        List<Command> hits = catalog.filter(category, substring);
        if (tag != null && !tag.isBlank()) {
            String tagLower = tag.trim().toLowerCase();
            hits.removeIf(c -> !c.tags().stream().anyMatch(x -> x.equalsIgnoreCase(tagLower)));
        }

        StringBuilder b = new StringBuilder(1024);
        b.append("{\"ok\":true,\"total\":").append(catalog.size()).append(",\"matched\":")
                .append(hits.size()).append(",\"commands\":[");
        boolean firstCmd = true;
        for (Command c : hits) {
            if (!firstCmd) b.append(',');
            firstCmd = false;
            b.append("{\"name\":\"").append(escape(c.name()))
                    .append("\",\"category\":\"").append(escape(c.category()))
                    .append("\",\"description\":\"").append(escape(c.description()))
                    .append("\",\"tags\":[");
            boolean firstTag = true;
            for (String t : c.tags()) {
                if (!firstTag) b.append(',');
                firstTag = false;
                b.append('"').append(escape(t)).append('"');
            }
            b.append("],\"params\":[");
            boolean firstParam = true;
            for (Param p : c.params()) {
                if (!firstParam) b.append(',');
                firstParam = false;
                b.append("{\"name\":\"").append(escape(p.name()))
                        .append("\",\"type\":\"").append(escape(p.type()))
                        .append("\",\"required\":").append(p.required())
                        .append(",\"desc\":\"").append(escape(p.description())).append("\"}");
            }
            b.append("],\"examples\":[");
            boolean firstEx = true;
            for (String ex : c.exampleArgsJson()) {
                if (!firstEx) b.append(',');
                firstEx = false;
                b.append(ex); // already JSON-encoded
            }
            b.append("]}");
        }
        b.append("]}");
        return b.toString();
    }

    @Nonnull
    private static String escape(@Nonnull String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append(' ');
                case '\r' -> out.append(' ');
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
