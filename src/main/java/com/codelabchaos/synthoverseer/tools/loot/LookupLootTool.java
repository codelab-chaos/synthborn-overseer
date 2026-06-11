package com.codelabchaos.synthoverseer.tools.loot;

import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.npc.NpcDetailReader;
import com.codelabchaos.synthoverseer.tools.npc.NpcSearchIndex;
import com.hypixel.hytale.server.core.asset.type.item.config.ItemDrop;
import com.hypixel.hytale.server.core.asset.type.item.config.ItemDropList;
import com.hypixel.hytale.server.core.asset.type.item.config.container.ItemDropContainer;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Resolve Hytale NPC drop lists into the item-level loot candidates the LLM can reason about.
 *
 * <p>NPC details expose only a {@code DropList} id such as {@code Drop_Turkey}. This tool
 * follows that id into {@link ItemDropList}, flattens all possible {@link ItemDrop}s, and can
 * run deterministic samples through the engine's own drop container for approximate odds.
 */
public final class LookupLootTool implements Tool {

    public static final String NAME = "lookup_loot";

    private static final Logger LOG = Logger.getLogger(LookupLootTool.class.getName());
    private static final int DEFAULT_SAMPLES = 300;
    private static final int MAX_SAMPLES = 1000;

    private static final String DESCRIPTION =
            "Look up Hytale loot/drop tables. Pass a drop list id like 'Drop_Turkey', or pass "
                    + "an NPC id/name with mode='npc'. Returns possible item drops with min/max "
                    + "quantities and deterministic sample estimates for drop chance/average "
                    + "quantity. Use this after npc_details returns a dropList, or directly for "
                    + "'what does X drop?' questions.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"id\":{\"type\":\"string\",\"description\":\"Drop list id such as Drop_Turkey, or NPC id/name when mode is npc/auto.\"},"
                    + "\"mode\":{\"type\":\"string\",\"enum\":[\"auto\",\"drop_list\",\"npc\"],"
                    + "\"description\":\"auto (default) treats known NPC ids as NPCs, otherwise drop_list.\"},"
                    + "\"samples\":{\"type\":\"integer\",\"description\":\"Number of deterministic simulated rolls for rough odds. Default 300; set 0 to skip; max 1000.\"}"
                    + "},\"required\":[\"id\"]}";

    private final NpcSearchIndex npcIndex;
    private final NpcDetailReader npcReader;

    public LookupLootTool(@Nonnull NpcSearchIndex npcIndex, @Nonnull NpcDetailReader npcReader) {
        this.npcIndex = npcIndex;
        this.npcReader = npcReader;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String rawId = args.get("id") instanceof String s ? s.trim() : "";
        if (rawId.isEmpty()) {
            return error("missing 'id'");
        }
        String mode = args.get("mode") instanceof String s ? s.trim().toLowerCase(Locale.ROOT) : "auto";
        int samples = boundedSamples(args.get("samples"));

        ResolveResult resolved = resolve(rawId, mode);
        if (resolved.error != null) {
            return error(resolved.error);
        }

        Map<String, ItemDropList> all = allDropLists();
        if (all.isEmpty()) {
            return error("no loot/drop tables visible - ItemDropList registry empty or unavailable");
        }

        String dropListId = canonicalDropListId(all, resolved.dropListId);
        if (dropListId == null) {
            return error("no such drop list: " + resolved.dropListId);
        }

        ItemDropList list = all.get(dropListId);
        ItemDropContainer container = list.getContainer();
        if (container == null) {
            return error("drop list has no container: " + dropListId);
        }

        List<ItemDrop> possible = possibleDrops(container);
        Map<String, DropSummary> possibleByItem = summarizePossible(possible);
        Map<String, SampleSummary> sampled = samples > 0
                ? sampleDrops(container, dropListId, samples)
                : Map.of();

        StringBuilder out = new StringBuilder(512 + possibleByItem.size() * 96 + sampled.size() * 120);
        out.append("{\"ok\":true");
        out.append(",\"id\":\"").append(Json.escape(rawId)).append('"');
        out.append(",\"mode\":\"").append(Json.escape(resolved.mode)).append('"');
        if (resolved.npcId != null) out.append(",\"npc_id\":\"").append(Json.escape(resolved.npcId)).append('"');
        out.append(",\"drop_list\":\"").append(Json.escape(dropListId)).append('"');
        out.append(",\"container_type\":\"").append(Json.escape(container.getClass().getSimpleName())).append('"');
        out.append(",\"container_weight\":").append(container.getWeight());
        out.append(",\"possible_items\":[");
        int i = 0;
        for (DropSummary drop : possibleByItem.values()) {
            if (i++ > 0) out.append(',');
            appendDropSummary(out, drop);
        }
        out.append(']');
        out.append(",\"samples\":").append(samples);
        out.append(",\"sampled_items\":[");
        i = 0;
        for (SampleSummary sample : sampled.values()) {
            if (i++ > 0) out.append(',');
            appendSampleSummary(out, sample, samples);
        }
        out.append(']');
        out.append(",\"note\":\"sampled chances are deterministic estimates from the engine drop container, not exact static probabilities\"");
        out.append('}');
        return out.toString();
    }

