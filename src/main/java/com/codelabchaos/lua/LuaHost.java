package com.codelabchaos.lua;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;

/**
 * The callback surface a sandboxed Lua script ({@link LuaSandbox}) is allowed to reach. This is
 * the seam between the portable Lua runtime and whatever host embeds it — the runtime never
 * touches the host's domain types directly, only this interface.
 *
 * <p>Implementations are responsible for any threading hops they need (e.g. a game server impl
 * marshalling back onto the world thread); the sandbox calls these methods on its own scene
 * thread and makes no threading assumptions.
 *
 * <p>MVP surface is intentionally tiny — {@code say} proves output + control flow without any
 * host-specific capability. Grow it with host verbs (place, fill, query, …) as needed; keeping
 * them here (not in the sandbox) is what keeps {@link LuaSandbox} portable.
 */
public interface LuaHost {

    /** Emit a line of output. The host decides where it goes (chat, log, test buffer, …). */
    void say(@Nonnull String message);

    @Nonnull
    default Map<String, Object> player() {
        throw new UnsupportedOperationException("player() is unavailable in this host");
    }

    @Nonnull
    default String getBlock(int x, int y, int z) {
        throw new UnsupportedOperationException("get_block() is unavailable in this host");
    }

    @Nullable
    default Integer groundY(int x, int z) {
        throw new UnsupportedOperationException("ground_y() is unavailable in this host");
    }

    @Nonnull
    default Map<String, Object> rayScan(double startX, double startY, double startZ,
                                        double dx, double dy, double dz, double maxDist) {
        throw new UnsupportedOperationException("ray_scan() is unavailable in this host");
    }

    @Nonnull
    default Map<String, Object> lookTarget(double maxDist) {
        throw new UnsupportedOperationException("look_target() is unavailable in this host");
    }

    @Nonnull
    default Map<String, Object> markerStack(int x, int y, int z, @Nonnull String blockId, int height) {
        throw new UnsupportedOperationException("marker_stack() is unavailable in this host");
    }

    default boolean setBlock(int x, int y, int z, @Nonnull String blockId) {
        throw new UnsupportedOperationException("set_block() is unavailable in this host");
    }

    @Nonnull
    default Map<String, Object> tempBlock(int x, int y, int z, @Nonnull String blockId) {
        throw new UnsupportedOperationException("temp_block() is unavailable in this host");
    }

    default int fillBox(int x1, int y1, int z1, int x2, int y2, int z2,
                        @Nonnull String blockId) {
        throw new UnsupportedOperationException("fill_box() is unavailable in this host");
    }

    @Nonnull
    default Map<String, Object> placePrefab(@Nonnull String prefabId, int x, int y, int z) {
        throw new UnsupportedOperationException("place_prefab() is unavailable in this host");
    }

    default boolean particle(@Nonnull String particleId, double x, double y, double z) {
        throw new UnsupportedOperationException("particle() is unavailable in this host");
    }

    @Nonnull
    default Map<String, Object> getTime() {
        throw new UnsupportedOperationException("get_time() is unavailable in this host");
    }
}
