package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Iterate the calling player's active {@link BuildingSpec} by applying a typed patch
 * sequence (Story 4.7). The conversational mid-step between {@code propose_building} and
 * {@code materialize_building} — "make it taller, swap stone for wood, add a south window"
 * is one tool call with three patches.
 *
 * <h2>Atomic-on-failure</h2>
 *
 * The whole patch list either applies or doesn't. {@link SpecPatcher#apply} mutates a
 * working copy; only if every patch succeeds AND the resulting spec compiles geometrically
 * (origin {@code (0, 64, 0)} pre-flight) does this tool overwrite the {@link CurrentSpecStore}
 * entry. A bad patch leaves the prior spec intact so the LLM's next turn still has the
 * same starting point.
 *
 * <h2>Result shape</h2>
 *
 * <pre>{@code
 * { "ok": true,
 *   "summary": "Revised 'tudor_garden_shed': height 3→4, added 1 opening (window/south/2). 42 blocks.",
 *   "name": "tudor_garden_shed",
 *   "patches_applied": 2,
 *   "block_count": 42,
 *   "expires_at_ms": 1780012456789,
 *   "spec": { ...updated BuildingSpec... } }
 * }</pre>
 *
 * Errors return {@code {"ok": false, "error": "/patches/1/path: unsupported path '/foo'", "preserved": true}}.
 * The {@code preserved: true} signals the prior spec is still the active one — the LLM
 * doesn't need to recover it.
 */
