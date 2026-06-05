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
 * Optional creator-mode construction primer for direct block and BuilderTools commands.
 *
 * <p>This is deliberately separate from {@link CreatorPrimerProvider}: operators can disable
 * block-building prompt guidance with {@code overseer.context.construction-blocks-primer.enabled=false}
 * while keeping the broader creator workflow primer enabled.
 */
public final class ConstructionBlocksPrimerProvider implements ContextProvider {

    public static final String NAME = "construction-blocks-primer";
    private static final String RESOURCE_PATH = "/synthoverseer/lore/construction-blocks-primer.md";
    private static final Logger LOG = Logger.getLogger(ConstructionBlocksPrimerProvider.class.getName());

    private final String primer;

    public ConstructionBlocksPrimerProvider() {
        this.primer = loadPrimer();
    }

    @Nullable
    private static String loadPrimer() {
        try (InputStream in = ConstructionBlocksPrimerProvider.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                LOG.warning("[construction-blocks-primer] resource not found at " + RESOURCE_PATH
                        + " - skipping block-builder guidance");
                return null;
            }
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            LOG.info("[construction-blocks-primer] loaded primer (" + body.length() + " chars)");
            return body;
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[construction-blocks-primer] failed to read " + RESOURCE_PATH, e);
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
    public ContextSegment gather(@Nullable Ref<EntityStore> playerEntity,
                                 @Nonnull Store<EntityStore> store) {
        if (primer == null) return null;
        return new ContextSegment(NAME, "[construction-blocks-primer]\n" + primer);
    }
}
