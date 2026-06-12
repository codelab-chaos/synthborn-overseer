package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.codelabchaos.synthoverseer.tools.overseer.OverseerAvatarState;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.UUID;

/** Prompt-visible reminder of the Overseer's current in-world avatar position. */
public final class OverseerAvatarProvider implements ContextProvider {

    public static final String NAME = "overseer-avatar";

    private final OverseerAvatarState state;

    public OverseerAvatarProvider(@Nonnull OverseerAvatarState state) {
        this.state = state;
    }

    @Override @Nonnull public String name() { return NAME; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isContextProviderEnabled(NAME, true);
    }

    @Override
    @Nullable
    public ContextSegment gather(@Nullable Ref<EntityStore> playerEntity, @Nonnull Store<EntityStore> store) {
        if (playerEntity == null || !playerEntity.isValid()) return null;
        PlayerRef player = store.getComponent(playerEntity, PlayerRef.getComponentType());
        UUID uuid = player == null ? null : player.getUuid();
        OverseerAvatarState.Entry entry = state.get(uuid);
        String body;
        if (entry == null) {
            body = "Overseer avatar: hidden by default, with no stored position yet. query_surroundings sets its scan position; move_overseer moves it and scans there. Only use set_overseer_visibility when the player explicitly asks to show or hide it.";
        } else {
            Vector3d p = entry.position();
            body = "Overseer avatar: "
                    + (entry.visible() ? "visible" : "hidden")
                    + " position is ["
                    + fmt(p.x) + ", " + fmt(p.y) + ", " + fmt(p.z) + "] from "
                    + entry.source() + ". Use move_overseer for relative or absolute movement; "
                    + "query_surroundings updates this position to its scan center; "
                    + "only use set_overseer_visibility when the player explicitly asks to show or hide it.";
        }
        return new ContextSegment(NAME, body);
    }

    private static String fmt(double d) {
        return String.format(java.util.Locale.ROOT, "%.1f", d);
    }
}
