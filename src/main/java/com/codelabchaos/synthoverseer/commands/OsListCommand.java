package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.awt.Color;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * {@code /os-list} — fast read-only listing of the calling player's recent SynthOverseer
 * placements without an LLM round-trip. Mirrors what {@code list_placements} (the LLM tool)
 * returns but renders straight to chat as a compact line-per-entry view.
 *
 * <p>Useful when iterating on placements and wanting to verify what's on the stack before
 * running {@code /osu} (LIFO undo) or referencing an entry id for the LLM-driven
 * {@code remove_placement}. No tokens, no latency.
 */
public final class OsListCommand extends AbstractWorldCommand {

    public static final String NAME = "os-list";
    private static final int MAX_SHOWN = 10;

    private final SynthOverseerPlugin plugin;

    public OsListCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Show recent SynthOverseer placements (newest first; no LLM round-trip)");
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os-list requires a player context.").color(Color.YELLOW));
            return;
        }
        Ref<EntityStore> playerEntity = context.senderAsPlayerRef();
        if (playerEntity == null || !playerEntity.isValid()) {
            context.sendMessage(Message.raw("Could not resolve player reference.").color(Color.RED));
            return;
        }
        PlayerRef sender = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null || sender.getUuid() == null) {
            context.sendMessage(Message.raw("Player has no PlayerRef/UUID.").color(Color.RED));
            return;
        }
        UUID uuid = sender.getUuid();

        PlacementJournal journal = plugin.placementJournal();
        List<PlacementJournal.Entry> entries = journal.recent(uuid, MAX_SHOWN);
        if (entries.isEmpty()) {
            context.sendMessage(Message.raw("[/os-list] no recent placements for you.")
                    .color(Color.GRAY));
            return;
        }
        int total = journal.size(uuid);
        context.sendMessage(Message.raw("[/os-list] " + entries.size() + " of "
                + total + " (newest first):").color(Color.GRAY));

        long now = Instant.now().toEpochMilli();
        for (PlacementJournal.Entry e : entries) {
            String age = humanise(Duration.ofMillis(now - e.placedAtMillis()));
            String tag = e.isRestorable() ? "[restorable]" : "[lifo-only]";
            String line = "  #" + e.id() + " " + tag + " " + e.kind() + ":" + e.label()
                    + " @ (" + e.originX() + "," + e.originY() + "," + e.originZ() + ")"
                    + "  " + age + " ago";
            context.sendMessage(Message.raw(line).color(Color.WHITE));
        }
        context.sendMessage(Message.raw(
                "[/os-list] /osu pops newest. Use the LLM's remove_placement <id> for selective revert.")
                .color(Color.GRAY));
    }

    @Nonnull
    private static String humanise(@Nonnull Duration d) {
        long s = d.getSeconds();
        if (s < 60) return s + "s";
        if (s < 3600) return (s / 60) + "m";
        if (s < 86400) return (s / 3600) + "h";
        return (s / 86400) + "d";
    }
}
