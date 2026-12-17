package com.killer560.hub.thorn;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.util.WorldRenderUtils;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McRender;

/**
 * Stun-spot waypoints for the Thorn fight (none built in; the list lives in {@code killer560smod-thorn.json} under
 * {@code "stunSpotList"}, see {@link ThornConfig}). Each spot whose {@code floor} matches the current floor ("F4" / "M4" /
 * "ANY") gets a depth-tested block box (legit) and, if Stun Spot Labels is on and it has a label, a see-through billboard label.
 */
public final class StunSpotWaypoints {

    private StunSpotWaypoints() {
    }

    static void render(LevelRenderContext context) {
        ThornConfig cfg = ThornConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (!cfg.isStunSpotsEnabled() || client.level == null || client.player == null || !ThornFeature.inThornBoss()) return;
        List<ThornConfig.StunSpot> spots = shown(cfg);
        if (spots.isEmpty()) return;
        String floor = ThornFeature.thornFloor();
        float[] c = WorldRenderUtils.argbToFloats(com.killer560.hub.gui.ThemeAccent.lightOrDefault(cfg.getStunSpotColor(), ThornConfig.DEFAULT_STUN_SPOT_COLOR));
        for (ThornConfig.StunSpot spot : spots) {
            if (!spot.appliesTo(floor)) continue;
            double bx = Math.floor(spot.x());
            double by = Math.floor(spot.y());
            double bz = Math.floor(spot.z());
            AABB box = new AABB(bx, by, bz, bx + 1, by + 1, bz + 1);
            com.killer560.hub.util.StyledBoxes.box(context, com.killer560.hub.util.BoxStyles.STUN_SPOTS, box, c[0], c[1], c[2], 0.3f, 1f, 2f, false);
            if (cfg.isStunSpotLabels() && spot.label() != null && !spot.label().isBlank()) {
                renderLabel(context, bx + 0.5, by + 1.6, bz + 0.5, spot.label(), 0xFF000000 | com.killer560.hub.gui.ThemeAccent.lightOrDefault(cfg.getStunSpotColor(), ThornConfig.DEFAULT_STUN_SPOT_COLOR));
            }
        }
    }

    /** The saved spots, or with Class Adaptive Spots your class's picks from that list, numbered in the order picked. */
    static List<ThornConfig.StunSpot> shown(ThornConfig cfg) {
        List<ThornConfig.StunSpot> spots = cfg.getStunSpots();
        if (!cfg.isStunSpotsAdaptive()) return spots;
        int[] picks = picks(PartyTracker.selfClass());
        List<ThornConfig.StunSpot> out = new ArrayList<>(picks.length);
        for (int i : picks) {
            if (i >= spots.size()) continue;
            ThornConfig.StunSpot s = spots.get(i);
            out.add(new ThornConfig.StunSpot(s.x(), s.y(), s.z(), "Stun " + (out.size() + 1), s.floor()));
        }
        return out;
    }

    /** The list places Class Adaptive Spots shows that class (null or another class: none). */
    static int[] picks(DungeonClass cls) {
        return cls == DungeonClass.TANK ? new int[]{2, 1} : cls == DungeonClass.HEALER ? new int[]{0, 1}
                : cls == DungeonClass.BERSERKER ? new int[]{1} : new int[0];
    }

    /** Same billboard transform as {@code WaypointRoutesFeature.renderText} (26.1.2 nametag transform, SEE_THROUGH). */
    private static void renderLabel(LevelRenderContext context, double x, double y, double z,
                                    String text, int color) {
        PoseStack poseStack = context.poseStack();
        if (poseStack == null) return;
        Font font = Minecraft.getInstance().font;
        Vec3 cam = McRender.cameraPos(context);
        double dist = Math.sqrt(cam.distanceToSqr(x, y, z));
        float s = 0.025f * (float) Math.min(8.0, Math.max(1.0, dist / 12.0));
        poseStack.pushPose();
        try {
            poseStack.translate(x - cam.x, y - cam.y, z - cam.z);
            com.killer560.hub.compat.McRender.rotate(poseStack, McRender.cameraRotation(context));
            poseStack.scale(s, -s, s);
            McRender.drawText(context, font, text, -McRender.textWidth(font, text) / 2f, -font.lineHeight / 2f, color, false, poseStack, Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);
        } finally {
            poseStack.popPose();
        }
    }
}
