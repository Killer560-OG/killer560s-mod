package com.killer560.hub.storagesearch;

import static com.killer560.hub.util.BoxVerts.*;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McRender;

/**
 * World box around the chest a search result lives in; the slot outline inside is armed by {@link StorageSearchFeature}.
 * Early-returns on an empty target list, so nothing marked costs one field read per frame.
 */
public final class StorageSearchEsp {

    /** At most this many chests are marked at once - clicking a new result replaces the oldest. */
    private static final int MAX_TARGETS = 8;

    private record Target(BlockPos pos, long expiresAt) {
    }

    private static final List<Target> TARGETS = new ArrayList<>();

    private StorageSearchEsp() {
    }

    static void register() {
        RenderType unused = com.killer560.hub.util.EspTypes.LINES_THRU;
        LevelRenderEvents.COLLECT_SUBMITS.register(StorageSearchEsp::onWorldRender);
    }

    /** Marks a chest for {@code durationMs}. Re-marking the same chest just refreshes its timer. */
    public static void mark(BlockPos pos, long durationMs) {
        if (pos == null) return;
        long expiry = System.currentTimeMillis() + durationMs;
        TARGETS.removeIf(t -> t.pos().equals(pos));
        TARGETS.add(new Target(pos.immutable(), expiry));
        while (TARGETS.size() > MAX_TARGETS) {
            TARGETS.remove(0);
        }
    }

    public static void clear() { TARGETS.clear(); }

    private static void onWorldRender(LevelRenderContext context) {
        if (TARGETS.isEmpty()) return;
        long now = System.currentTimeMillis();
        TARGETS.removeIf(t -> t.expiresAt() <= now);
        if (TARGETS.isEmpty()) return;
        StorageSearchConfig cfg = StorageSearchConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isSearchChests() || !cfg.isChestEsp()) {
            TARGETS.clear();
            return;
        }
        boolean throughWalls = cfg.isEspThroughWalls();
        int rgb = espRgb(cfg);
        float r = ((rgb >> 16) & 0xFF) / 255f;
        float g = ((rgb >> 8) & 0xFF) / 255f;
        float b = (rgb & 0xFF) / 255f;

        // One pass per render type, never interleaved per box ("Not building!" crash, see SecretWaypointsRenderer).
        // Boxes are snapshotted now: on 26.2 the callbacks run later, after a click may have changed TARGETS.
        final AABB[] snap = new AABB[TARGETS.size()];
        for (int i = 0; i < snap.length; i++) {
            snap[i] = boxFor(TARGETS.get(i).pos());
        }
        com.killer560.hub.util.BoxStyles.Key key = com.killer560.hub.util.BoxStyles.STORAGE_SEARCH;
        float fa = key.fillAlpha(0.25f);
        if (key.drawsFill()) McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.fill(throughWalls),
                (pose, fillBuffer) -> {
                    for (AABB box : snap) {
                        filledBox(pose.pose(), fillBuffer, box, r, g, b, fa);
                    }
                });
        if (key.drawsOutline()) McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.lines(throughWalls),
                (pose, lineBuffer) -> {
                    for (AABB box : snap) {
                        lineBox(pose, lineBuffer, box, r, g, b, 1f, 2.5f);
                    }
                });
    }

    /** The box color: the one picked, else the menu theme's accent. */
    static int espRgb(StorageSearchConfig cfg) {
        return cfg.getChestEspColor() != 0 ? cfg.getChestEspColor()
                : com.killer560.hub.gui.ThemeAccent.accent(StorageSearchConfig.DEFAULT_ESP_ARGB);
    }

    /** A chest model is inset from its block and only 14/16 tall - a full block box floats visibly above it. */
    private static AABB boxFor(BlockPos pos) {
        return new AABB(pos.getX() + 0.0625, pos.getY(), pos.getZ() + 0.0625,
                pos.getX() + 0.9375, pos.getY() + 0.875, pos.getZ() + 0.9375);
    }

}
