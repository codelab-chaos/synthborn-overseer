package com.codelabchaos.synthoverseer.tools.surroundings;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

/**
 * Isolated empirical study of the sonar BFS's cost vs scan radius. Replicates the same
 * 6-connected flood-fill {@link SurroundingsTool} uses (air-only expansion, solid-cell
 * boundary recording, hard cap on visited air cells) over synthetic 3D scenes, so we can
 * measure how cost and output size scale without the world thread.
 *
 * <h2>What this confirms</h2>
 *
 * The BFS is bounded by {@code MAX_OPEN_VOXELS}, NOT by radius. Increasing the radius only
 * extends the crawler's REACH; in an open scene the visited-cell budget caps the work
 * regardless. The boundary list (what the LLM gets) scales with exposed surface area
 * (O(r²) worst case), not with cube volume (O(r³)) — that's the "compressed cube"
 * intuition the user named.
 */
final class SonarScalingBenchmark {

    /** Mirror of {@code SurroundingsTool.MAX_OPEN_VOXELS}. */
    private static final int MAX_OPEN_VOXELS = 5000;

    private static final int[][] DIRS = {
            {+1, 0, 0}, {-1, 0, 0},
            {0, +1, 0}, {0, -1, 0},
            {0, 0, +1}, {0, 0, -1}};

    @Test
    void measureScaling_acrossSceneTypes_acrossRadii() {
        int[] radii = {12, 25, 48, 64, 96, 128};

        System.out.println();
        System.out.println("=== SONAR BFS SCALING — work and output vs radius ===");
        System.out.println("scene             r      visited  boundary   cap?   t_ms");

        runAndPrint("open-field      ", new OpenField(), radii);
        runAndPrint("tight-corridor  ", new Corridor(), radii);
        runAndPrint("dense-rooms     ", new DenseRooms(), radii);
        runAndPrint("forest-clearing ", new ForestClearing(), radii);

        System.out.println();
        System.out.println("Interpretation:");
        System.out.println(" - 'visited' is BFS work proxy. If it equals MAX_OPEN_VOXELS=5000,");
        System.out.println("   the cap fired and radius doesn't matter beyond that point.");
        System.out.println(" - 'boundary' is the LLM-visible payload size.");
        System.out.println(" - For OPEN scenes, doubling radius costs ~nothing (cap pins work).");
        System.out.println(" - For CONFINED scenes (corridor, dense), work scales with reachable");
        System.out.println("   air, not r^3 — so even big radii are tractable.");
    }

    private void runAndPrint(String label, Scene scene, int[] radii) {
        for (int r : radii) {
            Result res = simulateBfs(scene, r);
            System.out.printf("%s  %3d   %7d   %7d   %s   %5.1f%n",
                    label, r, res.visited, res.boundary,
                    res.hitCap ? "yes" : " no ", res.elapsedMs);
        }
        System.out.println();
    }

    private Result simulateBfs(Scene scene, int radius) {
        long t0 = System.nanoTime();
        Set<Long> visited = new HashSet<>(1024);
        Set<Long> boundary = new HashSet<>(256);
        Deque<int[]> queue = new ArrayDeque<>();
        int visitedAir = 0;
        boolean hitCap = false;

        if (!scene.isSolid(0, 0, 0)) {
            visited.add(pack(0, 0, 0));
            queue.add(new int[]{0, 0, 0});
            visitedAir = 1;
        }

        while (!queue.isEmpty()) {
            if (visitedAir >= MAX_OPEN_VOXELS) {
                hitCap = true;
                break;
            }
            int[] cell = queue.poll();
            int dx = cell[0], dy = cell[1], dz = cell[2];
            for (int[] d : DIRS) {
                int ndx = dx + d[0], ndy = dy + d[1], ndz = dz + d[2];
                if (Math.abs(ndx) + Math.abs(ndy) + Math.abs(ndz) > radius) continue;
                long key = pack(ndx, ndy, ndz);
                if (visited.contains(key)) continue;
                visited.add(key);
                if (scene.isSolid(ndx, ndy, ndz)) {
                    boundary.add(key);
                } else {
                    queue.add(new int[]{ndx, ndy, ndz});
                    visitedAir++;
                }
            }
        }
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;
        return new Result(visitedAir, boundary.size(), hitCap, elapsedMs);
    }

    private static long pack(int x, int y, int z) {
        // Range needs to fit max radius * 2 + 1 ≈ 257 values. Pack as 10-bit signed
        // (-256..255) per axis. Offset by 256 to fit unsigned.
        long ux = (x + 256) & 0x3FF;
        long uy = (y + 256) & 0x3FF;
        long uz = (z + 256) & 0x3FF;
        return (ux << 20) | (uy << 10) | uz;
    }

    private record Result(int visited, int boundary, boolean hitCap, double elapsedMs) {}

    private interface Scene {
        boolean isSolid(int x, int y, int z);
    }

    private static final class OpenField implements Scene {
        @Override public boolean isSolid(int x, int y, int z) {
            return y <= -1;
        }
    }

    private static final class Corridor implements Scene {
        @Override public boolean isSolid(int x, int y, int z) {
            if (y <= -1) return true;
            if (y >= 3) return true;
            return Math.abs(z) >= 2;
        }
    }

    private static final class DenseRooms implements Scene {
        @Override public boolean isSolid(int x, int y, int z) {
            if (y <= -1) return true;
            if (y >= 4) return true;
            int rx = Math.floorMod(x, 6);
            int rz = Math.floorMod(z, 6);
            boolean wallX = rx == 0 && rz != 3;
            boolean wallZ = rz == 0 && rx != 3;
            return wallX || wallZ;
        }
    }

    private static final class ForestClearing implements Scene {
        @Override public boolean isSolid(int x, int y, int z) {
            if (y <= -1) return true;
            if (Math.abs(x) <= 8 && Math.abs(z) <= 8) return false;
            int seed = ((x * 73856093) ^ (z * 19349663)) >>> 0;
            boolean trunk = (seed % 13) == 0;
            return trunk && y < 6;
        }
    }
}
