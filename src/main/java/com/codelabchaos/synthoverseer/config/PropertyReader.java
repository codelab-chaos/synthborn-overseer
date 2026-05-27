package com.codelabchaos.synthoverseer.config;

import java.util.Map;

/**
 * Thin seam over {@link System#getProperty(String)} and {@link System#getenv(String)}.
 *
 * <p>Production code uses {@link SystemPropertyReader#INSTANCE}; tests can stub with
 * {@link MapPropertyReader} or any in-process double, no JVM-wide mutation required.
 */
public interface PropertyReader {
    /** @return the system property value for {@code name}, or {@code null}/blank if unset. */
    String getProperty(String name);

    /** @return the env var value for {@code name}, or {@code null}/blank if unset. */
    String getEnv(String name);

    /** @return all system properties whose key starts with {@code prefix}. Never null. */
    Map<String, String> propertiesWithPrefix(String prefix);
}
