package com.codelabchaos.synthoverseer.scene;

import com.codelabchaos.lua.LuaSandbox;
import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Managed {@code on_tick(event)} runner for saved Overseer Lua scripts.
 *
 * <p>This is intentionally not a free-running Lua loop. Each tick is a fresh bounded sandbox run
 * that loads the saved script, verifies it defined {@code on_tick}, and calls it once with event
 * metadata. A slow callback skips overlapping ticks; an error stops the subscription.
 */
public final class ScriptTickScheduler {

    private static final Logger LOG = Logger.getLogger(ScriptTickScheduler.class.getName());

    private static final long MS_PER_TICK = 50L;
    private static final int MIN_INTERVAL_TICKS = 1;
    private static final int MAX_INTERVAL_TICKS = 1_200;
    private static final int DEFAULT_INTERVAL_TICKS = 20;
    private static final int DEFAULT_MAX_TICKS = 200;
    private static final int MAX_TICKS = 20_000;
    private static final long MAX_CALLBACK_MS = 750L;
    private static final long MAX_CALLBACK_INSTRUCTIONS = 500_000L;
    private static final int MAX_OUTPUT_LINES = 20;

    private final PlacementJournal journal;
    private final ScheduledExecutorService executor;
    private final Map<String, Subscription> active = new ConcurrentHashMap<>();
    private final AtomicInteger sequence = new AtomicInteger();

