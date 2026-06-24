package com.codelabchaos.synthoverseer.config;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Immutable snapshot of SynthOverseer configuration at plugin-load time.
 *
 * <p>Resolution order for each value: system property → env var → default. The four LLM fields
 * (base-url, api-key, model, timeout-ms) accept either source. Per-provider context toggles
 * (`overseer.context.&lt;name&gt;.enabled`) are read only from system properties in v0; this keeps
 * the env-var → property name mapping unambiguous for provider names that contain dashes.
 *
 * <p>{@link #isStubMode()} is the source of truth for whether {@code OpenAiClient} can be
 * constructed; {@link com.codelabchaos.synthoverseer.SynthOverseerPlugin} reads it during {@code setup()}.
 *
 * <p>Field defaults match {@code mods/SynthOverseer/design.md} (the config table).
 */
public final class OverseerConfig {
    public static final String DEFAULT_BASE_URL = null;
    public static final String DEFAULT_API_KEY = "";
    public static final String DEFAULT_MODEL = null;
    public static final long DEFAULT_TIMEOUT_MS = 30_000L;

    public static final String PROP_BASE_URL = "overseer.llm.base-url";
    public static final String PROP_API_KEY = "overseer.llm.api-key";
    public static final String PROP_MODEL = "overseer.llm.model";
    public static final String PROP_TIMEOUT_MS = "overseer.llm.timeout-ms";
    /**
     * Comma-separated OpenRouter upstream-provider names, in preference order (e.g.
     * {@code "Alibaba,SiliconFlow"}). Pins which upstream serves the model. Empty = let
     * OpenRouter load-balance freely (its default). Pinning matters for prompt caching:
     * the KV cache is per-upstream, so a provider switch mid-tool-loop is a cache miss.
     */
    public static final String PROP_PROVIDER_ORDER = "overseer.llm.provider-order";
    /**
     * Whether OpenRouter may fall back to providers outside {@link #PROP_PROVIDER_ORDER}.
     * Defaults to {@code true} (OpenRouter's own default). Set {@code false} alongside a
     * provider order to hard-pin the upstream so the cache prefix survives across rounds.
     */
    public static final String PROP_ALLOW_FALLBACKS = "overseer.llm.allow-fallbacks";
    public static final String PROP_CONTEXT_PREFIX = "overseer.context.";
    public static final String PROP_CONTEXT_SUFFIX = ".enabled";
    public static final String PROP_ACTIVE_PROFILE = "overseer.profile";
    public static final String PROP_TOOL_DEFAULT_ENABLED = "overseer.tool.default-enabled";
    public static final String PROP_TOOL_PREFIX = "overseer.tool.";
    public static final String PROP_TOOL_SUFFIX = ".enabled";
    /**
     * Comma-separated head-words of console commands the {@code exec_command} tool will
     * REFUSE to dispatch. Default-allow: empty list = LLM may dispatch any command the
     * player's own permissions allow. Use this to block catastrophic-on-hallucination
     * commands like {@code op}, {@code stop}, {@code kick}.
     */
    public static final String PROP_EXEC_DENYLIST = "overseer.exec.denylist";
    public static final String PROP_EXEC_PROTECTED_HEADS = "overseer.exec.protected-heads";
    public static final String ENV_EXEC_DENYLIST = "OVERSEER_EXEC_DENYLIST";
    public static final String ENV_EXEC_PROTECTED_HEADS = "OVERSEER_EXEC_PROTECTED_HEADS";
    public static final java.util.List<String> DEFAULT_EXEC_PROTECTED_HEADS =
            java.util.List.of("os", "os-*", "osu", "undo");
    /**
     * Whether the Lua Scene DSL ({@code /os-script}, {@link com.codelabchaos.lua.LuaSandbox}) is
     * enabled. Default-ON so Lua scripting is available unless an operator opts out.
     * Resolution: property → env → file → default.
     */
    public static final String PROP_LUASCRIPT_ENABLED = "overseer.luascript.enabled";
    public static final String ENV_LUASCRIPT_ENABLED = "OVERSEER_LUASCRIPT_ENABLED";
    public static final boolean DEFAULT_LUASCRIPT_ENABLED = true;

    public static final String ENV_BASE_URL = "OVERSEER_LLM_BASE_URL";
    public static final String ENV_API_KEY = "OVERSEER_LLM_API_KEY";
    public static final String ENV_MODEL = "OVERSEER_LLM_MODEL";
    public static final String ENV_TIMEOUT_MS = "OVERSEER_LLM_TIMEOUT_MS";
    public static final String ENV_PROVIDER_ORDER = "OVERSEER_LLM_PROVIDER_ORDER";
    public static final String ENV_ALLOW_FALLBACKS = "OVERSEER_LLM_ALLOW_FALLBACKS";
    public static final String ENV_ACTIVE_PROFILE = "OVERSEER_PROFILE";
    public static final String ENV_TOOL_DEFAULT_ENABLED = "OVERSEER_TOOL_DEFAULT_ENABLED";

    /** OpenRouter's own default when no provider routing is configured. */
    public static final boolean DEFAULT_ALLOW_FALLBACKS = true;
    /** Default posture for registered tools when no explicit per-tool override is present. */
    public static final boolean DEFAULT_TOOL_DEFAULT_ENABLED = true;

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final long timeoutMs;
    private final java.util.List<String> providerOrder;
    private final boolean allowFallbacks;
    private final String activeProfile;
    private final boolean toolDefaultEnabled;
    private final Map<String, Boolean> contextOverrides;
    private final Map<String, Boolean> toolOverrides;
    private final java.util.Set<String> execDenylist;
    private final java.util.List<String> execProtectedHeads;
    private final boolean luaScriptEnabled;

    private OverseerConfig(String baseUrl, String apiKey, String model, long timeoutMs,
                           java.util.List<String> providerOrder, boolean allowFallbacks,
                           String activeProfile,
                           boolean toolDefaultEnabled,
                           Map<String, Boolean> contextOverrides,
                           Map<String, Boolean> toolOverrides,
                           java.util.Set<String> execDenylist,
                           java.util.List<String> execProtectedHeads,
                           boolean luaScriptEnabled) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.timeoutMs = timeoutMs;
        this.providerOrder = java.util.List.copyOf(providerOrder);
        this.allowFallbacks = allowFallbacks;
        this.activeProfile = activeProfile == null ? "" : activeProfile;
        this.toolDefaultEnabled = toolDefaultEnabled;
        this.contextOverrides = Collections.unmodifiableMap(new HashMap<>(contextOverrides));
        this.toolOverrides = Collections.unmodifiableMap(new HashMap<>(toolOverrides));
        this.execDenylist = java.util.Set.copyOf(execDenylist);
        this.execProtectedHeads = java.util.List.copyOf(execProtectedHeads);
        this.luaScriptEnabled = luaScriptEnabled;
    }

    /** Load configuration from the live JVM (system properties + env vars only). */
    public static OverseerConfig load() {
        return load(SystemPropertyReader.INSTANCE, ConfigFileSource.EMPTY);
    }

    /** Load configuration with an explicit config-file source layered in. */
    public static OverseerConfig load(@javax.annotation.Nonnull PropertyReader reader,
                                      @javax.annotation.Nonnull ConfigFileSource file) {
        String baseUrl = firstNonBlank(reader, file, PROP_BASE_URL, ENV_BASE_URL, "llm.base-url", DEFAULT_BASE_URL);
        String apiKey = firstNonBlank(reader, file, PROP_API_KEY, ENV_API_KEY, "llm.api-key", DEFAULT_API_KEY);
        String model = firstNonBlank(reader, file, PROP_MODEL, ENV_MODEL, "llm.model", DEFAULT_MODEL);

        String timeoutRaw = firstNonBlank(reader, file, PROP_TIMEOUT_MS, ENV_TIMEOUT_MS, "llm.timeout-ms", null);
        long timeoutMs = parsePositiveLong(timeoutRaw, DEFAULT_TIMEOUT_MS);

        // Provider routing (OpenRouter): property/env are comma-separated; the file uses a
        // JSON string array under llm.provider-order. Property/env win over the file.
        java.util.List<String> providerOrder;
        String providerRaw = reader.getProperty(PROP_PROVIDER_ORDER);
        if (isBlank(providerRaw)) providerRaw = reader.getEnv(ENV_PROVIDER_ORDER);
        if (!isBlank(providerRaw)) {
            providerOrder = splitCsv(providerRaw);
        } else {
            providerOrder = new java.util.ArrayList<>();
            for (String s : file.getStringList("llm.provider-order")) {
                String t = s.trim();
                if (!t.isEmpty()) providerOrder.add(t);
            }
        }

        Boolean allowFb = parseBooleanOrNull(reader.getProperty(PROP_ALLOW_FALLBACKS));
        if (allowFb == null) allowFb = parseBooleanOrNull(reader.getEnv(ENV_ALLOW_FALLBACKS));
        if (allowFb == null) allowFb = file.getBoolean("llm.allow-fallbacks");
        boolean allowFallbacks = allowFb != null ? allowFb : DEFAULT_ALLOW_FALLBACKS;

        Map<String, Boolean> overrides = new HashMap<>();
        // File first, so system properties override file entries for the same provider.
        overrides.putAll(file.contextOverrides());
        for (var entry : reader.propertiesWithPrefix(PROP_CONTEXT_PREFIX).entrySet()) {
            String key = entry.getKey();
            if (!key.endsWith(PROP_CONTEXT_SUFFIX)) continue;
            String providerName = key.substring(
                    PROP_CONTEXT_PREFIX.length(),
                    key.length() - PROP_CONTEXT_SUFFIX.length());
            if (providerName.isEmpty()) continue;
            overrides.put(providerName, parseBoolean(entry.getValue()));
        }

        String activeProfile = firstNonBlank(reader, file, PROP_ACTIVE_PROFILE, ENV_ACTIVE_PROFILE,
                "active-profile", "");

        Boolean toolDefault = parseBooleanOrNull(reader.getProperty(PROP_TOOL_DEFAULT_ENABLED));
        if (toolDefault == null) toolDefault = parseBooleanOrNull(reader.getEnv(ENV_TOOL_DEFAULT_ENABLED));
        if (toolDefault == null) toolDefault = file.getBoolean("tools.default-enabled");
        if (toolDefault == null) toolDefault = file.getBoolean("tool-default-enabled");
        boolean toolDefaultEnabled = toolDefault != null ? toolDefault : DEFAULT_TOOL_DEFAULT_ENABLED;

        Map<String, Boolean> toolOverrides = new HashMap<>();
        if (!isBlank(activeProfile)) {
            toolOverrides.putAll(file.profileToolOverrides(activeProfile));
        }
        toolOverrides.putAll(file.toolOverrides());
        for (var entry : reader.propertiesWithPrefix(PROP_TOOL_PREFIX).entrySet()) {
            String key = entry.getKey();
            if (!key.endsWith(PROP_TOOL_SUFFIX)) continue;
            String toolName = key.substring(
                    PROP_TOOL_PREFIX.length(),
                    key.length() - PROP_TOOL_SUFFIX.length());
            if (toolName.isEmpty()) continue;
            toolOverrides.put(toolName, parseBoolean(entry.getValue()));
        }

        // exec_command denylist: head-words of console commands the tool will REFUSE.
        // Default-allow: empty list = LLM may dispatch anything the player's permissions
        // allow. Operator opts in to denials for catastrophic-on-hallucination commands.
        // System property = comma-separated; config-file = JSON array under "exec.denylist".
        java.util.Set<String> execDenylist = new java.util.HashSet<>();
        for (String s : file.getStringList("exec.denylist")) {
            String t = s.trim().toLowerCase();
            if (!t.isEmpty()) execDenylist.add(t);
        }
        String execRaw = reader.getProperty(PROP_EXEC_DENYLIST);
        if (execRaw == null || execRaw.isBlank()) execRaw = reader.getEnv(ENV_EXEC_DENYLIST);
        if (execRaw != null && !execRaw.isBlank()) {
            for (String s : execRaw.split(",")) {
                String t = s.trim().toLowerCase();
                if (!t.isEmpty()) execDenylist.add(t);
            }
        }

        // exec_command protected heads: commands hidden from list_commands / prompt primers
        // and refused at execution time. Unlike denylist, this has a safe default because it
        // prevents recursive SynthOverseer command dispatch through the raw bridge.
        java.util.List<String> execProtectedHeads = new java.util.ArrayList<>(DEFAULT_EXEC_PROTECTED_HEADS);
        java.util.List<String> protectedFromFile = normalizedList(file.getStringList("exec.protected-heads"));
        if (!protectedFromFile.isEmpty()) execProtectedHeads = protectedFromFile;
        String protectedRaw = reader.getProperty(PROP_EXEC_PROTECTED_HEADS);
        if (isBlank(protectedRaw)) protectedRaw = reader.getEnv(ENV_EXEC_PROTECTED_HEADS);
        if (!isBlank(protectedRaw)) execProtectedHeads = splitCsv(protectedRaw);

        // Lua Scene DSL toggle. Default-ON (DEFAULT_LUASCRIPT_ENABLED). property → env → file.
        Boolean luaEnabled = parseBooleanOrNull(reader.getProperty(PROP_LUASCRIPT_ENABLED));
        if (luaEnabled == null) luaEnabled = parseBooleanOrNull(reader.getEnv(ENV_LUASCRIPT_ENABLED));
        if (luaEnabled == null) luaEnabled = file.getBoolean("luascript.enabled");
        boolean luaScriptEnabled = luaEnabled != null ? luaEnabled : DEFAULT_LUASCRIPT_ENABLED;

        return new OverseerConfig(baseUrl, apiKey, model, timeoutMs, providerOrder, allowFallbacks,
                activeProfile, toolDefaultEnabled,
                overrides, toolOverrides, execDenylist, execProtectedHeads, luaScriptEnabled);
    }

    /** Backwards-compatible overload; equivalent to {@code load(reader, ConfigFileSource.EMPTY)}. */
    public static OverseerConfig load(@javax.annotation.Nonnull PropertyReader reader) {
        return load(reader, ConfigFileSource.EMPTY);
    }

    public String baseUrl() { return baseUrl; }

    public String apiKey() { return apiKey; }

    public String model() { return model; }

    public long timeoutMs() { return timeoutMs; }

    /**
     * OpenRouter upstream-provider preference order. Empty = no pinning (let OpenRouter
     * load-balance). Consumed by {@code OpenAiClient} to build the request's {@code provider}
     * routing field.
     */
    public java.util.List<String> providerOrder() { return providerOrder; }

    /** Whether OpenRouter may use providers outside {@link #providerOrder()}. */
    public boolean allowFallbacks() { return allowFallbacks; }

    /** Selected config profile, e.g. {@code creator}; blank means no profile bundle. */
    public String activeProfile() { return activeProfile; }

    /**
     * Global fallback for registered tools with no explicit per-tool override. Set false for
     * one-tool-at-a-time training saves, then enable only the tool under test.
     */
    public boolean toolDefaultEnabled() { return toolDefaultEnabled; }

    /** Provider-name → explicit-toggle map. Absent means "use the provider's own default". */
    public Map<String, Boolean> contextOverrides() { return contextOverrides; }

    /** Tool-name → explicit-toggle map. Absent means "use the tool's own default" (typically false). */
    public Map<String, Boolean> toolOverrides() { return toolOverrides; }

    /** Head-words of console commands the exec_command tool will refuse. Empty = no restriction. */
    public java.util.Set<String> execDenylist() { return execDenylist; }

    /** Head-word patterns hidden/refused by the raw exec bridge, e.g. {@code os-*}. */
    public java.util.List<String> execProtectedHeads() { return execProtectedHeads; }

    /** Whether the Lua Scene DSL ({@code /os-script}) is enabled. Default-ON. */
    public boolean isLuaScriptEnabled() { return luaScriptEnabled; }

    /**
     * Whether the LLM client should fall back to the stub. Stub-mode applies whenever the
     * caller hasn't supplied both a base URL and a model — without those two, we have no
     * service to talk to.
     */
    public boolean isStubMode() {
        return isBlank(baseUrl) || isBlank(model);
    }

    /** Lookup helper for {@code ContextProvider.enabled(config)}. */
    public boolean isContextProviderEnabled(String providerName, boolean defaultValue) {
        return contextOverrides.getOrDefault(providerName, defaultValue);
    }

    /**
     * Lookup helper for {@code Tool.enabled(config)}. Default-deny: tools are off unless
     * explicitly enabled by config. Pass {@code false} for {@code defaultValue} from tool
     * implementations to honor that contract.
     */
    public boolean isToolEnabled(String toolName, boolean defaultValue) {
        Boolean override = toolOverrides.get(toolName);
        if (override != null) return override;
        return toolDefaultEnabled && defaultValue;
    }

    private static String firstNonBlank(PropertyReader r, ConfigFileSource file,
                                        String prop, String env, String fileKey, String fallback) {
        String v = r.getProperty(prop);
        if (!isBlank(v)) return v;
        v = r.getEnv(env);
        if (!isBlank(v)) return v;
        v = file.getString(fileKey);
        if (!isBlank(v)) return v;
        return fallback;
    }

    private static long parsePositiveLong(String raw, long fallback) {
        if (isBlank(raw)) return fallback;
        try {
            long parsed = Long.parseLong(raw.trim());
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static boolean parseBoolean(String raw) {
        if (raw == null) return false;
        return Boolean.parseBoolean(raw.trim());
    }

    /** Parse "true"/"false" (case-insensitive). {@code null} when unset/blank/unrecognised. */
    private static Boolean parseBooleanOrNull(String raw) {
        if (isBlank(raw)) return null;
        String t = raw.trim();
        if (t.equalsIgnoreCase("true")) return Boolean.TRUE;
        if (t.equalsIgnoreCase("false")) return Boolean.FALSE;
        return null;
    }

    /** Split a comma-separated list into trimmed, non-empty entries. */
    private static java.util.List<String> splitCsv(String raw) {
        if (raw == null) return java.util.List.of();
        return normalizedList(java.util.Arrays.asList(raw.split(",")));
    }

    private static java.util.List<String> normalizedList(java.util.List<String> raw) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null) return out;
        for (String s : raw) {
            String t = s.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
