package com.codelabchaos.synthoverseer.config;

import java.util.HashMap;
import java.util.Map;

/**
 * Test double for {@link PropertyReader} backed by in-memory maps. Lets tests express
 * "this property is set to X, this env var is set to Y" without mutating JVM-wide state.
 */
public final class MapPropertyReader implements PropertyReader {
    private final Map<String, String> properties;
    private final Map<String, String> env;

    public MapPropertyReader(Map<String, String> properties, Map<String, String> env) {
        this.properties = Map.copyOf(properties);
        this.env = Map.copyOf(env);
    }

    public static MapPropertyReader empty() {
        return new MapPropertyReader(Map.of(), Map.of());
    }

    @Override
    public String getProperty(String name) {
        return properties.get(name);
    }

    @Override
    public String getEnv(String name) {
        return env.get(name);
    }

    @Override
    public Map<String, String> propertiesWithPrefix(String prefix) {
        Map<String, String> out = new HashMap<>();
        for (var entry : properties.entrySet()) {
            if (entry.getKey().startsWith(prefix)) out.put(entry.getKey(), entry.getValue());
        }
        return out;
    }
}
