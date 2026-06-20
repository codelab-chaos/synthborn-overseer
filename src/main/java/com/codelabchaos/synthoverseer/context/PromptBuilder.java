package com.codelabchaos.synthoverseer.context;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.llm.ChatRequest;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Set;

/**
 * Single entry point for building an LLM request. Composes:
 * <ol>
 *   <li>the caller's static system instructions,</li>
 *   <li>every enabled {@link ContextProvider}'s rendered {@link ContextSegment}, joined with
 *       blank lines and prefixed with a short header so the model can tell them apart,</li>
 *   <li>the user's prompt as a user-role message.</li>
 * </ol>
 *
 * <p>Used by both {@code OsCommand} (the chat command) and {@code OverseerPromptPage} (the UI)
 * so context behaviour stays identical between the two surfaces. Adding a new context source
 * = adding a {@link ContextProvider}; no caller changes needed.
 *
 * <p>Called on the world thread (because providers read live components). The returned
 * {@link ChatRequest} is then handed off to the executor for the HTTP call.
 */
public final class PromptBuilder {

    private static final String CONTEXT_HEADER =
            "## Live world context (refreshed every turn — prefer these over assumptions):";

    private final ContextRegistry registry;

    public PromptBuilder(@Nonnull ContextRegistry registry) {
        this.registry = registry;
    }

    @Nonnull
    public ContextRegistry registry() {
        return registry;
    }

    /**
     * Build a single-turn request with the caller's system prompt + live context + the user
     * prompt. {@code model} can be {@code "stub"} when the stub client is selected.
     */
    @Nonnull
    public ChatRequest build(@Nonnull String model,
                             @Nonnull String systemPrompt,
                             @Nonnull String userPrompt,
                             @Nonnull OverseerConfig config,
                             @Nullable Ref<EntityStore> playerEntity,
                             @Nonnull Store<EntityStore> store) {
        return build(model, systemPrompt, userPrompt, config, playerEntity, store, null);
    }

    /**
     * Build a request with only selected context provider names. A {@code null} allowlist keeps
     * the historical behaviour: every enabled provider can contribute.
     */
    @Nonnull
    public ChatRequest build(@Nonnull String model,
                             @Nonnull String systemPrompt,
                             @Nonnull String userPrompt,
                             @Nonnull OverseerConfig config,
                             @Nullable Ref<EntityStore> playerEntity,
                             @Nonnull Store<EntityStore> store,
                             @Nullable Set<String> allowedProviderNames) {
        List<ContextSegment> segments = registry.gather(config, playerEntity, store, allowedProviderNames);
        String composedSystem = composeSystem(systemPrompt, segments);
        return ChatRequest.singleTurn(model, composedSystem, userPrompt);
    }

    @Nonnull
    static String composeSystem(@Nonnull String systemPrompt, @Nonnull List<ContextSegment> segments) {
        if (segments.isEmpty()) return systemPrompt;
        StringBuilder out = new StringBuilder(systemPrompt.length() + segments.size() * 128);
        out.append(systemPrompt);
        if (!systemPrompt.endsWith("\n")) out.append('\n');
        out.append('\n').append(CONTEXT_HEADER).append('\n');
        for (ContextSegment seg : segments) {
            out.append('\n').append(seg.content());
            if (!seg.content().endsWith("\n")) out.append('\n');
        }
        return out.toString();
    }
}
