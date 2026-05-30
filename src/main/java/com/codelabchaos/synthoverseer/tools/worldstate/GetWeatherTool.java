package com.codelabchaos.synthoverseer.tools.worldstate;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.builtin.weather.resources.WeatherResource;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code get_weather} — read the world's weather state. Returns the global forced-weather
 * index ({@code -1} = none), the per-environment Int2IntMap (environment id → weather id),
 * and the per-tick update rate constant. Read-only and default-on.
 *
 * <p>Reads {@link WeatherResource} directly — the structured form gives the LLM more than
 * the {@code /weather get} slash text output (forced-vs-natural distinction, per-environment
 * breakdown the slash command doesn't surface). No slash-command dispatch.
 */
public final class GetWeatherTool implements Tool {

    public static final String NAME = "get_weather";

    private static final Logger LOG = Logger.getLogger(GetWeatherTool.class.getName());

    private static final String DESCRIPTION =
            "Read current weather state. Returns forced_weather_index (-1 = none forced), "
                    + "per_environment map (environment_id -> weather_index), and "
                    + "update_rate_seconds. Default-on read-only tool.";

    private static final String SCHEMA = "{\"type\":\"object\",\"properties\":{},\"required\":[]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        CompletableFuture<Snapshot> f = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                WeatherResource wr = context.store().getResource(WeatherResource.getResourceType());
                if (wr == null) { f.complete(null); return; }
                Snapshot s = new Snapshot();
                s.forcedIndex = wr.getForcedWeatherIndex();
                try {
                    s.environment = wr.getEnvironmentWeather();
                } catch (Throwable t) {
                    // The environment map may be lazily built; treat unavailability as empty.
                }
                f.complete(s);
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });

        Snapshot s;
        try {
            s = f.get(3, TimeUnit.SECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[get_weather] read failed", t);
            return WorldStateHelpers.error("weather read failed: " + t.getClass().getSimpleName());
        }
        if (s == null) return WorldStateHelpers.error("WeatherResource not present on this world");

        StringBuilder b = new StringBuilder(160);
        b.append("{\"ok\":true");
        b.append(",\"forced_weather_index\":").append(s.forcedIndex);
        b.append(",\"forced_active\":").append(s.forcedIndex >= 0);
        b.append(",\"update_rate_seconds\":").append(WeatherResource.WEATHER_UPDATE_RATE_S);
        b.append(",\"per_environment\":{");
        if (s.environment != null && !s.environment.isEmpty()) {
            boolean first = true;
            for (var entry : s.environment.int2IntEntrySet()) {
                if (!first) b.append(',');
                b.append('"').append(entry.getIntKey()).append("\":").append(entry.getIntValue());
                first = false;
            }
        }
        b.append("}}");
        return b.toString();
    }

    private static final class Snapshot {
        int forcedIndex;
        it.unimi.dsi.fastutil.ints.Int2IntMap environment;
    }
}
