package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Opening;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.OpeningType;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Shape;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Wall;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic renderer: {@link BuildingSpec} → {@link BlockPlacement} list.
 *
 * <h2>Why this exists (Story 4.3)</h2>
 *
 * The LLM authors building <em>intent</em> at the level training data is good at — materials,
 * proportions, opening locations. Voxel coordinates are the level it is famously bad at
 * (off-by-one walls, overlapping voxels, floating roofs). This class is the wall between the
 * two: pure code, no LLM in the loop, fully unit-testable, and the single place where
 * "intent" becomes "geometry."
 *
 * <h2>Coordinate convention</h2>
 *
 * <ul>
 *   <li>{@code origin} is the SW corner of the floor: the lowest-X, lowest-Z, ground-level
 *       cell.</li>
 *   <li>Floor occupies {@code y=originY}, spanning
 *       {@code x ∈ [originX, originX + length-1]},
 *       {@code z ∈ [originZ, originZ + width-1]}.</li>
 *   <li>Walls sit on top of the floor at {@code y ∈ [originY+1, originY+height]}.</li>
 *   <li>Wall directions: {@code north} = the {@code -Z} face ({@code z=originZ});
 *       {@code south} = the {@code +Z} face ({@code z=originZ+width-1});
 *       {@code west} = the {@code -X} face; {@code east} = the {@code +X} face.</li>
 *   <li>{@code Opening.offset} is measured from the wall's lowest-coordinate corner — for
 *       north/south walls that's along {@code +X}; for east/west walls that's along
 *       {@code +Z}.</li>
 *   <li>Flat roof: 1 layer at {@code y=originY+height+1} covering the full footprint.</li>
 *   <li>Gabled roof: ridge runs along {@code +X}; {@code pitchBlocks} rows starting at
 *       {@code y=originY+height+1}, narrowing by 2 cells per row (centred on Z).</li>
 * </ul>
 *
 * <h2>Opening semantics</h2>
 *
 * <ul>
 *   <li><b>Window</b>: 1 cell tall. The wall block at the opening cell is replaced by
 *       {@code Opening.block} (the window block).</li>
 *   <li><b>Door</b>: 2 cells tall. The bottom cell gets the door block; the cell above is
 *       cleared (no wall block written, no opening block written) so a player can walk
 *       through. If {@code yFromFloor + 1} would land outside wall height, the upper cell
 *       is dropped silently.</li>
 *   <li>{@code size} (default 1) is the opening's width along the wall — 2 produces a
 *       2-wide door / window.</li>
 * </ul>
 *
 * <h2>Output ordering</h2>
 *
 * Floor cells first (row-major in X then Z), then walls layer by layer from low to high
 * (interleaving openings inline at the cells they touch), then roof layers low to high.
 * Order is stable across calls for the same input — that is the deterministic-output
 * property the test suite pins.
 *
 * <h2>Validation</h2>
 *
 * Throws {@link IllegalArgumentException} with a clear JSON-Pointer-style path when the
 * spec is geometrically impossible: footprint out of v1 bounds, opening falls outside its
 * wall, vertical opening doesn't fit the wall height, gabled pitch can't fit the width, or
 * the world height cap would be exceeded. The {@code propose_building} tool catches these
 * and returns the message to the LLM as a structured error.
 *
 * <p>Block-id existence is NOT checked here — that's a runtime concern handled by
 * {@code materialize_building} (Story 4.6) calling {@code BlockType.fromString}. Keeping
 * id-validation out of the compiler lets the unit tests run without the Hytale SDK on the
 * test classpath.
 */
public final class SpecCompiler {

    /** Hytale world Y limit. Reject specs that would render above this. */
    public static final int WORLD_Y_MAX = 255;

    /** Hard cap on total block count for v1 (matches the Story 4.6 materialize cap). */
    public static final int MAX_BLOCKS = 200;

    private SpecCompiler() {}

    @Nonnull
    public static List<BlockPlacement> compile(@Nonnull BuildingSpec spec,
                                               int originX,
                                               int originY,
                                               int originZ) {
        validate(spec, originY);

        final int length = spec.footprint().length();
        final int width = spec.footprint().width();
        final int height = spec.height();

        // Per-cell opening map computed once so wall rendering can branch in O(1).
        Map<Long, OpeningCell> openingMap = computeOpenings(spec.openings(),
                length, width, height,
                originX, originY, originZ);

        List<BlockPlacement> out = new ArrayList<>(estimateCellCount(length, width, height, spec.roof()));

        renderFloor(out, originX, originY, originZ, length, width, spec.floor());
        renderWalls(out, originX, originY, originZ, length, width, height,
                spec.walls().primary(), openingMap);
        renderRoof(out, originX, originY, originZ, length, width, height, spec.roof());

        if (out.size() > MAX_BLOCKS) {
            throw new IllegalArgumentException(
                    "/footprint+/height: compiled spec exceeds v1 block cap ("
                            + out.size() + " > " + MAX_BLOCKS + ")");
        }
        return out;
    }

