package com.codelabchaos.synthoverseer.context;

import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Tiny templating helper backing {@link ContextProvider} implementations. A template is a
 * JSON document on the classpath with shape:
 *
 * <pre>{@code
 * {
 *   "_doc": "optional, free-form",
 *   "name": "player-info",
 *   "template": "[player-info] name=\"{name}\" position=({x}, {y}, {z}) ..."
 * }
 * }</pre>
 *
 * <p>{@link #render(Map)} substitutes {@code {key}} placeholders with the supplied values
 * (Object.toString). Unknown placeholders pass through unchanged so a templating typo doesn't
 * silently drop content from the prompt — easier to spot in logs.
 *
 * <p>This is intentionally simple. If we ever need conditionals, loops, or i18n, we'll swap
 * for a real templating engine. For now the goal is: a designer can edit prompt phrasing in
 * a JSON file and reload the plugin without touching Java code.
 */
public final class PromptTemplate {

    private final String name;
    private final String template;

    PromptTemplate(@Nonnull String name, @Nonnull String template) {
        this.name = name;
        this.template = template;
    }

    /** Load a template from a classpath resource path (e.g. {@code "/synthoverseer/prompts/player-info.json"}). */
    @Nonnull
    public static PromptTemplate fromResource(@Nonnull String resourcePath) {
        try (InputStream in = PromptTemplate.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IllegalStateException("Prompt template resource not found: " + resourcePath);
            }
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Object root = Json.parse(body);
            String name = Json.getString(root, "name");
            String template = Json.getString(root, "template");
            if (name == null || template == null) {
                throw new IllegalStateException("Prompt template " + resourcePath
                        + " must define 'name' and 'template' fields");
            }
            return new PromptTemplate(name, template);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read prompt template " + resourcePath, e);
        }
    }

    @Nonnull
    public String name() {
        return name;
    }

    /**
     * Substitute {@code {key}} placeholders with values from the map. Keys not present in the
     * map are left as literal {@code {key}} text (intentional — surfaces typos at read time).
     */
    @Nonnull
    public String render(@Nonnull Map<String, ?> values) {
        StringBuilder out = new StringBuilder(template.length() + 64);
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (c != '{') {
                out.append(c);
                i++;
                continue;
            }
            int end = template.indexOf('}', i + 1);
            if (end < 0) {
                out.append(template, i, template.length());
                break;
            }
            String key = template.substring(i + 1, end);
            Object v = values.get(key);
            if (v == null) {
                out.append('{').append(key).append('}');
            } else {
                out.append(v);
            }
            i = end + 1;
        }
        return out.toString();
    }
}
