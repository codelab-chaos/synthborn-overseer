package com.codelabchaos.synthoverseer.tools.creator;

import javax.annotation.Nonnull;

/**
 * One block to place at one world-space coordinate. The output unit of {@link SpecCompiler}
 * and the input unit of the placement layer.
 *
 * <p>Intentionally decoupled from Hytale's {@code BlockSelection} so the compiler stays a
 * pure function the unit tests can exercise without the Hytale runtime on the classpath.
 * The materialize layer (Story 4.6) is responsible for translating a {@code List<BlockPlacement>}
 * into the appropriate SDK calls and for resolving each {@link #blockId()} via
 * {@code BlockType.fromString}.
 */
public record BlockPlacement(int x, int y, int z, @Nonnull String blockId, int rotation) {
    public BlockPlacement(int x, int y, int z, @Nonnull String blockId) {
        this(x, y, z, blockId, 0);
    }
}
