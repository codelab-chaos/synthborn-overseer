package com.codelabchaos.synthoverseer.llm;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Hits a real OpenAI-compatible endpoint. Skipped by default; run with:
 *
 * <pre>./gradlew :SynthOverseer:test -Poverseer.it=true</pre>
 *
 * Requires {@code OVERSEER_LLM_BASE_URL}, {@code OVERSEER_LLM_API_KEY}, and
 * {@code OVERSEER_LLM_MODEL} in the environment (or as system properties). Do not
 * commit credentials; export them in your shell before running.
 */
@EnabledIfSystemProperty(named = "overseer.it", matches = "true")
class OpenAiClientIntegrationTest {

    @Test
    void roundTripAgainstLiveEndpoint() {
        OverseerConfig cfg = OverseerConfig.load();
        if (cfg.isStubMode()) {
            throw new AssertionError(
                    "Integration test enabled (-Poverseer.it=true) but OVERSEER_LLM_BASE_URL "
                            + "and/or OVERSEER_LLM_MODEL are unset. Export them before running.");
        }
        Optional<LlmClient> built = OpenAiClient.fromConfig(cfg);
        assertTrue(built.isPresent(), "live config should produce a real client");

        ChatResponse r = built.get().chat(ChatRequest.singleTurn(
                cfg.model(),
                "You are a terse assistant for an automated test. Reply with the single word OK.",
                "ping"));

        assertNotNull(r.content());
        assertFalse(r.content().isBlank(), "non-empty content");
        assertFalse(r.stub(), "this is a real call, not a stub");
        // We don't assert exact content — providers vary on case, punctuation, finish_reason names.
        // The point is: the round trip works end-to-end.
        System.out.println("[integration] model="  + r.model()
                + " finish=" + r.finishReason()
                + " content=" + r.content().replace("\n", " "));
    }
}
