package com.codelabchaos.synthoverseer.lang;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * In-memory map of {@code <Id> → "Display Name"} extracted from Hytale's
 * {@code Server/Languages/en-US/server.lang}. Covers both {@code items.*.name} (3696 entries)
 * and {@code npcRoles.*.name} (558 entries) so the LLM's id tokens get substituted across
 * both surfaces — "Skeleton_Burnt_Praetorian" → "Burnt Skeleton Praetorian", same as
 * "Tool_Hatchet_Crude" → "Crude Hatchet".
 *
 * <p>The properties file is pre-extracted at repo edit time and bundled in the jar at
 * {@code resources/synthoverseer/lang/en-US-labels.properties}. Format: one
 * {@code <Id>=<Display Name>} per line, no escape processing. Regenerate with:
 * {@code awk -F' = ' '/^items\..*\.name = /||/^npcRoles\..*\.name = / { sub(/^[a-zA-Z]+\./,"",$1); sub(/\.name$/,"",$1); print $1"="$2 }' _Assets/Server/Languages/en-US/server.lang}
 *
 * <p>v0 is locale-fixed to {@code en-US}. A future per-player locale story would either
 * bundle additional language files or fall back to Hytale's I18nModule when its translation
 * API becomes accessible from plugin code (not currently exposed in the public SDK reference).
 *
 * <p>Loading failures are non-fatal: a missing properties file logs a warning and produces an
 * empty map. {@link LabelResolver} then becomes a pass-through (no substitutions) and the
 * plugin continues to run.
 */
public final class LabelResource {

    private static final Logger LOG = Logger.getLogger(LabelResource.class.getName());
    private static final String RESOURCE_PATH = "/synthoverseer/lang/en-US-labels.properties";

    private final Map<String, String> idToName;

    public LabelResource() {
        this.idToName = loadFromClasspath();
    }

    @Nonnull
    private static Map<String, String> loadFromClasspath() {
        try (InputStream in = LabelResource.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                LOG.warning("[label-resource] resource not found at " + RESOURCE_PATH + " — name substitution disabled");
                return Map.of();
            }
            Map<String, String> out = new HashMap<>(4096);
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            int n = 0;
            for (String line : body.split("\\R")) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq);
                String value = line.substring(eq + 1);
                if (!key.isEmpty() && !value.isEmpty()) {
                    out.put(key, value);
                    n++;
                }
            }
            LOG.info("[label-resource] loaded " + n + " labels (en-US; items + npcRoles)");
            return Collections.unmodifiableMap(out);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[label-resource] failed to read " + RESOURCE_PATH, e);
            return Map.of();
        }
    }

    /** Returns the display name for an item id, or {@code null} if not in the map. */
    @Nullable
    public String name(@Nonnull String itemId) {
        return idToName.get(itemId);
    }

    /** All loaded id → display-name entries. */
    @Nonnull
    public Map<String, String> all() {
        return idToName;
    }

    public int size() {
        return idToName.size();
    }
}
