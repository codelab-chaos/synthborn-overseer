package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Author a {@link BuildingSpec} for the calling player and store it as their active spec
 * without placing any blocks (Story 4.5). The first M4 Creator-tier tool — it opens the
 * design loop that {@code revise_spec} (Story 4.7) and {@code materialize_building}
 * (Story 4.6) close.
 *
 * <h2>Parameter shape decision</h2>
 *
 * The sprint board originally framed parameters as
 * {@code {intent, style_request, max_footprint, max_height}}, with the spec generated
 * internally. We instead make this tool's parameter schema the full <b>BuildingSpec v1
 * JSON schema</b> and let the OUTER LLM emit a valid spec directly — single round-trip,
 * server-side schema enforcement via OpenAI's tool_choice mechanism. This matches the
 * sprint board's note "lean on tool_choice schema enforcement" and avoids a sub-LLM call.
 * The intent / style_request / caps that originally lived in tool params now live in the
 * tool's {@link #description()} as guidance.
 *
 * <h2>Pre-flight</h2>
 *
 * After deserialising the args, the tool runs {@link SpecCompiler#compile} at a fixed
 * dummy origin (0, 64, 0) to surface geometric errors before storing the spec. The actual
 * placement origin comes later, from {@code materialize_building}. Compile failures bubble
 * up as a structured error the LLM can read and retry.
 *
 * <h2>Storage</h2>
 *
 * On success, the spec is stored in {@link CurrentSpecStore} keyed by the calling player's
 * UUID. {@code revise_spec} and {@code materialize_building} read from the same store.
 * Entries TTL out after 30 minutes of inactivity.
 *
 * <h2>Result shape</h2>
 *
 * <pre>{@code
 * { "ok": true,
 *   "summary": "Authored 'tudor_garden_shed' (Tudor Garden Shed, 4×3×3 gabled, 38 blocks).",
 *   "name": "tudor_garden_shed",
 *   "style_label": "Tudor Garden Shed",
 *   "footprint": [4, 3],
 *   "height": 3,
 *   "block_count": 38,
 *   "openings": 3,
 *   "expires_at_ms": 1780012456789,
 *   "spec": { ...full BuildingSpec for the player to review... } }
 * }</pre>
 *
 * Errors surface as {@code {"ok": false, "error": "<JSON-Pointer-style path>: <reason>"}}.
 */
public final class ProposeBuildingTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ProposeBuildingTool.class.getName());

    public static final String NAME = "propose_building";

    private static final String SCHEMA_RESOURCE = "/synthoverseer/specs/building-spec.v1.json";
    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    /** Pre-flight origin used by SpecCompiler to validate geometry before storing. */
    private static final int PREFLIGHT_OX = 0;
    private static final int PREFLIGHT_OY = 64;
    private static final int PREFLIGHT_OZ = 0;

    private static final String DESCRIPTION =
            "Author a building DESIGN — not a placement. Emit a complete BuildingSpec matching "
                    + "the parameter schema: a structural intent the player will review before "
                    + "materialize_building places any blocks. v1 constraints: rectangular "
                    + "footprint up to 7×7, height up to 6, flat or gabled roof, ≤ 2 doors and "
                    + "≤ 4 windows. Pick block ids from list_block_roles (call that first if "
                    + "you don't have it loaded). The style.label + style.description capture "
                    + "your aesthetic interpretation (e.g. 'Late Victorian', 'Tudor Cottage', "
                    + "'Crude Outpost') so the catalog can riff on it later. The proposed spec "
                    + "becomes the player's active spec — they can then accept, revise, or "
                    + "cancel it. This tool DOES NOT place any blocks.";

    private final String schemaJson;
    private final CurrentSpecStore specStore;

    public ProposeBuildingTool(@Nonnull CurrentSpecStore specStore) {
        this.specStore = specStore;
        this.schemaJson = loadSchema();
    }

    @Nonnull
    private static String loadSchema() {
        try (InputStream in = ProposeBuildingTool.class.getResourceAsStream(SCHEMA_RESOURCE)) {
            if (in == null) {
                LOG.warning("[propose_building] schema not found at " + SCHEMA_RESOURCE
                        + " — falling back to minimal stub schema; tool will reject all inputs");
                return "{\"type\":\"object\"}";
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[propose_building] failed to load schema " + SCHEMA_RESOURCE, e);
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
            return error("no player context — propose_building requires an in-game caller");
        }

        // 1. Resolve player UUID (used as the store key).
        UUID playerUuid;
        try {
            playerUuid = resolvePlayerUuid(context, playerEntity);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[propose_building] world-hop for player uuid failed", t);
            return error("could not resolve player uuid: " + String.valueOf(t.getMessage()));
        }
        if (playerUuid == null) {
            return error("caller has no PlayerRef component");
        }

        // 2. Deserialise the spec from the LLM's args.
        BuildingSpec spec;
        try {
            spec = BuildingSpecJson.fromMap(args);
        } catch (IllegalArgumentException e) {
            return error(e.getMessage());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "[propose_building] unexpected deserialisation failure", e);
            return error("spec deserialisation failed: " + e.getMessage());
        }

        // 3. Pre-flight compile to catch geometric issues without touching the world.
        List<BlockPlacement> compiled;
        try {
            compiled = SpecCompiler.compile(spec, PREFLIGHT_OX, PREFLIGHT_OY, PREFLIGHT_OZ);
        } catch (IllegalArgumentException e) {
            return error(e.getMessage());
        }

        // 4. Store as the player's active spec.
        specStore.put(playerUuid, spec);
        long expiresAt = specStore.expiresAtMs(playerUuid);

        // 5. Echo a summary the LLM (and the player via chat) can read.
        return buildOkResponse(spec, compiled.size(), expiresAt);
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
    private static String buildOkResponse(@Nonnull BuildingSpec spec, int blockCount, long expiresAtMs) {
        String shape = spec.roof().shape().name().toLowerCase(java.util.Locale.ROOT);
        String summary = "Authored '" + spec.name() + "' ("
                + spec.style().label() + ", "
                + spec.footprint().length() + "×" + spec.footprint().width()
                + "×" + spec.height() + " " + shape + ", "
                + blockCount + " blocks). Stored as your active spec — call materialize_building "
                + "to place it, or revise_spec to iterate.";

        StringBuilder b = new StringBuilder(512);
        b.append('{');
        b.append("\"ok\":true,");
        b.append("\"summary\":\"").append(esc(summary)).append("\",");
        b.append("\"name\":\"").append(esc(spec.name())).append("\",");
        b.append("\"style_label\":\"").append(esc(spec.style().label())).append("\",");
        b.append("\"footprint\":[").append(spec.footprint().length())
                .append(',').append(spec.footprint().width()).append("],");
        b.append("\"height\":").append(spec.height()).append(',');
        b.append("\"block_count\":").append(blockCount).append(',');
        b.append("\"openings\":").append(spec.openings().size()).append(',');
        b.append("\"expires_at_ms\":").append(expiresAtMs).append(',');
        b.append("\"spec\":").append(BuildingSpecJson.toJson(spec));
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
