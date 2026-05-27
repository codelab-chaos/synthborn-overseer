package com.codelabchaos.synthoverseer.ui;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

/**
 * Typed payload for {@link OverseerPromptPage} events. The Hytale UI framework auto-populates
 * the named fields by reading element values referenced via {@code EventData.of(key, "id.Value")}
 * at event time. Matches the rpgmobs-server AdminUIData pattern.
 *
 * <p>Two fields:
 * <ul>
 *   <li>{@code action} — discriminator string set per event (e.g. {@code "send"} for the button).</li>
 *   <li>{@code prompt} — the current text in the input field, captured via the *reference key*
 *       {@code "@Prompt"} pointing at {@code "#PromptField.Value"}. The `@` prefix is what
 *       tells the framework to resolve the selector at event-fire time. Static (non-`@`) keys
 *       like {@code "Action"} are passed through as literals; reference (`@`-prefixed) keys
 *       are dereferenced. The codec entry below must use the same `@`-prefixed name or the
 *       framework will not bind the resolved value to this field.</li>
 * </ul>
 */
public final class OverseerPromptData {

    public String action;
    public String prompt;

    // Codec key naming: static keys must start with an uppercase letter; reference keys must
    // start with `@`. See KeyedCodec javadoc and `_references/hytale-api-handbooks/hytale-docs/
    // src/content/docs/gui/pages.md`.
    public static final BuilderCodec<OverseerPromptData> CODEC = BuilderCodec
            .builder(OverseerPromptData.class, OverseerPromptData::new)
            .append(new KeyedCodec<>("Action", Codec.STRING),
                    (d, v) -> d.action = v, d -> d.action)
            .add()
            .append(new KeyedCodec<>("@Prompt", Codec.STRING),
                    (d, v) -> d.prompt = v, d -> d.prompt)
            .add()
            .build();

    public OverseerPromptData() {}
}
