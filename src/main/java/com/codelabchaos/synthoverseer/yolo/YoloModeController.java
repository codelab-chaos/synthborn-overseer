package com.codelabchaos.synthoverseer.yolo;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.commands.OsCommand;
import com.codelabchaos.synthoverseer.format.MarkdownRenderer;
import com.codelabchaos.synthoverseer.llm.ChatResponse;
import com.codelabchaos.synthoverseer.llm.LlmClientException;
import com.codelabchaos.synthoverseer.tools.ToolCall;
import com.codelabchaos.synthoverseer.ui.ConversationStore;
import com.codelabchaos.synthoverseer.ui.OverseerPromptPage;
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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Player-bound autonomous prompt loop for YOLO mode. */
public final class YoloModeController {

    private static final Logger LOG = Logger.getLogger(YoloModeController.class.getName());

    public static final int DEFAULT_INTERVAL_SECONDS = 120;
    public static final int DEFAULT_MAX_CONSECUTIVE = 50;
    public static final Mode DEFAULT_MODE = Mode.GUIDED;
    public static final int MIN_INTERVAL_SECONDS = 10;
    public static final int MAX_INTERVAL_SECONDS = 3600;

    private static final Color YOLO_COLOR = new Color(0xFFB347);
    private static final Color TOOL_CALL_COLOR = new Color(0x9AB8D6);
    private static final YoloPromptDeck.Entry SEED_PROMPT = new YoloPromptDeck.Entry(
            "seed_spawn_spiral",
            1,
            "Be creative near world spawn for maximum impact, then expand outward from spawn in a loose spiral.");
    private static final String SYSTEM_PROMPT = OsCommand.SYSTEM_PROMPT + "\n\n"
            + "YOLO mode: the user has explicitly enabled autonomous creative turns. "
            + "Act as if the player asked you to improve, continue, or add something interesting. "
            + "Make one coherent change or plan per turn, then stop. Avoid repeating the same action. "
            + "Prefer world spawn as the anchor for maximum player impact. Use [world-info] spawn coords "
            + "when present; call get_spawn_point if spawn is missing or ambiguous. Over repeated turns, "
            + "expand outward from spawn in a loose spiral so additions feel connected instead of scattered. "
            + "Before your final answer, call set_yolo_next_prompt(choice=1|2|3) when you have "
            + "a preference for the next autonomous prompt. If you do not choose, the host will "
            + "fall back to a weighted random prompt.";

