package com.codelabchaos.synthoverseer.format;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal markdown → display-format helper. Handles the subset LLM replies routinely use:
 *
 * <ul>
 *   <li><b>Bold</b>: {@code **x**}</li>
 *   <li><i>Italic</i>: {@code *x*}</li>
 *   <li><code>Monospace</code>: {@code `x`}</li>
 *   <li>Light line-leader cleanup: leading {@code # } / {@code ## } / {@code ### } and
 *       {@code - } / {@code * } (list bullets at line start) are stripped — Hytale's UI doesn't
 *       have a list affordance and the markers just read as noise.</li>
 * </ul>
 *
 * <p>Intentionally simple: state-machine toggle on the markers, no backslash escapes, no
 * nested-emphasis edge cases. If the LLM emits an unbalanced marker, the final span just
 * stays in that state until end-of-text — recoverable, mildly ugly.
 *
 * <p>We do <b>not</b> use {@code _} as an italic marker. Hytale item ids
 * ({@code Tool_Hatchet_Crude}) are riddled with underscores; even with
 * {@link com.codelabchaos.synthoverseer.lang.LabelResolver} substituting most of them first,
 * we'd rather be safe than confusing the parser on any straggler. Markdown via {@code *} only.
 *
 * <p>Surfaces:
 *
 * <ul>
 *   <li>{@link #strip} — plain text with formatting markers removed. Used by {@code OsCommand}
 *       which sends through Hytale's plain-text chat ({@code Message.raw}).</li>
 *   <li>{@link #toSpans} — typed {@link Span}s with format flags. Used by
 *       {@code OverseerPromptPage.buildRow} to emit a {@code Label.TextSpans} array so the UI
 *       renders real bold/italic/mono.</li>
 *   <li>{@link #spansToTextSpansMarkup} — serializes spans into Hytale's inline UI markup,
 *       safe to splice into an {@code appendInline} string.</li>
 * </ul>
 */
public final class MarkdownRenderer {

    private MarkdownRenderer() {}

    /** Output of {@link #toSpans}. Plain record — no escape state, no UI-specific fields. */
    public record Span(@Nonnull String text, boolean bold, boolean italic, boolean mono) {}

    /** Return {@code text} with all formatting markers removed; concatenated content only. */
    @Nonnull
    public static String strip(@Nonnull String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (Span s : toSpans(text)) {
            out.append(s.text());
        }
        return out.toString();
    }

    /**
     * Parse {@code text} into a flat sequence of spans. State-machine toggle on `**` / `*` /
     * `` ` ``; line-leader cleanup strips heading/list markers at line start.
     */
    @Nonnull
    public static List<Span> toSpans(@Nonnull String text) {
        String cleaned = cleanLineLeaders(text);
        List<Span> spans = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        boolean bold = false, italic = false, mono = false;
        int i = 0;
        while (i < cleaned.length()) {
            char c = cleaned.charAt(i);
            // Inside mono, only the closing backtick is meaningful — other marks pass through.
            if (mono) {
                if (c == '`') {
                    flush(spans, buf, bold, italic, true);
                    mono = false;
                    i++;
                } else {
                    buf.append(c);
                    i++;
                }
                continue;
            }
            if (c == '*' && i + 1 < cleaned.length() && cleaned.charAt(i + 1) == '*') {
                flush(spans, buf, bold, italic, false);
                bold = !bold;
                i += 2;
                continue;
            }
            if (c == '*') {
                flush(spans, buf, bold, italic, false);
                italic = !italic;
                i++;
                continue;
            }
            if (c == '`') {
                flush(spans, buf, bold, italic, false);
                mono = true;
                i++;
                continue;
            }
            buf.append(c);
            i++;
        }
        flush(spans, buf, bold, italic, mono);
        return spans;
    }

    /**
     * Render a span list into a {@code TextSpans: [...]} value safe to splice into an
     * {@code appendInline} markup string. Quotes and backslashes inside span text are escaped.
     */
    @Nonnull
    public static String spansToTextSpansMarkup(@Nonnull List<Span> spans) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < spans.size(); i++) {
            if (i > 0) sb.append(", ");
            Span s = spans.get(i);
            sb.append("(Text: \"").append(escape(s.text())).append("\"");
            if (s.bold()) sb.append(", IsBold: true");
            if (s.italic()) sb.append(", IsItalics: true");
            if (s.mono()) sb.append(", IsMonospace: true");
            sb.append(")");
        }
        sb.append("]");
        return sb.toString();
    }

    // ----- internals -----

    private static void flush(@Nonnull List<Span> spans, @Nonnull StringBuilder buf,
                              boolean bold, boolean italic, boolean mono) {
        if (buf.length() == 0) return;
        spans.add(new Span(buf.toString(), bold, italic, mono));
        buf.setLength(0);
    }

    /**
     * Strip leading line markers that Hytale's UI doesn't render usefully:
     * {@code # } / {@code ## } / {@code ### } headings (markers only — the text stays),
     * and {@code - } / {@code * } list bullets at line start.
     *
     * <p>Bullets at line start with {@code * } would otherwise eat into the italic parser. We
     * strip the leader before parsing so a line like {@code "* gather wood"} becomes
     * {@code "gather wood"} rather than starting an italic span.
     */
    @Nonnull
    private static String cleanLineLeaders(@Nonnull String text) {
        String[] lines = text.split("\n", -1);
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) out.append('\n');
            String line = lines[i];
            int j = 0;
            // skip leading whitespace
            while (j < line.length() && (line.charAt(j) == ' ' || line.charAt(j) == '\t')) j++;
            if (j < line.length()) {
                // # heading marker — strip the #'s and one trailing space
                if (line.charAt(j) == '#') {
                    int k = j;
                    while (k < line.length() && line.charAt(k) == '#') k++;
                    if (k > j && k < line.length() && line.charAt(k) == ' ') {
                        out.append(line, 0, j).append(line, k + 1, line.length());
                        continue;
                    }
                }
                // - or * list bullet
                if ((line.charAt(j) == '-' || line.charAt(j) == '*')
                        && j + 1 < line.length() && line.charAt(j + 1) == ' ') {
                    out.append(line, 0, j).append(line, j + 2, line.length());
                    continue;
                }
            }
            out.append(line);
        }
        return out.toString();
    }

    @Nonnull
    private static String escape(@Nonnull String s) {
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
