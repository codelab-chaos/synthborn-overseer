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
 * Always-on context provider that injects the M4 Creator + Epic D village-tier workflow
 * primer into every Overseer prompt. Without this, the LLM has to learn the tool-call order
 * by trial and error each session — wasting rounds and burning the MAX_TOOL_ROUNDS budget
 * on dead-end calls.
 *
 * <h2>What it teaches</h2>
 *
 * <ul>
 *   <li>Single-building flow: scan_terrain → list_block_roles → propose_building → revise →
 *       materialize → save.</li>
 *   <li>Village flow: scan_terrain → search_prefabs/prefab_details → propose_village →
 *       revise → materialize.</li>
 *   <li>Catalog-first reuse: prefer search_prefabs + place_prefab when something close
 *       already exists.</li>
 *   <li>Key conventions: {@code near} field semantics, theme cascade, spec-store TTL,
 *       origin defaults, failure recovery, never-invent-block-ids.</li>
 * </ul>
 *
 * <h2>Token cost</h2>
 *
 * The primer is ~3.5k chars / ~525-875 rough tokens at this writing. Justified because
 * every Creator-tier call benefits from correct tool sequencing — a single hit of
 * MAX_TOOL_ROUNDS-exhaust costs more in user trust than the primer costs in tokens.
 *
 * <h2>Lifecycle</h2>
 *
 * Loaded once at construction from {@code resources/synthoverseer/lore/creator-primer.md}.
 * Hot-editable — edit the .md, redeploy, primer is in the next call. Loading failure logs
 * a warning and returns {@code null} so the call still proceeds.
 *
 * <p>Disable per env: {@code overseer.context.creator-primer.enabled=false}. Defaults to on.
 */
public final class CreatorPrimerProvider implements ContextProvider {

    public static final String NAME = "creator-primer";
    private static final String RESOURCE_PATH = "/synthoverseer/lore/creator-primer.md";
    private static final Logger LOG = Logger.getLogger(CreatorPrimerProvider.class.getName());

    private final String primer;

    public CreatorPrimerProvider() {
        this.primer = loadPrimer();
    }

    @Nullable
    private static String loadPrimer() {
        try (InputStream in = CreatorPrimerProvider.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                LOG.warning("[creator-primer] resource not found at " + RESOURCE_PATH
                        + " — skipping (LLM will rely on tool descriptions alone)");
                return null;
            }
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            LOG.info("[creator-primer] loaded primer (" + body.length() + " chars)");
            return body;
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[creator-primer] failed to read " + RESOURCE_PATH, e);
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
        return new ContextSegment(NAME, "[creator-primer]\n" + primer);
    }
}
