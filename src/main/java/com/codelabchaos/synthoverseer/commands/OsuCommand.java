package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.awt.Color;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * {@code /osu} — fast LIFO undo without the LLM round-trip. Dispatches Hytale's native
 * {@code /undo} (which pops the BuilderTools undo stack — covers programmatic
 * {@code BlockSelection.place} writes and any user-initiated builder edits) and pops the
 * matching entry from the SynthOverseer placement journal so {@code list_placements} stays
 * in sync.
 *
 * <h2>Why a slash command and not just the LLM tool</h2>
 *
 * {@code undo_last_placement} (the LLM tool) goes through a full prompt → tool-call →
 * chat-reply loop — 5-10 seconds of latency and a real cost per invocation. A dev iterating
 * on placement just wants the last write reverted in one keystroke. This is that keystroke.
 *
 * <p>Same mechanism, same permission requirement ({@code hytale:WorldEditor}); the player
 * effectively gets a typed alias for {@code /undo} that also keeps the Overseer's journal
 * coherent. If the journal goes out of sync with Hytale's stack (e.g. the player typed
 * {@code /undo} directly without going through this command), the next {@code list_placements}
 * surfaces ghost entries; that's a tracking-drift issue, not a correctness one — the world
 * state and Hytale's stack stay right.
 */
public final class OsuCommand extends AbstractWorldCommand {

    public static final String NAME = "osu";

    private static final long DISPATCH_TIMEOUT_MS = 10_000L;

    private final SynthOverseerPlugin plugin;

    public OsuCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Pop the last SynthOverseer placement (fast LIFO undo; no LLM round-trip)");
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/osu requires a player context.").color(Color.YELLOW));
            return;
        }
        Ref<EntityStore> playerEntity = context.senderAsPlayerRef();
        if (playerEntity == null || !playerEntity.isValid()) {
            context.sendMessage(Message.raw("Could not resolve player reference.").color(Color.RED));
            return;
        }
        PlayerRef sender = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null || sender.getUuid() == null) {
            context.sendMessage(Message.raw("Player has no PlayerRef/UUID; cannot undo.")
                    .color(Color.RED));
            return;
        }
        UUID uuid = sender.getUuid();

        PlacementJournal journal = plugin.placementJournal();
        PlacementJournal.Entry top = journal.peekLast(uuid);
        if (top == null) {
            // Still dispatch /undo — Hytale may have a stack entry from a non-Overseer source
            // (e.g. the player ran a builder tool directly). Let the engine respond.
            context.sendMessage(Message.raw("[/osu] journal empty — dispatching /undo anyway.")
                    .color(Color.GRAY));
        } else {
            context.sendMessage(Message.raw("[/osu] undoing: " + top.kind() + ":" + top.label()
                    + " at (" + top.originX() + "," + top.originY() + "," + top.originZ() + ")")
                    .color(Color.GRAY));
        }

        CompletableFuture<Void> dispatch;
        try {
            dispatch = CommandManager.get().handleCommand(sender, "undo");
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[/osu] /undo dispatch threw: " + t.getMessage())
                    .color(Color.RED));
            return;
        }
        try {
            dispatch.orTimeout(DISPATCH_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS).join();
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[/osu] /undo returned an error: " + t.getMessage())
                    .color(Color.RED));
            return;
        }

        // Pop journal entry so list_placements stays in sync. Best-effort — if Hytale's stack
        // had nothing to undo our pop is wrong-ish, but the journal would have been stale
        // anyway and this re-syncs on the next placement.
        if (top != null) journal.popLast(uuid);
        context.sendMessage(Message.raw("[/osu] done.").color(Color.GREEN));
    }
}
