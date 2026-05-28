package com.codelabchaos.synthoverseer.lang;

import javax.annotation.Nonnull;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Post-processes assistant text: scans for Hytale-convention identifiers like
 * {@code Tool_Hatchet_Crude} and substitutes the localized display name from
 * {@link LabelResource}. Misses leave the original text verbatim, so false positives
 * self-cancel.
 *
 * <p><b>Pattern:</b> matches {@code Capitalized_With_Underscores} tokens — at least one
 * underscore-separated segment after a leading capitalized word, all segments alphanumeric
 * starting with a capital letter. Picks up {@code Tool_Hatchet_Crude},
 * {@code Wood_Beech_Trunk_Half}, {@code Ingredient_Fibre}, etc.
 *
 * <p>Doesn't pick up:
 * <ul>
 *   <li>{@code Java} class names without underscores (single CamelCase word) — by design,
 *       saves false positives</li>
 *   <li>Lowercase or mixed-case words — by design</li>
 *   <li>Tokens that aren't in the {@link LabelResource} map — fall through unchanged</li>
 * </ul>
 *
 * <p>Logs a single summary line per call (count of substitutions + count of misses) so we can
 * eyeball the substitution rate in the server log.
 */
public final class LabelResolver {

    private static final Logger LOG = Logger.getLogger(LabelResolver.class.getName());

    /**
     * Hytale-style identifier: starts with an uppercase letter, then alphanumerics, then at
     * least one {@code _Capitalized} segment. Requires word boundaries.
     *
     * <p>Examples that match: {@code Tool_Hatchet_Crude}, {@code Wood_Beech_Trunk_Half},
     * {@code Ingredient_Fibre}.<br>
     * Examples that don't: {@code Foo} (no underscore), {@code foo_bar} (lowercase),
     * {@code TOOL_HATCHET} (all caps).
     */
    private static final Pattern HYTALE_ID = Pattern.compile(
            "\\b[A-Z][a-zA-Z0-9]*(?:_[A-Z][a-zA-Z0-9]*)+\\b");

    private final LabelResource labels;

    public LabelResolver(@Nonnull LabelResource labels) {
        this.labels = labels;
    }

    /**
     * Substitute every recognized Hytale id in {@code text} with its localized display name.
     * Unknown ids and non-matching text pass through unchanged.
     *
     * @return possibly-rewritten text. Always non-null even on empty input.
     */
    @Nonnull
    public String resolve(@Nonnull String text) {
        if (text.isEmpty() || labels.size() == 0) return text;

        // Some LLMs defensively escape underscores (`Tool\_Hatchet\_Crude`) to prevent the
        // markdown italic-on-`_` rule from kicking in. Those backslashes leak straight to the
        // player AND break our id regex, which expects bare underscores. Strip them before
        // matching. Same for escaped asterisks (`\*`) and hashes (`\#`) — same defensive habit.
        text = text.replace("\\_", "_").replace("\\*", "*").replace("\\#", "#");

        Matcher m = HYTALE_ID.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        AtomicInteger hits = new AtomicInteger();
        AtomicInteger misses = new AtomicInteger();
        while (m.find()) {
            String id = m.group();
            String name = labels.name(id);
            if (name != null) {
                m.appendReplacement(out, Matcher.quoteReplacement(name));
                hits.incrementAndGet();
            } else {
                // Leave the id untouched; track for log diagnostics.
                m.appendReplacement(out, Matcher.quoteReplacement(id));
                misses.incrementAndGet();
            }
        }
        m.appendTail(out);

        if (hits.get() > 0 || misses.get() > 0) {
            LOG.info("[label-resolver] resolved=" + hits.get() + " unknown=" + misses.get());
        }
        return out.toString();
    }
}
