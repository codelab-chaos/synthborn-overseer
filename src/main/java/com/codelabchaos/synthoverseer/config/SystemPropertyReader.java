package com.codelabchaos.synthoverseer.config;

import java.util.HashMap;
import java.util.Map;

/**
 * Production {@link PropertyReader} that delegates to {@link System#getProperty} and
 * {@link System#getenv}.
 */
public final class SystemPropertyReader implements PropertyReader {
    public static final SystemPropertyReader INSTANCE = new SystemPropertyReader();

    private SystemPropertyReader() {}

    @Override
    public String getProperty(String name) {
        return System.getProperty(name);
    }

    @Override
    public String getEnv(String name) {
        return System.getenv(name);
    }

    @Override
    public Map<String, String> propertiesWithPrefix(String prefix) {
        Map<String, String> out = new HashMap<>();
        for (String key : System.getProperties().stringPropertyNames()) {
            if (key.startsWith(prefix)) {
                String value = System.getProperty(key);
                if (value != null) out.put(key, value);
            }
        }
        return out;
    }
}