    private static void validate(@Nonnull BuildingSpec spec, int originY) {
        int length = spec.footprint().length();
        int width = spec.footprint().width();
        int height = spec.height();

        if (length < 2 || length > 7) {
            throw new IllegalArgumentException("/footprint/length: expected 2..7, got " + length);
        }
        if (width < 2 || width > 7) {
            throw new IllegalArgumentException("/footprint/width: expected 2..7, got " + width);
        }
        if (height < 2 || height > 6) {
            throw new IllegalArgumentException("/height: expected 2..6, got " + height);
        }

        int roofPeakY = originY + height + roofTopOffset(spec.roof(), width);
        if (roofPeakY > WORLD_Y_MAX) {
            throw new IllegalArgumentException(
                    "/height+/roof: roof peak y=" + roofPeakY + " exceeds world max " + WORLD_Y_MAX);
        }

        if (spec.roof().shape() == Shape.GABLED) {
            int pitch = spec.roof().pitchBlocks();
            if (pitch < 1) {
                throw new IllegalArgumentException(
                        "/roof/pitch_blocks: gabled roof requires pitch_blocks >= 1, got " + pitch);
            }
            // Top row width = width - 2*(pitch-1). Must be at least 1 to render anything.
            if (width - 2 * (pitch - 1) < 1) {
                throw new IllegalArgumentException(
                        "/roof/pitch_blocks: pitch " + pitch + " too tall for width " + width
                                + " (top row would have <= 0 cells)");
            }
        }

        for (int i = 0; i < spec.openings().size(); i++) {
            Opening op = spec.openings().get(i);
            int wallLength = op.wall().runsAlongX() ? length : width;
            if (op.offset() < 0 || op.offset() + op.size() > wallLength) {
                throw new IllegalArgumentException(
                        "/openings/" + i + "/offset: offset " + op.offset()
                                + " + size " + op.size()
                                + " does not fit wall length " + wallLength
                                + " on " + op.wall().name().toLowerCase());
            }
            int verticalSpan = op.type() == OpeningType.DOOR ? 2 : 1;
            if (op.yFromFloor() < 0 || op.yFromFloor() + verticalSpan > height) {
                throw new IllegalArgumentException(
                        "/openings/" + i + "/y_from_floor: y_from_floor "
                                + op.yFromFloor() + " + " + verticalSpan
                                + "-block " + op.type().name().toLowerCase()
                                + " does not fit wall height " + height);
            }
        }
    }

    private static int roofTopOffset(@Nonnull BuildingSpec.Roof roof, int width) {
        // Total y offset above wall top to the roof's topmost cell.
        // Flat: +1 (one layer above walls).
        // Gabled: +pitch_blocks (pitch rows stacked above the walls).
        return roof.shape() == Shape.FLAT ? 1 : Math.max(1, roof.pitchBlocks());
    }

    private static void renderFloor(@Nonnull List<BlockPlacement> out,
                                    int ox, int oy, int oz,
                                    int length, int width,
                                    @Nonnull String floorBlock) {
        for (int dx = 0; dx < length; dx++) {
            for (int dz = 0; dz < width; dz++) {
                out.add(new BlockPlacement(ox + dx, oy, oz + dz, floorBlock));
            }
        }
    }

    private static void renderWalls(@Nonnull List<BlockPlacement> out,
                                    int ox, int oy, int oz,
                                    int length, int width, int height,
                                    @Nonnull String primary,
                                    @Nonnull Map<Long, OpeningCell> openings) {
        // Render layer-by-layer so the output's z-order makes "later layers above earlier"
        // readable in tests, and so an external snapshot/undo writer can capture incrementally
        // by slicing the list.
        for (int dy = 1; dy <= height; dy++) {
            int y = oy + dy;
            // North wall (z=oz) — full length including corners.
            for (int dx = 0; dx < length; dx++) {
                emitWallCell(out, ox + dx, y, oz, primary, openings);
            }
            // South wall (z=oz+width-1) — full length including corners.
            if (width >= 2) {
                int zSouth = oz + width - 1;
                for (int dx = 0; dx < length; dx++) {
                    emitWallCell(out, ox + dx, y, zSouth, primary, openings);
                }
            }
            // West wall (x=ox) — interior only (corners already covered by N/S).
            for (int dz = 1; dz < width - 1; dz++) {
                emitWallCell(out, ox, y, oz + dz, primary, openings);
            }
            // East wall (x=ox+length-1) — interior only.
            if (length >= 2) {
                int xEast = ox + length - 1;
                for (int dz = 1; dz < width - 1; dz++) {
                    emitWallCell(out, xEast, y, oz + dz, primary, openings);
                }
            }
        }
    }

