package com.codelabchaos.synthoverseer.tools.procbuild;

import com.codelabchaos.synthoverseer.tools.creator.BlockPlacement;
import com.codelabchaos.synthoverseer.tools.procbuild.HousePlan.Facing;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic procedural cottage generator from the /os-house spike.
 *
 * <p>Experimental: keep this package isolated so it can be deleted, extracted, or replaced
 * by prefab-derived modules. The useful durable lesson is the data path
 * {@link BlockPlacement#rotation()} -> {@code BlockSelection}; the current hand-authored
 * house grammar is not good enough to promote as a production building tool.
 */
public final class ProceduralHouseBuilder {

    public static final int LENGTH = 7;
    public static final int WIDTH = 7;
    public static final int WALL_HEIGHT = 3;
    public static final int ROOF_OVERHANG = 1;

    private ProceduralHouseBuilder() {}

    @Nonnull
    public static Result buildCottage(@Nonnull HousePlan plan) {
        int ox = plan.centerX() - LENGTH / 2;
        int oz = plan.centerZ() - WIDTH / 2;
        int floorY = plan.groundY() + 1;
        int roofBaseY = floorY + WALL_HEIGHT + 1;
        int roofPeakY = roofBaseY + 2;

        Map<Long, Cell> cells = new HashMap<>();
        HousePlan.Palette p = plan.palette();

        // Floor.
        for (int dx = 0; dx < LENGTH; dx++) {
            for (int dz = 0; dz < WIDTH; dz++) {
                put(cells, ox + dx, floorY, oz + dz, p.floor());
            }
        }

        // Walls with fixed single-room proportions.
        for (int dy = 1; dy <= WALL_HEIGHT; dy++) {
            int y = floorY + dy;
            for (int dx = 0; dx < LENGTH; dx++) {
                put(cells, ox + dx, y, oz, p.wall());
                put(cells, ox + dx, y, oz + WIDTH - 1, p.wall());
            }
            for (int dz = 1; dz < WIDTH - 1; dz++) {
                put(cells, ox, y, oz + dz, p.wall());
                put(cells, ox + LENGTH - 1, y, oz + dz, p.wall());
            }
        }

        Opening door = centeredOpening(plan.front(), ox, floorY, oz, 2);
        clear(cells, door.x(), floorY + 1, door.z());
        clear(cells, door.x(), floorY + 2, door.z());
        put(cells, door.x(), floorY + 1, door.z(), p.door(), rotationFor(plan.front()));

        Step step = stepOutside(plan.front(), door.x(), floorY, door.z());
        put(cells, step.x(), floorY, step.z(), p.step());

        // Centered windows on the non-front long/side walls, one block above the floor.
        addWindow(cells, p.window(), ox + LENGTH / 2, floorY + 2, oz, Facing.NORTH);
        addWindow(cells, p.window(), ox + LENGTH / 2, floorY + 2, oz + WIDTH - 1, Facing.SOUTH);
        addWindow(cells, p.window(), ox, floorY + 2, oz + WIDTH / 2, Facing.WEST);
        addWindow(cells, p.window(), ox + LENGTH - 1, floorY + 2, oz + WIDTH / 2, Facing.EAST);
        clear(cells, door.x(), floorY + 2, door.z());

        addGabledRoof(cells, p, plan.front(), ox, oz, roofBaseY);

        List<BlockPlacement> placements = cells.entrySet().stream()
                .map(e -> unpack(e.getKey(), e.getValue()))
                .sorted((a, b) -> {
                    int c = Integer.compare(a.y(), b.y());
                    if (c != 0) return c;
                    c = Integer.compare(a.x(), b.x());
                    if (c != 0) return c;
                    return Integer.compare(a.z(), b.z());
                })
                .toList();

        int minX = ox - ROOF_OVERHANG;
        int minY = floorY;
        int minZ = oz - ROOF_OVERHANG;
        int maxX = ox + LENGTH - 1 + ROOF_OVERHANG;
        int maxY = roofPeakY;
        int maxZ = oz + WIDTH - 1 + ROOF_OVERHANG;
        return new Result(placements, ox, floorY, oz, minX, minY, minZ, maxX, maxY, maxZ,
                door.x(), floorY + 1, door.z(), step.x(), floorY, step.z(), plan.front());
    }

    private static void addWindow(@Nonnull Map<Long, Cell> cells,
                                  @Nonnull String block,
                                  int x, int y, int z,
                                  @Nonnull Facing side) {
        put(cells, x, y, z, block, rotationFor(side));
    }

    private static void addGabledRoof(@Nonnull Map<Long, Cell> cells,
                                      @Nonnull HousePlan.Palette p,
                                      @Nonnull Facing front,
                                      int ox, int oz, int roofBaseY) {
        boolean ridgeRunsNorthSouth = front == Facing.NORTH || front == Facing.SOUTH;
        if (ridgeRunsNorthSouth) {
            for (int z = oz - ROOF_OVERHANG; z <= oz + WIDTH - 1 + ROOF_OVERHANG; z++) {
                put(cells, ox - 1, roofBaseY, z, p.roofEave(), rotationFor(Facing.WEST));
                put(cells, ox + LENGTH, roofBaseY, z, p.roofEave(), rotationFor(Facing.EAST));
                put(cells, ox, roofBaseY + 1, z, p.roofSlope(), rotationFor(Facing.WEST));
                put(cells, ox + LENGTH - 1, roofBaseY + 1, z, p.roofSlope(), rotationFor(Facing.EAST));
                put(cells, ox + 1, roofBaseY + 2, z, p.roofSlope(), rotationFor(Facing.WEST));
                put(cells, ox + LENGTH - 2, roofBaseY + 2, z, p.roofSlope(), rotationFor(Facing.EAST));
                for (int x = ox + 2; x <= ox + LENGTH - 3; x++) {
                    put(cells, x, roofBaseY + 2, z, p.roofRidge(), rotationFor(Facing.SOUTH));
                }
            }
        } else {
            for (int x = ox - ROOF_OVERHANG; x <= ox + LENGTH - 1 + ROOF_OVERHANG; x++) {
                put(cells, x, roofBaseY, oz - 1, p.roofEave(), rotationFor(Facing.NORTH));
                put(cells, x, roofBaseY, oz + WIDTH, p.roofEave(), rotationFor(Facing.SOUTH));
                put(cells, x, roofBaseY + 1, oz, p.roofSlope(), rotationFor(Facing.NORTH));
                put(cells, x, roofBaseY + 1, oz + WIDTH - 1, p.roofSlope(), rotationFor(Facing.SOUTH));
                put(cells, x, roofBaseY + 2, oz + 1, p.roofSlope(), rotationFor(Facing.NORTH));
                put(cells, x, roofBaseY + 2, oz + WIDTH - 2, p.roofSlope(), rotationFor(Facing.SOUTH));
                for (int z = oz + 2; z <= oz + WIDTH - 3; z++) {
                    put(cells, x, roofBaseY + 2, z, p.roofRidge(), rotationFor(Facing.EAST));
                }
            }
        }
    }

    @Nonnull
    private static Opening centeredOpening(@Nonnull Facing front, int ox, int floorY, int oz, int height) {
        return switch (front) {
            case NORTH -> new Opening(ox + LENGTH / 2, floorY + 1, oz);
            case SOUTH -> new Opening(ox + LENGTH / 2, floorY + 1, oz + WIDTH - 1);
            case WEST -> new Opening(ox, floorY + 1, oz + WIDTH / 2);
            case EAST -> new Opening(ox + LENGTH - 1, floorY + 1, oz + WIDTH / 2);
        };
    }

    @Nonnull
    private static Step stepOutside(@Nonnull Facing front, int doorX, int floorY, int doorZ) {
        return switch (front) {
            case NORTH -> new Step(doorX, floorY, doorZ - 1);
            case SOUTH -> new Step(doorX, floorY, doorZ + 1);
            case WEST -> new Step(doorX - 1, floorY, doorZ);
            case EAST -> new Step(doorX + 1, floorY, doorZ);
        };
    }

    private static int rotationFor(@Nonnull Facing facing) {
        return switch (facing) {
            case NORTH -> 0;
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
        };
    }

    private static void put(@Nonnull Map<Long, Cell> cells, int x, int y, int z, @Nonnull String block) {
        put(cells, x, y, z, block, 0);
    }

    private static void put(@Nonnull Map<Long, Cell> cells, int x, int y, int z,
                            @Nonnull String block, int rotation) {
        cells.put(key(x, y, z), new Cell(block, rotation));
    }

    private static void clear(@Nonnull Map<Long, Cell> cells, int x, int y, int z) {
        cells.remove(key(x, y, z));
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x1FFFFF) << 42) | ((long) (y & 0x1FFFFF) << 21) | (long) (z & 0x1FFFFF);
    }

    @Nonnull
    private static BlockPlacement unpack(long key, @Nonnull Cell cell) {
        int x = signExtend((int) ((key >> 42) & 0x1FFFFF));
        int y = signExtend((int) ((key >> 21) & 0x1FFFFF));
        int z = signExtend((int) (key & 0x1FFFFF));
        return new BlockPlacement(x, y, z, cell.block(), cell.rotation());
    }

    private static int signExtend(int value) {
        return (value & 0x100000) != 0 ? value | ~0x1FFFFF : value;
    }

    private record Opening(int x, int y, int z) {}
    private record Step(int x, int y, int z) {}
    private record Cell(@Nonnull String block, int rotation) {}

    public record Result(
            @Nonnull List<BlockPlacement> placements,
            int originX, int originY, int originZ,
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ,
            int doorX, int doorY, int doorZ,
            int stepX, int stepY, int stepZ,
            @Nonnull Facing front) {

        public int sizeX() { return maxX - minX + 1; }
        public int sizeY() { return maxY - minY + 1; }
        public int sizeZ() { return maxZ - minZ + 1; }
    }
}
