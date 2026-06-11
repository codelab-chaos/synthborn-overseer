package com.codelabchaos.synthoverseer.scene;

import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The Overseer's own script folder — the "create and re-use scripts" feature
 * (see {@code overseer-docs/dsl-research.md} §12.6). Each script is a JSON envelope
 * ({@link OverseerScript}) under {@code <save>/mods/synthoverseer/scripts/<name>.json}.
 *
 * <p>Read path ({@link #all()}, {@link #get(String)}) backs {@code /os-script list|run} today
 * and the {@code run_scene}/{@code list_scenes} LLM tools later. Write path ({@link #save})
 * persists scripts the Overseer authors via the same envelope format, so create-and-reuse is
 * one folder and one schema.
 *
 * <p>Thread-safe via a coarse monitor; volumes are tiny (a handful of files, reloaded on demand).
 */
public final class ScriptCatalog {

    private static final Logger LOG = Logger.getLogger(ScriptCatalog.class.getName());

    /** Bundled starter scripts seeded into the folder on first load if not already present. */
    private static final String[] SEED_SCRIPTS = {
            "hello.json",
            "look_marker_tick.json"
    };
    private static final String SEED_RESOURCE_DIR = "/synthoverseer/scripts/";

    private final Path dir;
    private final Map<String, OverseerScript> byName = new LinkedHashMap<>();

    private ScriptCatalog(@Nonnull Path dir) {
        this.dir = dir;
    }

    /** Load (and create if absent) the scripts folder, parsing every {@code *.json} envelope. */
    @Nonnull
    public static ScriptCatalog load(@Nonnull Path scriptsDir) {
        ScriptCatalog catalog = new ScriptCatalog(scriptsDir);
        catalog.reload();
        return catalog;
    }

    /** Re-scan the folder from disk. Malformed files are skipped with a warning, not fatal. */
    public synchronized void reload() {
        byName.clear();
        try {
            Files.createDirectories(dir);
            seedDefaults();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.json")) {
                for (Path file : stream) {
                    try {
                        OverseerScript script = parse(file);
                        byName.put(key(script.name()), script);
                    } catch (Exception e) {
                        LOG.warning("[scripts] skip " + file.getFileName() + ": " + e.getMessage());
                    }
                }
            }
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[scripts] failed to scan " + dir, e);
        }
    }

    /**
     * Copy bundled starter scripts into the folder if they aren't already on disk. Lets the
     * sample(s) ship inside the jar and survive a jar-only remote deploy (which doesn't run the
     * gradle {@code deploy} Copy task). Never overwrites an existing file, so Overseer- or
     * operator-edited scripts are preserved.
     */
    private void seedDefaults() {
        for (String name : SEED_SCRIPTS) {
            Path target = dir.resolve(name);
            if (Files.exists(target)) {
                continue;
            }
            try (InputStream in = ScriptCatalog.class.getResourceAsStream(SEED_RESOURCE_DIR + name)) {
                if (in == null) {
                    LOG.warning("[scripts] bundled seed not found: " + SEED_RESOURCE_DIR + name);
                    continue;
                }
                Files.copy(in, target);
                LOG.info("[scripts] seeded bundled script " + name + " -> " + target);
            } catch (IOException e) {
                LOG.warning("[scripts] failed to seed " + name + ": " + e.getMessage());
            }
        }
    }

    @Nonnull
    private static OverseerScript parse(@Nonnull Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        Object tree = Json.parse(text);
        if (!(tree instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("not a JSON object");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) map;
        return OverseerScript.fromJson(root);
    }

    @Nullable
    public synchronized OverseerScript get(@Nonnull String name) {
        return byName.get(key(name));
    }

    @Nonnull
    public synchronized List<OverseerScript> all() {
        return new ArrayList<>(byName.values());
    }

    @Nonnull
    public Path dir() {
        return dir;
    }

    /**
     * Persist a script as {@code <name>.json} and register it in memory. Reuses the same
     * envelope the read path consumes. Used by the future {@code save_scene} tool.
     */
    public synchronized void save(@Nonnull OverseerScript script) throws IOException {
        Files.createDirectories(dir);
        Path out = dir.resolve(sanitize(script.name()) + ".json");
        Files.writeString(out, toJson(script), StandardCharsets.UTF_8);
        byName.put(key(script.name()), script);
    }

    /**
     * Delete a script by name: drop it from memory and remove its {@code <name>.json} file.
     * Returns true if anything was removed. Used by the {@code delete_script} tool.
     */
    public synchronized boolean delete(@Nonnull String name) throws IOException {
        OverseerScript removed = byName.remove(key(name));
        boolean fileDeleted = Files.deleteIfExists(dir.resolve(sanitize(name) + ".json"));
        return removed != null || fileDeleted;
    }

    @Nonnull
    private static String key(@Nonnull String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    @Nonnull
    private static String sanitize(@Nonnull String name) {
        return name.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    @Nonnull
    private static String toJson(@Nonnull OverseerScript s) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\n");
        sb.append("  \"name\": \"").append(Json.escape(s.name())).append("\",\n");
        sb.append("  \"description\": \"").append(Json.escape(s.description())).append("\",\n");
        sb.append("  \"version\": ").append(s.version()).append(",\n");
        sb.append("  \"params\": [");
        for (int i = 0; i < s.params().size(); i++) {
            OverseerScript.Param p = s.params().get(i);
            if (i > 0) sb.append(", ");
            sb.append("{ \"name\": \"").append(Json.escape(p.name()))
                    .append("\", \"type\": \"").append(Json.escape(p.type())).append("\"");
            if (p.defaultValue() != null) {
                sb.append(", \"default\": ").append(scalar(p.defaultValue()));
            }
            sb.append(" }");
        }
        sb.append("],\n");
        sb.append("  \"lua\": [\n");
        String[] lines = s.luaSource().split("\n", -1);
        // Drop a single trailing empty element produced when the source ends in a newline.
        int count = lines.length;
        if (count > 0 && lines[count - 1].isEmpty()) count--;
        for (int i = 0; i < count; i++) {
            sb.append("    \"").append(Json.escape(lines[i])).append("\"");
            if (i < count - 1) sb.append(",");
            sb.append("\n");
        }
        sb.append("  ]\n");
        sb.append("}\n");
        return sb.toString();
    }

    @Nonnull
    private static String scalar(@Nonnull Object v) {
        if (v instanceof Number n) return n.toString();
        if (v instanceof Boolean b) return b.toString();
        return "\"" + Json.escape(String.valueOf(v)) + "\"";
    }
}
