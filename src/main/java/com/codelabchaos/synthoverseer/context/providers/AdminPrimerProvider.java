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
 * Default-on fulladmin primer for raw Hytale console command access.
 */
public final class AdminPrimerProvider implements ContextProvider {

    public static final String NAME = "admin-primer";
    private static final String RESOURCE_PATH = "/synthoverseer/lore/admin-primer.md";
    private static final Logger LOG = Logger.getLogger(AdminPrimerProvider.class.getName());

    private final String primer;

    public AdminPrimerProvider() {
        this.primer = loadPrimer();
    }

    @Nullable
    private static String loadPrimer() {
        try (InputStream in = AdminPrimerProvider.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                LOG.warning("[admin-primer] resource not found at " + RESOURCE_PATH
                        + " - skipping console command guidance");
                return null;
            }
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            LOG.info("[admin-primer] loaded primer (" + body.length() + " chars)");
            return body;
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[admin-primer] failed to read " + RESOURCE_PATH, e);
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
        return new ContextSegment(NAME, "[admin-primer]\n" + primer);
    }
}
