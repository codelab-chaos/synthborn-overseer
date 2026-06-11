package com.codelabchaos.synthoverseer.tools.builder;

import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * In-memory catalog of Hytale BuilderTools commands the Overseer exposes through
 * {@code run_builder_command} (dispatcher) and {@code list_builder_commands} (browser).
 *
 * <p>Loaded once at plugin startup from the bundled JSON resource at
 * {@code /synthoverseer/builder-commands.json}. The resource is the source of truth for the
 * catalog's contents — adding a new command means editing the JSON and redeploying, no
 * Java change required.
 *
 * <h2>Why a curated subset</h2>
 *
 * Hytale ships ~50 commands under the {@code hytale:WorldEditor} permission group. Most are
 * irrelevant to the "make me a thing" loop (audio, combat, inventory, admin, debug). v1
 * deliberately exposes only the 17 commands that cover selection, volume writes, clipboard,
 * transform, undo/redo, and shape builders. Add more by editing the JSON resource when a
 * concrete use case emerges.
 *
 * <h2>Why we don't dispatch arbitrary commands</h2>
 *
 * The catalog now includes broad creator-mode buckets such as native block commands and
 * BuilderTools selection/clipboard/transform/history commands; prune entries as live tests
 * tell us which ones are useful.
 *
 * The dispatcher validates the command name against this catalog before forwarding to
 * {@code CommandManager}. Unrecognised commands return a structured error rather than
 * silently invoking whatever Hytale would interpret the string as. Even though fulladmin
 * {@code exec_command} is available, this remains the preferred typed surface for known
 * BuilderTools commands.
 */
public final class BuilderCommandsCatalog {

    private static final Logger LOG = Logger.getLogger(BuilderCommandsCatalog.class.getName());

    private static final String RESOURCE_PATH = "/synthoverseer/builder-commands.json";

    public record Param(
            @Nonnull String name,
            @Nonnull String type,
            boolean required,
            @Nonnull String description) {}

    public record Command(
            @Nonnull String name,
            @Nonnull String category,
            @Nonnull String description,
            @Nonnull List<Param> params,
            @Nonnull List<String> tags,
            @Nonnull List<String> exampleArgsJson) {

        /** Param lookup by name. Null if no such param. */
        @Nullable
        public Param paramByName(@Nonnull String paramName) {
            for (Param p : params) if (p.name().equals(paramName)) return p;
            return null;
        }

        /** All required param names. Useful for arg validation in the dispatcher. */
        @Nonnull
        public List<String> requiredParamNames() {
            List<String> out = new ArrayList<>(params.size());
            for (Param p : params) if (p.required) out.add(p.name);
            return out;
        }

        /** Convenience: true if this command has the given tag. */
        public boolean hasTag(@Nonnull String tag) {
            return tags.contains(tag);
        }
    }

    private final Map<String, Command> byName;
    private final List<Command> all;

    private BuilderCommandsCatalog(@Nonnull Map<String, Command> byName, @Nonnull List<Command> all) {
        this.byName = Map.copyOf(byName);
        this.all = List.copyOf(all);
    }

