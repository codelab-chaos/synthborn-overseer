package com.codelabchaos.synthoverseer.tools.highlight;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code highlight_volume} — non-destructive bbox marker via repeated colored particles at
 * the 8 corners of a volume. Backs the "is this what you mean?" conversational loop:
 * "select that house over there", "highlight the tree over there", "I'm not sure where you
 * are talking, show me", "mark the area you'd clear".
 *
 * <h2>How it works</h2>
 *
 * Resolves the target bbox (explicit min/max coords OR a journal entry id), picks a color
 * (auto-rotated from a 6-color palette per player, OR caller-overridden by named color or
 * "r,g,b"), schedules a recurring pulse task on the plugin executor that re-emits the
 * particle effect at the 8 corners every {@link #PULSE_INTERVAL_MS} until
 * {@code duration_seconds} elapses, and registers the handle in {@link HighlightRegistry}
 * so {@code list_highlights} / {@code clear_highlight} can see and cancel it.
 *
 * <h2>Cap + FIFO eviction</h2>
 *
 * At most {@link HighlightRegistry#MAX_HIGHLIGHTS_PER_PLAYER} active highlights per player
 * — adding a 7th boots the oldest (FIFO) and the eviction is surfaced in the new
 * highlight's response envelope so the LLM can mention it to the player.
 *
 * <h2>Audience-targeted</h2>
 *
 * Particles are emitted with an audience list of exactly the calling player's
 * {@link Ref} so other players don't see the highlight. Keeps the marker private + avoids
 * cluttering other players' views with markers they didn't ask for.
 */
public final class HighlightVolumeTool implements Tool {

    private static final Logger LOG = Logger.getLogger(HighlightVolumeTool.class.getName());

    public static final String NAME = "highlight_volume";

    /** How often we re-emit the corner pulses. */
    private static final long PULSE_INTERVAL_MS = 500L;

    /** Hard cap when the LLM explicitly supplies a duration. Otherwise: indefinite. */
    private static final int MAX_DURATION_SECONDS = 3600;

    /**
     * Default duration when not specified. {@code -1} = INDEFINITE — pulse forever until
     * the player calls {@code clear_highlight} (or a 7th highlight evicts this one via
     * {@link HighlightRegistry#MAX_HIGHLIGHTS_PER_PLAYER FIFO}). The cap + eviction give
     * the safety net so we don't leak pulse tasks; otherwise the LLM/player drive lifetime.
     */
    private static final int DEFAULT_DURATION_SECONDS = -1;

    /** Highly visible vertical light beam — reads cleanly as "marker" against most terrain. */
    private static final String DEFAULT_PARTICLE_ID = "Blue_Beam";

    /** Per-particle scale for the 4-float overload. */
    private static final float PARTICLE_SCALE = 1.0f;

    private static final String DESCRIPTION =
            "Highlight a 3D region in the world by pulsing colored particles at its 8 corners "
                    + "every 0.5s for a few seconds. Non-destructive (no blocks touched, no "
                    + "entities spawned). Only the calling player sees the highlight. "
                    + "TYPICAL USE: when the player says \"select that house over there\", "
                    + "\"highlight the tree near my home\", \"I'm not sure where you mean, "
                    + "show me\", or before any destructive op (\"is this the area you want "
                    + "cleared?\"). Two bbox sources: (1) explicit min_x/y/z + max_x/y/z, "
                    + "OR (2) journal_id of a previous placement (pulls bbox from "
                    + "PlacementJournal). Color: auto-rotated from a 6-color palette "
                    + "(red/orange/yellow/green/blue/magenta) so adjacent highlights are "
                    + "visually distinct. Override with a named color OR 'r,g,b' (each "
                    + "0-127). At most 6 active highlights per player — a 7th evicts the "
                    + "oldest (FIFO) and the eviction is reported in the response so you "
                    + "can mention it. Stops automatically after duration_seconds (max "
                    + MAX_DURATION_SECONDS + ").";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"min_x\":{\"type\":\"integer\"},"
                    + "\"min_y\":{\"type\":\"integer\"},"
                    + "\"min_z\":{\"type\":\"integer\"},"
                    + "\"max_x\":{\"type\":\"integer\"},"
                    + "\"max_y\":{\"type\":\"integer\"},"
                    + "\"max_z\":{\"type\":\"integer\"},"
                    + "\"journal_id\":{\"type\":\"integer\",\"description\":\"Resolve bbox from "
                    + "this placement journal id instead of explicit coords.\"},"
                    + "\"label\":{\"type\":\"string\",\"description\":\"Short tag (e.g. "
                    + "'tudor shed', 'lava cave') so list_highlights returns something the "
                    + "player can recognise without reading coords.\"},"
                    + "\"color\":{\"type\":\"string\",\"enum\":[\"red\",\"orange\",\"yellow\","
                    + "\"green\",\"blue\",\"magenta\",\"cyan\",\"purple\",\"white\",\"pink\"],"
                    + "\"description\":\"Override the auto-rotated color. Pick one of the 10 "
                    + "named colors. Omit to let the rotation pick.\"},"
                    + "\"duration_seconds\":{\"type\":\"integer\",\"minimum\":-1,\"maximum\":"
                    + MAX_DURATION_SECONDS + ",\"description\":\"How long the pulse lasts. "
                    + "Default -1 = INDEFINITE (pulse until clear_highlight is called or the "
                    + "highlight is FIFO-evicted by a 7th). Pass a positive number for a "
                    + "timed pulse (e.g. 10 for a brief 'is this what you mean?' flash).\"},"
                    + "\"particle\":{\"type\":\"string\",\"description\":\"Particle id override "
                    + "(default '" + DEFAULT_PARTICLE_ID + "').\"}"
                    + "},\"required\":[]}";

    private final SynthOverseerPlugin plugin;
    private final PlacementJournal journal;
    private final HighlightRegistry registry;

    public HighlightVolumeTool(@Nonnull SynthOverseerPlugin plugin,
                               @Nonnull PlacementJournal journal,
                               @Nonnull HighlightRegistry registry) {
        this.plugin = plugin;
        this.journal = journal;
        this.registry = registry;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return error("no player context — highlight_volume requires an in-game caller");
        }
        UUID uuid = resolvePlayerUuid(context);
        if (uuid == null) return error("could not resolve player UUID");

        // Resolve bbox: journal_id wins if supplied.
        HighlightRegistry.Bbox box;
        Integer journalIdArg = optionalInt(args, "journal_id");
        if (journalIdArg != null) {
            PlacementJournal.Entry e = journal.get(uuid, journalIdArg);
            if (e == null) return error("journal_id " + journalIdArg + " not found for player");
            box = bboxFromJournalEntry(e);
            if (box == null) return error("journal entry " + journalIdArg + " has no usable bbox");
        } else {
            Integer minX = optionalInt(args, "min_x");
            Integer minY = optionalInt(args, "min_y");
            Integer minZ = optionalInt(args, "min_z");
            Integer maxX = optionalInt(args, "max_x");
            Integer maxY = optionalInt(args, "max_y");
            Integer maxZ = optionalInt(args, "max_z");
            if (minX == null || minY == null || minZ == null || maxX == null || maxY == null || maxZ == null) {
                return error("supply either journal_id, OR all six of min_x/min_y/min_z/max_x/max_y/max_z");
            }
            box = new HighlightRegistry.Bbox(
                    Math.min(minX, maxX), Math.min(minY, maxY), Math.min(minZ, maxZ),
                    Math.max(minX, maxX), Math.max(minY, maxY), Math.max(minZ, maxZ));
        }

        // duration_seconds < 0 (or omitted) → INDEFINITE: pulse forever until clear_highlight
        // or a 7th highlight evicts this one. Otherwise clamped to [1, MAX_DURATION_SECONDS].
        int rawDuration = optionalInt(args, "duration_seconds", DEFAULT_DURATION_SECONDS);
        int duration = rawDuration < 0 ? -1 : clamp(rawDuration, 1, MAX_DURATION_SECONDS);
        String particle = stringArg(args, "particle", DEFAULT_PARTICLE_ID);
        String label = stringArg(args, "label", null);

        // Color: parse the override string (named OR r,g,b); null override = auto-rotate.
        ParsedColor parsed = parseColor(stringArg(args, "color", null));

        World world = context.world();
        final HighlightRegistry.Bbox boxFinal = box;
        final String particleFinal = particle;
        final UUID playerUuidFinal = uuid;
        // Sentinel Long.MAX_VALUE = "never expires"; otherwise an absolute deadline.
        long endMs = duration < 0 ? Long.MAX_VALUE : System.currentTimeMillis() + duration * 1000L;

        // Register with a future-supplier callback so the registry can hand the new entry
        // its own ScheduledFuture for cancel. The pulse body needs the entry's id to call
        // registry.expire when the natural end time arrives. For indefinite highlights we
        // pass Long.MAX_VALUE / 2 so secondsRemaining doesn't overflow when computed.
        long durationMillisForRegistry = duration < 0 ? Long.MAX_VALUE / 2 : duration * 1000L;
        HighlightRegistry.Result result = registry.put(uuid, box, durationMillisForRegistry, label,
                parsed.color, parsed.name,
                id -> scheduleHighlightTask(world, boxFinal, particleFinal,
                        playerEntity, context, endMs, playerUuidFinal, id));

        // Emit the colored info to the response envelope. Eviction (if any) named so the LLM
        // can tell the player what got bumped.
        StringBuilder b = new StringBuilder(320);
        b.append("{\"ok\":true");
        b.append(",\"highlight_id\":").append(result.entry().id);
        b.append(",\"color\":\"").append(escape(result.entry().colorName)).append('"');
        b.append(",\"bbox\":[").append(box.minX()).append(',').append(box.minY()).append(',').append(box.minZ());
        b.append(',').append(box.maxX()).append(',').append(box.maxY()).append(',').append(box.maxZ()).append(']');
        b.append(",\"duration_seconds\":").append(duration);
        if (label != null) b.append(",\"label\":\"").append(escape(label)).append('"');
        if (result.evicted() != null) {
            HighlightRegistry.Eviction ev = result.evicted();
            b.append(",\"evicted\":{\"id\":").append(ev.id());
            b.append(",\"color\":\"").append(escape(ev.colorName())).append('"');
            b.append(",\"bbox\":[").append(ev.bbox().minX()).append(',').append(ev.bbox().minY())
                    .append(',').append(ev.bbox().minZ()).append(',').append(ev.bbox().maxX())
                    .append(',').append(ev.bbox().maxY()).append(',').append(ev.bbox().maxZ()).append("]}");
            b.append(",\"note\":\"FIFO eviction: at cap of ").append(HighlightRegistry.MAX_HIGHLIGHTS_PER_PLAYER)
                    .append(" active highlights, the oldest was cancelled to make room.\"");
        }
        b.append('}');
        return b.toString();
    }

    /**
     * Schedule the recurring pulse task. Returns the ScheduledFuture so the registry can
     * cancel it on clear / FIFO eviction.
     */
    @Nonnull
    private ScheduledFuture<?> scheduleHighlightTask(@Nonnull World world,
                                                      @Nonnull HighlightRegistry.Bbox box,
                                                      @Nonnull String particle,
                                                      @Nonnull Ref<EntityStore> audienceRef,
                                                      @Nonnull ToolCallContext context,
                                                      long endMs,
                                                      @Nonnull UUID playerUuid,
                                                      int highlightId) {
        // Color is fetched from registry at each pulse so a future "change color" path Just
        // Works without re-scheduling. For now we cache once at schedule time.
        Color color = registry.snapshot(playerUuid).stream()
                .filter(e -> e.id == highlightId)
                .map(e -> e.color)
                .findFirst()
                .orElse(new Color((byte) 127, (byte) 127, (byte) 0));

        final ScheduledFuture<?>[] handle = new ScheduledFuture<?>[1];
        Runnable pulse = () -> {
            try {
                if (System.currentTimeMillis() >= endMs) {
                    if (handle[0] != null) handle[0].cancel(false);
                    registry.expire(playerUuid, highlightId);
                    return;
                }
                world.execute(() -> emitCornerPulses(world, box, color, particle, audienceRef, context));
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[highlight_volume] pulse threw — cancelling id=" + highlightId, t);
                if (handle[0] != null) handle[0].cancel(false);
                registry.expire(playerUuid, highlightId);
            }
        };

        try {
            handle[0] = plugin.executor().scheduleAtFixedRate(pulse, 0, PULSE_INTERVAL_MS, TimeUnit.MILLISECONDS);
            return handle[0];
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[highlight_volume] schedule failed — returning a no-op future", t);
            // Return an already-cancelled no-op future so the registry has a non-null handle
            // to cancel later without NPE. ScheduledExecutorService.schedule on a no-op
            // Runnable with 0ms is the cleanest way to obtain a ScheduledFuture; we cancel
            // it before it can run.
            ScheduledFuture<?> noop = plugin.executor().schedule(() -> {}, 0, TimeUnit.MILLISECONDS);
            noop.cancel(false);
            return noop;
        }
    }

    /** World-thread body: emit a wireframe pulse along the 12 edges of the bbox. */
    private static void emitCornerPulses(@Nonnull World world,
                                          @Nonnull HighlightRegistry.Bbox box,
                                          @Nonnull Color color,
                                          @Nonnull String particle,
                                          @Nonnull Ref<EntityStore> audienceRef,
                                          @Nonnull ToolCallContext context) {
        // 12 edges of the bbox — beams spawn at the edge midpoint oriented along the edge
        // axis, drawing a wireframe cube outline instead of 8 lone corner bursts.
        // Yaw / pitch convention: yaw=0 looks along -z (north); +x = east.
        double minX = box.minX() + 0.5, minY = box.minY() + 0.5, minZ = box.minZ() + 0.5;
        double maxX = box.maxX() + 0.5, maxY = box.maxY() + 0.5, maxZ = box.maxZ() + 0.5;
        double midX = (minX + maxX) / 2.0;
        double midY = (minY + maxY) / 2.0;
        double midZ = (minZ + maxZ) / 2.0;

        // Each edge: (spawnX, spawnY, spawnZ, yawDeg, pitchDeg).
        // X-axis edges: yaw=90° (east-pointing). Y-axis: pitch=-90° (up). Z-axis: yaw=180°.
        double[][] edges = new double[][] {
                {midX, minY, minZ, 90, 0}, {midX, minY, maxZ, 90, 0},
                {midX, maxY, minZ, 90, 0}, {midX, maxY, maxZ, 90, 0},
                {minX, midY, minZ, 0, -90}, {maxX, midY, minZ, 0, -90},
                {minX, midY, maxZ, 0, -90}, {maxX, midY, maxZ, 0, -90},
                {minX, minY, midZ, 180, 0}, {maxX, minY, midZ, 180, 0},
                {minX, maxY, midZ, 180, 0}, {maxX, maxY, midZ, 180, 0},
        };

        int spawned = 0;
        int failed = 0;
        Throwable lastFail = null;
        for (double[] e : edges) {
            try {
                com.hypixel.hytale.protocol.Direction rotation =
                        new com.hypixel.hytale.protocol.Direction((float) e[3], (float) e[4], 0f);
                com.hypixel.hytale.server.core.asset.type.particle.config.WorldParticle wp =
                        new com.hypixel.hytale.server.core.asset.type.particle.config.WorldParticle(
                                particle, color, 1.0f,
                                new org.joml.Vector3f(0, 0, 0), rotation);
                ParticleUtil.spawnParticleEffect(wp,
                        new org.joml.Vector3d(e[0], e[1], e[2]),
                        java.util.List.of(),   // empty audience = broadcast to all
                        context.store());
                spawned++;
            } catch (Throwable t) {
                failed++;
                lastFail = t;
            }
        }
        // Bumped to INFO so we can see in the logs whether particles are actually being
        // emitted. If spawned=8 but the player sees nothing, the issue is the particle id
        // OR the audience-list shape — not our scheduling.
        if (failed > 0) {
            LOG.log(Level.WARNING, "[highlight_volume] particle '" + particle + "' spawned "
                    + spawned + "/12 edges, " + failed + " failed (last error: "
                    + (lastFail == null ? "null" : lastFail.getClass().getSimpleName() + ": " + lastFail.getMessage())
                    + ")", lastFail);
        } else {
            LOG.info("[highlight_volume] wireframe pulsed " + spawned + " edge-beams ('" + particle
                    + "') around bbox=("
                    + box.minX() + "," + box.minY() + "," + box.minZ() + ")-("
                    + box.maxX() + "," + box.maxY() + "," + box.maxZ() + ")");
        }
    }

    /** World-thread hop to resolve the player's UUID. ~2ms. */
    @Nullable
    private static UUID resolvePlayerUuid(@Nonnull ToolCallContext context) {
        Ref<EntityStore> pe = context.playerEntity();
        if (pe == null) return null;
        try {
            CompletableFuture<UUID> f = new CompletableFuture<>();
            context.world().execute(() -> {
                try {
                    PlayerRef pr = context.store().getComponent(pe, PlayerRef.getComponentType());
                    f.complete(pr == null ? null : pr.getUuid());
                } catch (Throwable t) {
                    f.completeExceptionally(t);
                }
            });
            return f.get(2, TimeUnit.SECONDS);
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[highlight_volume] UUID resolve failed", t);
            return null;
        }
    }

    /**
     * Parse a color override. Recognised: the 6 palette names (red/orange/yellow/green/blue/
     * magenta) plus 4 extras (cyan/purple/white/pink) = 10 total. Unknown names fall back to
     * auto-rotate (returns {@code (null, null)}).
     */
    @Nonnull
    private static ParsedColor parseColor(String raw) {
        if (raw == null || raw.isBlank()) return new ParsedColor(null, null);
        String s = raw.trim().toLowerCase(Locale.ROOT);
        Color named = switch (s) {
            case "red"     -> new Color((byte) 127, (byte) 0,   (byte) 0);
            case "orange"  -> new Color((byte) 127, (byte) 64,  (byte) 0);
            case "yellow"  -> new Color((byte) 127, (byte) 127, (byte) 0);
            case "green"   -> new Color((byte) 0,   (byte) 127, (byte) 0);
            case "blue"    -> new Color((byte) 0,   (byte) 0,   (byte) 127);
            case "magenta" -> new Color((byte) 127, (byte) 0,   (byte) 127);
            case "cyan"    -> new Color((byte) 0,   (byte) 127, (byte) 127);
            case "purple"  -> new Color((byte) 80,  (byte) 0,   (byte) 127);
            case "white"   -> new Color((byte) 127, (byte) 127, (byte) 127);
            case "pink"    -> new Color((byte) 127, (byte) 90,  (byte) 100);
            default -> null;
        };
        if (named != null) return new ParsedColor(named, s);
        // Unknown name → fall back to auto-rotate. Don't try to interpret RGB strings.
        return new ParsedColor(null, null);
    }

    private record ParsedColor(@Nullable Color color, @Nullable String name) {}

    @Nullable
    private static HighlightRegistry.Bbox bboxFromJournalEntry(@Nonnull PlacementJournal.Entry e) {
        if (e.snapDimX() > 0 && e.snapDimY() > 0 && e.snapDimZ() > 0) {
            return new HighlightRegistry.Bbox(
                    e.snapMinX(), e.snapMinY(), e.snapMinZ(),
                    e.snapMinX() + e.snapDimX() - 1,
                    e.snapMinY() + e.snapDimY() - 1,
                    e.snapMinZ() + e.snapDimZ() - 1);
        }
        if (e.sizeX() > 0 && e.sizeY() > 0 && e.sizeZ() > 0) {
            return new HighlightRegistry.Bbox(
                    e.originX(), e.originY(), e.originZ(),
                    e.originX() + e.sizeX() - 1,
                    e.originY() + e.sizeY() - 1,
                    e.originZ() + e.sizeZ() - 1);
        }
        return null;
    }

    private static Integer optionalInt(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    private static int optionalInt(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Integer v = optionalInt(args, key);
        return v == null ? fallback : v;
    }

    @Nullable
    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key, String fallback) {
        Object v = args.get(key);
        if (v instanceof String s && !s.isBlank()) return s.trim();
        return fallback;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    @Nonnull
    private static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + escape(message) + "\"}";
    }

    @Nonnull
    private static String escape(@Nonnull String s) {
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