public final class ReviseSpecTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ReviseSpecTool.class.getName());

    public static final String NAME = "revise_spec";

    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    /** Pre-flight origin used by SpecCompiler to validate geometry. */
    private static final int PREFLIGHT_OX = 0;
    private static final int PREFLIGHT_OY = 64;
    private static final int PREFLIGHT_OZ = 0;

    private static final String DESCRIPTION =
            "Iterate the calling player's active BuildingSpec by applying a sequence of "
                    + "typed patches. Use this for follow-up requests like 'make it taller', "
                    + "'swap stone for wood', 'add a south window'. The whole patch list is "
                    + "atomic — if any patch fails or the result fails geometric validation, "
                    + "the original spec is preserved unchanged. Requires an active spec "
                    + "(call propose_building first). Supported ops: "
                    + "set (path + value), add_opening, remove_opening, swap_block_role.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"patches\":{"
                    + "\"type\":\"array\","
                    + "\"minItems\":1,"
                    + "\"maxItems\":10,"
                    + "\"description\":\"Ordered list of patches to apply to the active spec. "
                    + "Each patch is an object with an 'op' field. v1 ops: "
                    + "set ({op:set,path:/height,value:4} — paths: /height, /footprint/length, "
                    + "/footprint/width, /walls/primary, /walls/accent, /floor, /roof/shape, "
                    + "/roof/block, /roof/pitch_blocks, /style/label, /style/description); "
                    + "add_opening ({op:add_opening,type:door|window,wall:north|south|east|west,"
                    + "offset:int,size:int(optional, default 1),y_from_floor:int(optional, "
                    + "default 0),block:string}); "
                    + "remove_opening ({op:remove_opening,wall:string,offset:int} — drops the "
                    + "first matching opening); "
                    + "swap_block_role ({op:swap_block_role,role:walls.primary|walls.accent|"
                    + "floor|roof.block,to:string}).\","
                    + "\"items\":{\"type\":\"object\"}"
                    + "}"
                    + "},"
                    + "\"required\":[\"patches\"]}";

    private final CurrentSpecStore specStore;

    public ReviseSpecTool(@Nonnull CurrentSpecStore specStore) {
        this.specStore = specStore;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return error("no player context — revise_spec requires an in-game caller", false);
        }

        // 1. Pull the patches up front so a bad shape fails before we touch the world.
        List<Map<String, Object>> patches;
        try {
            patches = extractPatches(args);
        } catch (IllegalArgumentException e) {
            return error(e.getMessage(), true);
        }

        // 2. Resolve the player UUID via a short world-thread hop. CurrentSpecStore is keyed
        //    by UUID; PlayerRef lives in the entity store and must be read on the world thread.
        UUID playerUuid;
        try {
            playerUuid = resolvePlayerUuid(context, playerEntity);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[revise_spec] world-hop for player uuid failed", t);
            return error("could not resolve player uuid: " + String.valueOf(t.getMessage()), true);
        }
        if (playerUuid == null) {
            return error("caller has no PlayerRef component", true);
        }

        // 3. Look up the active spec.
        BuildingSpec current = specStore.get(playerUuid);
        if (current == null) {
            return error("no active spec for player — call propose_building first "
                    + "(or the 30-minute TTL expired)", false);
        }

        // 4. Apply patches against a working copy. SpecPatcher throws on the first failure
        //    with a JSON-Pointer-style path; we leave the store untouched so the player still
        //    has the prior spec.
        BuildingSpec revised;
        try {
            revised = SpecPatcher.apply(current, patches);
        } catch (IllegalArgumentException e) {
            return error(e.getMessage(), true);
        }

        // 5. Pre-flight geometry. The patcher only checks structural shape (enums, types);
        //    a height that exceeds 6 or an opening that no longer fits the resized footprint
        //    surfaces here.
        int blockCount;
        try {
            blockCount = SpecCompiler.compile(revised,
                    PREFLIGHT_OX, PREFLIGHT_OY, PREFLIGHT_OZ).size();
        } catch (IllegalArgumentException e) {
            return error(e.getMessage(), true);
        }

        // 6. Commit. Use put (not get) so the TTL resets on revise — conversation activity
        //    keeps the spec alive.
        specStore.put(playerUuid, revised);
        long expiresAt = specStore.expiresAtMs(playerUuid);

        return buildOkResponse(current, revised, patches.size(), blockCount, expiresAt);
    }

    @Nonnull
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> extractPatches(@Nonnull Map<String, Object> args) {
        Object node = args.get("patches");
        if (!(node instanceof List<?> raw)) {
            throw new IllegalArgumentException("/patches: required array of patch objects");
        }
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("/patches: at least one patch required");
        }
        List<Map<String, Object>> out = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Object item = raw.get(i);
            if (!(item instanceof Map<?, ?> obj)) {
                throw new IllegalArgumentException("/patches/" + i
                        + ": expected object, got " + (item == null ? "null" : item.getClass().getSimpleName()));
            }
            out.add((Map<String, Object>) obj);
        }
        return out;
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
    private static String buildOkResponse(@Nonnull BuildingSpec before,
                                          @Nonnull BuildingSpec after,
                                          int patchesApplied, int blockCount, long expiresAtMs) {
        StringBuilder summaryParts = new StringBuilder();
        if (before.height() != after.height()) {
            summaryParts.append("height ").append(before.height()).append("→")
                    .append(after.height()).append("; ");
        }
        if (before.footprint().length() != after.footprint().length()
                || before.footprint().width() != after.footprint().width()) {
            summaryParts.append("footprint ")
                    .append(before.footprint().length()).append("×").append(before.footprint().width())
                    .append("→")
                    .append(after.footprint().length()).append("×").append(after.footprint().width())
                    .append("; ");
        }
        if (after.openings().size() != before.openings().size()) {
            int delta = after.openings().size() - before.openings().size();
            summaryParts.append(delta > 0 ? "added " : "removed ")
                    .append(Math.abs(delta)).append(" opening")
                    .append(Math.abs(delta) == 1 ? "" : "s").append("; ");
        }
        if (!before.walls().primary().equals(after.walls().primary())) {
            summaryParts.append("walls.primary ")
                    .append(before.walls().primary()).append("→")
                    .append(after.walls().primary()).append("; ");
        }
        if (summaryParts.length() == 0) summaryParts.append("spec re-validated; ");
        // Strip trailing "; ".
        if (summaryParts.length() >= 2) summaryParts.setLength(summaryParts.length() - 2);

        String summary = "Revised '" + after.name() + "': " + summaryParts + ". "
                + blockCount + " blocks. Call materialize_building to place it.";

        StringBuilder b = new StringBuilder(384);
        b.append('{');
        b.append("\"ok\":true,");
        b.append("\"summary\":\"").append(esc(summary)).append("\",");
        b.append("\"name\":\"").append(esc(after.name())).append("\",");
        b.append("\"patches_applied\":").append(patchesApplied).append(',');
        b.append("\"block_count\":").append(blockCount).append(',');
        b.append("\"expires_at_ms\":").append(expiresAtMs).append(',');
        b.append("\"spec\":").append(BuildingSpecJson.toJson(after));
        b.append('}');
        return b.toString();
    }

    /**
     * Build an {@code ok:false} envelope. {@code preserved} signals whether the prior spec
     * is still the active one — true when we rejected before mutating the store, false when
     * the failure was "no active spec to begin with."
     */
    @Nonnull
    private static String error(@Nonnull String message, boolean preserved) {
        return "{\"ok\":false,\"error\":\"" + esc(message)
                + "\",\"preserved\":" + preserved + "}";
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
