package com.killer560.hub.posmsg;

import com.killer560.hub.util.SkyblockGate;
import com.killer560.hub.util.WorldRenderUtils;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.killer560.hub.compat.McRender;

/**
 * Draws the ground ring for every configured Posmsg waypoint; its radius is exactly where {@link PosmsgFeature} fires.
 * The label sits on the waypoint (lift via {@link PosmsgEntry#textHeightOffset}, size via {@link PosmsgEntry#textScale}).
 * Depth-tested; nothing is drawn outside the F7/M7 boss fight ({@link PosmsgFeature#active()}).
 */
public final class PosmsgRenderer {

    /** Segments per ring. 48 is smooth at the 1-10 block radii these waypoints actually use. */
    private static final int SEGMENTS = 48;
    /** Lifted off the floor so the ring doesn't z-fight with the block surface it sits on. */
    private static final double GROUND_OFFSET = 0.05;
    /** Past this the ring is drawn but the label isn't - a room full of labels is unreadable. */
    private static final double LABEL_DISTANCE = 40.0;

    /** One entry's ring, cached by the coordinates/radius it was built from - see {@link #ring}. */
    private record CachedRing(double x, double y, double z, double radius, List<Vec3> points) {
    }

    // The ring is cached per entry id and rebuilt only when its coordinates or radius change.
    private static final Map<String, CachedRing> RING_CACHE = new HashMap<>();

    private PosmsgRenderer() {
    }

    static void render(LevelRenderContext context) {
        Minecraft client = Minecraft.getInstance();
        Player player = client.player;
        if (client.level == null || player == null || !SkyblockGate.allows() || !PosmsgFeature.active()) return;
        PosmsgConfig cfg = PosmsgConfig.getInstance();
        for (PosmsgEntry e : cfg.entries()) {
            if (!e.enabled || !e.configured || !e.showRadius) continue;
            float[] c = WorldRenderUtils.argbToFloats(e.color());
            double distSq = player.position().distanceToSqr(e.x, e.y, e.z);
            // Solid inside, translucent outside.
            boolean standingInside = distSq <= e.radius * e.radius;
            float alpha = standingInside ? 1f : 0.65f;
            // Line width thickened slightly while inside.
            float thickness = (float) Math.max(0.5, e.thickness) * (standingInside ? 1.5f : 1f);
            WorldRenderUtils.renderLineStrip(context, ring(e, GROUND_OFFSET), c[0], c[1], c[2], alpha, thickness);
            if (distSq <= LABEL_DISTANCE * LABEL_DISTANCE) {
                // On the waypoint unless lifted; SEE_THROUGH keeps it legible at floor level.
                renderLabel(context, e.x, e.y + e.textHeightOffset, e.z, e.sendText(), e.color(),
                        (float) e.textScale);
            }
        }
    }

    /** A closed horizontal circle at {@code entry.y + yOffset}, first point repeated to close the loop. */
    private static List<Vec3> ring(PosmsgEntry entry, double yOffset) {
        double y = entry.y + yOffset;
        CachedRing cached = RING_CACHE.get(entry.id);
        if (cached != null && cached.x() == entry.x && cached.y() == y
                && cached.z() == entry.z && cached.radius() == entry.radius) {
            return cached.points();
        }
        List<Vec3> points = new ArrayList<>(SEGMENTS + 1);
        for (int i = 0; i <= SEGMENTS; i++) {
            double angle = (Math.PI * 2 * i) / SEGMENTS;
            points.add(new Vec3(entry.x + Math.cos(angle) * entry.radius, y,
                    entry.z + Math.sin(angle) * entry.radius));
        }
        RING_CACHE.put(entry.id, new CachedRing(entry.x, y, entry.z, entry.radius, points));
        return points;
    }

    /** Camera-facing text at a world position - same approach as {@code F7SpotsRenderer.renderLabel}. */
    private static void renderLabel(LevelRenderContext context, double x, double y, double z,
                                    String text, int color, float textScale) {
        PoseStack poseStack = context.poseStack();
        if (poseStack == null || text == null || text.isBlank()) return;
        Font font = Minecraft.getInstance().font;
        Vec3 cam = McRender.cameraPos(context);
        double dist = Math.sqrt(cam.distanceToSqr(x, y, z));
        // Distance-compensated base size (same curve as F7 Spots) times the per-waypoint multiplier.
        float s = 0.025f * (float) Math.min(8.0, Math.max(1.0, dist / 12.0)) * Math.max(0.05f, textScale);
        poseStack.pushPose();
        try {
            poseStack.translate(x - cam.x, y - cam.y, z - cam.z);
            com.killer560.hub.compat.McRender.rotate(poseStack, McRender.cameraRotation(context));
            poseStack.scale(s, -s, s);
            McRender.drawText(context, font, text, -McRender.textWidth(font, text) / 2f, -font.lineHeight / 2f, color, false,
                    poseStack, Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);
        } finally {
            poseStack.popPose();
        }
    }
}
