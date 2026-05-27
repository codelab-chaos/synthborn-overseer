package com.codelabchaos.synthoverseer.context;

import javax.annotation.Nonnull;

/**
 * A single labelled block of prompt text contributed by one {@link ContextProvider}.
 * {@link PromptBuilder} concatenates segments into the system prompt at request time.
 *
 * @param providerName provider id (e.g. {@code "player-info"}); useful for logging and for
 *                     LLM tool-call layers that need to refer back to a named context source.
 * @param content      already-rendered text; should be safe to include verbatim in the prompt.
 */
public record ContextSegment(@Nonnull String providerName, @Nonnull String content) {}