    @Nonnull
    private ResolveResult resolve(@Nonnull String rawId, @Nonnull String mode) {
        if ("npc".equals(mode) || ("auto".equals(mode) && npcIndex.isLoaded() && npcIndex.canonicalize(rawId) != null)) {
            if (!npcIndex.isLoaded()) {
                return ResolveResult.error("NPC index not yet loaded");
            }
            String canonical = npcIndex.canonicalize(rawId);
            if (canonical == null) {
                return ResolveResult.error("no such NPC id: " + rawId);
            }
            Path path = npcIndex.pathFor(canonical);
            NpcDetailReader.Details details = npcReader.read(canonical, path);
            if (details == null || details.dropList() == null || details.dropList().isBlank()) {
                return ResolveResult.error("NPC has no readable dropList: " + canonical);
            }
            return ResolveResult.ok("npc", canonical, details.dropList());
        }
        return ResolveResult.ok("drop_list", null, rawId);
    }

    @Nonnull
    private static Map<String, ItemDropList> allDropLists() {
        try {
            return ItemDropList.getAssetMap().getAssetMap();
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[loot] ItemDropList.getAssetMap() failed", t);
            return Map.of();
        }
    }

    @Nullable
    private static String canonicalDropListId(@Nonnull Map<String, ItemDropList> all, @Nonnull String id) {
        if (all.containsKey(id)) return id;
        String lower = id.toLowerCase(Locale.ROOT);
        for (String key : all.keySet()) {
            if (key.equalsIgnoreCase(id) || key.toLowerCase(Locale.ROOT).endsWith("/" + lower)) {
                return key;
            }
        }
        return null;
    }

    @Nonnull
    private static List<ItemDrop> possibleDrops(@Nonnull ItemDropContainer container) {
        try {
            return container.getAllDrops(new ArrayList<>());
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[loot] getAllDrops() failed for " + container, t);
            return List.of();
        }
    }

    @Nonnull
    private static Map<String, DropSummary> summarizePossible(@Nonnull List<ItemDrop> drops) {
        Map<String, DropSummary> out = new LinkedHashMap<>();
        for (ItemDrop drop : drops) {
            if (drop == null || drop.getItemId() == null || drop.getItemId().isBlank()) continue;
            out.compute(drop.getItemId(), (id, old) -> {
                if (old == null) return new DropSummary(id, drop.getQuantityMin(), drop.getQuantityMax(), 1);
                old.quantityMin = Math.min(old.quantityMin, drop.getQuantityMin());
                old.quantityMax = Math.max(old.quantityMax, drop.getQuantityMax());
                old.entries++;
                return old;
            });
        }
        return out;
    }

