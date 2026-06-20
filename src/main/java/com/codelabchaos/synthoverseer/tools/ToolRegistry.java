package com.codelabchaos.synthoverseer.tools;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Registry of {@link Tool}s the LLM can call. Tools are advertised only when their
 * {@link Tool#enabled(OverseerConfig)} returns true. The default posture is opt-out:
 * registered tools ship enabled unless an operator disables a specific surface.
 *
 * <h2>Wire contract</h2>
 *
 * {@link #toolsJsonForRequest(OverseerConfig)} produces the {@code tools[]} array for the
 * OpenAI {@code /chat/completions} request body. Disabled tools are omitted entirely.
 *
 * <p>{@link #execute(OverseerConfig, String, String, ToolCallContext)} runs a single tool by
 * name with parsed JSON arguments and returns the string the LLM will see. Errors —
 * not-found, disabled, malformed args, tool throws — are converted to a
 * {@code "tool error: …"} string so the LLM can react gracefully without the conversation
 * aborting.
 *
 * <h2>Threading</h2>
 *
 * Called on the {@code Overseer-LLM} executor thread by {@link
 * com.codelabchaos.synthoverseer.llm.PromptPipeline} during its tool-call loop. Tools that
 * need world-thread access hop themselves via {@code ToolCallContext.world().execute(...)}
 * — see {@link ToolCallContext}.
 */
public final class ToolRegistry {

    private static final Logger LOG = Logger.getLogger(ToolRegistry.class.getName());

    private final Map<String, Tool> byName;

    public ToolRegistry(@Nonnull List<Tool> tools) {
        Map<String, Tool> m = new LinkedHashMap<>();
        for (Tool t : tools) {
            if (m.putIfAbsent(t.name(), t) != null) {
                throw new IllegalStateException("Duplicate tool name: " + t.name());
            }
        }
        this.byName = Collections.unmodifiableMap(m);
    }

    @Nonnull
    public List<Tool> all() {
        return List.copyOf(byName.values());
    }

    @Nonnull
    public List<Tool> enabled(@Nonnull OverseerConfig config) {
        return enabled(config, null);
    }

    @Nonnull
    public List<Tool> enabled(@Nonnull OverseerConfig config, @Nullable Set<String> allowedNames) {
        List<Tool> out = new ArrayList<>(byName.size());
        for (Tool t : byName.values()) {
            if (allowedNames != null && !allowedNames.contains(t.name())) continue;
            if (t.enabled(config)) out.add(t);
        }
        return out;
    }

    @Nullable
    public Tool find(@Nonnull String name) {
        return byName.get(name);
    }

    /**
     * Build the {@code tools[]} JSON array the OpenAI API expects in the request body. Empty
     * array if no tools are enabled — caller should then omit the {@code tools} field entirely
     * (see {@link #hasEnabledTools(OverseerConfig)}) so we don't waste tokens advertising a
     * zero-length list.
     */
    @Nonnull
    public String toolsJsonForRequest(@Nonnull OverseerConfig config) {
        return toolsJsonForRequest(config, null);
    }

    @Nonnull
    public String toolsJsonForRequest(@Nonnull OverseerConfig config, @Nullable Set<String> allowedNames) {
        List<Tool> enabled = enabled(config, allowedNames);
        if (enabled.isEmpty()) return "[]";
        StringBuilder out = new StringBuilder();
        out.append('[');
        for (int i = 0; i < enabled.size(); i++) {
            if (i > 0) out.append(',');
            Tool t = enabled.get(i);
            out.append("{\"type\":\"function\",\"function\":{")
                    .append("\"name\":\"").append(Json.escape(t.name())).append("\",")
                    .append("\"description\":\"").append(Json.escape(descriptionForModel(t))).append("\",")
                    .append("\"parameters\":").append(t.parameterSchemaJson())
                    .append("}}");
        }
        out.append(']');
        return out.toString();
    }

    public boolean hasEnabledTools(@Nonnull OverseerConfig config) {
        return hasEnabledTools(config, null);
    }

    public boolean hasEnabledTools(@Nonnull OverseerConfig config, @Nullable Set<String> allowedNames) {
        for (Tool t : byName.values()) {
            if (allowedNames != null && !allowedNames.contains(t.name())) continue;
            if (t.enabled(config)) return true;
        }
        return false;
    }

    @Nonnull
    private static String descriptionForModel(@Nonnull Tool tool) {
        double cost = tool.budgetCost();
        if (Math.abs(cost - 1.0D) < 0.0001D) return tool.description();
        return tool.description() + " Tool budget cost: " + formatCost(cost)
                + " (script-skill tool; lower cost than standard tools).";
    }

    @Nonnull
    private static String formatCost(double cost) {
        if (Math.abs(cost - Math.rint(cost)) < 0.0001D) {
            return Long.toString(Math.round(cost));
        }
        String s = Double.toString(cost);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    /**
     * Execute one tool call. Returns the string the LLM will see in the tool-result message.
     * Never throws — every failure mode becomes a {@code "tool error: …"} reply so the
     * conversation can continue.
     */
    @Nonnull
    public String execute(@Nonnull OverseerConfig config,
                          @Nonnull String name,
                          @Nonnull String argumentsJson,
                          @Nonnull ToolCallContext ctx) {
        Tool tool = byName.get(name);
        if (tool == null) {
            LOG.warning("[tool-registry] LLM called unknown tool '" + name + "'");
            return "tool error: no such tool '" + name + "'";
        }
        if (!tool.enabled(config)) {
            LOG.warning("[tool-registry] LLM called disabled tool '" + name
                    + "' — refusing. Enable with overseer.tool." + name + ".enabled=true");
            return "tool error: tool '" + name + "' is disabled by server configuration";
        }

        Map<String, Object> args;
        try {
            args = parseArgs(argumentsJson);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "[tool-registry] '" + name + "' args parse failed: " + argumentsJson, e);
            return "tool error: arguments were not valid JSON object: " + e.getMessage();
        }

        long t0 = System.currentTimeMillis();
        try {
            String result = tool.execute(ctx, args);
            long elapsed = System.currentTimeMillis() - t0;
            if (result == null || result.isEmpty()) result = "(no result)";
            LOG.info("[tool-registry] " + name + " ok in " + elapsed + "ms (result-len=" + result.length() + ")");
            return result;
        } catch (Throwable e) {
            long elapsed = System.currentTimeMillis() - t0;
            LOG.log(Level.WARNING, "[tool-registry] " + name + " threw after " + elapsed + "ms", e);
            return "tool error: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseArgs(@Nonnull String json) {
        if (json.isBlank()) return Map.of();
        Object parsed = Json.parse(json);
        if (parsed instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        throw new IllegalArgumentException("expected JSON object, got " + (parsed == null ? "null" : parsed.getClass().getSimpleName()));
    }
}
