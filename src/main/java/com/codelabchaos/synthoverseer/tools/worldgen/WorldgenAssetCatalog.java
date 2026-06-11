package com.codelabchaos.synthoverseer.tools.worldgen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Read-only lookup over HytaleGenerator asset templates. Supports either an extracted `_Assets`
 * directory or the shipped `Assets.zip`; Java owns the file access so template tools only see
 * bounded template data.
 */
public final class WorldgenAssetCatalog {

    public static final String PROP_ASSETS_ROOT = "overseer.worldgen.assets-root";
    public static final String ENV_ASSETS_ROOT = "OVERSEER_WORLDGEN_ASSETS_ROOT";

    private static final String BASE = "Server/HytaleGenerator/";
    private static final int DEFAULT_READ_LIMIT = 24_000;
    private static final int HARD_READ_LIMIT = 80_000;
    private static final int HARD_LIST_LIMIT = 500;
    private static final int HARD_WRITE_CHARS = 1_000_000;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROMOTED_MANIFEST = """
            {
              "Group": "com.codelabchaos",
              "Name": "SynthOverseerWorldgen",
              "Version": "0.1.0",
              "Description": "Worldgen templates promoted by SynthOverseer",
              "Authors": [
                { "Name": "SynthOverseer" }
              ],
              "IncludesAssetPack": true,
              "ServerVersion": ">=0.5.0 <0.6.0"
            }
            """;

    private static final Map<String, String> KIND_DIRS = Map.ofEntries(
            Map.entry("assignments", "Assignments"),
            Map.entry("biomes", "Biomes"),
            Map.entry("block_masks", "BlockMasks"),
            Map.entry("density", "Density"),
            Map.entry("graphs", "Graphs"),
            Map.entry("positions", "Positions"),
            Map.entry("prop_distributions", "PropDistributions"),
            Map.entry("props", "Props"),
            Map.entry("settings", "Settings"),
            Map.entry("world_structures", "WorldStructures")
    );

    private final Path source;
    private final boolean zip;
    private final Path scratchRoot;
    private final Path promoteRoot;

    private WorldgenAssetCatalog(@Nonnull Path source,
                                 boolean zip,
                                 @Nullable Path scratchRoot,
                                 @Nullable Path promoteRoot) {
        this.source = source;
        this.zip = zip;
        this.scratchRoot = scratchRoot;
        this.promoteRoot = promoteRoot;
    }

    @Nonnull
    static WorldgenAssetCatalog fromDirectoryForTests(@Nonnull Path source) {
        return new WorldgenAssetCatalog(source, false, null, null);
    }

    @Nonnull
    static WorldgenAssetCatalog fromDirectoryForTests(@Nonnull Path source, @Nonnull Path scratchRoot) {
        return new WorldgenAssetCatalog(source, false, scratchRoot, null);
    }

    @Nonnull
    static WorldgenAssetCatalog fromDirectoryForTests(@Nonnull Path source,
                                                     @Nonnull Path scratchRoot,
                                                     @Nonnull Path promoteRoot) {
        return new WorldgenAssetCatalog(source, false, scratchRoot, promoteRoot);
    }

    @Nonnull
    public static WorldgenAssetCatalog createDefault() {
        return createDefault(null, null);
    }

    @Nonnull
    public static WorldgenAssetCatalog createDefault(@Nullable Path scratchRoot) {
        return createDefault(scratchRoot, null);
    }

    @Nonnull
    public static WorldgenAssetCatalog createDefault(@Nullable Path scratchRoot, @Nullable Path promoteRoot) {
        List<Path> candidates = new ArrayList<>();
        addCandidate(candidates, System.getProperty(PROP_ASSETS_ROOT));
        addCandidate(candidates, System.getenv(ENV_ASSETS_ROOT));
        String home = System.getProperty("user.home", "");
        addCandidate(candidates, home + "/Library/Application Support/Hytale/install/release/package/game/latest/Assets.zip");
        addCandidate(candidates, System.getenv("APPDATA") == null ? null
                : System.getenv("APPDATA") + "/Hytale/install/release/package/game/latest/Assets.zip");
        addCandidate(candidates, "/home/chadneff/git/hytale-mods/synthborn-basecamp/_Assets");
        addCandidate(candidates, "../synthborn-basecamp/_Assets");

        for (Path candidate : candidates) {
            if (Files.isDirectory(candidate.resolve(BASE))) {
                return new WorldgenAssetCatalog(candidate, false, scratchRoot, promoteRoot);
            }
            if (Files.isRegularFile(candidate) && candidate.getFileName().toString().endsWith(".zip")) {
                try (ZipFile zf = new ZipFile(candidate.toFile())) {
                    if (zf.getEntry(BASE + "Biomes/Basic.json") != null) {
                        return new WorldgenAssetCatalog(candidate, true, scratchRoot, promoteRoot);
                    }
                } catch (IOException ignored) {
                    // Try the next candidate.
                }
            }
        }
        return new WorldgenAssetCatalog(Path.of(""), false, scratchRoot, promoteRoot);
    }

