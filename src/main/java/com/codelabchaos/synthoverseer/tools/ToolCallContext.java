package com.codelabchaos.synthoverseer.tools;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Per-call context handed to {@link Tool#execute}. Bundles everything a tool typically needs:
 * the plugin (for sibling services like config / executor), the player whose turn triggered
 * the call (nullable — RCON/console invocations have no player), and the world + store the
 * tool can read from.
 *
 * <p><b>Threading.</b> {@link Tool#execute} is invoked on the {@code Overseer-LLM} executor
 * thread (the same one the HTTP round-trip runs on). If a tool needs to read live world state
 * (entities, blocks, components), it must hop to the world thread and join — pattern:
 *
 * <pre>{@code
 * CompletableFuture<MyResult> f = new CompletableFuture<>();
 * ctx.world().execute(() -> {
 *     MyResult r = readFromStore(ctx.store(), ctx.playerEntity());
 *     f.complete(r);
 * });
 * MyResult r = f.get(5, TimeUnit.SECONDS);   // executor thread blocks until world-thread done
 * }</pre>
 *
 * Calling store-touching SDK from the executor thread directly throws {@code Store.assertThread}
 * — same rule that bit us with {@code rebuild()}; see {@code customui-learnings.md} §3.
 */
public final class ToolCallContext {

    private final SynthOverseerPlugin plugin;
    private final Ref<EntityStore> playerEntity;
    private final Store<EntityStore> store;
    private final World world;

    public ToolCallContext(@Nonnull SynthOverseerPlugin plugin,
                           @Nullable Ref<EntityStore> playerEntity,
                           @Nonnull Store<EntityStore> store,
                           @Nonnull World world) {
        this.plugin = plugin;
        this.playerEntity = playerEntity;
        this.store = store;
        this.world = world;
    }

    @Nonnull
    public SynthOverseerPlugin plugin() {
        return plugin;
    }

    /** Player whose turn triggered the tool call. Null for RCON/console invocations. */
    @Nullable
    public Ref<EntityStore> playerEntity() {
        return playerEntity;
    }

    @Nonnull
    public Store<EntityStore> store() {
        return store;
    }

    @Nonnull
    public World world() {
        return world;
    }
}
