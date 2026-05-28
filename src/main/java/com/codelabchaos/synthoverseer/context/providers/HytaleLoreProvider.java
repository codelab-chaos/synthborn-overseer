package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Ships-on context provider that injects the Hytale player-primer into every Overseer prompt
 * so the LLM speaks player-language (knows {@code Tool_Hatchet_Crude} ≠ {@code Weapon_Axe},
 * knows the crude→copper→iron progression order, knows when to defer to a {@code lookup-*}
 * tool rather than fabricate a stat).
 *
 * <p>Loaded once at construction from a classpath resource so the lore is hot-editable by
 * non-Java contributors — edit {@code resources/synthoverseer/lore/hytale-primer.md} and
 * redeploy. The provider streams the file verbatim into a single context segment named
 * {@code hytale-lore}.
 *
 * <p>Token budget: the primer is ~500–700 tokens at this writing. That's the largest single
 * always-on context expense in the prompt — justified because every reply benefits from the
 * model using correct ids and progression order. If the primer grows past ~1000 tokens,
 * consider splitting it: a tiny "vocabulary + progression staircase" always-on segment, and
 * the long-form lore behind a {@code lookup-lore} tool.
 *
 * <p>Disable per env: {@code overseer.context.hytale-lore.enabled=false}. Defaults to on.
 *
 * <p>Loading failures are non-fatal: a primer that can't be read logs a warning and emits
 * {@code null} so the call still goes through (just with less context). The plugin won't
 * refuse to boot.
 */
public final class HytaleLoreProvider implements ContextProvider {

    public static final String NAME = "hytale-lore";
    private static final String RESOURCE_PATH = "/synthoverseer/lore/hytale-primer.md";
    private static final Logger LOG = Logger.getLogger(HytaleLoreProvider.class.getName());

    private final String primer;

    public HytaleLoreProvider() {
        this.primer = loadPrimer();
    }

    @Nullable
    private static String loadPrimer() {
        try (InputStream in = HytaleLoreProvider.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                LOG.warning("[hytale-lore] resource not found at " + RESOURCE_PATH + " — skipping");
                return null;
            }
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            LOG.info("[hytale-lore] loaded primer (" + body.length() + " chars)");
            return body;
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[hytale-lore] failed to read " + RESOURCE_PATH, e);
            return null;
        }
    }

    @Override
    @Nonnull
    public String name() {
        return NAME;
    }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isContextProviderEnabled(NAME, true);
    }

    @Override
    @Nullable
    public ContextSegment gather(@Nullable Ref<EntityStore> playerEntity, @Nonnull Store<EntityStore> store) {
        if (primer == null) return null;
        // No interpolation — primer is static. Wrapped in the standard segment label so it
        // composes cleanly with the other context segments in PromptBuilder.composeSystem().
        return new ContextSegment(NAME, "[hytale-lore]\n" + primer);
    }
}