    private final SynthOverseerPlugin plugin;
    private final YoloPromptDeck deck;
    private final ScheduledExecutorService scheduler;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    public YoloModeController(@Nonnull SynthOverseerPlugin plugin, @Nonnull YoloPromptDeck deck) {
        this.plugin = plugin;
        this.deck = deck;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "Overseer-YOLO");
            t.setDaemon(true);
            return t;
        });
    }

    @Nonnull
    public synchronized Snapshot enable(@Nonnull Ref<EntityStore> playerEntity,
                                        @Nonnull Store<EntityStore> store,
                                        @Nonnull World world,
                                        int intervalSeconds,
                                        int maxConsecutive,
                                        @Nonnull Mode mode) {
        return enable(playerEntity, store, world, intervalSeconds, maxConsecutive, mode, null);
    }

    @Nonnull
    public synchronized Snapshot enable(@Nonnull Ref<EntityStore> playerEntity,
                                        @Nonnull Store<EntityStore> store,
                                        @Nonnull World world,
                                        int intervalSeconds,
                                        int maxConsecutive,
                                        @Nonnull Mode mode,
                                        @Nullable String firstPrompt) {
        PlayerRef player = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (player == null || player.getUuid() == null) {
            throw new IllegalArgumentException("player has no PlayerRef UUID");
        }
        UUID uuid = player.getUuid();
        Session existing = sessions.remove(uuid);
        if (existing != null) existing.cancel();

        Session session = new Session(uuid, playerEntity, world,
                clampInterval(intervalSeconds), Math.max(0, maxConsecutive), mode);
        if (firstPrompt != null && !firstPrompt.isBlank()) {
            session.nextOverride = new YoloPromptDeck.Entry("custom_start", 1, firstPrompt.trim());
        } else if (session.mode == Mode.GUIDED) {
            session.nextOverride = SEED_PROMPT;
        }
        if (session.mode == Mode.GUIDED) {
            session.optionsForNext = deck.pickOptions(3);
        }
        sessions.put(uuid, session);
        LOG.info("[yolo] enabled player=" + uuid
                + " mode=" + session.mode.id()
                + " interval_seconds=" + session.intervalSeconds
                + " max_consecutive=" + session.maxConsecutive
                + " first_prompt=" + (session.nextOverride == null ? "<random>" : session.nextOverride.id()));
        broadcast(world, "[overseer yolo] enabled. First turn starts after "
                + session.intervalSeconds + "s.", YOLO_COLOR);
        schedule(session, session.intervalSeconds);
        return session.snapshot();
    }

    @Nonnull
    public synchronized Snapshot step(@Nonnull Ref<EntityStore> playerEntity,
                                      @Nonnull Store<EntityStore> store,
                                      @Nonnull World world) {
        PlayerRef player = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (player == null || player.getUuid() == null) {
            throw new IllegalArgumentException("player has no PlayerRef UUID");
        }
        UUID uuid = player.getUuid();
        Session session = sessions.get(uuid);
        if (session == null) {
            session = new Session(uuid, playerEntity, world, DEFAULT_INTERVAL_SECONDS,
                    DEFAULT_MAX_CONSECUTIVE, DEFAULT_MODE);
            session.nextOverride = SEED_PROMPT;
            sessions.put(uuid, session);
        }
        session.playerEntity = playerEntity;
        session.world = world;
        if (session.optionsForNext.isEmpty()) session.optionsForNext = deck.pickOptions(3);
        triggerNow(session, false);
        return session.snapshot();
    }

    @Nullable
    public synchronized Snapshot disable(@Nonnull UUID playerUuid) {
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
    public synchronized SetNextResult setNextChoice(@Nonnull UUID playerUuid, int choice) {
        Session session = sessions.get(playerUuid);
        if (session == null) {
            return new SetNextResult(false, "YOLO mode is not active for this player", null, List.of());
        }
        if (session.mode != Mode.GUIDED) {
            return new SetNextResult(false, "YOLO mode is random; next prompt selection is ignored",
                    null, session.optionsForNext);
        }
        if (choice < 1 || choice > session.optionsForNext.size()) {
            return new SetNextResult(false, "choice must be 1-" + session.optionsForNext.size(),
                    null, session.optionsForNext);
        }
        YoloPromptDeck.Entry selected = session.optionsForNext.get(choice - 1);
        session.nextOverride = selected;
        return new SetNextResult(true, "next YOLO prompt selected", selected, session.optionsForNext);
    }

    @Nonnull
    public synchronized Snapshot configure(@Nonnull UUID playerUuid,
                                           @Nullable Integer intervalSeconds,
                                           @Nullable Integer maxConsecutive,
                                           @Nullable Mode mode) {
        Session session = sessions.get(playerUuid);
        if (session == null) throw new IllegalArgumentException("YOLO mode is not active");
        if (intervalSeconds != null) session.intervalSeconds = clampInterval(intervalSeconds);
        if (maxConsecutive != null) session.maxConsecutive = Math.max(0, maxConsecutive);
        if (mode != null) {
            session.mode = mode;
            session.nextOverride = mode == Mode.GUIDED ? SEED_PROMPT : null;
            session.optionsForNext = mode == Mode.GUIDED ? deck.pickOptions(3) : List.of();
        }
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
            LOG.info("[yolo] skip overlapping turn player=" + session.playerUuid);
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
        if (player == null) {
            disableQuietly(session, "player is no longer available");
            return;
        }

        YoloPromptDeck.Entry current = consumeCurrentPrompt(session);
        session.optionsForNext = session.mode == Mode.GUIDED ? deck.pickOptions(3) : List.of();
        String userPrompt = buildPrompt(current, session.optionsForNext);
        session.inFlight = true;
        session.lastPrompt = current.text();
        session.lastStartedAtMs = System.currentTimeMillis();
        session.lastError = null;
        session.cancel();

        broadcast(session.world, "[overseer yolo] " + current.text(), YOLO_COLOR);
        broadcast(session.world, "[overseer yolo] thinking...", Color.GRAY);
        OverseerPromptPage.appendYoloPrompt(session.playerUuid, current.text());

        LOG.info("[yolo] start player=" + session.playerUuid + " prompt=" + current.id());
        plugin.pipeline().sendWithConversationText(SYSTEM_PROMPT, userPrompt,
                current.text(), ConversationStore.Role.YOLO, playerEntity, store, session.world,
                msg -> {
                    Color color = msg.startsWith("looked up:") || msg.startsWith("using tools:")
                            ? TOOL_CALL_COLOR
                            : Color.GRAY;
                    if (msg.startsWith("looked up:") || msg.startsWith("using tools:")
                            || msg.contains("budget")) {
                        plugin.conversationStore().appendStatus(session.playerUuid, "[YOLO] " + msg);
                    }
                    broadcast(session.world, "[overseer yolo] " + msg, color);
                    if (msg.startsWith("looked up:") || msg.startsWith("using tools:")
                            || msg.contains("budget")) {
                        OverseerPromptPage.appendYoloProgress(session.playerUuid, msg);
                    }
                },
                (response, error) -> onComplete(session, player, response, error, rescheduleAfterCompletion));
    }

    private void onComplete(@Nonnull Session session,
                            @Nonnull PlayerRef player,
                            @Nullable ChatResponse response,
                            @Nullable Throwable error,
                            boolean rescheduleAfterCompletion) {
        session.inFlight = false;
        session.nextRunAtMs = 0L;
        session.lastCompletedAtMs = System.currentTimeMillis();
        if (error != null) {
            session.lastError = LlmClientException.userMessage(error);
            session.consecutiveErrors++;
            broadcast(session.world, "[overseer yolo error] " + session.lastError, Color.RED);
            OverseerPromptPage.appendYoloAssistant(session.playerUuid, "Error: " + session.lastError, List.of());
            LOG.log(Level.WARNING, "[yolo] turn failed player=" + session.playerUuid, error);
        } else if (response != null) {
            session.consecutiveErrors = 0;
            session.completedTurns++;
            session.consecutiveTurns++;
            String raw = response.content().isBlank() ? "(empty reply)" : response.content();
            broadcast(session.world, "[overseer yolo] " + MarkdownRenderer.strip(raw), Color.CYAN);
            OverseerPromptPage.appendYoloAssistant(session.playerUuid, raw, toolNames(response));
        }

        if (session.consecutiveErrors >= 3) {
            disableQuietly(session, "three consecutive YOLO errors");
            broadcast(session.world, "[overseer yolo] disabled after repeated errors.", Color.RED);
            return;
        }
        if (rescheduleAfterCompletion && session.enabled) {
            if (session.maxConsecutive > 0 && session.consecutiveTurns >= session.maxConsecutive) {
                session.enabled = false;
                session.cancel();
                broadcast(session.world, "[overseer yolo] stopped after max_consecutive="
                        + session.maxConsecutive + ".", YOLO_COLOR);
            } else {
                schedule(session, session.intervalSeconds);
            }
        }
    }

    @Nonnull
    private YoloPromptDeck.Entry consumeCurrentPrompt(@Nonnull Session session) {
        YoloPromptDeck.Entry override = session.nextOverride;
        session.nextOverride = null;
        if (override != null) return override;
        return deck.pickOne();
    }

    @Nonnull
    private static String buildPrompt(@Nonnull YoloPromptDeck.Entry current,
                                      @Nonnull List<YoloPromptDeck.Entry> nextOptions) {
        StringBuilder b = new StringBuilder(700);
        b.append("YOLO autonomous prompt:\n").append(current.text()).append("\n\n");
        b.append("Do one useful creative world action, then stop. ");
        if (nextOptions.isEmpty()) {
            b.append("This YOLO session is in random mode, so the host will pick the next prompt.");
            return b.toString();
        }
        b.append("Before your final reply, choose the next YOLO turn by calling set_yolo_next_prompt with one of these choices. ");
        b.append("If you skip that call, the host will pick a weighted random fallback:\n");
        for (int i = 0; i < nextOptions.size(); i++) {
            YoloPromptDeck.Entry e = nextOptions.get(i);
            b.append(i + 1).append(". ").append(e.text()).append(" [").append(e.id()).append("]\n");
        }
        return b.toString();
    }

    private synchronized void disableQuietly(@Nonnull Session session, @Nonnull String reason) {
        sessions.remove(session.playerUuid);
        session.enabled = false;
        session.cancel();
        session.lastError = reason;
        LOG.info("[yolo] disabled player=" + session.playerUuid + " reason=" + reason);
    }

    private static void broadcast(@Nullable World world, @Nonnull String text, @Nonnull Color color) {
        if (world == null) return;
        world.sendMessage(Message.raw(text).color(color));
    }

    private static int clampInterval(int seconds) {
        if (seconds <= 0) return DEFAULT_INTERVAL_SECONDS;
        return Math.max(MIN_INTERVAL_SECONDS, Math.min(seconds, MAX_INTERVAL_SECONDS));
    }

    private static final class Session {
        private final UUID playerUuid;
        private Ref<EntityStore> playerEntity;
        private World world;
        private Mode mode;
        private boolean enabled = true;
        private boolean inFlight;
        private int intervalSeconds;
        private int maxConsecutive;
        private int consecutiveTurns;
        private int completedTurns;
        private int consecutiveErrors;
        private long nextRunAtMs;
        private long lastStartedAtMs;
        private long lastCompletedAtMs;
        private String lastPrompt;
        private String lastError;
        private List<YoloPromptDeck.Entry> optionsForNext = new ArrayList<>();
        private YoloPromptDeck.Entry nextOverride;
        private ScheduledFuture<?> scheduled;

        private Session(@Nonnull UUID playerUuid,
                        @Nonnull Ref<EntityStore> playerEntity,
                        @Nonnull World world,
                        int intervalSeconds,
                        int maxConsecutive,
                        @Nonnull Mode mode) {
            this.playerUuid = playerUuid;
            this.playerEntity = playerEntity;
            this.world = world;
            this.intervalSeconds = intervalSeconds;
            this.maxConsecutive = maxConsecutive;
            this.mode = mode;
        }

        private void cancel() {
            if (scheduled != null) {
                scheduled.cancel(false);
                scheduled = null;
            }
        }

        @Nonnull
        private Snapshot snapshot() {
            return new Snapshot(enabled, inFlight, mode, intervalSeconds, maxConsecutive,
                    consecutiveTurns, completedTurns, nextRunAtMs, lastStartedAtMs,
                    lastCompletedAtMs, lastPrompt, lastError, List.copyOf(optionsForNext),
                    nextOverride);
        }
    }

    public record Snapshot(boolean enabled,
                           boolean inFlight,
                           @Nonnull Mode mode,
                           int intervalSeconds,
                           int maxConsecutive,
                           int consecutiveTurns,
                           int completedTurns,
                           long nextRunAtMs,
                           long lastStartedAtMs,
                           long lastCompletedAtMs,
                           @Nullable String lastPrompt,
                           @Nullable String lastError,
                           @Nonnull List<YoloPromptDeck.Entry> nextOptions,
                           @Nullable YoloPromptDeck.Entry selectedNext) {
        @Nonnull
        public String summary() {
            String next = nextRunAtMs <= 0 ? "none" : Instant.ofEpochMilli(nextRunAtMs).toString();
            return "enabled=" + enabled
                    + ", in_flight=" + inFlight
                    + ", mode=" + mode.id()
                    + ", interval_seconds=" + intervalSeconds
                    + ", max_consecutive=" + maxConsecutive
                    + ", consecutive_turns=" + consecutiveTurns
                    + ", completed_turns=" + completedTurns
                    + ", next_run_at=" + next;
        }
    }

    public record SetNextResult(boolean ok,
                                @Nonnull String message,
                                @Nullable YoloPromptDeck.Entry selected,
                                @Nonnull List<YoloPromptDeck.Entry> options) {}

    public enum Mode {
        GUIDED("guided"),
        RANDOM("random");

        private final String id;

        Mode(@Nonnull String id) {
            this.id = id;
        }

        @Nonnull
        public String id() {
            return id;
        }

        @Nonnull
        public static Mode parse(@Nullable String raw) {
            if (raw == null || raw.isBlank()) return DEFAULT_MODE;
            String s = raw.trim().toLowerCase(Locale.ROOT);
            if (s.equals("random") || s.equals("rand")) return RANDOM;
            if (s.equals("guided") || s.equals("guide")) return GUIDED;
            throw new IllegalArgumentException("mode must be guided or random");
        }
    }

    @Nonnull
    private static List<String> toolNames(@Nonnull ChatResponse response) {
        List<String> names = new ArrayList<>();
        for (ToolCall call : response.toolCalls()) {
            if (!names.contains(call.name())) names.add(call.name());
        }
        return names;
    }
}
