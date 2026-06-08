/**
 * Portable, embeddable LuaJ sandbox — the isolated "Lua interface" for the Overseer Scene DSL
 * (see {@code overseer-docs/dsl-research.md} §12).
 *
 * <p><b>Zero host coupling.</b> Everything here depends only on LuaJ ({@code org.luaj:luaj-jse})
 * and the JDK — no {@code synthoverseer} types. The seam to the embedding application is
 * {@link com.codelabchaos.lua.LuaHost}. To reuse this in another plugin: copy this package and
 * add {@code implementation("org.luaj:luaj-jse:3.0.1")}.
 *
 * <ul>
 *   <li>{@link com.codelabchaos.lua.LuaSandbox} — compile + run sandboxed Lua with instruction /
 *       time / cancel guards and a syntax gate.</li>
 *   <li>{@link com.codelabchaos.lua.LuaHost} — the callback surface scripts may reach.</li>
 * </ul>
 *
 * <p>App-specific concerns (script catalog/persistence, the {@code /os-script} command, the
 * config gate) deliberately live <em>outside</em> this package so it stays liftable.
 */
package com.codelabchaos.lua;
