package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import com.killer560.hub.compat.McRender;

/**
 * Every puzzle/boss solver's world drawing goes through here instead of {@link WorldRenderUtils}, so the solver's own setting
 * ({@link SolverEspConfig#isThroughWalls(SolverEspConfig.Solver)}) decides whether its answer shows through blocks. Both modes use this class's
 * shared render types, which leave depth behind: on 26.3 water is drawn after the box and would paint over one that wrote none (docs/LESSONS-GUI.md).
 */
public final class SolverEspRender {

    private SolverEspRender() {
    }

    /** Called from each solver's {@code register()} so the pipelines exist before the renderer precompiles them. Safe to call repeatedly. */
    public static void init() {
        RenderType unused = ThroughWalls.LINES;
        unused = Depth.LINES;
    }

    /** Registers a solver's world drawing after translucent TERRAIN: water is drawn after the features pass and would paint over it. */
    static void registerRender(String name, java.util.function.BooleanSupplier rawEnabled,
                               net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentTerrain listener) {
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(
                com.killer560.hub.util.FeatureGuard.collectTerrain(
                        com.killer560.hub.util.FeatureBits.register(name + " render", rawEnabled), listener));
    }

    /** Holder idiom - built once, on {@link #init()}. */
    private static final class ThroughWalls {
        static final RenderType LINES = com.killer560.hub.util.EspTypes.LINES_THRU;

        static final RenderType FILLED = com.killer560.hub.util.EspTypes.FILLED_THRU;
    }

    /** The depth-tested types are the shared ones (util/EspTypes, depth-biased against z-fighting a block face). */
    private static final class Depth {
        static final RenderType LINES = com.killer560.hub.util.EspTypes.LINES;

        static final RenderType FILLED = com.killer560.hub.util.EspTypes.FILLED;
    }

    /** The solver's own Highlight switch: off, the methods below draw nothing for it. */
    private static boolean off(SolverEspConfig.Solver solver) {
        boolean off = !SolverEspConfig.getInstance().isEnabled(solver);
        noteMode(solver, off);
        if (!off && !ownDrawing) drawn++;
        return off;
    }

    private static long drawn;

    /** Set by the sim around its puzzle's own beams, which go through here without being a solver's. */
    public static boolean ownDrawing;

    /** Draw calls any solver has got through so far; the testkit checks a switched-off solver adds none. */
    public static long drawnForTest() {
        return drawn;
    }

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-puzzlesolvers");
    /** Logging only: the draw mode last logged per solver (by ordinal; -1 never), as ints so the per-frame check allocates nothing. */
    private static final int[] lastMode = new int[SolverEspConfig.Solver.values().length];

    static {
        java.util.Arrays.fill(lastMode, -1);
    }

    private static void noteMode(SolverEspConfig.Solver solver, boolean off) {
        if (solver == null) return;
        boolean through = !off && throughWalls(solver);
        SolverEspConfig.WaypointStyle style = off ? null : SolverEspConfig.getInstance().getWaypointStyle(solver);
        int code = off ? 0 : 1 + (through ? 1 : 0) + 2 * (style == null ? 0 : style.ordinal() + 1);
        int i = solver.ordinal();
        if (lastMode[i] == code) return;
        lastMode[i] = code;
        LOGGER.info("[SolverEsp] {} draws: {}", solver, off ? "highlight off - nothing drawn"
                : (through ? "through walls" : "depth-tested") + ", waypoint style " + style);
    }

    /** True while Stream Safe draws the legit build's version into the frame: depth-tested. */
    public static boolean legitPass;

    public static boolean throughWalls(SolverEspConfig.Solver solver) {
        if (legitPass) return false;
        // Livid's through-walls highlight is cheat-only.
        if (solver == SolverEspConfig.Solver.LIVID && !com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) return false;
        return SolverEspConfig.getInstance().isThroughWalls(solver);
    }

    /** Nudges a box out half a millimeter so its outline does not z-fight the block face it sits on. */
    private static final double Z_FIGHT_NUDGE = 0.005;

    /** One channel of the picked color for {@code slot}, or {@code def} when none was picked (argb 0). */
    private static float ch(int argb, int shift, float def) {
        return argb == 0 ? def : ((argb >> shift) & 255) / 255f;
    }

    /** The solver's own line width override, else the call's. */
    private static float width(SolverEspConfig.Solver solver, float thickness) {
        float w = SolverEspConfig.getInstance().getLineWidth(solver);
        return w > 0f ? w : thickness;
    }

    public static void renderOutlineBox(SolverEspConfig.Solver solver, LevelRenderContext context, AABB box, float r, float g,
                                        float b, float a, float thickness) {
        renderOutlineBox(solver, -1, context, box, r, g, b, a, thickness);
    }