    /** Load the catalog from the bundled resource. Logs + returns an empty catalog on any error. */
    @Nonnull
    public static BuilderCommandsCatalog load() {
        try (InputStream in = BuilderCommandsCatalog.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                LOG.warning("[builder-catalog] resource not found at " + RESOURCE_PATH
                        + " — catalog will be empty");
                return new BuilderCommandsCatalog(Map.of(), List.of());
            }
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Object parsed = Json.parse(raw);
            if (!(parsed instanceof Map<?, ?> root)) {
                LOG.warning("[builder-catalog] resource is not a JSON object");
                return new BuilderCommandsCatalog(Map.of(), List.of());
            }
            Object commandsObj = root.get("commands");
            if (!(commandsObj instanceof List<?> commandsList)) {
                LOG.warning("[builder-catalog] resource has no 'commands' array");
                return new BuilderCommandsCatalog(Map.of(), List.of());
            }
            Map<String, Command> byName = new HashMap<>(commandsList.size());
            List<Command> all = new ArrayList<>(commandsList.size());
            for (Object entry : commandsList) {
                if (!(entry instanceof Map<?, ?> cmdMap)) continue;
                Command cmd = parseCommand(cmdMap);
                if (cmd == null) continue;
                byName.put(cmd.name(), cmd);
                all.add(cmd);
            }
            LOG.info("[builder-catalog] loaded " + all.size() + " commands");
            return new BuilderCommandsCatalog(byName, all);
        } catch (IOException e) {
            LOG.warning("[builder-catalog] load failed: " + e.getMessage());
            return new BuilderCommandsCatalog(Map.of(), List.of());
        }
    }

    /** Look up a command by name (case-insensitive). Null if not in the catalog. */
    @Nullable
    public Command find(@Nullable String name) {
        if (name == null) return null;
        return byName.get(name.toLowerCase(Locale.ROOT));
    }

    /** All commands in catalog order. Sorted by category, then name. */
    @Nonnull
    public List<Command> all() {
        return Collections.unmodifiableList(all);
    }

    /** Distinct category names, sorted alphabetically. */
    @Nonnull
    public List<String> categories() {
        List<String> cats = new ArrayList<>();
        for (Command c : all) if (!cats.contains(c.category())) cats.add(c.category());
        cats.sort(String::compareTo);
        return cats;
    }

    /**
     * Filtered listing — category and substring match (against name OR description). Either or
     * both can be null. Sorted by name. Used by the {@code list_builder_commands} LLM tool.
     */
    @Nonnull
    public List<Command> filter(@Nullable String category, @Nullable String substring) {
        String cat = category == null ? null : category.trim().toLowerCase(Locale.ROOT);
        String sub = substring == null ? null : substring.trim().toLowerCase(Locale.ROOT);
        List<Command> out = new ArrayList<>();
        for (Command c : all) {
            if (cat != null && !c.category().equalsIgnoreCase(cat)) continue;
            if (sub != null && !c.name().toLowerCase(Locale.ROOT).contains(sub)
                    && !c.description().toLowerCase(Locale.ROOT).contains(sub)) {
                continue;
            }
            out.add(c);
        }
        out.sort((a, b) -> a.name().compareTo(b.name()));
        return out;
    }

    public int size() {
        return all.size();
    }

    @Nullable
    private static Command parseCommand(@Nonnull Map<?, ?> raw) {
        String name = stringField(raw, "name");
        String category = stringField(raw, "category");
        String description = stringField(raw, "description");
        if (name == null || category == null || description == null) return null;

        List<Param> params = new ArrayList<>();
        Object paramsObj = raw.get("params");
        if (paramsObj instanceof List<?> paramList) {
            for (Object p : paramList) {
                if (!(p instanceof Map<?, ?> pMap)) continue;
                String pName = stringField(pMap, "name");
                String pType = stringField(pMap, "type");
                String pDesc = stringField(pMap, "desc");
                Object pReq = pMap.get("required");
                if (pName == null || pType == null) continue;
                boolean required = pReq instanceof Boolean b && b;
                params.add(new Param(pName, pType, required, pDesc == null ? "" : pDesc));
            }
        }

        // Tags — capability filters (e.g. "requires-selection", "writes-blocks"). Optional;
        // missing array means no tags.
        List<String> tags = new ArrayList<>();
        Object tagsObj = raw.get("tags");
        if (tagsObj instanceof List<?> tagList) {
            for (Object t : tagList) {
                if (t instanceof String s) tags.add(s);
            }
        }

        // Examples — concrete args objects. We stash each as a tiny JSON string so the LLM
        // can render them straight into its tool-call args without re-encoding.
        List<String> exampleJsons = new ArrayList<>();
        Object examplesObj = raw.get("examples");
        if (examplesObj instanceof List<?> exList) {
            for (Object ex : exList) {
                if (ex instanceof Map<?, ?> exMap) {
                    exampleJsons.add(renderArgsJson(exMap));
                }
            }
        }

        return new Command(name.toLowerCase(Locale.ROOT), category, description,
                params, tags, exampleJsons);
    }

    /** Render a simple args object as compact JSON. Handles strings, numbers, booleans. */
    @Nonnull
    private static String renderArgsJson(@Nonnull Map<?, ?> args) {
        StringBuilder b = new StringBuilder(64);
        b.append('{');
        boolean first = true;
        for (Map.Entry<?, ?> e : args.entrySet()) {
            if (!first) b.append(',');
            first = false;
            b.append('"').append(e.getKey()).append("\":");
            Object v = e.getValue();
            if (v instanceof String s) {
                b.append('"').append(s.replace("\"", "\\\"")).append('"');
            } else if (v instanceof Number || v instanceof Boolean) {
                b.append(v);
            } else if (v == null) {
                b.append("null");
            } else {
                b.append('"').append(v.toString().replace("\"", "\\\"")).append('"');
            }
        }
        b.append('}');
        return b.toString();
    }

    @Nullable
    private static String stringField(@Nonnull Map<?, ?> raw, @Nonnull String key) {
        Object v = raw.get(key);
        return v instanceof String s ? s : null;
    }
}
