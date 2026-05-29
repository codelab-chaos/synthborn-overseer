package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Author a {@link VillagePlan} for the calling player and store it as their active plan
 * without placing any blocks (Story 4.16). The Epic D analogue of {@code propose_building}.
 *
 * <h2>Parameter shape</h2>
 *
 * The tool's parameter schema is the full <b>VillagePlan v1 JSON schema</b> — the LLM
 * emits a complete plan as its tool-call args, and OpenAI's {@code tool_choice} mechanism
 * enforces the shape upstream. Same architectural decision as
 * {@code propose_building}: avoid a sub-LLM call by making the outer LLM directly author
 * the typed intent.
 *
 * <h2>Pre-flight scope (v1)</h2>
 *
 * Only structural validation: the JSON shape is checked by the provider, the typed
 * {@link VillagePlan} record's compact constructors enforce non-null fields, and
 * {@link VillagePlanJson#fromMap} catches enum / type errors with JSON-Pointer paths.
 *
 * <p>The compiler ({@link VillagePlanCompiler#compile}) does <b>not</b> run here. The
 * scan_terrain pre-flight is expensive (50-200 ms per call) and re-proposing iteratively
 * would compound the cost. Geometric checks (does the anchor have buildable area? does
 * the smithy fit somewhere in NE?) happen at materialise time. The trade-off: faster
 * propose, structured errors come later when the player commits.
 *
 * <h2>Storage</h2>
 *
 * On success, the plan is stored in {@link CurrentVillageStore} keyed by the calling
 * player's UUID. {@code materialize_village} reads from the same store. Entries TTL out
 * after 30 minutes of inactivity.
 */
public final class ProposeVillageTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ProposeVillageTool.class.getName());

    public static final String NAME = "propose_village";

    private static final String SCHEMA_RESOURCE = "/synthoverseer/specs/village-plan.v1.json";
    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    private static final String DESCRIPTION =
            "Author a village DESIGN — not a placement. Emit a complete VillagePlan matching "
                    + "the parameter schema: a structural intent the player will review "
                    + "before materialize_village places any blocks. v1 caps: ≤ 10 buildings, "
                    + "radius 8..48, single central feature. Use scan_terrain first to verify "
                    + "the anchor has buildable area — geometric errors surface at "
                    + "materialize, where they may have already cost the player time. The "
                    + "`near` field accepts compass sectors (N..NW), `central`/`edge`/`anywhere`, "
                    + "OR another building's role for cluster placement. Theme cascades — one "
                    + "style_theme for the whole village. Pick prefabs via search_prefabs "
                    + "(bundled) or list_saved_prefabs. The proposed plan becomes the player's "
                    + "active village — they can then materialize_village to build it. This "
                    + "tool DOES NOT place any blocks.";

    private final String schemaJson;
    private final CurrentVillageStore villageStore;

    public ProposeVillageTool(@Nonnull CurrentVillageStore villageStore) {
        this.villageStore = villageStore;
        this.schemaJson = loadSchema();
    }

    @Nonnull
    private static String loadSchema() {
        try (InputStream in = ProposeVillageTool.class.getResourceAsStream(SCHEMA_RESOURCE)) {
            if (in == null) {
                LOG.warning("[propose_village] schema not found at " + SCHEMA_RESOURCE
                        + " — falling back to minimal stub schema; tool will reject all inputs");
                return "{\"type\":\"object\"}";
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[propose_village] failed to load schema " + SCHEMA_RESOURCE, e);
            return "{\"type\":\"object\"}";
        }
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return schemaJson; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return error("no player context — propose_village requires an in-game caller");
        }

        // 1. Resolve player UUID (the village store keys by it).
        UUID playerUuid;
        try {
            playerUuid = resolvePlayerUuid(context, playerEntity);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[propose_village] world-hop for player uuid failed", t);
            return error("could not resolve player uuid: " + String.valueOf(t.getMessage()));
        }
        if (playerUuid == null) {
            return error("caller has no PlayerRef component");
        }

        // 2. Deserialise the plan from the LLM's args.
        VillagePlan plan;
        try {
            plan = VillagePlanJson.fromMap(args);
        } catch (IllegalArgumentException e) {
            return error(e.getMessage());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "[propose_village] unexpected deserialisation failure", e);
            return error("plan deserialisation failed: " + e.getMessage());
        }

        // 3. Store as the player's active plan.
        villageStore.put(playerUuid, plan);
        long expiresAt = villageStore.expiresAtMs(playerUuid);

        return buildOkResponse(plan, expiresAt);
    }

    private static UUID resolvePlayerUuid(@Nonnull ToolCallContext ctx,
                                          @Nonnull Ref<EntityStore> playerEntity) throws Exception {
        CompletableFuture<UUID> f = new CompletableFuture<>();
        ctx.world().execute(() -> {
            try {
                PlayerRef sender = ctx.store().getComponent(playerEntity, PlayerRef.getComponentType());
                f.complete(sender == null ? null : sender.getUuid());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    @Nonnull
    private static String buildOkResponse(@Nonnull VillagePlan plan, long expiresAtMs) {
        String centralKind = plan.centralFeature() == null
                ? "none"
                : plan.centralFeature().kind().name().toLowerCase(java.util.Locale.ROOT);
        String summary = "Authored '" + plan.name() + "' — "
                + plan.styleTheme().label() + " (radius " + plan.approximateRadius()
                + ", " + plan.buildings().size() + " buildings"
                + (plan.centralFeature() != null && !plan.centralFeature().isNone()
                        ? ", central " + centralKind : "")
                + "). Stored as your active village. Call materialize_village to place it.";

        StringBuilder b = new StringBuilder(384);
        b.append('{');
        b.append("\"ok\":true,");
        b.append("\"summary\":\"").append(esc(summary)).append("\",");
        b.append("\"name\":\"").append(esc(plan.name())).append("\",");
        b.append("\"style_label\":\"").append(esc(plan.styleTheme().label())).append("\",");
        b.append("\"anchor_position\":[").append(plan.anchorPosition()[0])
                .append(',').append(plan.anchorPosition()[1])
                .append(',').append(plan.anchorPosition()[2]).append("],");
        b.append("\"approximate_radius\":").append(plan.approximateRadius()).append(',');
        b.append("\"building_count\":").append(plan.buildings().size()).append(',');
        b.append("\"central_feature_kind\":\"").append(centralKind).append("\",");
        b.append("\"paths_kind\":\"")
                .append(plan.paths() == null ? "none" : plan.paths().kind().name().toLowerCase(java.util.Locale.ROOT))
                .append("\",");
        b.append("\"expires_at_ms\":").append(expiresAtMs);
        b.append('}');
        return b.toString();
    }

    @Nonnull
    private static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + esc(message) + "\"}";
    }

    @Nonnull
    private static String esc(@Nonnull String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n', '\r' -> out.append(' ');
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
