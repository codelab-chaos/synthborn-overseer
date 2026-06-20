package com.codelabchaos.synthoverseer.context;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Ordered list of {@link ContextProvider}s. The plugin builds one of these at setup time and
 * exposes it via {@code plugin.contextRegistry()}; every caller that constructs an LLM prompt
 * routes through {@link PromptBuilder}, which calls {@link #gather} here.
 *
 * <p>Order matters: providers run in registration order and their segments land in the system
 * prompt in that same order. Put high-priority context first (player identity, location) so
 * it's least likely to be elided by token-budget truncation later.
 *
 * <p>A provider's {@link ContextProvider#gather} throwing is non-fatal — we log and continue
 * with the remaining providers. The LLM call still goes through, just with one fewer segment.
 */
public final class ContextRegistry {

    private static final Logger LOG = Logger.getLogger(ContextRegistry.class.getName());

    private final List<ContextProvider> providers;

    public ContextRegistry(@Nonnull List<ContextProvider> providers) {
        this.providers = Collections.unmodifiableList(new ArrayList<>(providers));
    }

    @Nonnull
    public List<ContextProvider> providers() {
        return providers;
    }

    /**
     * Walk the registry, skipping disabled providers and dropping null/throwing ones, and
     * return the segments to splice into the system prompt.
     *
     * <p>Called on the world thread (providers depend on safe store access).
     */
    @Nonnull
    public List<ContextSegment> gather(@Nonnull OverseerConfig config,
                                       @Nullable Ref<EntityStore> playerEntity,
                                       @Nonnull Store<EntityStore> store) {
        return gather(config, playerEntity, store, null);
    }

    /**
     * Same as {@link #gather(OverseerConfig, Ref, Store)}, but limited to a caller-supplied
     * provider allowlist. Used by the LLM pipeline to keep casual turns cheap while still
     * enabling richer Creator/Village context when intent calls for it.
     */
    @Nonnull
    public List<ContextSegment> gather(@Nonnull OverseerConfig config,
                                       @Nullable Ref<EntityStore> playerEntity,
                                       @Nonnull Store<EntityStore> store,
                                       @Nullable Set<String> allowedProviderNames) {
        List<ContextSegment> out = new ArrayList<>(providers.size());
        for (ContextProvider provider : providers) {
            if (allowedProviderNames != null && !allowedProviderNames.contains(provider.name())) continue;
            if (!provider.enabled(config)) continue;
            try {
                ContextSegment segment = provider.gather(playerEntity, store);
                if (segment != null) {
                    out.add(segment);
                }
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Context provider '" + provider.name() + "' threw; skipping for this call", e);
            }
        }
        return out;
    }
}
