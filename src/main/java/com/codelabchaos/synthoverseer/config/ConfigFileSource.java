package com.codelabchaos.synthoverseer.config;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;

/**
 * Read-only view of an on-disk SynthOverseer config file. Empty when no file exists, when
 * the file fails to parse, or in tests that don't want a file source. {@link OverseerConfig}
 * treats {@code null} returns the same as "unset" — the next source in the resolution chain
 * gets a chance.
 */
public interface ConfigFileSource {
    /** A {@code ConfigFileSource} with no values; the default when no config file exists. */
    ConfigFileSource EMPTY = new ConfigFileSource() {
        @Override public String getString(String dottedKey) { return null; }
        @Override public Long getLong(String dottedKey) { return null; }
        @Override public Map<String, Boolean> contextOverrides() { return Map.of(); }
        @Override public Map<String, Boolean> toolOverrides() { return Map.of(); }
        @Override public java.util.List<String> getStringList(String dottedKey) { return java.util.List.of(); }
    };

    /**
     * Look up a string value by dotted key (e.g. {@code "llm.base-url"}).
     * The {@code overseer.} prefix on system-property names is stripped — the file schema
     * starts at the {@code llm}/{@code context} subtree.
     */
    @Nullable
    String getString(@Nonnull String dottedKey);

    /** Same as {@link #getString(String)} but parsed as a long. {@code null} on miss or parse failure. */
    @Nullable
    Long getLong(@Nonnull String dottedKey);

    /**
     * Read a boolean value by dotted key (e.g. {@code "llm.allow-fallbacks"}). {@code null}
     * on miss or when the value is neither a JSON boolean nor a parseable string. Default
     * implementation returns {@code null} so existing/anonymous sources need not override it.
     */
    @Nullable
    default Boolean getBoolean(@Nonnull String dottedKey) { return null; }

    /** Flat map of all configured {@code context.<name>.enabled} entries, by provider name. */
    @Nonnull
    Map<String, Boolean> contextOverrides();

    /** Flat map of all configured {@code tool.<name>.enabled} entries, by tool name. */
    @Nonnull
    Map<String, Boolean> toolOverrides();

    /**
     * Flat map of all configured {@code profiles.<profile>.tool.<name>.enabled} entries.
     * Profiles provide named tool bundles; top-level {@link #toolOverrides()} can still
     * override individual entries.
     */
    @Nonnull
    default Map<String, Boolean> profileToolOverrides(@Nonnull String profileName) { return Map.of(); }

    /**
     * Read a string-list value by dotted key, e.g. {@code "exec.allowlist"} returning the
     * JSON array under that key. Returns an empty list when the key is absent or the value
     * isn't a list. Used for the console-command allowlist; intentionally permissive so a
     * missing key never throws.
     */
    @Nonnull
    java.util.List<String> getStringList(@Nonnull String dottedKey);
}
