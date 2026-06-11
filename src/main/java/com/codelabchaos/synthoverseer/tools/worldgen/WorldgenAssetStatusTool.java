package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.assetstore.AssetMap;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.builtin.hytalegenerator.assets.biomes.BiomeAsset;
import com.hypixel.hytale.builtin.hytalegenerator.assets.worldstructures.WorldStructureAsset;
import com.hypixel.hytale.builtin.hytalegenerator.assets.assignments.AssignmentsAsset;

import javax.annotation.Nonnull;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class WorldgenAssetStatusTool implements Tool {

    public static final String NAME = "worldgen_asset_status";

    private static final String DESCRIPTION =
            "Check whether promoted HytaleGenerator template assets are visible in the live "
                    + "HytaleGenerator asset stores. Use after worldgen_promote/restart or when "
                    + "worldgen_preview does not show expected changes. Currently checks "
                    + "Biomes, Assignments, and WorldStructures.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"paths\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},"
                    + "\"description\":\"One or more paths such as Biomes/Scratch/Foo, "
                    + "Assignments/Scratch/Foo_Trees, or WorldStructures/Scratch/Foo_Zone.\"},"
                    + "\"path\":{\"type\":\"string\",\"description\":\"Single path alternative to paths.\"}"
                    + "}}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        List<String> paths = stringList(args.get("paths"));
        String single = stringArg(args, "path", null);
        if (single != null) paths.add(single);
        if (paths.isEmpty()) return "{\"ok\":false,\"error\":\"path or paths is required\"}";

        List<Object> results = new ArrayList<>();
        for (String path : paths) {
            results.add(check(path));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("results", results);
        return WorldgenJson.encode(out);
    }

    @Nonnull
    private static Map<String, Object> check(@Nonnull String rawPath) {
        String normalized = normalize(rawPath);
        StoreInfo store = storeFor(normalized);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", normalized);
        out.put("kind", store.kind);

        if (store.assets == null) {
            out.put("active", false);
            out.put("unsupported", true);
            out.put("hint", "Supported live checks: Biomes, Assignments, WorldStructures.");
            return out;
        }

        List<String> candidates = idCandidates(normalized);
        String matched = null;
        for (String candidate : candidates) {
            if (store.assets.containsKey(candidate)) {
                matched = candidate;
                break;
            }
        }

        out.put("store", store.storeName);
        out.put("store_count", store.assets.size());
        out.put("asset_id_candidates", candidates);
        out.put("active", matched != null);
        if (matched != null) {
            out.put("matched_id", matched);
            Path sourcePath = store.pathFor(matched);
            if (sourcePath != null) out.put("source_path", sourcePath.toString());
            String assetPack = store.assetPackFor(matched);
            if (assetPack != null) out.put("asset_pack", assetPack);
        }
        return out;
    }

    @Nonnull
    private static StoreInfo storeFor(@Nonnull String path) {
        if (path.startsWith("Biomes/")) {
            return storeInfo("biomes", "BiomeAsset", BiomeAsset.class);
        }
        if (path.startsWith("Assignments/")) {
            return storeInfo("assignments", "AssignmentsAsset", AssignmentsAsset.class);
        }
        if (path.startsWith("WorldStructures/")) {
            return storeInfo("world_structures", "WorldStructureAsset", WorldStructureAsset.class);
        }
        return new StoreInfo("unsupported", null, null, null);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Nonnull
    private static StoreInfo storeInfo(@Nonnull String kind,
                                       @Nonnull String storeName,
                                       @Nonnull Class<?> assetClass) {
        AssetMap map = AssetRegistry.getAssetStore((Class) assetClass).getAssetMap();
        return new StoreInfo(kind, storeName, map.getAssetMap(), map);
    }

    @Nonnull
    private static List<String> idCandidates(@Nonnull String path) {
        String noExt = path.endsWith(".json") ? path.substring(0, path.length() - 5) : path;
        String fileName = noExt;
        int slash = noExt.lastIndexOf('/');
        if (slash >= 0) fileName = noExt.substring(slash + 1);

        Set<String> out = new LinkedHashSet<>();
        out.add(fileName);
        out.add(noExt);
        if (noExt.startsWith("Server/HytaleGenerator/")) {
            out.add(noExt.substring("Server/HytaleGenerator/".length()));
        }
        return List.copyOf(out);
    }

    @Nonnull
    private static String normalize(@Nonnull String path) {
        String p = path.trim().replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        if (p.startsWith("Server/HytaleGenerator/")) {
            p = p.substring("Server/HytaleGenerator/".length());
        }
        if (p.endsWith(".json")) p = p.substring(0, p.length() - 5);
        return p;
    }

    @Nonnull
    private static List<String> stringList(Object value) {
        List<String> out = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String s && !s.isBlank()) out.add(s.trim());
            }
        }
        return out;
    }

    private static String stringArg(@Nonnull Map<String, Object> args,
                                    @Nonnull String key,
                                    String def) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : def;
    }

    private record StoreInfo(String kind,
                             String storeName,
                             Map<String, ?> assets,
                             AssetMap<String, ?> assetMap) {
        String assetPackFor(String key) {
            return assetMap == null ? null : assetMap.getAssetPack(key);
        }

        Path pathFor(String key) {
            return assetMap == null ? null : assetMap.getPath(key);
        }
    }
}
