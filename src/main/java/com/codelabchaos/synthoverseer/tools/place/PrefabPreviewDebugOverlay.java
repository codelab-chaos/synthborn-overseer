package com.codelabchaos.synthoverseer.tools.place;

import com.hypixel.hytale.math.matrix.Matrix4dUtil;
import com.hypixel.hytale.protocol.DebugShape;
import com.hypixel.hytale.protocol.packets.player.ClearDebugShapes;
import com.hypixel.hytale.protocol.packets.player.DisplayDebug;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import org.joml.Matrix4d;
import org.joml.Vector3f;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * Per-player prefab preview outline using Hytale debug geometry.
 *
 * <p>This mirrors Aetherhaven's plot preview trick: each bbox edge is a thin debug
 * cylinder. It is much closer to the native-looking white placement outline than particle
 * trails, and it does not touch world blocks.
 */
public final class PrefabPreviewDebugOverlay {
    private static final float OUTLINE_DISPLAY_SECONDS = 5f * 60f;
    private static final double LINE_THICKNESS = 0.04;
    private static final int LINE_FLAGS = DebugUtils.FLAG_NO_WIREFRAME;

    private PrefabPreviewDebugOverlay() {}

    public static void clearFor(@Nullable PlayerRef player) {
        if (player == null) return;
        player.getPacketHandler().write(new ClearDebugShapes());
    }

    public static void sendPreview(@Nullable PlayerRef player,
                                   @Nonnull PrefabPreviewStore.Preview preview,
                                   boolean valid) {
        if (player == null) return;
        clearFor(player);
        addBoxEdges(player, preview.minX(), preview.minY(), preview.minZ(),
                preview.maxX(), preview.maxY(), preview.maxZ(),
                valid ? DebugUtils.COLOR_WHITE : DebugUtils.COLOR_RED);
    }

    public static void sendPreviews(@Nullable PlayerRef player,
                                    @Nonnull List<PrefabPreviewStore.Preview> previews,
                                    @Nullable String activePreviewId,
                                    @Nullable String invalidPreviewId) {
        if (player == null) return;
        clearFor(player);
        for (int i = 0; i < previews.size(); i++) {
            PrefabPreviewStore.Preview preview = previews.get(i);
            addBoxEdges(player, preview.minX(), preview.minY(), preview.minZ(),
                    preview.maxX(), preview.maxY(), preview.maxZ(),
                    colorFor(preview, i, activePreviewId, invalidPreviewId));
        }
    }

    @Nonnull
    private static Vector3f colorFor(@Nonnull PrefabPreviewStore.Preview preview,
                                     int index,
                                     @Nullable String activePreviewId,
                                     @Nullable String invalidPreviewId) {
        if (invalidPreviewId != null && invalidPreviewId.equals(preview.previewId())) {
            return DebugUtils.COLOR_RED;
        }
        if (activePreviewId != null && activePreviewId.equals(preview.previewId())) {
            return DebugUtils.COLOR_WHITE;
        }
        return switch (index % 4) {
            case 0 -> DebugUtils.COLOR_CYAN;
            case 1 -> DebugUtils.COLOR_YELLOW;
            case 2 -> DebugUtils.COLOR_BLUE;
            default -> DebugUtils.COLOR_GREEN;
        };
    }

    private static void addBoxEdges(@Nonnull PlayerRef player,
                                    int minXi, int minYi, int minZi,
                                    int maxXi, int maxYi, int maxZi,
                                    @Nonnull Vector3f color) {
        double minX = minXi;
        double minY = minYi;
        double minZ = minZi;
        double maxX = maxXi + 1.0;
        double maxY = maxYi + 1.0;
        double maxZ = maxZi + 1.0;

        sendLineCylinder(player, minX, minY, minZ, maxX, minY, minZ, color);
        sendLineCylinder(player, maxX, minY, minZ, maxX, minY, maxZ, color);
        sendLineCylinder(player, maxX, minY, maxZ, minX, minY, maxZ, color);
        sendLineCylinder(player, minX, minY, maxZ, minX, minY, minZ, color);
        sendLineCylinder(player, minX, maxY, minZ, maxX, maxY, minZ, color);
        sendLineCylinder(player, maxX, maxY, minZ, maxX, maxY, maxZ, color);
        sendLineCylinder(player, maxX, maxY, maxZ, minX, maxY, maxZ, color);
        sendLineCylinder(player, minX, maxY, maxZ, minX, maxY, minZ, color);
        sendLineCylinder(player, minX, minY, minZ, minX, maxY, minZ, color);
        sendLineCylinder(player, maxX, minY, minZ, maxX, maxY, minZ, color);
        sendLineCylinder(player, maxX, minY, maxZ, maxX, maxY, maxZ, color);
        sendLineCylinder(player, minX, minY, maxZ, minX, maxY, maxZ, color);
    }

    private static void sendLineCylinder(@Nonnull PlayerRef player,
                                         double startX, double startY, double startZ,
                                         double endX, double endY, double endZ,
                                         @Nonnull Vector3f color) {
        double dx = endX - startX;
        double dy = endY - startY;
        double dz = endZ - startZ;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        Matrix4d matrix = segmentMatrix(startX, startY, startZ, endX, endY, endZ,
                LINE_THICKNESS, length);
        if (matrix == null) return;
        DisplayDebug packet = new DisplayDebug(
                DebugShape.Cylinder,
                Matrix4dUtil.asFloatData(matrix),
                color,
                OUTLINE_DISPLAY_SECONDS,
                (byte) LINE_FLAGS,
                null,
                DebugUtils.DEFAULT_OPACITY);
        player.getPacketHandler().write(packet);
    }

    @Nullable
    private static Matrix4d segmentMatrix(double startX, double startY, double startZ,
                                          double endX, double endY, double endZ,
                                          double thickness,
                                          double length) {
        if (length < 0.001) return null;
        double dirX = endX - startX;
        double dirY = endY - startY;
        double dirZ = endZ - startZ;

        Matrix4d matrix = new Matrix4d();
        matrix.identity();
        matrix.translate(startX, startY, startZ);
        double angleY = Math.atan2(dirZ, dirX);
        matrix.rotate(-(angleY + (Math.PI / 2)), 0.0, 1.0, 0.0);
        double horizontal = Math.sqrt(dirX * dirX + dirZ * dirZ);
        double angleX = Math.atan2(horizontal, dirY);
        matrix.rotate(-angleX, 1.0, 0.0, 0.0);
        matrix.translate(0.0, length / 2.0, 0.0);
        matrix.scale(thickness, length, thickness);
        return matrix;
    }
}
