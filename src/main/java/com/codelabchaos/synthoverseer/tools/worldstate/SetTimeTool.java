package com.codelabchaos.synthoverseer.tools.worldstate;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.modules.time.TimeModule;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code set_time} — skip the world clock to a target phase or specific hour. Three ways to
 * address: a named phase ({@code "morning"}, {@code "noon"}, {@code "sunset"}, etc.), an
 * integer hour 0..23, or a raw day-progress 0..1. Whichever is supplied wins; the others are
 * ignored.
 *
 * <p>Write tool. Enabled by default; disable with
 * {@code overseer.tool.set_time.enabled=false}. The actual mutation runs on the world thread
 * via {@link WorldTimeResource#setDayTime(double, com.hypixel.hytale.server.core.universe.world.World, com.hypixel.hytale.component.ComponentAccessor)}.
 */
public final class SetTimeTool implements Tool {

    public static final String NAME = "set_time";

    private static final Logger LOG = Logger.getLogger(SetTimeTool.class.getName());

    private static final String DESCRIPTION =
            "Set the world clock. Supply ONE of: phase ('midnight'|'sunrise'|'morning'|"
                    + "'noon'|'afternoon'|'sunset'|'evening'|'night'|'dawn'|'dusk'|'midday'), "
                    + "hour (integer 0-23), or day_progress (float 0.0-1.0). Write tool: "
                    + "enabled by default; disable with overseer.tool.set_time.enabled=false.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"phase\":{\"type\":\"string\",\"description\":\"named time-of-day\"},"
                    + "\"hour\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":23,\"description\":\"hour 0-23\"},"
                    + "\"day_progress\":{\"type\":\"number\",\"minimum\":0.0,\"maximum\":1.0,\"description\":\"0.0=midnight, 0.5=noon\"}"
                    + "},\"required\":[]}";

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
        double progress = resolveProgress(args);
        if (progress < 0.0) {
            return WorldStateHelpers.error(
                    "supply one of: phase (named time), hour (0-23), or day_progress (0.0-1.0)");
        }
        // Clamp to [0, 1) so 1.0 wraps to the start rather than overflowing.
        if (progress >= 1.0) progress = 0.999;
        double finalProgress = progress;

        ResourceType<EntityStore, WorldTimeResource> rt;
        try {
            rt = TimeModule.get().getWorldTimeResourceType();
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[set_time] TimeModule.get() failed", t);
            return WorldStateHelpers.error("TimeModule unavailable");
        }
        if (rt == null) return WorldStateHelpers.error("WorldTimeResource type not registered");

        CompletableFuture<Result> f = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                WorldTimeResource wtr = context.store().getResource(rt);
                if (wtr == null) {
                    f.complete(new Result(false, 0, 0, "WorldTimeResource not present"));
                    return;
                }
                wtr.setDayTime(finalProgress, context.world(), context.store());
                f.complete(new Result(true, wtr.getCurrentHour(), wtr.getDayProgress(), null));
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });

        Result r;
        try {
            r = f.get(3, TimeUnit.SECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[set_time] world-thread write failed", t);
            return WorldStateHelpers.error("time write failed: " + t.getClass().getSimpleName());
        }
        if (!r.ok) return WorldStateHelpers.error(r.error == null ? "unknown error" : r.error);

        StringBuilder b = new StringBuilder(160);
        b.append("{\"ok\":true");
        b.append(",\"set_to_day_progress\":").append(round3(finalProgress));
        b.append(",\"new_hour\":").append(r.newHour);
        b.append(",\"new_day_progress\":").append(round3(r.newProgress));
        b.append(",\"new_phase\":\"").append(WorldStateHelpers.dayPhase(r.newProgress)).append('"');
        b.append('}');
        return b.toString();
    }

    private static double resolveProgress(@Nonnull Map<String, Object> args) {
        Object phaseObj = args.get("phase");
        if (phaseObj instanceof String s && !s.isBlank()) {
            double p = WorldStateHelpers.phaseToDayProgress(s);
            if (p >= 0.0) return p;
        }
        Object hourObj = args.get("hour");
        if (hourObj instanceof Number n) {
            int hour = n.intValue();
            if (hour >= 0 && hour <= 23) return hour / 24.0;
        }
        Object progObj = args.get("day_progress");
        if (progObj instanceof Number n) {
            double d = n.doubleValue();
            if (d >= 0.0 && d <= 1.0) return d;
        }
        return -1.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private record Result(boolean ok, int newHour, double newProgress, String error) {}
}
