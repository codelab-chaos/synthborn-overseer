package com.codelabchaos.synthoverseer.tools.worldstate;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.modules.time.TimeModule;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code get_time} — read the world's current time-of-day and date. Returns hour (0..23),
 * day-progress (0..1), a coarse phase label (morning/noon/sunset/etc.), moon phase, and the
 * absolute {@link LocalDateTime} the engine reports. Pairs with {@code set_time} for "skip
 * to morning" / "what time is it?" scenarios.
 *
 * <p>Read via {@link WorldTimeResource} (engine's structured API), <i>not</i> by dispatching
 * the {@code /time} slash command — direct resource read is one round trip and gives us the
 * day-progress field the slash command's text response doesn't expose.
 */
public final class GetTimeTool implements Tool {

    public static final String NAME = "get_time";

    private static final Logger LOG = Logger.getLogger(GetTimeTool.class.getName());

    private static final String DESCRIPTION =
            "Read the current in-game time. Returns hour (0-23), day_progress (0-1), phase "
                    + "(midnight/sunrise/morning/noon/afternoon/sunset/night), moon_phase, "
                    + "and absolute date-time. Default-on read-only tool.";

    private static final String SCHEMA = "{\"type\":\"object\",\"properties\":{},\"required\":[]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        ResourceType<EntityStore, WorldTimeResource> rt;
        try {
            rt = TimeModule.get().getWorldTimeResourceType();
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[get_time] TimeModule.get() failed", t);
            return WorldStateHelpers.error("TimeModule unavailable");
        }
        if (rt == null) return WorldStateHelpers.error("WorldTimeResource type not registered");

        CompletableFuture<Snapshot> f = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                WorldTimeResource wtr = context.store().getResource(rt);
                if (wtr == null) {
                    f.complete(null);
                    return;
                }
                Snapshot s = new Snapshot();
                s.hour = wtr.getCurrentHour();
                s.dayProgress = wtr.getDayProgress();
                s.moonPhase = wtr.getMoonPhase();
                s.dateTime = wtr.getGameDateTime();
                s.sunlightFactor = wtr.getSunlightFactor();
                f.complete(s);
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });

        Snapshot s;
        try {
            s = f.get(3, TimeUnit.SECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[get_time] world-thread read failed", t);
            return WorldStateHelpers.error("time read failed: " + t.getClass().getSimpleName());
        }
        if (s == null) return WorldStateHelpers.error("WorldTimeResource not present on this world");

        StringBuilder b = new StringBuilder(192);
        b.append("{\"ok\":true");
        b.append(",\"hour\":").append(s.hour);
        b.append(",\"day_progress\":").append(round3(s.dayProgress));
        b.append(",\"phase\":\"").append(WorldStateHelpers.dayPhase(s.dayProgress)).append('"');
        b.append(",\"moon_phase\":").append(s.moonPhase);
        b.append(",\"sunlight_factor\":").append(round3(s.sunlightFactor));
        if (s.dateTime != null) {
            b.append(",\"date_time\":\"").append(s.dateTime.toString()).append('"');
        }
        b.append('}');
        return b.toString();
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static final class Snapshot {
        int hour;
        double dayProgress;
        int moonPhase;
        double sunlightFactor;
        LocalDateTime dateTime;
    }
}
