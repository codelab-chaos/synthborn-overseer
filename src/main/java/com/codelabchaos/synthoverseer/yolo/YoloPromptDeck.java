package com.codelabchaos.synthoverseer.yolo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

/** Weighted canned prompts for YOLO mode. Backed by <save>/mods/synthoverseer/yolo-prompts.json. */
public final class YoloPromptDeck {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int DEFAULT_WEIGHT = 1;

    private final List<Entry> entries;
    private final Random random;

    public YoloPromptDeck(@Nonnull List<Entry> entries) {
        this(entries, new Random());
    }

    YoloPromptDeck(@Nonnull List<Entry> entries, @Nonnull Random random) {
        List<Entry> cleaned = entries.stream()
                .filter(e -> !e.id().isBlank() && !e.text().isBlank() && e.weight() > 0)
                .sorted(Comparator.comparing(Entry::id))
                .toList();
        if (cleaned.isEmpty()) cleaned = defaults();
        this.entries = List.copyOf(cleaned);
        this.random = random;
    }

    @Nonnull
    public static YoloPromptDeck load(@Nonnull Path path) {
        try {
            if (!Files.isRegularFile(path)) {
                Files.createDirectories(path.getParent());
                writeDefaults(path);
                return new YoloPromptDeck(defaults());
            }
            JsonNode root = JSON.readTree(Files.readString(path, StandardCharsets.UTF_8));
            if (!root.isArray()) return new YoloPromptDeck(defaults());
            List<Entry> loaded = new ArrayList<>();
            for (JsonNode n : root) {
                String id = text(n, "id", "");
                String body = text(n, "text", "");
                int weight = Math.max(0, n.path("weight").asInt(DEFAULT_WEIGHT));
                if (id.isBlank() && !body.isBlank()) id = slug(body);
                loaded.add(new Entry(id, weight, body));
            }
            return new YoloPromptDeck(mergeWithBuiltIns(loaded));
        } catch (IOException e) {
            return new YoloPromptDeck(defaults());
        }
    }

    @Nonnull
    public synchronized Entry pickOne() {
        return pickWeighted(entries);
    }

    @Nonnull
    public synchronized List<Entry> pickOptions(int count) {
        int n = Math.max(1, Math.min(count, entries.size()));
        List<Entry> remaining = new ArrayList<>(entries);
        List<Entry> out = new ArrayList<>(n);
        while (out.size() < n && !remaining.isEmpty()) {
            Entry picked = pickWeighted(remaining);
            out.add(picked);
            remaining.remove(picked);
        }
        return out;
    }

    @Nonnull
    public List<Entry> entries() {
        return entries;
    }

    @Nonnull
    private Entry pickWeighted(@Nonnull List<Entry> pool) {
        int total = pool.stream().mapToInt(Entry::weight).sum();
        int roll = random.nextInt(Math.max(1, total));
        int cursor = 0;
        for (Entry e : pool) {
            cursor += e.weight();
            if (roll < cursor) return e;
        }
        return pool.get(pool.size() - 1);
    }

    private static void writeDefaults(@Nonnull Path path) throws IOException {
        ArrayNode root = JSON.createArrayNode();
        for (Entry e : defaults()) {
            ObjectNode n = root.addObject();
            n.put("id", e.id());
            n.put("weight", e.weight());
            n.put("text", e.text());
        }
        Files.writeString(path, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n",
                StandardCharsets.UTF_8);
    }

    @Nonnull
    private static List<Entry> defaults() {
        return List.of(
                new Entry("creative_world_detail", 5,
                        "Be creative and add something small but meaningful near world spawn."),
                new Entry("spawn_area_detail", 5,
                        "Add one useful or memorable detail close to world spawn, where players are most likely to notice it."),
                new Entry("spawn_spiral_growth", 4,
                        "Expand the world outward from spawn in a loose spiral; add the next connected detail just beyond earlier work."),
                new Entry("adventure_hook", 4,
                        "Create a small adventure hook close to spawn. Leave it discoverable, not fully explained."),
                new Entry("continue_current_work", 4,
                        "Continue improving what you were already working on. Make one useful next step."),
                new Entry("settlement_detail", 3,
                        "Add a small settlement detail near spawn that makes the area feel more lived in."),
                new Entry("wilderness_discovery", 3,
                        "Create a tiny discovery just outside the spawn area that invites exploration."),
                new Entry("mobs_and_encounters", 4,
                        "Create an encounter near spawn with a quest and a reward."),
                new Entry("deep_mystery", 3,
                        "Create a large underground anomaly near the spawn-region spiral with a mysterious history.")
        );
    }

    @Nonnull
    private static List<Entry> mergeWithBuiltIns(@Nonnull List<Entry> loaded) {
        Map<String, Entry> byId = new LinkedHashMap<>();
        for (Entry e : loaded) {
            if (!e.id().isBlank() && !e.text().isBlank() && e.weight() > 0) byId.put(e.id(), e);
        }
        for (Entry e : defaults()) {
            byId.putIfAbsent(e.id(), e);
        }
        return new ArrayList<>(byId.values());
    }

    @Nonnull
    private static String text(@Nonnull JsonNode n, @Nonnull String key, @Nonnull String def) {
        JsonNode v = n.get(key);
        return v == null || v.isNull() ? def : v.asText(def).trim();
    }

    @Nonnull
    private static String slug(@Nonnull String text) {
        String s = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
        s = s.replaceAll("^_+|_+$", "");
        if (s.length() > 40) s = s.substring(0, 40).replaceAll("_+$", "");
        return s.isBlank() ? "prompt_" + Math.abs(Objects.hash(text)) : s;
    }

    public record Entry(@Nonnull String id, int weight, @Nonnull String text) {}
}
