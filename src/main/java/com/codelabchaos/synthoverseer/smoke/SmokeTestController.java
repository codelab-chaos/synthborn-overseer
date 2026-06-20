package com.codelabchaos.synthoverseer.smoke;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.commands.OsCommand;
import com.codelabchaos.synthoverseer.format.MarkdownRenderer;
import com.codelabchaos.synthoverseer.llm.ChatResponse;
import com.codelabchaos.synthoverseer.llm.LlmClientException;
import com.codelabchaos.synthoverseer.tools.ToolCall;
import com.codelabchaos.synthoverseer.ui.ConversationStore;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.awt.Color;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Player-bound deterministic smoke runner for comparing Overseer behavior across builds/models. */
public final class SmokeTestController {

    private static final Logger LOG = Logger.getLogger(SmokeTestController.class.getName());

    public static final int DEFAULT_INTERVAL_SECONDS = 20;
    public static final int DEFAULT_COUNT = SmokePromptDeck.entries().size();
    public static final int MIN_INTERVAL_SECONDS = 5;
    public static final int MAX_INTERVAL_SECONDS = 600;
    public static final int MAX_COUNT = 50;

    private static final Color SMOKE_COLOR = new Color(0x80D8FF);
    private static final Color TOOL_CALL_COLOR = new Color(0x9AB8D6);
    private static final String SYSTEM_PROMPT = OsCommand.SYSTEM_PROMPT + "\n\n"
            + "SMOKE TEST MODE: this is a deterministic diagnostic run requested by the player. "
            + "Do not mutate the world. Do not place, remove, spawn, teleport, set time/weather, "
            + "run scripts, start tick scripts, execute console commands, use YOLO mode, or persist memories. "
            + "Use read-only tools only when useful. Every final reply must start with SMOKE_OK "
            + "or SMOKE_WARN, then one concise diagnostic sentence.";