    /** {@code slot}: the color slot the player may override for this call (see {@link SolverEspConfig#getColor}), -1 for none. */
    public static void renderOutlineBox(SolverEspConfig.Solver solver, int slot, LevelRenderContext context, AABB box, float r,
                                        float g, float b, float a, float thickness) {
        if (off(solver)) return;
        int c = SolverEspConfig.getInstance().getColor(solver, slot);
        float cr = ch(c, 16, r), cg = ch(c, 8, g), cb = ch(c, 0, b), w = width(solver, thickness);
        BlockPos exact = exactBlock(solver, box);
        McRender.inCameraSpace(context, throughWalls(solver) ? ThroughWalls.LINES : Depth.LINES, (pose, buffer) ->
                com.killer560.hub.util.BlockOutline.lines(pose, buffer, exact, box.inflate(Z_FIGHT_NUDGE), cr, cg, cb, a, w));
    }

    /** The block a unit box sits on when the solver's Precise Outline is on, else null (the plain box is drawn). */
    private static BlockPos exactBlock(SolverEspConfig.Solver solver, AABB box) {
        if (!SolverEspConfig.getInstance().isPrecise(solver) || box.getXsize() > 1.01 || box.getYsize() > 1.01
                || box.getZsize() > 1.01) {
            return null;
        }
        return BlockPos.containing(box.getCenter());
    }

    /** A solver waypoint in the solver's Waypoint Style - an outline, or a translucent full block. */
    public static void renderWaypoint(SolverEspConfig.Solver solver, LevelRenderContext context, AABB box, float r, float g,
                                      float b, float thickness) {
        renderWaypoint(solver, -1, context, box, r, g, b, thickness);
    }

    public static void renderWaypoint(SolverEspConfig.Solver solver, int slot, LevelRenderContext context, AABB box, float r,
                                      float g, float b, float thickness) {
        renderStyled(solver, slot, context, box, r, g, b, 0.45f, 1f, thickness);
    }

    /** A box in the solver's style: fill at {@code fillA}, outline at {@code lineA}, or both. */
    public static void renderStyled(SolverEspConfig.Solver solver, int slot, LevelRenderContext context, AABB box, float r,
                                    float g, float b, float fillA, float lineA, float thickness) {
        if (off(solver)) return;
        SolverEspConfig.WaypointStyle style = SolverEspConfig.getInstance().getWaypointStyle(solver);
        if (style != SolverEspConfig.WaypointStyle.OUTLINE) renderFilledBox(solver, slot, context, box, r, g, b, fillA);
        if (style != SolverEspConfig.WaypointStyle.FULL) renderOutlineBox(solver, slot, context, box, r, g, b, lineA, thickness);
    }

    public static void renderFilledBox(SolverEspConfig.Solver solver, LevelRenderContext context, AABB box, float r, float g,
                                       float b, float a) {
        renderFilledBox(solver, -1, context, box, r, g, b, a);
    }

    public static void renderFilledBox(SolverEspConfig.Solver solver, int slot, LevelRenderContext context, AABB box, float r,
                                       float g, float b, float a) {
        if (off(solver)) return;
        int c = SolverEspConfig.getInstance().getColor(solver, slot);
        float cr = ch(c, 16, r), cg = ch(c, 8, g), cb = ch(c, 0, b);
        BlockPos exact = exactBlock(solver, box);
        McRender.inCameraSpace(context, throughWalls(solver) ? ThroughWalls.FILLED : Depth.FILLED, (pose, buffer) ->
                com.killer560.hub.util.BlockOutline.fill(pose.pose(), buffer, exact, box.inflate(Z_FIGHT_NUDGE), cr, cg, cb, a));
    }

    public static void renderLineStrip(SolverEspConfig.Solver solver, LevelRenderContext context, List<Vec3> points,
                                       float r, float g, float b, float a, float thickness) {
        renderLineStrip(solver, -1, context, points, r, g, b, a, thickness);
    }

    public static void renderLineStrip(SolverEspConfig.Solver solver, int slot, LevelRenderContext context, List<Vec3> points,
                                       float r, float g, float b, float a, float thickness) {
        if (off(solver)) return;
        if (points.size() < 2) return;
        int c = SolverEspConfig.getInstance().getColor(solver, slot);
        float cr = ch(c, 16, r), cg = ch(c, 8, g), cb = ch(c, 0, b), w = width(solver, thickness);
        // Copied now: on 26.2 the callback runs later in the frame, and callers pass live path lists.
        final Vec3[] pts = points.toArray(new Vec3[0]);
        McRender.inCameraSpace(context, throughWalls(solver) ? ThroughWalls.LINES : Depth.LINES, (pose, buffer) -> {
            com.killer560.hub.util.BoxVerts.lineStrip(pose, buffer, pts, cr, cg, cb, a, w);
        });
    }
}
