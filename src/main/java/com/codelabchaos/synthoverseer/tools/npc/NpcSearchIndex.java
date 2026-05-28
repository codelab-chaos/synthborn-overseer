package com.codelabchaos.synthoverseer.tools.npc;

import com.hypixel.hytale.server.npc.AllNPCsLoadedEvent;
import com.hypixel.hytale.server.npc.asset.builder.BuilderInfo;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Terse name index. Caches only what's needed for fuzzy lookup: NPC id → source-JSON path.
 * No HP, no drops, no attitude — those are read on demand from the JSON file by
 * {@link NpcDetailReader} when {@code npc_details} actually fires. The user's framing was
 * explicit: "create a terse index of npcs as a lookup and then a tool for getting their
 * details from the index key" — this class is the index, {@link NpcDetailReader} is the
 * detail tool's backing read.
 *
 * <p>Population: subscribed to {@link AllNPCsLoadedEvent} via
 * {@link #subscribe(com.hypixel.hytale.event.EventRegistry)}. On the event, we walk
 * {@link AllNPCsLoadedEvent#getLoadedNPCs()} and snapshot {@code keyName → path}. The full
 * snapshot is replaced atomically (immutable map swap).
 *
 * <p>Memory: ~40 KB for 973 entries (id ~20 chars, path ~80 chars). Negligible.
 *
 * <p>Mod NPCs land here naturally: any mod that registers a role contributes a BuilderInfo
 * to the event with its own path (usually inside the mod's jar).
 */
public final class NpcSearchIndex {

    private static final Logger LOG = Logger.getLogger(NpcSearchIndex.class.getName());

    /** id → path of the source JSON file Hytale loaded for this role. */
    private volatile Map<String, Path> idToPath = Map.of();
    /** lowercase-id → canonical id, for case-insensitive lookup. */
    private volatile Map<String, String> lowerToCanonical = Map.of();

    public void subscribe(@Nonnull com.hypixel.hytale.event.EventRegistry registry) {
        registry.register(AllNPCsLoadedEvent.class, this::onAllNPCsLoaded);
    }

    private void onAllNPCsLoaded(@Nonnull AllNPCsLoadedEvent event) {
        Int2ObjectMap<BuilderInfo> loaded = event.getLoadedNPCs();
        Map<String, Path> next = new LinkedHashMap<>(loaded.size());
        int withPath = 0;
        int withoutPath = 0;
        for (BuilderInfo info : loaded.values()) {
            String id = info.getKeyName();
            Path path = info.getPath();
            if (path != null) {
                next.put(id, path);
                withPath++;
            } else {
                next.put(id, null);   // still index the name; details just won't be readable
                withoutPath++;
            }
        }
        Map<String, String> lower = new LinkedHashMap<>(next.size());
        for (String id : next.keySet()) {
            lower.put(id.toLowerCase(Locale.ROOT), id);
        }
        this.idToPath = Collections.unmodifiableMap(next);
        this.lowerToCanonical = Collections.unmodifiableMap(lower);
        LOG.info("[npc-search-index] indexed " + next.size() + " NPC ids ("
                + withPath + " with source path, " + withoutPath + " path-less — includes mod-added)");
    }

    public int size() { return idToPath.size(); }

    public boolean isLoaded() { return !idToPath.isEmpty(); }

    /** Path to the source JSON for an id, or null if the id is unknown / path-less. */
    @Nullable
    public Path pathFor(@Nonnull String id) {
        return idToPath.get(id);
    }

    /** Canonical id for a case-insensitive query, or null if no exact (case-insensitive) match. */
    @Nullable
    public String canonicalize(@Nonnull String query) {
        if (query.isBlank()) return null;
        Map<String, Path> snap = idToPath;
        if (snap.containsKey(query)) return query;
        return lowerToCanonical.get(query.toLowerCase(Locale.ROOT));
    }

    /** Fuzzy search: prefix matches first, then substring matches. Capped at {@code limit}. */
    @Nonnull
    public List<String> search(@Nonnull String query, int limit) {
        if (query.isBlank() || limit <= 0) return List.of();
        Map<String, Path> snap = idToPath;
        if (snap.isEmpty()) return List.of();

        String qLower = query.trim().toLowerCase(Locale.ROOT);
        List<String> prefix = new ArrayList<>();
        List<String> contains = new ArrayList<>();
        for (String id : snap.keySet()) {
            String idLower = id.toLowerCase(Locale.ROOT);
            if (idLower.startsWith(qLower)) {
                prefix.add(id);
            } else if (idLower.contains(qLower)) {
                contains.add(id);
            }
            if (prefix.size() + contains.size() >= limit * 2) break;
        }
        List<String> out = new ArrayList<>(limit);
        for (String s : prefix) {
            if (out.size() >= limit) break;
            out.add(s);
        }
        for (String s : contains) {
            if (out.size() >= limit) break;
            if (!out.contains(s)) out.add(s);
        }
        return out;
    }
}
