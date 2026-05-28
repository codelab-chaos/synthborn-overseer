/**
 * LLM transport + orchestration. Two concerns live here:
 *
 * <h2>Transport ({@link com.codelabchaos.synthoverseer.llm.LlmClient} and impls)</h2>
 *
 * <ul>
 *   <li>{@link com.codelabchaos.synthoverseer.llm.LlmClient} — synchronous one-call interface;
 *       implementations throw {@link com.codelabchaos.synthoverseer.llm.LlmClientException} for
 *       all transport / protocol / parsing failures so callers have a single exception type
 *       to translate.</li>
 *   <li>{@link com.codelabchaos.synthoverseer.llm.OpenAiClient} — HTTP-backed implementation
 *       that talks the OpenAI {@code /chat/completions} shape (LM Studio, OpenRouter, Ollama,
 *       llama.cpp, …). No streaming yet (deferred — Story 3.6).</li>
 *   <li>{@link com.codelabchaos.synthoverseer.llm.StubLlmClient} — used when the configuration
 *       can't produce a real client (no base URL or no model). Returns canned text so the rest
 *       of the plugin is testable without secrets.</li>
 *   <li>{@link com.codelabchaos.synthoverseer.llm.ChatRequest},
 *       {@link com.codelabchaos.synthoverseer.llm.ChatResponse},
 *       {@link com.codelabchaos.synthoverseer.llm.ChatMessage} — wire-shape records the
 *       transport speaks. Compact-constructor validated.</li>
 * </ul>
 *
 * <h2>Orchestration ({@link com.codelabchaos.synthoverseer.llm.PromptPipeline})</h2>
 *
 * The pipeline is the single seam every player-facing surface goes through to talk to the LLM.
 * It owns:
 *
 * <ul>
 *   <li><b>Prompt assembly</b> via {@link com.codelabchaos.synthoverseer.context.PromptBuilder}
 *       (system prompt + live context segments + user prompt).</li>
 *   <li><b>Threading</b>: world-thread entry, off-thread HTTP via the plugin's
 *       {@code Overseer-LLM} daemon executor, world-thread completion callback (so callers
 *       can call {@code rebuild()}, {@code sendMessage()}, spawn entities, etc. directly from
 *       the callback).</li>
 *   <li><b>Logging</b>: per-call sequence id ({@code [pipeline #N]}) paired with
 *       {@link com.codelabchaos.synthoverseer.llm.OpenAiClient}'s {@code [llm #M]} ids so the
 *       full request/response trace is reconstructable from a single log read.</li>
 *   <li><b>Failure isolation</b>: completion callback is wrapped in try/catch so a buggy
 *       caller can't poison the world task queue.</li>
 * </ul>
 *
 * <h2>Extension points (M3+)</h2>
 *
 * Adding these touches {@link com.codelabchaos.synthoverseer.llm.PromptPipeline} and the
 * transport, never the caller surfaces:
 *
 * <ul>
 *   <li><b>Streaming</b> (Story 3.6) — pipeline calls completion multiple times as tokens
 *       arrive; transport gains an SSE/chunked variant.</li>
 *   <li><b>Tool calls</b> (Story 2.6+) — pipeline loops with the LLM, executing
 *       {@code ToolRegistry} entries until the model emits no more tool calls; only the final
 *       textual response goes to the caller's completion.</li>
 *   <li><b>Conversation memory</b> (Story 3.1) — pipeline pulls prior turns from a per-player
 *       store, prepends them to the request, appends the new turn afterward.</li>
 *   <li><b>Rate limiting</b> (Story 3.5) — pipeline gates {@code send()} on a per-player token
 *       budget before submitting; rejection surfaces as an {@code onComplete(null, error)} on
 *       the world thread, same as any other failure.</li>
 * </ul>
 *
 * In every case, callers ({@code OsCommand}, {@code OverseerPromptPage}) keep the
 * {@code plugin.pipeline().send(...)} call shape — only the pipeline internals change.
 */
package com.codelabchaos.synthoverseer.llm;