    @Nonnull
    public Map<String, Object> describeSource() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", available());
        out.put("source", source.toString());
        out.put("source_type", zip ? "zip" : "directory");
        out.put("scratch_root", scratchRoot == null ? null : scratchRoot.toString());
        out.put("promote_root", promoteRoot == null ? null : promoteRoot.toString());
        out.put("base", BASE);
        return out;
    }

    public boolean available() {
        if (zip) return Files.isRegularFile(source);
        return Files.isDirectory(source.resolve(BASE));
    }

    @Nonnull
    public List<Map<String, Object>> list(@Nullable String kind, @Nullable String prefix, int limit) throws IOException {
        if (!available() && !scratchAvailable() && !promoteAvailable()) return List.of();
        String basePrefix = BASE + kindDir(kind);
        String normalizedPrefix = normalizePrefix(prefix);
        int capped = Math.max(1, Math.min(limit, HARD_LIST_LIMIT));
        List<String> paths = new ArrayList<>();
        if (scratchAvailable()) paths.addAll(listScratch(basePrefix));
        if (promoteAvailable()) paths.addAll(listPromoted(basePrefix));
        if (available()) paths.addAll(zip ? listZip(basePrefix) : listDir(basePrefix));
        List<Map<String, Object>> out = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (String path : paths) {
            String rel = path.substring(BASE.length());
            if (normalizedPrefix != null && !rel.toLowerCase(Locale.ROOT).contains(normalizedPrefix)) continue;
            if (seen.contains(rel)) continue;
            seen.add(rel);
            out.add(entry(path, rel, isScratchPath(path), isPromotedPath(path)));
            if (out.size() >= capped) break;
        }
        return out;
    }

    @Nonnull
    public Map<String, Object> read(@Nonnull String rawPath, int maxChars) throws IOException {
        if (!available() && !scratchAvailable() && !promoteAvailable()) {
            return error("worldgen asset source not found; set " + PROP_ASSETS_ROOT
                    + " or " + ENV_ASSETS_ROOT + " to extracted _Assets or Assets.zip");
        }
        String path = normalizeAssetPath(rawPath);
        String body = readBody(path);
        int capped = Math.max(1_000, Math.min(maxChars <= 0 ? DEFAULT_READ_LIMIT : maxChars, HARD_READ_LIMIT));
        boolean truncated = body.length() > capped;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("path", path);
        out.put("relative_path", path.substring(BASE.length()));
        out.put("scratch", isScratchPath(path));
        out.put("promoted", isPromotedPath(path));
        out.put("chars", body.length());
        out.put("truncated", truncated);
        out.put("text", truncated ? body.substring(0, capped) : body);
        return out;
    }

    @Nonnull
    public Map<String, Object> copyTemplate(@Nonnull String templatePath,
                                            @Nonnull String targetPath,
                                            boolean overwrite) throws IOException {
        requireScratch();
        String from = normalizeAssetPath(templatePath);
        String to = normalizeWritablePath(targetPath);
        Path target = scratchFile(to);
        if (!overwrite && Files.exists(target)) {
            return error("scratch asset already exists: " + to);
        }
        String body = readBody(from);
        validateJson(body);
        Files.createDirectories(target.getParent());
        Files.writeString(target, body.endsWith("\n") ? body : body + "\n", StandardCharsets.UTF_8);
        return writeResult("copied", to, body.length());
    }

    @Nonnull
    public Map<String, Object> writeScratchAsset(@Nonnull String rawPath,
                                                 @Nonnull String jsonText,
                                                 boolean overwrite) throws IOException {
        requireScratch();
        if (jsonText.length() > HARD_WRITE_CHARS) {
            return error("worldgen asset write exceeds " + HARD_WRITE_CHARS + " chars");
        }
        String path = normalizeWritablePath(rawPath);
        try {
            validateJson(jsonText);
        } catch (IOException e) {
            return error("invalid JSON: " + e.getMessage());
        }
        Path target = scratchFile(path);
        if (!overwrite && Files.exists(target)) {
            return error("scratch asset already exists: " + path);
        }
        Files.createDirectories(target.getParent());
        Files.writeString(target, jsonText.endsWith("\n") ? jsonText : jsonText + "\n", StandardCharsets.UTF_8);
        return writeResult("written", path, jsonText.length());
    }

    @Nonnull
    public Map<String, Object> patchScratchAsset(@Nonnull String sourcePath,
                                                 @Nullable String targetPath,
                                                 @Nonnull String patchJson,
                                                 boolean overwrite) throws IOException {
        requireScratch();
        String from = normalizeAssetPath(sourcePath);
        String to = normalizeWritablePath(targetPath == null || targetPath.isBlank() ? sourcePath : targetPath);
        Path target = scratchFile(to);
        if (!overwrite && Files.exists(target)) {
            return error("scratch asset already exists: " + to);
        }
        JsonNode source = JSON.readTree(readBody(from));
        JsonNode patch;
        try {
            patch = JSON.readTree(patchJson);
        } catch (IOException e) {
            return error("invalid patch JSON: " + e.getMessage());
        }
        JsonNode merged = mergePatch(source, patch);
        String body = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(merged);
        if (body.length() > HARD_WRITE_CHARS) {
            return error("patched worldgen asset exceeds " + HARD_WRITE_CHARS + " chars");
        }
        Files.createDirectories(target.getParent());
        Files.writeString(target, body + "\n", StandardCharsets.UTF_8);
        return writeResult("patched", to, body.length());
    }

    @Nonnull
    public Map<String, Object> checkAsset(@Nonnull String rawPath) {
        String path = normalizeAssetPath(rawPath);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path);
        out.put("relative_path", path.substring(BASE.length()));
        out.put("scratch", isScratchPath(path));
        out.put("promoted", isPromotedPath(path));
        try {
            String body = readBody(path);
            JsonNode parsed = JSON.readTree(body);
            out.put("ok", true);
            out.put("chars", body.length());
            out.put("json_type", parsed == null ? "null" : parsed.getNodeType().name().toLowerCase(Locale.ROOT));
            if (parsed != null && parsed.has("Type")) out.put("type", parsed.get("Type").asText());
            if (parsed != null && parsed.has("Name")) out.put("name", parsed.get("Name").asText());
        } catch (Exception e) {
            out.put("ok", false);
            out.put("error", e.getMessage());
        }
        return out;
    }

    @Nonnull
    public Map<String, Object> deleteScratchAsset(@Nonnull String rawPath) throws IOException {
        requireScratch();
        String path = normalizeWritablePath(rawPath);
        Path file = scratchFile(path);
        if (!Files.exists(file)) {
            return error("scratch asset not found: " + path);
        }
        Files.delete(file);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("action", "deleted");
        out.put("path", path);
        out.put("relative_path", path.substring(BASE.length()));
        out.put("scratch", true);
        return out;
    }

    @Nonnull
    public Map<String, Object> promoteScratchAssets(@Nonnull List<String> rawPaths, boolean overwrite) throws IOException {
        requireScratch();
        requirePromote();
        if (rawPaths.isEmpty()) return error("paths must contain at least one scratch template path");

        List<Map<String, Object>> promoted = new ArrayList<>();
        for (String rawPath : rawPaths) {
            String path = normalizeWritablePath(rawPath);
            Path from = scratchFile(path);
            if (!Files.isRegularFile(from)) {
                return error("scratch asset not found: " + path);
            }
            String body = Files.readString(from, StandardCharsets.UTF_8);
            validateJson(body);
            Path to = promotedFile(path);
            if (!overwrite && Files.exists(to)) {
                return error("promoted asset already exists: " + path);
            }
            Files.createDirectories(to.getParent());
            Files.writeString(to, body.endsWith("\n") ? body : body + "\n", StandardCharsets.UTF_8);
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("path", path);
            one.put("relative_path", path.substring(BASE.length()));
            one.put("chars", body.length());
            promoted.add(one);
        }
        writePromotedManifest();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("action", "promoted");
        out.put("count", promoted.size());
        out.put("assets", promoted);
        out.put("promote_root", promoteRoot.toString());
        out.put("manifest", promoteRoot.resolve("manifest.json").toString());
        out.put("reload_required", true);
        return out;
    }

    @Nonnull
    private static Map<String, Object> entry(@Nonnull String path,
                                             @Nonnull String rel,
                                             boolean scratch,
                                             boolean promoted) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path);
        out.put("relative_path", rel);
        int slash = rel.indexOf('/');
        out.put("kind", slash < 0 ? stripJson(rel) : rel.substring(0, slash));
        out.put("id", stripJson(rel));
        out.put("scratch", scratch);
        out.put("promoted", promoted);
        return out;
    }

    @Nonnull
    private List<String> listDir(@Nonnull String basePrefix) throws IOException {
        Path baseDir = source.resolve(basePrefix);
        if (!Files.isDirectory(baseDir)) return List.of();
        try (var stream = Files.walk(baseDir)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .map(source::relativize)
                    .map(p -> p.toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        }
    }

    @Nonnull
    private List<String> listZip(@Nonnull String basePrefix) throws IOException {
        List<String> out = new ArrayList<>();
        try (ZipFile zf = new ZipFile(source.toFile())) {
            zf.stream()
                    .filter(e -> !e.isDirectory())
                    .map(ZipEntry::getName)
                    .filter(n -> n.startsWith(basePrefix))
                    .filter(n -> n.endsWith(".json"))
                    .sorted(Comparator.naturalOrder())
                    .forEach(out::add);
        }
        return out;
    }

    @Nonnull
    private List<String> listScratch(@Nonnull String basePrefix) throws IOException {
        if (scratchRoot == null) return List.of();
        Path baseDir = scratchRoot.resolve(basePrefix);
        if (!Files.isDirectory(baseDir)) return List.of();
        try (var stream = Files.walk(baseDir)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .map(scratchRoot::relativize)
                    .map(p -> p.toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        }
    }

    @Nonnull
    private List<String> listPromoted(@Nonnull String basePrefix) throws IOException {
        if (promoteRoot == null) return List.of();
        Path baseDir = promoteRoot.resolve(basePrefix);
        if (!Files.isDirectory(baseDir)) return List.of();
        try (var stream = Files.walk(baseDir)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .map(promoteRoot::relativize)
                    .map(p -> p.toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        }
    }

    @Nonnull
    private String readBody(@Nonnull String path) throws IOException {
        if (scratchAvailable()) {
            Path scratch = scratchFile(path);
            if (Files.isRegularFile(scratch)) return Files.readString(scratch, StandardCharsets.UTF_8);
        }
        if (promoteAvailable()) {
            Path promoted = promotedFile(path);
            if (Files.isRegularFile(promoted)) return Files.readString(promoted, StandardCharsets.UTF_8);
        }
        return zip ? readZip(path) : Files.readString(source.resolve(path), StandardCharsets.UTF_8);
    }

    @Nonnull
    private String readZip(@Nonnull String path) throws IOException {
        try (ZipFile zf = new ZipFile(source.toFile())) {
            ZipEntry entry = zf.getEntry(path);
            if (entry == null) throw new IOException("asset not found: " + path);
            try (var in = zf.getInputStream(entry)) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }

    @Nonnull
    private static String normalizeAssetPath(@Nonnull String raw) {
        String s = raw.trim().replace('\\', '/');
        while (s.startsWith("/")) s = s.substring(1);
        if (s.startsWith("_Assets/")) s = s.substring("_Assets/".length());
        if (!s.startsWith(BASE)) s = BASE + s;
        if (!s.endsWith(".json")) s = s + ".json";
        if (s.contains("../") || s.contains("/..") || s.contains("//")) {
            throw new IllegalArgumentException("invalid worldgen asset path");
        }
        return s;
    }

    @Nonnull
    private String normalizeWritablePath(@Nonnull String raw) {
        String path = normalizeAssetPath(raw);
        if (!path.startsWith(BASE)) throw new IllegalArgumentException("invalid worldgen asset path");
        if (path.substring(BASE.length()).isBlank()) {
            throw new IllegalArgumentException("worldgen asset path must include an asset name");
        }
        return path;
    }

    @Nonnull
    private Path scratchFile(@Nonnull String normalizedPath) {
        if (scratchRoot == null) throw new IllegalStateException("worldgen scratch root is not configured");
        Path root = scratchRoot.toAbsolutePath().normalize();
        Path file = root.resolve(normalizedPath).normalize();
        if (!file.startsWith(root)) throw new IllegalArgumentException("invalid worldgen scratch path");
        return file;
    }

    private boolean scratchAvailable() {
        return scratchRoot != null;
    }

    private boolean promoteAvailable() {
        return promoteRoot != null;
    }

    private boolean isScratchPath(@Nonnull String normalizedPath) {
        if (!scratchAvailable()) return false;
        return Files.isRegularFile(scratchFile(normalizedPath));
    }

    private boolean isPromotedPath(@Nonnull String normalizedPath) {
        if (!promoteAvailable()) return false;
        return Files.isRegularFile(promotedFile(normalizedPath));
    }

    private void requireScratch() throws IOException {
        if (scratchRoot == null) throw new IOException("worldgen scratch root is not configured");
        Files.createDirectories(scratchRoot.resolve(BASE));
    }

    private void requirePromote() throws IOException {
        if (promoteRoot == null) throw new IOException("worldgen promote root is not configured");
        Files.createDirectories(promoteRoot.resolve(BASE));
    }

    @Nonnull
    private Path promotedFile(@Nonnull String normalizedPath) {
        if (promoteRoot == null) throw new IllegalStateException("worldgen promote root is not configured");
        Path root = promoteRoot.toAbsolutePath().normalize();
        Path file = root.resolve(normalizedPath).normalize();
        if (!file.startsWith(root)) throw new IllegalArgumentException("invalid worldgen promoted path");
        return file;
    }

    private void writePromotedManifest() throws IOException {
        Files.createDirectories(promoteRoot);
        Path manifest = promoteRoot.resolve("manifest.json");
        if (!Files.isRegularFile(manifest)) {
            Files.writeString(manifest, PROMOTED_MANIFEST, StandardCharsets.UTF_8);
        }
    }

    private static void validateJson(@Nonnull String text) throws IOException {
        JSON.readTree(text);
    }

    @Nonnull
    private static JsonNode mergePatch(@Nonnull JsonNode source, @Nonnull JsonNode patch) {
        if (!source.isObject() || !patch.isObject()) {
            return patch;
        }
        ObjectNode merged = source.deepCopy();
        patch.fields().forEachRemaining(e -> {
            if (e.getValue().isNull()) {
                merged.remove(e.getKey());
            } else {
                JsonNode existing = merged.get(e.getKey());
                merged.set(e.getKey(), existing == null ? e.getValue() : mergePatch(existing, e.getValue()));
            }
        });
        return merged;
    }

    @Nonnull
    private static String kindDir(@Nullable String kind) {
        if (kind == null || kind.isBlank() || "all".equalsIgnoreCase(kind)) return "";
        String normalized = kind.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        String dir = KIND_DIRS.get(normalized);
        if (dir == null) {
            throw new IllegalArgumentException("unknown worldgen asset kind '" + kind
                    + "'; expected one of " + KIND_DIRS.keySet());
        }
        return dir + "/";
    }

    @Nullable
    private static String normalizePrefix(@Nullable String prefix) {
        if (prefix == null || prefix.isBlank()) return null;
        return prefix.trim().replace('\\', '/').toLowerCase(Locale.ROOT);
    }

    @Nonnull
    private static String stripJson(@Nonnull String s) {
        return s.endsWith(".json") ? s.substring(0, s.length() - ".json".length()) : s;
    }

    private static void addCandidate(@Nonnull List<Path> out, @Nullable String raw) {
        if (raw == null || raw.isBlank()) return;
        out.add(Path.of(raw.trim()));
    }

    @Nonnull
    private static Map<String, Object> error(@Nonnull String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("error", message);
        return out;
    }

    @Nonnull
    private static Map<String, Object> writeResult(@Nonnull String action, @Nonnull String path, int chars) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("action", action);
        out.put("path", path);
        out.put("relative_path", path.substring(BASE.length()));
        out.put("scratch", true);
        out.put("chars", chars);
        return out;
    }
}
