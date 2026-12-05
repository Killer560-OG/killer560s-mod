package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.WorldRenderUtils;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;
import java.util.Optional;
import com.killer560.hub.compat.McRender;

/**
 * Every puzzle/boss solver's world drawing goes through here instead of {@link WorldRenderUtils}, so the solver's own setting
 * ({@link SolverEspConfig#isThroughWalls(SolverEspConfig.Solver)}) decides whether its answer shows through blocks. Both modes use this class's
 * own render types, which WRITE depth: on 26.3 water is drawn after the box and would paint over one that wrote none (docs/LESSONS-GUI.md).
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
        /** Passes every fragment and WRITES depth, so water behind the box fails its depth test and water in front still tints it. */
        private static final Optional<DepthStencilState> WRITE_DEPTH_ALWAYS = Optional.of(new DepthStencilState(
                CompareOp.ALWAYS_PASS, true));

        private static final RenderPipeline.Builder LINES_BASE = com.killer560.hub.compat.McRender.linesColorTarget(RenderPipeline.builder(RenderPipelines.LINES_SNIPPET))
                .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/solver_lines_through_walls"))
                .withCull(false)
                .withDepthStencilState(WRITE_DEPTH_ALWAYS);
        private static final RenderPipeline.Builder FILLED_BASE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/solver_filled_through_walls"))
                .withCull(false)
                .withDepthStencilState(WRITE_DEPTH_ALWAYS);

        // OIT pipelines (26.3, Improved Transparency on): without them the first blended draw throws; see McRender.withOitNoDepth.
        static final RenderType LINES = RenderType.create("killer560smod_solver_lines_through_walls",
                McRender.withOitNoDepth(McRender.sortLinesOnUpload(RenderSetup.builder(RenderPipelines.register(LINES_BASE.build()))),
                        "killer560smod_solver_lines", true).createRenderSetup());

        static final RenderType FILLED = RenderType.create("killer560smod_solver_filled_through_walls",
                McRender.withOitNoDepth(RenderSetup.builder(RenderPipelines.register(FILLED_BASE.build())).sortOnUpload(),
                        "killer560smod_solver_filled", false).createRenderSetup());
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
        return off;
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

    private static boolean throughWalls(SolverEspConfig.Solver solver) {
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
        McRender.inCameraSpace(context, throughWalls(solver) ? ThroughWalls.LINES : Depth.LINES, (pose, buffer) ->
                com.killer560.hub.util.BoxVerts.lineBox(pose, buffer, box.inflate(Z_FIGHT_NUDGE), cr, cg, cb, a, w));
    }

    /** A solver waypoint in the solver's Waypoint Style - an outline, or a translucent full block. */
    public static void renderWaypoint(SolverEspConfig.Solver solver, LevelRenderContext context, AABB box, float r, float g,
                                      float b, float thickness) {
        renderWaypoint(solver, -1, context, box, r, g, b, thickness);
    }

    public static void renderWaypoint(SolverEspConfig.Solver solver, int slot, LevelRenderContext context, AABB box, float r,
                                      float g, float b, float thickness) {
        if (off(solver)) return;
        if (SolverEspConfig.getInstance().getWaypointStyle(solver) == SolverEspConfig.WaypointStyle.FULL) {
            renderFilledBox(solver, slot, context, box, r, g, b, 0.45f);
        } else {
            renderOutlineBox(solver, slot, context, box, r, g, b, 1f, thickness);
        }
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
        McRender.inCameraSpace(context, throughWalls(solver) ? ThroughWalls.FILLED : Depth.FILLED, (pose, buffer) ->
                com.killer560.hub.util.BoxVerts.filledBox(pose.pose(), buffer, box.inflate(Z_FIGHT_NUDGE), cr, cg, cb, a));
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
