package com.codelabchaos.synthoverseer.config;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Property reader overlay for a dotenv file. JVM system properties still win, real
 * process environment variables win over the file, and the file wins over JSON config.
 */
public final class EnvFilePropertyReader implements PropertyReader {
    private static final Logger LOG = Logger.getLogger(EnvFilePropertyReader.class.getName());

    private final PropertyReader delegate;
    private final Map<String, String> envFile;

    private EnvFilePropertyReader(@Nonnull PropertyReader delegate, @Nonnull Map<String, String> envFile) {
        this.delegate = delegate;
        this.envFile = Map.copyOf(envFile);
    }

    @Nonnull
    public static PropertyReader overlay(@Nonnull PropertyReader delegate, @Nullable Path path) {
        Map<String, String> parsed = load(path);
        if (parsed.isEmpty()) return delegate;
        return new EnvFilePropertyReader(delegate, parsed);
    }

    @Nonnull
    public static Map<String, String> load(@Nullable Path path) {
        if (path == null || !Files.isRegularFile(path)) return Map.of();
        try {
            Map<String, String> out = new LinkedHashMap<>();
            int lineNo = 0;
            for (String line : Files.readAllLines(path)) {
                lineNo++;
                ParsedLine parsed = parseLine(line, lineNo);
                if (parsed != null) out.put(parsed.key(), parsed.value());
            }
            return Map.copyOf(out);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "SynthOverseer .env at " + path + " could not be read: " + e.getMessage());
            return Map.of();
        }
    }

    @Override
    public String getProperty(String name) {
        return delegate.getProperty(name);
    }

    @Override
    public String getEnv(String name) {
        String live = delegate.getEnv(name);
        if (live != null && !live.isBlank()) return live;
        return envFile.get(name);
    }

    @Override
    public Map<String, String> propertiesWithPrefix(String prefix) {
        return delegate.propertiesWithPrefix(prefix);
    }

    @Nullable
    private static ParsedLine parseLine(@Nonnull String raw, int lineNo) {
        String line = raw.strip();
        if (line.isEmpty() || line.startsWith("#")) return null;
        if (line.startsWith("export ")) line = line.substring("export ".length()).stripLeading();

        int eq = line.indexOf('=');
        if (eq <= 0) {
            LOG.warning("Ignoring malformed SynthOverseer .env line " + lineNo + " (expected KEY=value)");
            return null;
        }

        String key = line.substring(0, eq).trim();
        if (!isValidKey(key)) {
            LOG.warning("Ignoring malformed SynthOverseer .env line " + lineNo + " (bad key)");
            return null;
        }

        String value = line.substring(eq + 1).stripLeading();
        return new ParsedLine(key, parseValue(value));
    }

    @Nonnull
    private static String parseValue(@Nonnull String raw) {
        if (raw.isEmpty()) return "";
        char quote = raw.charAt(0);
        if (quote == '"' || quote == '\'') {
            StringBuilder out = new StringBuilder();
            boolean escaping = false;
            for (int i = 1; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (escaping) {
                    out.append(switch (c) {
                        case 'n' -> '\n';
                        case 'r' -> '\r';
                        case 't' -> '\t';
                        default -> c;
                    });
                    escaping = false;
                } else if (quote == '"' && c == '\\') {
                    escaping = true;
                } else if (c == quote) {
                    return out.toString();
                } else {
                    out.append(c);
                }
            }
            return out.toString();
        }

        int comment = raw.indexOf(" #");
        String value = comment >= 0 ? raw.substring(0, comment) : raw;
        return value.stripTrailing();
    }

    private static boolean isValidKey(@Nonnull String key) {
        if (key.isEmpty()) return false;
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            boolean ok = c == '_' || Character.isLetterOrDigit(c);
            if (!ok || (i == 0 && Character.isDigit(c))) return false;
        }
        return true;
    }

    private record ParsedLine(@Nonnull String key, @Nonnull String value) {}
}
