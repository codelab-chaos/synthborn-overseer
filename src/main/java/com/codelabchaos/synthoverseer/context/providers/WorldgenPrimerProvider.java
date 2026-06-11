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

/** Compact guidance for the read-only Worldgen 2 template-discovery tools. */
public final class WorldgenPrimerProvider implements ContextProvider {

    public static final String NAME = "worldgen-primer";
    private static final String RESOURCE_PATH = "/synthoverseer/lore/worldgen-primer.md";
    private static final Logger LOG = Logger.getLogger(WorldgenPrimerProvider.class.getName());

    private final String primer;

    public WorldgenPrimerProvider() {
        this.primer = loadPrimer();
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
        return new ContextSegment(NAME, "[worldgen-primer]\n" + primer);
    }

    @Nullable
    private static String loadPrimer() {
        try (InputStream in = WorldgenPrimerProvider.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                LOG.warning("[worldgen-primer] resource not found at " + RESOURCE_PATH);
                return null;
            }
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            LOG.info("[worldgen-primer] loaded primer (" + body.length() + " chars)");
            return body;
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[worldgen-primer] failed to read " + RESOURCE_PATH, e);
            return null;
        }
    }
}