    private final SynthOverseerPlugin plugin;
    private final ScheduledExecutorService scheduler;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    public SmokeTestController(@Nonnull SynthOverseerPlugin plugin) {
        this.plugin = plugin;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "Overseer-Smoke");
            t.setDaemon(true);
            return t;
        });
    }

    @Nonnull
    public synchronized Snapshot run(@Nonnull Ref<EntityStore> playerEntity,
                                     @Nonnull Store<EntityStore> store,
                                     @Nonnull World world,
                                     int intervalSeconds,
                                     int count) {
        PlayerRef player = requirePlayer(playerEntity, store);
        UUID uuid = player.getUuid();
        Session existing = sessions.remove(uuid);
        if (existing != null) existing.cancel();

        Session session = new Session(uuid, playerEntity, world, clampInterval(intervalSeconds),
                clampCount(count), true);
        sessions.put(uuid, session);
        broadcast(world, "[overseer smoke] enabled. First case starts now.", SMOKE_COLOR);
        triggerNow(session, true);
        return session.snapshot();
    }

    @Nonnull
    public synchronized Snapshot step(@Nonnull Ref<EntityStore> playerEntity,
                                      @Nonnull Store<EntityStore> store,
                                      @Nonnull World world) {
        PlayerRef player = requirePlayer(playerEntity, store);
        UUID uuid = player.getUuid();
        Session session = sessions.get(uuid);
        if (session == null) {
            session = new Session(uuid, playerEntity, world, DEFAULT_INTERVAL_SECONDS, DEFAULT_COUNT, false);
            sessions.put(uuid, session);
        }
        session.playerEntity = playerEntity;
        session.world = world;
        triggerNow(session, false);
        return session.snapshot();
    }

    @Nullable
    public synchronized Snapshot stop(@Nonnull UUID playerUuid) {
        Session session = sessions.remove(playerUuid);
        if (session == null) return null;
        session.enabled = false;
        session.cancel();
        return session.snapshot();
    }

    @Nullable
    public synchronized Snapshot status(@Nonnull UUID playerUuid) {
        Session session = sessions.get(playerUuid);
        return session == null ? null : session.snapshot();
    }

    @Nonnull
    public synchronized Snapshot reset(@Nonnull Ref<EntityStore> playerEntity,
                                       @Nonnull Store<EntityStore> store,
                                       @Nonnull World world) {
        PlayerRef player = requirePlayer(playerEntity, store);
        UUID uuid = player.getUuid();
        Session existing = sessions.remove(uuid);
        if (existing != null) existing.cancel();
        Session session = new Session(uuid, playerEntity, world, DEFAULT_INTERVAL_SECONDS, DEFAULT_COUNT, false);
        sessions.put(uuid, session);
        return session.snapshot();
    }

    public void shutdown() {
        for (Session s : sessions.values()) {
            s.cancel();
        }
        sessions.clear();
        scheduler.shutdownNow();
    }

    private void schedule(@Nonnull Session session, int delaySeconds) {
        session.cancel();
        session.scheduled = scheduler.schedule(() -> {
            World world = session.world;
            if (world == null) return;
            world.execute(() -> triggerNow(session, true));
        }, Math.max(1, delaySeconds), TimeUnit.SECONDS);
        session.nextRunAtMs = System.currentTimeMillis() + Math.max(1, delaySeconds) * 1000L;
    }

    private void triggerNow(@Nonnull Session session, boolean rescheduleAfterCompletion) {
        if (session.inFlight) {
            LOG.info("[smoke] skip overlapping case player=" + session.playerUuid);
            if (rescheduleAfterCompletion && session.enabled) schedule(session, session.intervalSeconds);
            return;
        }
        Ref<EntityStore> playerEntity = session.playerEntity;
        if (playerEntity == null || !playerEntity.isValid()) {
            disableQuietly(session, "player reference is no longer valid");
            return;
        }
        Store<EntityStore> store = playerEntity.getStore();
        PlayerRef player = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (player == null || player.getUuid() == null) {
            disableQuietly(session, "player is no longer available");
            return;
        }

        SmokePromptDeck.Entry current = SmokePromptDeck.at(session.nextIndex++);
        session.inFlight = true;
        session.lastPromptId = current.id();
        session.lastPrompt = current.text();
        session.lastStartedAtMs = System.currentTimeMillis();
        session.lastError = null;
        session.cancel();

        String prompt = "Deterministic Overseer smoke test case [" + current.id() + "]:\n"
                + current.text() + "\n\n"
                + "This is case " + (session.completedCases + session.failedCases + 1)
                + " of " + session.targetCases
                + ". Return a concise diagnostic answer only.";
        broadcast(session.world, "[overseer smoke] " + current.id(), SMOKE_COLOR);
        broadcast(session.world, "[overseer smoke] thinking...", Color.GRAY);
        LOG.info("[smoke] start player=" + session.playerUuid + " case=" + current.id());

        plugin.pipeline().sendWithConversationText(SYSTEM_PROMPT, prompt,
                "[smoke] " + current.id() + ": " + current.text(), ConversationStore.Role.USER,
                playerEntity, store, session.world,
                msg -> {
                    Color color = msg.startsWith("looked up:") || msg.startsWith("using tools:")
                            ? TOOL_CALL_COLOR
                            : Color.GRAY;
                    broadcast(session.world, "[overseer smoke] " + msg, color);
                },
                (response, error) -> onComplete(session, response, error, rescheduleAfterCompletion));
    }

    private void onComplete(@Nonnull Session session,
                            @Nullable ChatResponse response,
                            @Nullable Throwable error,
                            boolean rescheduleAfterCompletion) {
        session.inFlight = false;
        session.nextRunAtMs = 0L;
        session.lastCompletedAtMs = System.currentTimeMillis();
        if (error != null) {
            session.failedCases++;
            session.lastError = LlmClientException.userMessage(error);
            broadcast(session.world, "[overseer smoke error] " + session.lastError, Color.RED);
            LOG.log(Level.WARNING, "[smoke] case failed player=" + session.playerUuid, error);
        } else if (response != null) {
            session.completedCases++;
            String raw = response.content().isBlank() ? "(empty reply)" : response.content();
            String tools = toolNames(response).isEmpty() ? "" : " tools=" + String.join(",", toolNames(response));
            broadcast(session.world, "[overseer smoke] " + trim(MarkdownRenderer.strip(raw), 320) + tools, Color.CYAN);
        }

        if (rescheduleAfterCompletion && session.enabled) {
            if (session.completedCases + session.failedCases >= session.targetCases) {
                session.enabled = false;
                session.cancel();
                broadcast(session.world, "[overseer smoke] complete: " + session.completedCases
                        + " ok, " + session.failedCases + " failed.", SMOKE_COLOR);
            } else {
                schedule(session, session.intervalSeconds);
            }
        }
    }

    private synchronized void disableQuietly(@Nonnull Session session, @Nonnull String reason) {
        sessions.remove(session.playerUuid);
        session.enabled = false;
        session.cancel();
        session.lastError = reason;
        LOG.info("[smoke] disabled player=" + session.playerUuid + " reason=" + reason);
    }

    @Nonnull
    private static PlayerRef requirePlayer(@Nonnull Ref<EntityStore> playerEntity,
                                           @Nonnull Store<EntityStore> store) {
        PlayerRef player = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (player == null || player.getUuid() == null) {
            throw new IllegalArgumentException("player has no PlayerRef UUID");
        }
        return player;
    }

    private static void broadcast(@Nullable World world, @Nonnull String text, @Nonnull Color color) {
        if (world == null) return;
        world.sendMessage(Message.raw(text).color(color));
    }

    private static int clampInterval(int seconds) {
        if (seconds <= 0) return DEFAULT_INTERVAL_SECONDS;
        return Math.max(MIN_INTERVAL_SECONDS, Math.min(seconds, MAX_INTERVAL_SECONDS));
    }

    private static int clampCount(int count) {
        if (count <= 0) return DEFAULT_COUNT;
        return Math.min(count, MAX_COUNT);
    }

    @Nonnull
    private static String trim(@Nonnull String raw, int max) {
        String s = raw.replace('\n', ' ').trim();
        if (s.length() <= max) return s;
        return s.substring(0, Math.max(0, max - 1)) + "...";
    }

    @Nonnull
    private static List<String> toolNames(@Nonnull ChatResponse response) {
        List<String> names = new ArrayList<>();
        for (ToolCall call : response.toolCalls()) {
            if (!names.contains(call.name())) names.add(call.name());
        }
        return names;
    }

    private static final class Session {
        private final UUID playerUuid;
        private Ref<EntityStore> playerEntity;
        private World world;
        private boolean enabled;
        private boolean inFlight;
        private int intervalSeconds;
        private int targetCases;
        private int nextIndex;
        private int completedCases;
        private int failedCases;
        private long nextRunAtMs;
        private long lastStartedAtMs;
        private long lastCompletedAtMs;
        private String lastPromptId;
        private String lastPrompt;
        private String lastError;
        private ScheduledFuture<?> scheduled;

        private Session(@Nonnull UUID playerUuid,
                        @Nonnull Ref<EntityStore> playerEntity,
                        @Nonnull World world,
                        int intervalSeconds,
                        int targetCases,
                        boolean enabled) {
            this.playerUuid = playerUuid;
            this.playerEntity = playerEntity;
            this.world = world;
            this.intervalSeconds = intervalSeconds;
            this.targetCases = targetCases;
            this.enabled = enabled;
        }

        private void cancel() {
            if (scheduled != null) {
                scheduled.cancel(false);
                scheduled = null;
            }
        }

        @Nonnull
        private Snapshot snapshot() {
            return new Snapshot(enabled, inFlight, intervalSeconds, targetCases, nextIndex,
                    completedCases, failedCases, nextRunAtMs, lastStartedAtMs, lastCompletedAtMs,
                    lastPromptId, lastPrompt, lastError);
        }
    }

    public record Snapshot(boolean enabled,
                           boolean inFlight,
                           int intervalSeconds,
                           int targetCases,
                           int nextIndex,
                           int completedCases,
                           int failedCases,
                           long nextRunAtMs,
                           long lastStartedAtMs,
                           long lastCompletedAtMs,
                           @Nullable String lastPromptId,
                           @Nullable String lastPrompt,
                           @Nullable String lastError) {
        @Nonnull
        public String summary() {
            String next = nextRunAtMs <= 0 ? "none" : Instant.ofEpochMilli(nextRunAtMs).toString();
            return "enabled=" + enabled
                    + ", in_flight=" + inFlight
                    + ", interval_seconds=" + intervalSeconds
                    + ", target_cases=" + targetCases
                    + ", completed=" + completedCases
                    + ", failed=" + failedCases
                    + ", next_case_index=" + nextIndex
                    + ", next_run_at=" + next;
        }
    }
}
