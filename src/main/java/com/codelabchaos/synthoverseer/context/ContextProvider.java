package com.codelabchaos.synthoverseer.context;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Plugin contract for "add some context to every Overseer prompt." Each provider names itself
 * (for config toggles + logging), declares a default-enabled state, and produces a
 * {@link ContextSegment} given the asking player's entity ref and the world's entity store.
 *
 * <p>Implementations are stateless across calls; {@link #gather} is invoked once per LLM call
 * on the world thread. Returning {@code null} skips the provider for this call (use when the
 * required components aren't on the player yet, or the signal is currently empty).
 *
 * <p>Disable a provider at runtime by setting
 * {@code overseer.context.<name>.enabled=false} (system property or
 * {@code overseer-config.json}'s {@code context.<name>.enabled}). The registry checks this
 * via {@link OverseerConfig#isContextProviderEnabled(String, boolean)}.
 *
 * <p>To add a new context source, drop a class implementing this interface plus a template
 * JSON under {@code resources/synthoverseer/prompts/} and register it in
 * {@code SynthOverseerPlugin.setup()}. No other wiring needed — every caller that goes through
 * {@code PromptBuilder} picks it up automatically.
 */
public interface ContextProvider {

    @Nonnull
    String name();

    boolean enabled(@Nonnull OverseerConfig config);

    /**
     * Called on the world thread. Safe to read components from {@code store}. Keep any local
     * file reads small and bounded; defer slow, remote, or unbounded IO to the executor.
     *
     * @param playerEntity nullable — non-player callers (RCON, console, ambient watchers) have
     *                     no player attached. Player-specific providers should return null when
     *                     this is null; static providers (lore, world state) should ignore it
     *                     and produce their segment regardless.
     * @return a segment to add to the system prompt, or {@code null} to skip this turn.
     */
    @Nullable
    ContextSegment gather(@Nullable Ref<EntityStore> playerEntity, @Nonnull Store<EntityStore> store);
}