    public ScriptTickScheduler(@Nonnull PlacementJournal journal) {
        this.journal = journal;
        this.executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "Overseer-TickScripts");
            t.setDaemon(true);
            return t;
        });
    }

    @Nonnull
    public Snapshot start(@Nonnull ToolCallContext context,
                          @Nonnull OverseerScript script,
                          @Nonnull Map<String, Object> params,
                          int intervalTicks,
                          int maxTicks) {
        int interval = clamp(intervalTicks <= 0 ? DEFAULT_INTERVAL_TICKS : intervalTicks,
                MIN_INTERVAL_TICKS, MAX_INTERVAL_TICKS);
        int lifetime = clamp(maxTicks <= 0 ? DEFAULT_MAX_TICKS : maxTicks, 1, MAX_TICKS);
        String id = script.name().replaceAll("[^a-zA-Z0-9._-]", "_")
                + "-" + Integer.toString(sequence.incrementAndGet(), 36) + "-"
                + UUID.randomUUID().toString().substring(0, 8);

        Map<String, Object> resolved = new LinkedHashMap<>();
        for (OverseerScript.Param p : script.params()) {
            resolved.put(p.name(), p.defaultValue());
        }
        resolved.putAll(params);

        Subscription sub = new Subscription(id, context, script.name(), script.luaSource(),
                resolved, interval, lifetime);
        active.put(id, sub);
        ScheduledFuture<?> future = executor.scheduleAtFixedRate(
                () -> runOnce(sub), interval * MS_PER_TICK, interval * MS_PER_TICK, TimeUnit.MILLISECONDS);
        sub.future = future;
        LOG.info("[scene-tick] start id=" + id + " script=" + script.name()
                + " interval_ticks=" + interval + " max_ticks=" + lifetime);
        return sub.snapshot();
    }

    @Nullable
    public Snapshot stop(@Nonnull String id) {
        Subscription sub = active.remove(id);
        if (sub == null) return null;
        sub.stop("stopped");
        return sub.snapshot();
    }

    public int stopAll() {
        List<String> ids = new ArrayList<>(active.keySet());
        int n = 0;
        for (String id : ids) {
            if (stop(id) != null) n++;
        }
        return n;
    }

    @Nonnull
    public List<Snapshot> list() {
        List<Snapshot> out = new ArrayList<>();
        for (Subscription sub : active.values()) {
            out.add(sub.snapshot());
        }
        out.sort(java.util.Comparator.comparing(Snapshot::id));
        return out;
    }

    public void shutdown() {
        stopAll();
        executor.shutdownNow();
    }

    private void runOnce(@Nonnull Subscription sub) {
        if (!active.containsKey(sub.id)) return;
        if (!sub.running.compareAndSet(false, true)) {
            sub.skipped.incrementAndGet();
            return;
        }
        try {
            int callback = sub.callbacks.incrementAndGet();
            long now = System.currentTimeMillis();
            long delta = sub.lastRunAtMillis == 0L ? 0L : now - sub.lastRunAtMillis;
            sub.lastRunAtMillis = now;
            int tick = callback * sub.intervalTicks;

            Map<String, Object> callParams = new LinkedHashMap<>(sub.params);
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("subscription_id", sub.id);
            event.put("script", sub.scriptName);
            event.put("tick", tick);
            event.put("callback", callback);
            event.put("elapsed_ms", now - sub.startedAtMillis);
            event.put("delta_ms", delta);
            event.put("interval_ticks", sub.intervalTicks);
            event.put("max_ticks", sub.maxTicks);
            callParams.put("event", event);
            callParams.put("tick", tick);
            callParams.put("elapsed_ms", now - sub.startedAtMillis);
            callParams.put("delta_ms", delta);
            callParams.put("interval_ticks", sub.intervalTicks);

            List<String> output = java.util.Collections.synchronizedList(new ArrayList<>());
            LuaSandbox engine = new LuaSandbox(new HytaleLuaHost(sub.context, journal, line -> {
                if (output.size() < MAX_OUTPUT_LINES) {
                    output.add(line);
                }
            }));
            AtomicBoolean cancelled = new AtomicBoolean(false);
            LuaSandbox.RunResult result = engine.run(sub.scriptName + ":tick",
                    tickWrapper(sub.source), callParams, cancelled,
                    MAX_CALLBACK_MS, MAX_CALLBACK_INSTRUCTIONS);
            sub.lastMessage = result.message();
            sub.lastOutput = new ArrayList<>(output);
            if (!result.ok()) {
                active.remove(sub.id);
                sub.stop("error: " + result.message());
                LOG.warning("[scene-tick] stop id=" + sub.id + " script=" + sub.scriptName
                        + " error=" + result.message());
                return;
            }
            if (tick >= sub.maxTicks) {
                active.remove(sub.id);
                sub.stop("max_ticks reached");
                LOG.info("[scene-tick] complete id=" + sub.id + " script=" + sub.scriptName);
            }
        } catch (LuaSandbox.SyntaxException syntax) {
            active.remove(sub.id);
            sub.stop("syntax error: " + syntax.getMessage());
            LOG.warning("[scene-tick] syntax stop id=" + sub.id + ": " + syntax.getMessage());
        } catch (Throwable t) {
            active.remove(sub.id);
            sub.stop(t.getClass().getSimpleName() + ": " + t.getMessage());
            LOG.log(Level.WARNING, "[scene-tick] failed id=" + sub.id, t);
        } finally {
            sub.running.set(false);
        }
    }

    @Nonnull
    private static String tickWrapper(@Nonnull String source) {
        return source
                + "\nif type(on_tick) ~= 'function' then error('script must define on_tick(event)') end\n"
                + "on_tick(event)\n";
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    public record Snapshot(@Nonnull String id,
                           @Nonnull String script,
                           int intervalTicks,
                           int maxTicks,
                           int callbacks,
                           int skipped,
                           long elapsedMs,
                           @Nonnull String status,
                           @Nullable String lastMessage,
                           @Nonnull List<String> lastOutput) {
        @Nonnull
        public String toJson() {
            StringBuilder sb = new StringBuilder("{\"id\":\"").append(Json.escape(id))
                    .append("\",\"script\":\"").append(Json.escape(script))
                    .append("\",\"interval_ticks\":").append(intervalTicks)
                    .append(",\"max_ticks\":").append(maxTicks)
                    .append(",\"callbacks\":").append(callbacks)
                    .append(",\"skipped\":").append(skipped)
                    .append(",\"elapsed_ms\":").append(elapsedMs)
                    .append(",\"status\":\"").append(Json.escape(status)).append("\"");
            if (lastMessage != null) {
                sb.append(",\"last_message\":\"").append(Json.escape(lastMessage)).append("\"");
            }
            sb.append(",\"last_output\":[");
            for (int i = 0; i < lastOutput.size(); i++) {
                if (i > 0) sb.append(",");
                sb.append("\"").append(Json.escape(lastOutput.get(i))).append("\"");
            }
            return sb.append("]}").toString();
        }
    }

    private static final class Subscription {
        final String id;
        final ToolCallContext context;
        final String scriptName;
        final String source;
        final Map<String, Object> params;
        final int intervalTicks;
        final int maxTicks;
        final long startedAtMillis = System.currentTimeMillis();
        final AtomicBoolean running = new AtomicBoolean(false);
        final AtomicInteger callbacks = new AtomicInteger();
        final AtomicInteger skipped = new AtomicInteger();

        volatile ScheduledFuture<?> future;
        volatile long lastRunAtMillis;
        volatile String status = "running";
        volatile String lastMessage;
        volatile List<String> lastOutput = List.of();

        Subscription(@Nonnull String id,
                     @Nonnull ToolCallContext context,
                     @Nonnull String scriptName,
                     @Nonnull String source,
                     @Nonnull Map<String, Object> params,
                     int intervalTicks,
                     int maxTicks) {
            this.id = id;
            this.context = context;
            this.scriptName = scriptName;
            this.source = source;
            this.params = params;
            this.intervalTicks = intervalTicks;
            this.maxTicks = maxTicks;
        }

        void stop(@Nonnull String reason) {
            status = reason;
            ScheduledFuture<?> f = future;
            if (f != null) f.cancel(false);
        }

        @Nonnull
        Snapshot snapshot() {
            return new Snapshot(id, scriptName, intervalTicks, maxTicks, callbacks.get(),
                    skipped.get(), System.currentTimeMillis() - startedAtMillis,
                    status, lastMessage, List.copyOf(lastOutput));
        }
    }
}
