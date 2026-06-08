package com.codelabchaos.lua;

import javax.annotation.Nonnull;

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
}
