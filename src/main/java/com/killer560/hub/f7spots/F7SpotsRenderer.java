package com.killer560.hub.f7spots;

import com.killer560.hub.compat.McRender;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.BoxStyles;
import com.killer560.hub.util.StyledBoxes;
import com.killer560.hub.util.WorldRenderUtils;
import com.killer560.hub.witherdragons.P5State;
import com.killer560.hub.witherdragons.WitherDragon;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * World rendering for the three spot cards, each in its own draw: aim crosshairs, stand boxes and the built-in boss shots (stand
 * box plus crosshair). Depth-tested (informational markers, not an ESP).
 */
public final class F7SpotsRenderer {

    /** Without the Wither Dragons module nothing tracks the dragons, so every one shows. */
    private static final boolean DRAGONS_TRACKED = Modules.installed("witherdragons");

    /** Spots drawn since boot by Last Breath Helper, Wither Aim Spots and Standing Spots (testkit). */
    private static final long[] DRAWN = new long[3];

    private F7SpotsRenderer() {
    }

    public static long[] drawnCounts() {
        return DRAWN.clone();
    }

    // ---- Last Breath Helper ----

    static void dragonSpots(LevelRenderContext context, Player player) {
        LastBreathHelperConfig cfg = LastBreathHelperConfig.getInstance();
        if (currentPhase() != Floor7Tracker.Phase.P5) {
            return;
        }
        DungeonClass self = P5State.selfClass();
        if (cfg.isArrowStack()) {
            dragonSpots(context, player, cfg, AimSpots.ARROW_STACK, self);
        }
        dragonSpots(context, player, cfg, AimSpots.DRAGON_LB, self);
        dragonSpots(context, player, cfg, cfg.spots().all(), self);
    }

    private static void dragonSpots(LevelRenderContext context, Player player, LastBreathHelperConfig cfg, List<AimSpot> spots,
                                    DungeonClass self) {
        for (AimSpot spot : spots) {
            if (dragonShows(cfg, spot, self)) {
                drawAimSpot(context, BoxStyles.LAST_BREATH_HELPER, player, spot, cfg.getSpotColor(), cfg.getMarkerSize(),
                        cfg.isShowNames(), cfg.isShowDistance());
                DRAWN[0]++;
            }
        }
    }

    /** Its class, and with Show Every Dragon off only while its dragon is spawning or alive. */
    public static boolean dragonShows(LastBreathHelperConfig cfg, AimSpot spot, DungeonClass self) {
        WitherDragon dragon = spot.situation().dragon();
        return spot.appliesTo(self, cfg.isAllClasses())
                && (dragon == null || cfg.isEveryDragon() || !DRAGONS_TRACKED || dragon.state() != WitherDragon.State.DEAD);
    }

    // ---- Wither Aim Spots ----

    static void witherSpots(LevelRenderContext context, Player player) {
        WitherAimSpotsConfig cfg = WitherAimSpotsConfig.getInstance();
        String floor = DungeonState.getFloor();
        DungeonClass self = P5State.selfClass();
        Floor7Tracker.Phase phase = currentPhase();
        drawnShots = drawnCrosshairs = 0;
        for (BossShot shot : BossShot.BUILT_IN) {
            if (shotShows(cfg, shot, floor, self, phase)) {
                drawShot(context, cfg, player, shot);
                DRAWN[1]++;
            }
        }
        if (!floorShows(cfg, floor)) {
            return;
        }
        for (AimSpot spot : cfg.spots().all()) {
            if ((!cfg.isCurrentPhaseOnly() || spot.situation().activeIn(phase)) && spot.appliesTo(self, cfg.isAllClasses())) {
                drawAimSpot(context, BoxStyles.WITHER_AIM_SPOTS, player, spot, cfg.getAimColor(), cfg.getMarkerSize(),
                        cfg.isShowNames(), cfg.isShowDistance());
                DRAWN[1]++;
            }
        }
    }

