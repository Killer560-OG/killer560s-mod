package com.killer560.hub.i4sensors;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.killer560.hub.compat.McBlocks;

/**
 * Sharp Shooter "Solver": highlights shot blocks green and marks the proper Terminator prediction spots. Visual
 * only, both builds.
 * <p>
 * A target seen going {@code EMERALD_BLOCK -> BLUE_TERRACOTTA} is a hit (the unlit state is also blue terracotta,
 * so only the transition counts). Rows with unhit targets get dots at x 67.5 and x 65.5 on the wall's front
 * face z 50, only where one still covers an unhit target.
 * <p>
 * Tracks the wall independent of Auto i4; resets when a hit target lights again (new attempt) or the player
 * leaves the i4 area. Renders only while {@link I4SensorsFeature#isNearDevice()} and, on Hypixel, in F7/M7.
 */
public final class I4SolverFeature {

    // Flat plates 0.6 blocks wide, drawn in the user's Aim Marker Color.
    private static final double DOT_HALF = 0.3;
    private static final double DOT_DEPTH_HALF = 0.03;
    private static final int CIRCLE_SLICES = 16;

    // Client-side only while the Solver is active at the device; restored when it stops. The stained glass
    // between the target columns (wall plane and the layer in front) is replaced with air, and the gaps between
    // the 9 targets (x 64-68, y 126-130) go black concrete so nothing tints the markers. Targets are never
    // touched, so hit tracking is unaffected.
    private static final int MASK_MIN_X = 64, MASK_MAX_X = 68, MASK_MIN_Y = 126, MASK_MAX_Y = 130;
    private static final int WALL_Z = 50;
    private static final int FRONT_Z = 49;
    // Flags 2|16: tell the renderer, but skip neighbor shape updates.
    private static final int CLIENT_ONLY_FLAGS = 18;
    private static final Map<BlockPos, BlockState> maskedOriginals = new HashMap<>();
    private static Object maskedInLevel = null;

    private static final Set<BlockPos> hits = new HashSet<>();
    private static final Map<BlockPos, BlockState> lastWall = new HashMap<>();

    /** The device is completed: nothing is left to mark until a target lights again. */
    private static boolean done = false;

    /** A sim restart or a new world: the hits drawn so far are gone. */
    public static void resetAttempt() {
        hits.clear();
        lastWall.clear();
        done = false;
    }

    static void completed() {
        hits.clear();
        done = true;
    }
    private static boolean wasActive = false;
    private static boolean wasOnPad = false;

