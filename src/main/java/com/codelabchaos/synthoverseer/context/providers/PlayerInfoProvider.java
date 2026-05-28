package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.codelabchaos.synthoverseer.context.PromptTemplate;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;

/**
 * Ships-on context provider. Reads the player's username, current world name, and position;
 * renders them through {@code resources/synthoverseer/prompts/player-info.json}.
 *
 * <p>Provider id: {@code player-info}. Default-enabled. Disable with
 * {@code overseer.context.player-info.enabled=false}.
 *
 * <p>This is intentionally the smallest possible real provider — it demonstrates the full
 * plugin loop (config toggle → registry → gather → template render → segment in the prompt)
 * without any dependencies new modders won't have. Copy it as the starting point for new
 * providers (nearby entities, inventory, recent chat, synth state, weather, etc.).
 */
public final class PlayerInfoProvider implements ContextProvider {

    public static final String NAME = "player-info";
    private static final String TEMPLATE_RESOURCE = "/synthoverseer/prompts/player-info.json";

    private final PromptTemplate template;

    public PlayerInfoProvider() {
        this.template = PromptTemplate.fromResource(TEMPLATE_RESOURCE);
    }

    @Override
    @Nonnull
    public String name() {
        return NAME;
    }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isContextProviderEnabled(NAME, true);
    }

    @Override
    @Nullable
    public ContextSegment gather(@Nullable Ref<EntityStore> playerEntity, @Nonnull Store<EntityStore> store) {
        // Player-specific provider: skip when there's no player (RCON, console, ambient).
        if (playerEntity == null) return null;
        PlayerRef playerRef = store.getComponent(playerEntity, PlayerRef.getComponentType());
        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (playerRef == null || transform == null) {
            return null;
        }

        String worldName = store.getExternalData().getWorld().getName();
        Vector3d pos = transform.getPosition();

        Map<String, Object> values = new HashMap<>();
        values.put("name", playerRef.getUsername());
        values.put("world", worldName);
        values.put("x", String.format("%.1f", pos.x));
        values.put("y", String.format("%.1f", pos.y));
        values.put("z", String.format("%.1f", pos.z));

        return new ContextSegment(NAME, template.render(values));
    }
}
