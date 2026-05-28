package com.codelabchaos.synthoverseer.tools;

import javax.annotation.Nonnull;

/**
 * One tool invocation the LLM emitted. Decoded from an OpenAI {@code tool_calls[]} entry on
 * the assistant message. The {@code id} is the provider-assigned correlation id we echo back
 * in the follow-up {@code role:tool} message so the LLM matches result to call.
 *
 * @param id            provider-assigned id (e.g. {@code "call_abc123"}); echoed in the
 *                      tool-result message's {@code tool_call_id}.
 * @param name          tool name; matches {@link Tool#name()}.
 * @param argumentsJson raw JSON-object string of arguments. Decoded into a Map at execution
 *                      time so a malformed-JSON tool call surfaces as a tool-error reply
 *                      rather than aborting the round.
 */
public record ToolCall(@Nonnull String id, @Nonnull String name, @Nonnull String argumentsJson) {}