    private I4SolverFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("I4SolverFeature", client -> tick()));
        LevelRenderEvents.COLLECT_SUBMITS.register(I4SolverFeature::render);
    }

    private static String gate(Minecraft client) {
        if (!I4SensorsConfig.getInstance().isSolverEnabled()) {
            return "off";
        }
        if (client.player == null || client.level == null || !I4SensorsFeature.isNearDevice()) {
            return "not near i4";
        }
        return !I4SensorsFeature.isOnP3Sim(client) && !DungeonState.isF7OrM7() ? "not in F7/M7" : "";
    }

    private static void tick() {
        Minecraft client = Minecraft.getInstance();
        String gate = gate(client);
        boolean active = gate.isEmpty();
        if (client.level != maskedInLevel) {
            maskedOriginals.clear(); // a different world - nothing of ours is left to restore
            resetAttempt();
            maskedInLevel = client.level;
        }
        if (active) {
            maskWall(client);
        } else if (!maskedOriginals.isEmpty()) {
            restoreWall(client);
        }
        if (!active) {
            if (wasActive) {
                resetAttempt();
            }
            wasActive = false;
            return;
        }
        wasActive = true;
        // Wipe progress when the player steps off the pressure pad (Hypixel cancels the device then). A device
        // canceled while standing on it shows as a hit target lighting again, which clears below.
        boolean onPad = I4SensorsFeature.isOnDevice(client.player.position());
        if (wasOnPad && !onPad && !hits.isEmpty()) {
            hits.clear();
        }
        wasOnPad = onPad;
        boolean first = lastWall.isEmpty();
        for (BlockPos pos : I4SensorsFeature.DEV_BLOCKS) {
            BlockState now = client.level.getBlockState(pos);
            BlockState old = lastWall.put(pos, now);
            if (first || old == null || old == now) {
                continue;
            }
            String from = I4SensorsFeature.blockId(old);
            String to = I4SensorsFeature.blockId(now);
            if (to.equals("emerald_block")) {
                done = false;
            }
            if (from.equals("emerald_block") && to.equals("blue_terracotta") && !done) {
                hits.add(pos);
            } else if (to.equals("emerald_block") && hits.contains(pos)) {
                hits.clear();
            }
        }
    }

    // The wall's gap blocks and the layer of glass in front of it, built once: this check runs every tick the solver is active.
    private static final BlockPos[] WALL_GAPS;
    private static final BlockPos[] FRONT_LAYER;

    static {
        List<BlockPos> gaps = new java.util.ArrayList<>();
        List<BlockPos> front = new java.util.ArrayList<>();
        for (int x = MASK_MIN_X; x <= MASK_MAX_X; x++) {
            for (int y = MASK_MIN_Y; y <= MASK_MAX_Y; y++) {
                BlockPos wall = new BlockPos(x, y, WALL_Z);
                if (!I4SensorsFeature.DEV_BLOCKS.contains(wall)) {
                    gaps.add(wall);
                }
                front.add(new BlockPos(x, y, FRONT_Z));
            }
        }
        WALL_GAPS = gaps.toArray(new BlockPos[0]);
        FRONT_LAYER = front.toArray(new BlockPos[0]);
    }

    private static void maskWall(Minecraft client) {
        BlockState black = McBlocks.BLACK_CONCRETE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        for (BlockPos wall : WALL_GAPS) {
            mask(client, wall, black);
        }
        for (BlockPos front : FRONT_LAYER) {
            BlockState state = client.level.getBlockState(front);
            // Air is the common answer once the glass is hidden, so it skips the registry-name lookup.
            if (!state.isAir() && I4SensorsFeature.blockId(state).contains("glass")) {
                mask(client, front, air);
            }
        }
    }

    /** @return 1 if the block had to be (re)placed - first time, or the server re-sent the real block. */
    private static int mask(Minecraft client, BlockPos pos, BlockState replacement) {
        BlockState current = client.level.getBlockState(pos);
        if (current == replacement) {
            return 0;
        }
        maskedOriginals.put(pos, current);
        client.level.setBlock(pos, replacement, CLIENT_ONLY_FLAGS);
        return 1;
    }

    private static void restoreWall(Minecraft client) {
        if (client.level != null) {
            BlockState black = McBlocks.BLACK_CONCRETE.defaultBlockState();
            for (Map.Entry<BlockPos, BlockState> entry : maskedOriginals.entrySet()) {
                BlockState current = client.level.getBlockState(entry.getKey());
                if (current == black || current.isAir()) {
                    client.level.setBlock(entry.getKey(), entry.getValue(), CLIENT_ONLY_FLAGS);
                }
            }
        }
        maskedOriginals.clear();
    }

    /** Highlight boxes per target block: the blocks are fixed (9 on the wall), so each is built once. */
    private static final Map<BlockPos, AABB> HIT_BOXES = new HashMap<>();
    private static final Map<BlockPos, AABB> DEV_BOXES = new HashMap<>();

    private static void render(LevelRenderContext context) {
        if (!wasActive || done) {
            return; // the tick keeps this current; re-running the whole gate every frame only rebuilt strings
        }
        I4SensorsConfig cfg = I4SensorsConfig.getInstance();
        // Hit targets in Hit Color.
        float[] hit = WorldRenderUtils.argbToFloats(cfg.getSolverHitColor());
        for (BlockPos pos : hits) {
            AABB box = HIT_BOXES.computeIfAbsent(pos, bp -> new AABB(bp).inflate(0.03));
            com.killer560.hub.util.StyledBoxes.box(context, com.killer560.hub.util.BoxStyles.I4_SOLVER, box, hit[0], hit[1], hit[2], 0.75f, 1f, 3f, false);
        }
        if (!cfg.isSolverShowPredictions()) {
            return;
        }
        List<BlockPos> dev = I4SensorsFeature.DEV_BLOCKS;
        // Targets still to shoot: a vivid purple overlay (not a block swap: hit tracking reads the real block
        // change). Lit (emerald) targets are left as-is so the green "shoot this now" reads clearly.
        net.minecraft.client.multiplayer.ClientLevel level = Minecraft.getInstance().level;
        for (BlockPos pos : dev) {
            if (hits.contains(pos) || level == null
                    || level.getBlockState(pos).is(Blocks.EMERALD_BLOCK)) {
                continue;
            }
            com.killer560.hub.util.StyledBoxes.box(context, com.killer560.hub.util.BoxStyles.I4_SOLVER, DEV_BOXES.computeIfAbsent(pos, bp -> new AABB(bp).inflate(0.02)), 0.72f, 0.2f, 1f, 0.7f, 1f, 2f, false);
        }
        float[] rgba = WorldRenderUtils.argbToFloats(cfg.getSolverColor());
        for (int row = 0; row < 3; row++) {
            boolean col0 = !hits.contains(dev.get(row * 3));
            boolean col1 = !hits.contains(dev.get(row * 3 + 1));
            boolean col2 = !hits.contains(dev.get(row * 3 + 2));
            // A spot between two blocks is shown only while both are unhit: with either hit it can no longer catch both.
            boolean left = spotShown(col0, col1);   // x 67.5 covers x68 + x66
            boolean right = spotShown(col1, col2);  // x 65.5 covers x66 + x64
            // Auto i4's aim height (131 - 2*row) includes arrow-drop compensation; a manual player only needs
            // the gap, so the marker sits at the block's center.
            double y = 130.5 - 2.0 * row;
            if (left) {
                dot(context, 67.5, y, rgba);
            }
            if (right) {
                dot(context, 65.5, y, rgba);
            }
        }
    }

    /** A between-blocks spot is worth showing only while both blocks beside it are still unhit. */
    public static boolean spotShown(boolean unhitA, boolean unhitB) {
        return unhitA && unhitB;
    }

    private static void dot(LevelRenderContext context, double x, double y, float[] rgba) {
        if (!com.killer560.hub.util.BoxStyles.I4_SOLVER.style().fill()) {
            double h = DOT_HALF;
            com.killer560.hub.util.StyledBoxes.box(context, com.killer560.hub.util.BoxStyles.I4_SOLVER, new AABB(x - h, y - h, 49.9 - DOT_DEPTH_HALF, x + h, y + h, 49.9 + DOT_DEPTH_HALF),
                    rgba[0], rgba[1], rgba[2], 1f, 1f, 2f, false);
            return;
        }
        // Just in front of the wall's front face (z 50) so it isn't hidden inside the blocks.
        // Filled circle, no border. The render helper only draws boxes, so the disc is thin horizontal slices
        // whose widths follow the circle's chord.
        double sliceHeight = (DOT_HALF * 2) / CIRCLE_SLICES;
        for (int i = 0; i < CIRCLE_SLICES; i++) {
            double y0 = y - DOT_HALF + i * sliceHeight;
            double mid = y0 + sliceHeight / 2 - y;
            double halfWidth = Math.sqrt(Math.max(0, DOT_HALF * DOT_HALF - mid * mid));
            AABB slice = new AABB(x - halfWidth, y0, 49.9 - DOT_DEPTH_HALF, x + halfWidth, y0 + sliceHeight, 49.9 + DOT_DEPTH_HALF);
            WorldRenderUtils.renderFilledBox(context, slice, rgba[0], rgba[1], rgba[2], com.killer560.hub.util.BoxStyles.I4_SOLVER.fillAlpha(1f));
        }
    }
}
