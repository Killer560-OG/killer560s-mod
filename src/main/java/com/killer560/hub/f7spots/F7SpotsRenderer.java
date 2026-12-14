package com.killer560.hub.f7spots;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.WorldRenderUtils;
import com.killer560.hub.witherdragons.P5State;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.world.entity.player.Player;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import com.killer560.hub.compat.McRender;

/**
 * World rendering for F7 Spots: walk-to boxes, aim crosshairs and the built-in boss shots (stand box plus crosshair). Depth-tested (informational markers, not an ESP).
 */
public final class F7SpotsRenderer {

    private F7SpotsRenderer() {
    }

    static void render(LevelRenderContext context) {
        F7SpotsConfig cfg = F7SpotsConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null || !F7SpotsFeature.inF7Boss()) {
            return;
        }
        if (cfg.isWalkWaypointsEnabled()) {
            renderWalkWaypoints(context, cfg, client.player);
        }
        if (cfg.isAimSpotsEnabled()) {
            renderAimSpots(context, cfg, client.player);
        }
    }

    private static void renderWalkWaypoints(LevelRenderContext context, F7SpotsConfig cfg, Player player) {
        String floor = DungeonState.getFloor();
        Floor7Tracker.Phase phase = currentPhase();
        drawWalk(context, cfg, player, WalkWaypoint.BUILT_IN, floor, phase);
        for (WalkWaypoint w : cfg.getWalkWaypoints()) {
            drawWalk(context, cfg, player, w, floor, phase);
        }
    }

    private static void drawWalk(LevelRenderContext context, F7SpotsConfig cfg, Player player, WalkWaypoint w, String floor,
                                 Floor7Tracker.Phase phase) {
        if (!w.appliesTo(floor, phase, cfg.isWalkCurrentPhaseOnly())) {
            return;
        }
        int argb = w.color() == 0 ? cfg.getWalkColor() : w.color();
        AABB box = standBox(player, w.x(), w.y(), w.z(), cfg.isWalkFitShape());
        String text = labelText(cfg.isWalkLabels() ? w.label() : null, cfg.isWalkDistance(),
                player.position().distanceTo(box.getCenter()));
        drawStandBox(context, box, argb, text);
    }

    private static void drawStandBox(LevelRenderContext context, AABB box, int argb, String text) {
        float[] c = WorldRenderUtils.argbToFloats(argb);
        WorldRenderUtils.renderFilledBox(context, box, c[0], c[1], c[2], 0.3f);
        WorldRenderUtils.renderOutlineBox(context, box, c[0], c[1], c[2], 1f, 2f);
        if (text != null) {
            renderLabel(context, (box.minX + box.maxX) / 2, box.maxY + 0.6, (box.minZ + box.maxZ) / 2, text, 0xFF000000 | argb);
        }
    }

    // Fit To Block Shape: the block's outline bounds, read again only when that block's state changes.
    private static final java.util.Map<Long, Object[]> SHAPES = new java.util.HashMap<>();
    private static Object shapesLevel;

    /** The box of the block at (x, y, z): its outline's bounds when {@code fit} and it has one, else the full block. */
    static AABB standBox(Player player, double x, double y, double z, boolean fit) {
        BlockPos pos = BlockPos.containing(x, y, z);
        AABB full = new AABB(pos);
        if (!fit) {
            return full;
        }
        net.minecraft.world.level.Level level = player.level();
        if (shapesLevel != level || SHAPES.size() > 64) {
            SHAPES.clear();
            shapesLevel = level;
        }
        BlockState state = level.getBlockState(pos);
        Object[] hit = SHAPES.get(pos.asLong());
        if (hit == null || hit[0] != state) {
            VoxelShape shape = state.getShape(level, pos);
            hit = new Object[]{state, shape.isEmpty() ? full : shape.bounds().move(pos)};
            SHAPES.put(pos.asLong(), hit);
        }
        return (AABB) hit[1];
    }

    private static void renderAimSpots(LevelRenderContext context, F7SpotsConfig cfg, Player player) {
        String floor = DungeonState.getFloor();
        DungeonClass self = P5State.selfClass();
        Floor7Tracker.Phase phase = currentPhase();
        drawnShots = drawnCrosshairs = 0;
        for (BossShot shot : BossShot.BUILT_IN) {
            if (shotShows(cfg, shot, floor, self, phase)) {
                drawShot(context, cfg, player, shot);
            }
        }
        if (!listsShow(cfg, floor)) {
            return;
        }
        if (cfg.isAimArrowStack()) {
            for (AimSpot spot : AimSpots.ARROW_STACK) {
                drawAimSpot(context, cfg, player, spot, self, phase);
            }
        }
        for (AimSpot spot : AimSpots.DRAGON_LB) {
            drawAimSpot(context, cfg, player, spot, self, phase);
        }
        for (AimSpot spot : cfg.getAimSpots()) {
            drawAimSpot(context, cfg, player, spot, self, phase);
        }
    }

    /** Only Show On M7 hides every aim spot outside M7 (the floor unknown too). */
    static boolean listsShow(F7SpotsConfig cfg, String floor) {
        return !cfg.isAimM7Only() || "M7".equals(floor);
    }

    /** Whether a built-in shot is drawn: its floor, phase and class, Only Show On M7, and Show i4 Spot In F7 for the i4 one. */
    public static boolean shotShows(F7SpotsConfig cfg, BossShot shot, String floor, DungeonClass self, Floor7Tracker.Phase phase) {
        boolean floorOk = listsShow(cfg, floor) || shot.i4() && cfg.isAimI4InF7() && "F7".equals(floor);
        return floorOk && shot.onFloor(floor) && (cfg.isAimAllSituations() || shot.situation().activeIn(phase))
                && (cfg.isAimAllClasses() || self == null || shot.classes().contains(self));
    }

    /** Shots and their aim markers drawn in the last frame (testkit evidence that the markers really drew). */
    private static int drawnShots, drawnCrosshairs;
    private static final BossShot[] DRAWN = new BossShot[BossShot.BUILT_IN.size()];
    private static int drawnStandArgb, drawnAimArgb;

    public static int[] drawnForTest() {
        return new int[]{drawnShots, drawnCrosshairs};
    }

    /** Per marker drawn in the last frame, stand box then aim marker of each shot: {label, x, y, z, argb, size}. */
    public static List<Object[]> drawnMarksForTest() {
        List<Object[]> out = new java.util.ArrayList<>();
        for (int i = 0; i < drawnShots; i++) {
            BossShot s = DRAWN[i];
            Vec3 f = s.feet(), m = s.marker();
            out.add(new Object[]{s.standLabel(), f.x, f.y, f.z, drawnStandArgb, 1.0});
            out.add(new Object[]{s.aimLabel(), m.x, m.y, m.z, drawnAimArgb, aimSize(F7SpotsConfig.getInstance(), s)});
        }
        return out;
    }

    private static double aimSize(F7SpotsConfig cfg, BossShot shot) {
        return Math.max(cfg.getAimSize(), shot.markerDistance() * 0.03);
    }

    /** A stand box in the Waypoint Color and, always, its aim marker in the Aim Spot Color, sized to read from the box. */
    private static void drawShot(LevelRenderContext context, F7SpotsConfig cfg, Player player, BossShot shot) {
        Vec3 feet = shot.feet(), m = shot.marker();
        int standArgb = cfg.getWalkColor(), aimArgb = cfg.getAimColor();
        AABB box = standBox(player, feet.x, feet.y, feet.z, cfg.isWalkFitShape());
        drawStandBox(context, box, standArgb, labelText(cfg.isAimLabels() ? shot.standLabel() : null, cfg.isAimDistance(),
                player.position().distanceTo(feet)));
        double size = aimSize(cfg, shot);
        drawCrosshair(context, size, m.x, m.y, m.z, aimArgb);
        String text = labelText(cfg.isAimLabels() ? shot.aimLabel() : null, cfg.isAimDistance(), player.position().distanceTo(m));
        if (text != null) {
            renderLabel(context, m.x, m.y + size / 2.0 + 0.6, m.z, text, 0xFF000000 | aimArgb);
        }
        DRAWN[drawnShots++] = shot;
        drawnStandArgb = standArgb;
        drawnAimArgb = aimArgb;
        drawnCrosshairs++;
    }

    private static void drawAimSpot(LevelRenderContext context, F7SpotsConfig cfg, Player player,
                                    AimSpot spot, DungeonClass self, Floor7Tracker.Phase phase) {
        AimSituation situation = spot.situation() == null ? AimSituation.ANY : spot.situation();
        if (!cfg.isAimAllSituations() && !situation.activeIn(phase)) {
            return;
        }
        if (!spot.appliesTo(self, cfg.isAimAllClasses())) {
            return;
        }
        int argb = spot.color() == 0 ? cfg.getAimColor() : spot.color();
        drawCrosshair(context, cfg.getAimSize(), spot.x(), spot.y(), spot.z(), argb);
        String label = spot.label();
        if (cfg.isAimLabels() && (label == null || label.isBlank())) {
            label = situation.label;
        }
        String text = labelText(cfg.isAimLabels() ? label : null, cfg.isAimDistance(),
                player.position().distanceTo(new Vec3(spot.x(), spot.y(), spot.z())));
        if (text != null) {
            renderLabel(context, spot.x(), spot.y() + cfg.getAimSize() / 2.0 + 0.6, spot.z(), text, 0xFF000000 | argb);
        }
    }

    /** A small box with a 3D crosshair through the point, so it reads as "aim exactly here", not "stand in this box". */
    private static void drawCrosshair(LevelRenderContext context, double size, double x, double y, double z, int argb) {
        float[] c = WorldRenderUtils.argbToFloats(argb);
        double half = size / 2.0;
        double arm = size * 1.5;
        AABB box = new AABB(x - half, y - half, z - half, x + half, y + half, z + half);
        WorldRenderUtils.renderFilledBox(context, box, c[0], c[1], c[2], 0.25f);
        WorldRenderUtils.renderOutlineBox(context, box, c[0], c[1], c[2], 1f, 2f);
        WorldRenderUtils.renderLineStrip(context, List.of(new Vec3(x - arm, y, z), new Vec3(x + arm, y, z)), c[0], c[1], c[2], 1f, 2f);
        WorldRenderUtils.renderLineStrip(context, List.of(new Vec3(x, y - arm, z), new Vec3(x, y + arm, z)), c[0], c[1], c[2], 1f, 2f);
        WorldRenderUtils.renderLineStrip(context, List.of(new Vec3(x, y, z - arm), new Vec3(x, y, z + arm)), c[0], c[1], c[2], 1f, 2f);
    }

    /** Chat-driven phase first ({@link Floor7Tracker#getPhase()}), falling back to the y-level phase. */
    static Floor7Tracker.Phase currentPhase() {
        Floor7Tracker.Phase phase = Floor7Tracker.getPhase();
        return phase == Floor7Tracker.Phase.UNKNOWN ? Floor7Tracker.getPhaseAt() : phase;
    }

    private static String labelText(String label, boolean distance, double dist) {
        boolean hasLabel = label != null && !label.isBlank();
        if (!hasLabel && !distance) {
            return null;
        }
        if (!distance) {
            return label;
        }
        // Math.round is "%.0f"'s HALF_UP for a distance (never negative), without building a Formatter per spot per frame.
        String d = Math.round(dist) + "m";
        return hasLabel ? label + " §7(" + d + ")" : d;
    }

    /** Same billboard transform as Thorn's stun spots / Waypoint Routes' numbers (26.1.2 nametag transform). */
    static void renderLabel(LevelRenderContext context, double x, double y, double z,
                            String text, int color) {
        PoseStack poseStack = context.poseStack();
        if (poseStack == null) {
            return;
        }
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