    @Nonnull
    private static Map<String, SampleSummary> sampleDrops(@Nonnull ItemDropContainer container,
                                                          @Nonnull String dropListId,
                                                          int samples) {
        Map<String, SampleSummary> out = new LinkedHashMap<>();
        Random random = new Random(0x51A7E5L ^ dropListId.hashCode());
        for (int i = 0; i < samples; i++) {
            List<ItemDrop> rolled = new ArrayList<>();
            try {
                container.populateDrops(rolled, random::nextDouble, dropListId);
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[loot] populateDrops() failed for " + dropListId, t);
                break;
            }
            Map<String, Integer> trialTotals = new LinkedHashMap<>();
            for (ItemDrop drop : rolled) {
                if (drop == null || drop.getItemId() == null || drop.getItemId().isBlank()) continue;
                int qty = Math.max(0, drop.getRandomQuantity(random));
                trialTotals.merge(drop.getItemId(), qty, Integer::sum);
            }
            for (Map.Entry<String, Integer> entry : trialTotals.entrySet()) {
                SampleSummary summary = out.computeIfAbsent(entry.getKey(), SampleSummary::new);
                summary.rollsWithItem++;
                summary.totalQuantity += entry.getValue();
                summary.minQuantity = Math.min(summary.minQuantity, entry.getValue());
                summary.maxQuantity = Math.max(summary.maxQuantity, entry.getValue());
            }
        }
        return out;
    }

    private static int boundedSamples(@Nullable Object value) {
        int parsed = DEFAULT_SAMPLES;
        if (value instanceof Number n) parsed = n.intValue();
        if (parsed < 0) return 0;
        return Math.min(parsed, MAX_SAMPLES);
    }

    private static void appendDropSummary(@Nonnull StringBuilder out, @Nonnull DropSummary drop) {
        out.append('{');
        out.append("\"item_id\":\"").append(Json.escape(drop.itemId)).append('"');
        out.append(",\"quantity_min\":").append(drop.quantityMin);
        out.append(",\"quantity_max\":").append(drop.quantityMax);
        out.append(",\"entries\":").append(drop.entries);
        out.append('}');
    }

    private static void appendSampleSummary(@Nonnull StringBuilder out,
                                            @Nonnull SampleSummary sample,
                                            int samples) {
        double chance = samples <= 0 ? 0.0 : (double) sample.rollsWithItem / (double) samples;
        double avgQty = samples <= 0 ? 0.0 : (double) sample.totalQuantity / (double) samples;
        out.append('{');
        out.append("\"item_id\":\"").append(Json.escape(sample.itemId)).append('"');
        out.append(",\"rolls_with_item\":").append(sample.rollsWithItem);
        out.append(",\"chance_estimate\":").append(formatDouble(chance));
        out.append(",\"avg_quantity_per_roll\":").append(formatDouble(avgQty));
        out.append(",\"min_quantity_when_present\":").append(sample.minQuantity == Integer.MAX_VALUE ? 0 : sample.minQuantity);
        out.append(",\"max_quantity_when_present\":").append(sample.maxQuantity);
        out.append('}');
    }

    @Nonnull
    private static String formatDouble(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    @Nonnull
    private static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + Json.escape(message) + "\"}";
    }

    private static final class DropSummary {
        final String itemId;
        int quantityMin;
        int quantityMax;
        int entries;

        DropSummary(String itemId, int quantityMin, int quantityMax, int entries) {
            this.itemId = itemId;
            this.quantityMin = quantityMin;
            this.quantityMax = quantityMax;
            this.entries = entries;
        }
    }

    private static final class SampleSummary {
        final String itemId;
        int rollsWithItem;
        long totalQuantity;
        int minQuantity = Integer.MAX_VALUE;
        int maxQuantity;

        SampleSummary(String itemId) {
            this.itemId = itemId;
        }
    }

    private record ResolveResult(@Nonnull String mode,
                                 @Nullable String npcId,
                                 @Nonnull String dropListId,
                                 @Nullable String error) {
        static ResolveResult ok(@Nonnull String mode, @Nullable String npcId, @Nonnull String dropListId) {
            return new ResolveResult(mode, npcId, dropListId, null);
        }

        static ResolveResult error(@Nonnull String error) {
            return new ResolveResult("", null, "", error);
        }
    }
}