    /** Only Show On M7 hides every wither spot outside M7 (the floor unknown too). */
    private static boolean floorShows(WitherAimSpotsConfig cfg, String floor) {
        return !cfg.isM7Only() || "M7".equals(floor);
    }

    /** Whether a built-in shot is drawn: its floor, phase and class, Only Show On M7, and Show i4 Spot In F7 for the i4 one. */
    public static boolean shotShows(WitherAimSpotsConfig cfg, BossShot shot, String floor, DungeonClass self, Floor7Tracker.Phase phase) {
        boolean floorOk = floorShows(cfg, floor) || shot.i4() && cfg.isI4InF7() && "F7".equals(floor);
        return floorOk && shot.onFloor(floor) && (!cfg.isCurrentPhaseOnly() || shot.situation().activeIn(phase))
                && (cfg.isAllClasses() || self == null || shot.classes().contains(self));
    }

    /** Shots and their aim markers drawn in the last frame (testkit evidence that the markers really drew). */
    private static int drawnShots, drawnCrosshairs;
    private static final BossShot[] DRAWN_SHOTS = new BossShot[BossShot.BUILT_IN.size()];
    private static int drawnStandArgb, drawnAimArgb;

    public static int[] drawnForTest() {
        return new int[]{drawnShots, drawnCrosshairs};
    }

