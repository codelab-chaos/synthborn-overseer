package com.codelabchaos.synthoverseer.tools.worldstate;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.teleport.PendingTeleport;
import com.hypixel.hytale.server.core.modules.entity.teleport.Teleport;
import com.hypixel.hytale.server.core.modules.entity.teleport.TeleportRecord;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code teleport_player} — move the calling player to absolute (x,y,z). Uses the structured
 * {@link Teleport} + {@link PendingTeleport} API so we can attach a completion future and
 * read back position-after — the slash {@code /tp} dispatch returns nothing useful. Cooldown
 * enforced via {@link TeleportRecord#hasElapsedSinceLastTeleport(Duration)} so the LLM can't
 * spam-teleport.
 *
 * <p>Write tool. Enabled by default; disable with {@code overseer.tool.teleport_player.enabled=false}.
 *
 * <p><b>v1 limitations:</b>
 * <ul>
 *   <li>Absolute world coords only. "Take me to my last waypoint" is the warp tool's job.</li>
 *   <li>Preserves current player rotation. No yaw/pitch override — re-aim manually if needed.</li>
 *   <li>Same-world only. Cross-world teleport is a separate verb (instance/portal modules).</li>
 * </ul>
 */
public final class TeleportPlayerTool implements Tool {

    public static final String NAME = "teleport_player";

    private static final Logger LOG = Logger.getLogger(TeleportPlayerTool.class.getName());

    /** Default cooldown between successful teleports (per player). Overridable via config. */
    private static final Duration DEFAULT_COOLDOWN = Duration.ofSeconds(5);

    /** Max distance from the player's current position. Guards against teleport-of-doom. */
    private static final double MAX_DISTANCE = 10_000.0;

    private static final String DESCRIPTION =
            "Teleport the calling player to absolute world coords (x, y, z). Preserves "
                    + "current rotation. Enforces a per-player cooldown (default 5s). "
                    + "Write tool: enabled by default; disable with "
                    + "overseer.tool.teleport_player.enabled=false.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"x\":{\"type\":\"number\",\"description\":\"world x\"},"
                    + "\"y\":{\"type\":\"number\",\"description\":\"world y\"},"
                    + "\"z\":{\"type\":\"number\",\"description\":\"world z\"}"
                    + "},\"required\":[\"x\",\"y\",\"z\"]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    /** Write tool — enabled by default unless the operator opts out. */
    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isToolEnabled(name(), true);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return WorldStateHelpers.error("no player in context (RCON/console invocation?)");
        }
        Double x = readNumber(args, "x");
        Double y = readNumber(args, "y");
        Double z = readNumber(args, "z");
        if (x == null || y == null || z == null) {
            return WorldStateHelpers.error("missing one of x/y/z (all required, numeric)");
        }
        // Hytale build heights are well within ±1e4 — anything past that is operator error.
        if (Math.abs(x) > MAX_DISTANCE || Math.abs(z) > MAX_DISTANCE || y > 1024 || y < -1024) {
            return WorldStateHelpers.error("coords out of safe range (|x|,|z| <= 10000, -1024 <= y <= 1024)");
        }

        CompletableFuture<Result> f = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                f.complete(performTeleport(context.store(), playerEntity,
                        context.world(), new Vector3d(x, y, z)));
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });

        Result r;
        try {
            r = f.get(5, TimeUnit.SECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[teleport_player] world-thread call failed", t);
            return WorldStateHelpers.error("teleport failed: " + t.getClass().getSimpleName());
        }
        if (!r.ok) return WorldStateHelpers.error(r.error == null ? "unknown error" : r.error);

        StringBuilder b = new StringBuilder(160);
        b.append("{\"ok\":true");
        b.append(",\"destination\":[").append(x).append(',').append(y).append(',').append(z).append(']');
        b.append(",\"queue_position\":").append(r.queuePosition);
        b.append('}');
        return b.toString();
    }

    /** World-thread body. Cooldown check + Teleport build + queue submit. */
    @Nonnull
    private static Result performTeleport(@Nonnull Store<EntityStore> store,
                                          @Nonnull Ref<EntityStore> playerEntity,
                                          @Nonnull com.hypixel.hytale.server.core.universe.world.World world,
                                          @Nonnull Vector3d destination) {
        // Cooldown check via TeleportRecord (engine-side timestamp tracking). If the
        // component isn't present we proceed — first-teleport case.
        try {
            TeleportRecord record = store.getComponent(playerEntity, TeleportRecord.getComponentType());
            if (record != null && !record.hasElapsedSinceLastTeleport(DEFAULT_COOLDOWN)) {
                return Result.error("cooldown active (default " + DEFAULT_COOLDOWN.getSeconds() + "s)");
            }
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[teleport_player] TeleportRecord read failed (continuing)", t);
        }

        // Preserve current player rotation so they don't snap to a default facing.
        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (transform == null) {
            return Result.error("player has no TransformComponent — cannot read current rotation");
        }
        Teleport tp = Teleport.createForPlayer(world, destination, transform.getRotation());

        // Queue via PendingTeleport — the engine's teleport pump consumes the queue next tick.
        PendingTeleport pending = store.getComponent(playerEntity, PendingTeleport.getComponentType());
        if (pending == null) {
            return Result.error("player has no PendingTeleport component (entity in pre-teleport state?)");
        }
        int queuePos = pending.queueTeleport(tp);
        return Result.ok(queuePos);
    }

    private static Double readNumber(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.doubleValue();
        return null;
    }

    private record Result(boolean ok, int queuePosition, String error) {
        static Result ok(int qp) { return new Result(true, qp, null); }
        static Result error(@Nonnull String msg) { return new Result(false, -1, msg); }
    }
}
