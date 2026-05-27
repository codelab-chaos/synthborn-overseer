package com.codelabchaos.synthoverseer.llm;

import com.codelabchaos.synthoverseer.config.OverseerConfig;

import javax.annotation.Nonnull;

/**
 * Fallback {@link LlmClient} loaded when {@link OverseerConfig#isStubMode()} is true (typically
 * because the operator hasn't configured a base URL or model yet). Every chat call returns the
 * same advisory message so a player running {@code /os hello} sees a clear, actionable hint
 * rather than an opaque failure.
 *
 * <p>The {@link ChatResponse#stub()} flag is set to {@code true} so the command handler can
 * distinguish stub replies from real ones if it ever needs to.
 */
public final class StubLlmClient implements LlmClient {
    /**
     * The advisory message returned for every request. Format placeholders are the env-var
     * names from {@link OverseerConfig} so the operator can see exactly what to set.
     */
    public static final String STUB_MESSAGE_TEMPLATE =
            "SynthOverseer is in stub mode. Set %s and %s (or the equivalent system properties) "
                    + "to enable real responses.";

    private final String message;

    public StubLlmClient() {
        this.message = String.format(STUB_MESSAGE_TEMPLATE,
                OverseerConfig.ENV_BASE_URL, OverseerConfig.ENV_MODEL);
    }

    @Override
    @Nonnull
    public ChatResponse chat(@Nonnull ChatRequest request) {
        return ChatResponse.stubResponse(message);
    }

    @Nonnull
    public String message() {
        return message;
    }
}