    private static void emitWallCell(@Nonnull List<BlockPlacement> out,
                                     int x, int y, int z,
                                     @Nonnull String primary,
                                     @Nonnull Map<Long, OpeningCell> openings) {
        OpeningCell cell = openings.get(key(x, y, z));
        if (cell == null) {
            out.add(new BlockPlacement(x, y, z, primary));
            return;
        }
        if (cell.block != null) {
            out.add(new BlockPlacement(x, y, z, cell.block));
        }
        // else: opening "air" cell — emit nothing.
    }

    @Nonnull
    private static Map<Long, OpeningCell> computeOpenings(@Nonnull List<Opening> openings,
                                                          int length, int width, int height,
                                                          int ox, int oy, int oz) {
        Map<Long, OpeningCell> out = new HashMap<>(openings.size() * 4);
        for (Opening op : openings) {
            int verticalSpan = op.type() == OpeningType.DOOR ? 2 : 1;
            for (int s = 0; s < op.size(); s++) {
                for (int v = 0; v < verticalSpan; v++) {
                    int x;
                    int z;
                    if (op.wall().runsAlongX()) {
                        x = ox + op.offset() + s;
                        z = (op.wall() == Wall.NORTH) ? oz : oz + width - 1;
                    } else {
                        z = oz + op.offset() + s;
                        x = (op.wall() == Wall.WEST) ? ox : ox + length - 1;
                    }
                    int y = oy + 1 + op.yFromFloor() + v;
                    // Door: v==0 → opening block; v==1 → air. Window: v==0 → opening block.
                    OpeningCell cell = (v == 0)
                            ? OpeningCell.block(op.block())
                            : OpeningCell.air();
                    out.put(key(x, y, z), cell);
                }
            }
        }
        return out;
    }

    private static void renderRoof(@Nonnull List<BlockPlacement> out,
                                   int ox, int oy, int oz,
                                   int length, int width, int height,
                                   @Nonnull BuildingSpec.Roof roof) {
        int baseY = oy + height + 1;
        if (roof.shape() == Shape.FLAT) {
            for (int dx = 0; dx < length; dx++) {
                for (int dz = 0; dz < width; dz++) {
                    out.add(new BlockPlacement(ox + dx, baseY, oz + dz, roof.block()));
                }
            }
            return;
        }
        // Gabled: pitch_blocks rows stacking from baseY up. Row k width = width - 2k,
        // centred on z. Length stays full (the ridge runs along +X).
        for (int k = 0; k < roof.pitchBlocks(); k++) {
            int rowWidth = width - 2 * k;
            if (rowWidth <= 0) break;
            int zStart = oz + k;
            for (int dx = 0; dx < length; dx++) {
                for (int dz = 0; dz < rowWidth; dz++) {
                    out.add(new BlockPlacement(ox + dx, baseY + k, zStart + dz, roof.block()));
                }
            }
        }
    }

    private static int estimateCellCount(int length, int width, int height,
                                         @Nonnull BuildingSpec.Roof roof) {
        int floor = length * width;
        int perimeter = Math.max(0, 2 * length + 2 * width - 4);
        int walls = perimeter * height;
        int roofCells;
        if (roof.shape() == Shape.FLAT) {
            roofCells = length * width;
        } else {
            int sum = 0;
            for (int k = 0; k < roof.pitchBlocks(); k++) {
                int rowWidth = width - 2 * k;
                if (rowWidth <= 0) break;
                sum += length * rowWidth;
            }
            roofCells = sum;
        }
        return floor + walls + roofCells;
    }

    /** Pack a coord triple into a long so the opening map is a single hashmap lookup. */
    private static long key(int x, int y, int z) {
        // 21 bits each is enough for any sane local coord. Hytale world coords fit in 21 too.
        return ((long) (x & 0x1FFFFF) << 42) | ((long) (y & 0x1FFFFF) << 21) | (long) (z & 0x1FFFFF);
    }

    /** Marker for "this cell is part of an opening" — either a specific block or air (skip). */
    private record OpeningCell(String block) {
        static OpeningCell block(@Nonnull String id) {
            return new OpeningCell(id);
        }
        static OpeningCell air() {
            return new OpeningCell(null);
        }
    }
}