    /** Per marker drawn in the last frame, stand box then aim marker of each shot: {label, x, y, z, argb, size}. */
    public static List<Object[]> drawnMarksForTest() {
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < drawnShots; i++) {
            BossShot s = DRAWN_SHOTS[i];
            Vec3 f = s.feet(), m = s.marker();
            out.add(new Object[]{s.standLabel(), f.x, f.y, f.z, drawnStandArgb, 1.0});
            out.add(new Object[]{s.aimLabel(), m.x, m.y, m.z, drawnAimArgb, aimSize(WitherAimSpotsConfig.getInstance(), s)});
        }
        return out;
    }

    private static double aimSize(WitherAimSpotsConfig cfg, BossShot shot) {
        return Math.max(cfg.getMarkerSize(), shot.markerDistance() * 0.03);
    }

    /** A stand box and, always, its aim marker, sized to read from the box. */
    private static void drawShot(LevelRenderContext context, WitherAimSpotsConfig cfg, Player player, BossShot shot) {
        Vec3 feet = shot.feet(), m = shot.marker();
        int standArgb = cfg.getStandColor(), aimArgb = cfg.getAimColor();
        drawStandBox(context, BoxStyles.WITHER_AIM_SPOTS, standBox(player, feet.x, feet.y, feet.z, cfg.isFitShape()), standArgb,
                labelText(cfg.isShowNames() ? shot.standLabel() : null, cfg.isShowDistance(), player.position().distanceTo(feet)));
        drawCrosshair(context, BoxStyles.WITHER_AIM_SPOTS, aimSize(cfg, shot), m, aimArgb,
                labelText(cfg.isShowNames() ? shot.aimLabel() : null, cfg.isShowDistance(), player.position().distanceTo(m)));
        DRAWN_SHOTS[drawnShots++] = shot;
        drawnStandArgb = standArgb;
        drawnAimArgb = aimArgb;
        drawnCrosshairs++;
    }

    // ---- Standing Spots ----

    static void standingSpots(LevelRenderContext context, Player player) {
        StandingSpotsConfig cfg = StandingSpotsConfig.getInstance();
        String floor = DungeonState.getFloor();
        Floor7Tracker.Phase phase = currentPhase();
        drawStandingSpot(context, cfg, player, WalkWaypoint.BUILT_IN, floor, phase);
        for (WalkWaypoint w : cfg.spots().all()) {
            drawStandingSpot(context, cfg, player, w, floor, phase);
        }
    }

    private static void drawStandingSpot(LevelRenderContext context, StandingSpotsConfig cfg, Player player, WalkWaypoint w,
                                         String floor, Floor7Tracker.Phase phase) {
        if (!w.appliesTo(floor, phase, cfg.isCurrentPhaseOnly())) {
            return;
        }
        AABB box = standBox(player, w.x(), w.y(), w.z(), cfg.isFitShape());
        drawStandBox(context, BoxStyles.STANDING_SPOTS, box, w.color() == 0 ? cfg.getColor() : w.color(),
                labelText(cfg.isShowNames() ? w.label() : null, cfg.isShowDistance(), player.position().distanceTo(box.getCenter())));
        DRAWN[2]++;
    }

    // ---- shared ----

    /** Chat-driven phase first ({@link Floor7Tracker#getPhase()}), falling back to the y-level phase. */
    static Floor7Tracker.Phase currentPhase() {
        Floor7Tracker.Phase phase = Floor7Tracker.getPhase();
        return phase == Floor7Tracker.Phase.UNKNOWN ? Floor7Tracker.getPhaseAt() : phase;
    }

    private static void drawStandBox(LevelRenderContext context, BoxStyles.Key style, AABB box, int argb, String text) {
        float[] c = WorldRenderUtils.argbToFloats(argb);
        StyledBoxes.box(context, style, box, c[0], c[1], c[2], 0.3f, 1f, 2f, false);
        if (text != null) {
            renderLabel(context, (box.minX + box.maxX) / 2, box.maxY + 0.6, (box.minZ + box.maxZ) / 2, text, 0xFF000000 | argb);
        }
    }

    // Fit To Block Shape: the block's outline bounds, read again only when that block's state changes.
    private static final Map<Long, Object[]> SHAPES = new HashMap<>();
    private static Object shapesLevel;

    /** The box of the block at (x, y, z): its outline's bounds when {@code fit} and it has one, else the full block. */
    static AABB standBox(Player player, double x, double y, double z, boolean fit) {
        BlockPos pos = BlockPos.containing(x, y, z);
        AABB full = new AABB(pos);
        if (!fit) {
            return full;
        }
        Level level = player.level();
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

    private static void drawAimSpot(LevelRenderContext context, BoxStyles.Key style, Player player, AimSpot spot, int cardArgb,
                                    double size, boolean names, boolean distance) {
        Vec3 at = new Vec3(spot.x(), spot.y(), spot.z());
        String label = !names ? null : spot.label().isBlank() ? spot.situation().label : spot.label();
        drawCrosshair(context, style, size, at, spot.color() == 0 ? cardArgb : spot.color(),
                labelText(label, distance, player.position().distanceTo(at)));
    }

    /** A small box with a 3D crosshair through the point, so it reads as "aim exactly here", not "stand in this box". */
    private static void drawCrosshair(LevelRenderContext context, BoxStyles.Key style, double size, Vec3 at, int argb, String text) {
        float[] c = WorldRenderUtils.argbToFloats(argb);
        double arm = size * 1.5;
        StyledBoxes.box(context, style, AABB.ofSize(at, size, size, size), c[0], c[1], c[2], 0.25f, 1f, 2f, false);
        WorldRenderUtils.renderLineStrip(context, List.of(at.add(-arm, 0, 0), at.add(arm, 0, 0)), c[0], c[1], c[2], 1f, 2f);
        WorldRenderUtils.renderLineStrip(context, List.of(at.add(0, -arm, 0), at.add(0, arm, 0)), c[0], c[1], c[2], 1f, 2f);
        WorldRenderUtils.renderLineStrip(context, List.of(at.add(0, 0, -arm), at.add(0, 0, arm)), c[0], c[1], c[2], 1f, 2f);
        if (text != null) {
            renderLabel(context, at.x, at.y + size / 2.0 + 0.6, at.z, text, 0xFF000000 | argb);
        }
    }

    private static String labelText(String label, boolean distance, double dist) {
        boolean hasLabel = label != null && !label.isBlank();
        if (!distance) {
            return hasLabel ? label : null;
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
            McRender.rotate(poseStack, McRender.cameraRotation(context));
            poseStack.scale(s, -s, s);
            McRender.drawText(context, font, text, -McRender.textWidth(font, text) / 2f, -font.lineHeight / 2f, color, false, poseStack, Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);
        } finally {
            poseStack.popPose();
        }
    }
}
