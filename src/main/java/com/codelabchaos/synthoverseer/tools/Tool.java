package com.codelabchaos.synthoverseer.tools;

import com.codelabchaos.synthoverseer.config.OverseerConfig;

import javax.annotation.Nonnull;
import java.util.Map;

/**
 * Plugin contract for "let the LLM call this thing." A tool exposes a JSON-schema-typed
 * parameter list to the LLM at request time, gets invoked when the LLM decides to call it,
 * and returns a string the LLM will see as the tool's reply (typically JSON for read tools,
 * a short status message for write tools).
 *
 * <p>Implementations are stateless across calls. {@link #execute} runs on the
 * {@code Overseer-LLM} executor thread, not the world thread — see {@link ToolCallContext}
 * for the world-thread hop pattern when a tool needs to read live components.
 *
 * <h2>Safety: configurable exposure</h2>
 *
 * The {@link ToolRegistry} advertises tools only when {@link #enabled} returns true. The
     * default behavior is opt-out: {@code config.isToolEnabled(name(), true)}. Operators can
     * disable any tool with {@code overseer.tool.<name>.enabled=false} or the matching
     * {@code overseer-config.json} entry. Developer saves can also set
     * {@code overseer.tool.default-enabled=false} / {@code tools.default-enabled=false} and
     * enable only one tool at a time for focused training. Individual high-risk tools can still
     * override this method when they need explicit opt-in.
 *
 * <p>The OpenAI {@code tools[]} array advertises only the enabled tools — disabled tools are
 * invisible to the LLM, so it can't even attempt to call them.
 *
 * <h2>Schema</h2>
 *
 * {@link #parameterSchemaJson} returns a JSON Schema object describing the tool's parameters:
 *
 * <pre>{@code
 * {
 *   "type": "object",
 *   "properties": {
 *     "name": { "type": "string", "description": "NPC id or fuzzy name" }
 *   },
 *   "required": ["name"]
 * }
 * }</pre>
 *
 * Use {@code {}} for a no-arg tool. Keep descriptions short — the LLM sees them on every
 * tool-call decision and they add to the prompt token bill.
 */
public interface Tool {

    /** Stable id used by the LLM in tool_calls and by config toggles. snake_case. */
    @Nonnull
    String name();

    /** One-paragraph description the LLM sees when deciding whether to call this tool. */
    @Nonnull
    String description();

    /** JSON Schema for parameters. Use {@code "{}"} for a no-arg tool. */
    @Nonnull
    String parameterSchemaJson();

    /**
     * Cost charged against the per-turn tool budget. Most tools cost {@code 1.0}; grouped
     * script-skill tools can lower this to make reusable scripted workflows cheaper than
     * equivalent one-off tool probing.
     */
    default double budgetCost() {
        return 1.0D;
    }

    /**
     * Default: opt-out. Every tool ships enabled; operators turn specific tools off in
     * config when they have a reason. Training saves can flip the global tool default off
     * and opt one tool back in. Single-player dev saves don't need default-off speed bumps,
     * and "I added a new tool and forgot to enable it" was the dominant failure mode under
     * the old default-deny posture.
     *
     * <p>Worldgen is currently handled by leaving those tools unregistered until the workflow is
     * stable.
     */
    default boolean enabled(@Nonnull OverseerConfig config) {
        return config.isToolEnabled(name(), true);
    }

    /**
     * Execute the tool. Args is the parsed JSON object the LLM provided.
     *
     * @return a string the LLM will see as the tool's reply. Typically JSON for read tools.
     *         If you return {@code null} or empty, the LLM sees {@code "(no result)"}.
     * @throws Exception any failure surfaces to the LLM as a {@code "tool error: <message>"}
     *                   reply — the conversation continues, the model can retry or apologize.
     */
    @Nonnull
    String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> arguments) throws Exception;
}
