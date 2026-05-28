package com.codelabchaos.synthoverseer.tools.surroundings;

import com.hypixel.hytale.assetstore.map.BlockTypeAssetMap;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;

import javax.annotation.Nonnull;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Resolves the raw {@code int} block id returned by {@code WorldChunk.getBlock(x,y,z)} to a
 * human-readable name suitable for an LLM histogram.
 *
 * <p>The Hytale Java API exposes {@code BlockType.getAssetMap()} returning a
 * {@code BlockTypeAssetMap<String, BlockType>}. That map has {@code getAsset(int)} /
 * {@code getAssetOrDefault(int, BlockType)} — exactly the int → BlockType bridge we need.
 * Combined with {@code BlockType.getId()} (which returns the String key like
 * {@code "Wood_Trunk_Oak"}), we get a clean resolver.
 *
 * <p>Resolution order:
 * <ol>
 *   <li>Sentinels: {@code EMPTY_ID} → {@code "Air"}, {@code UNKNOWN_ID} → {@code "Unknown"}.</li>
 *   <li>{@link BlockTypeAssetMap#getAsset(int)} → {@code BlockType#getId()} → cached.</li>
 *   <li>Fallback {@code "block_<id>"} if the API returns null or throws. Still useful — the
 *       histogram counts are the load-bearing part; names are polish.</li>
 * </ol>
 */
public final class BlockNameRegistry {

    private static final Logger LOG = Logger.getLogger(BlockNameRegistry.class.getName());

    private final ConcurrentHashMap<Integer, String> cache = new ConcurrentHashMap<>(256);

    /** Resolve once and cache; safe to call from any thread. */
    @Nonnull
    public String name(int blockId) {
        return cache.computeIfAbsent(blockId, this::resolve);
    }

    @Nonnull
    private String resolve(int blockId) {
        try {
            if (blockId == BlockType.EMPTY_ID) return "Air";
            if (blockId == BlockType.UNKNOWN_ID) return "Unknown";
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[block-name-registry] sentinel check failed; falling back to numeric ids", t);
        }

        try {
            BlockTypeAssetMap<String, BlockType> map = BlockType.getAssetMap();
            if (map != null) {
                BlockType bt = map.getAsset(blockId);
                if (bt != null) {
                    String id = bt.getId();
                    if (id != null && !id.isBlank()) {
                        return id;
                    }
                }
            }
        } catch (Throwable t) {
            // Defensive — if the asset map API changes shape, don't crash the scan.
            LOG.log(Level.WARNING, "[block-name-registry] asset-map lookup failed for id "
                    + blockId + "; falling back to numeric id", t);
        }
        return "block_" + blockId;
    }

    /** Visible for /os status-style introspection if we ever wire one in. */
    public int cachedSize() {
        return cache.size();
    }
}
