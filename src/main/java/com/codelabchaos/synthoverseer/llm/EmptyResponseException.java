package com.codelabchaos.synthoverseer.llm;

/**
 * Specific {@link LlmClientException} subtype for the case where the provider returns HTTP
 * 200 with a parseable envelope but {@code choices[0].message} carries neither text content
 * nor tool calls (often {@code finish_reason: null} too — a truncated/aborted stream that
 * still flushed the JSON wrapper).
 *
 * <p>Observed in the wild from OpenRouter (GMICloud upstream) — looks transient enough to
 * justify a single retry inside {@link OpenAiClient}.
 */
public final class EmptyResponseException extends LlmClientException {
    public EmptyResponseException(String message) {
        super(message);
    }

    @Override
    public String userMessage() {
        return "upstream service returned an incomplete response — please try again";
    }
}
