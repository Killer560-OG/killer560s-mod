package com.killer560.hub.util;

import com.killer560.hub.compat.McRender;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

/**
 * The mod's world-space highlight render types. Each leaves its depth behind (docs/LESSONS-GUI.md "A highlight box that
 * writes no depth"): water is drawn after the features pass on 26.3 and would paint over a box that wrote none.
 * {@link #FILLED} / {@link #LINES} are the depth-tested ones (replacing vanilla's {@code debugFilledBox} and
 * {@code LINES_TRANSLUCENT}), {@link #FILLED_THRU} / {@link #LINES_THRU} the through-walls ones: the depth test always
 * passes and writes nothing, then {@link #depthPass} writes depth only where the box is the nearest surface. Writing the
 * depth of a box behind a wall would let water behind that wall paint over it. Both through-walls draws are submitted
 * after translucent terrain ({@code McRender.submitGeometry}), so stained glass and water behind one stay drawn; a
 * depth-tested fill still hides the translucent blocks behind its own faces. Each has its Improved Transparency (OIT)
 * pipelines, or 26.3 with that option on throws every frame.
 * <p>
 * {@link #init()} must run at client init, before the renderer precompiles its pipeline list (called from the client entrypoint).
 */
public final class EspTypes {

    private EspTypes() {
    }

    private static final Optional<DepthStencilState> ALWAYS_NO_WRITE = Optional.of(new DepthStencilState(
            CompareOp.ALWAYS_PASS, false));

    /**
     * Depth bias (slope factor, constant) of the depth-tested types, the same pair vanilla's {@code pipeline/lines_depth_bias}
     * (the block outline) uses. A highlight on a block's bounds lies exactly on the block's own faces and z-fought them.
     * The bias moves every fragment a depth step toward the camera (26.x depth is reversed, test GREATER_THAN_OR_EQUAL),
     * so the highlight wins on a shared face and nothing changes elsewhere; no geometry moves, so no gap opens at range.
     * The slope term does the work (constant alone left 42% of an angled face bare); the constant of 1 is vanilla's and
     * covers faces seen head on.
     */
    static final float BIAS_SLOPE = 1f, BIAS_CONSTANT = 1f;

    private static final DepthStencilState DEPTH_BIASED = new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, true,
            BIAS_SLOPE, BIAS_CONSTANT);

    /**
     * Nearest layer only: like {@link #FILLED} but a STRICT depth test and no sort on upload, so quads submitted
     * nearest first leave the farther ones failing the test and a translucent wall reads the same in front of another wall
     * as in front of open cave. Same-plane quads (a wall's two faces) draw once.
     */
    public static final RenderType FILLED_NEAREST = RenderType.create("killer560smod_esp_filled_nearest",
            McRender.withOitDepthBias(RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                    .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/esp_filled_nearest"))
                    .withCull(false)
                    .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN, true, BIAS_SLOPE, BIAS_CONSTANT))
                    .build())), "killer560smod_esp_filled_nearest", false, BIAS_SLOPE, BIAS_CONSTANT)
                    .createRenderSetup());

    /**
     * One layer of a closed convex shell: back faces culled, depth tested with the bias but NO depth write, no sort. Every
     * pixel is covered by exactly one front face, so its color cannot depend on draw order ({@link #FILLED} rejected a
     * random share of far layers and read as a shifting patchwork). The caller emits the winding that faces the camera.
     */
    public static final RenderType FILLED_SHELL = RenderType.create("killer560smod_esp_filled_shell",
            McRender.withOitDepthBias(RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                    .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/esp_filled_shell"))
                    .withCull(true)
                    .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false, BIAS_SLOPE, BIAS_CONSTANT))
                    .build())), "killer560smod_esp_filled_shell", false, BIAS_SLOPE, BIAS_CONSTANT, true)
                    .createRenderSetup());

    /** Depth-tested (with {@link #BIAS_SLOPE} bias) and depth-writing translucent debug fill. */
    public static final RenderType FILLED = RenderType.create("killer560smod_esp_filled_depth",
            McRender.withOitDepthBias(RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                    .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/esp_filled_depth"))
                    .withCull(false)
                    .withDepthStencilState(DEPTH_BIASED)
                    .build())).sortOnUpload(), "killer560smod_esp_filled_depth", false, BIAS_SLOPE, BIAS_CONSTANT)
                    .createRenderSetup());

    /** {@link #FILLED} with back faces culled: the Mob Outline shell of {@link ModelHighlights}. */
    public static final RenderType HULL = RenderType.create("killer560smod_esp_hull_depth",
            McRender.withOitDepthBias(RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                    .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/esp_hull_depth"))
                    .withCull(true)
                    .withDepthStencilState(DEPTH_BIASED)
                    .build())).sortOnUpload(), "killer560smod_esp_hull_depth", false, BIAS_SLOPE, BIAS_CONSTANT, true)
                    .createRenderSetup());

    /** Depth-tested (biased like {@link #FILLED}) and depth-writing lines. */
    public static final RenderType LINES = RenderType.create("killer560smod_esp_lines_depth",
            McRender.withOitDepthBias(McRender.sortLinesOnUpload(RenderSetup.builder(RenderPipelines.register(
                    McRender.linesColorTarget(RenderPipeline.builder(RenderPipelines.LINES_SNIPPET))
                            .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/esp_lines_depth"))
                            .withCull(false)
                            .withDepthStencilState(DEPTH_BIASED)
                            .build()))), "killer560smod_esp_lines_depth", true, BIAS_SLOPE, BIAS_CONSTANT)
                    .createRenderSetup());

    /** Through walls (always passes). */
    public static final RenderType FILLED_THRU = RenderType.create("killer560smod_esp_filled_thru",
            McRender.withOitNoDepth(RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                    .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/esp_filled_thru"))
                    .withCull(false)
                    .withDepthStencilState(ALWAYS_NO_WRITE)
                    .build())).sortOnUpload(), "killer560smod_esp_filled_thru", false).createRenderSetup());

    /** Through-walls lines. */
    public static final RenderType LINES_THRU = RenderType.create("killer560smod_esp_lines_thru",
            McRender.withOitNoDepth(McRender.sortLinesOnUpload(RenderSetup.builder(RenderPipelines.register(
                    McRender.linesColorTarget(RenderPipeline.builder(RenderPipelines.LINES_SNIPPET))
                            .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/esp_lines_thru"))
                            .withCull(false)
                            .withDepthStencilState(ALWAYS_NO_WRITE)
                            .build()))), "killer560smod_esp_lines_thru", true).createRenderSetup());

    /** {@link #FILLED_THRU}'s second draw: depth only (no color), depth tested. */
    private static final RenderType FILLED_THRU_DEPTH = RenderType.create("killer560smod_esp_filled_thru_depth",
            RenderSetup.builder(RenderPipelines.register(McRender.noColor(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET))
                    .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/esp_filled_thru_depth"))
                    .withCull(false)
                    .withDepthStencilState(DEPTH_BIASED)
                    .build())).createRenderSetup());

    /** {@link #LINES_THRU}'s second draw. */
    private static final RenderType LINES_THRU_DEPTH = RenderType.create("killer560smod_esp_lines_thru_depth",
            McRender.sortLinesOnUpload(RenderSetup.builder(RenderPipelines.register(
                    McRender.noColor(RenderPipeline.builder(RenderPipelines.LINES_SNIPPET))
                            .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/esp_lines_thru_depth"))
                            .withCull(false)
                            .withDepthStencilState(DEPTH_BIASED)
                            .build()))).createRenderSetup());

    static {
        nameToShaderMod();
    }

    /** With a shader pack on, the shader mod skips every world draw whose pipeline it was not told about: name each one. */
    private static void nameToShaderMod() {
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Class<?> program = Class.forName("net.irisshaders.iris.api.v0.IrisProgram");
            Object shaders = api.getMethod("getInstance").invoke(null);
            Object fill = program.getField("BASIC").get(null), line = program.getField("LINES").get(null);
            Method assign = api.getMethod("assignPipeline", RenderPipeline.class, program);
            for (RenderType type : List.of(FILLED_NEAREST, FILLED_SHELL, FILLED, HULL, FILLED_THRU, FILLED_THRU_DEPTH)) {
                assign.invoke(shaders, type.pipeline(), fill);
            }
            for (RenderType type : List.of(LINES, LINES_THRU, LINES_THRU_DEPTH)) {
                assign.invoke(shaders, type.pipeline(), line);
            }
        } catch (ClassNotFoundException e) {
            // no shader mod
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ModLog.get("killer560smod-esp").warn("Highlights may not show with a shader pack on", e);
        }
    }

    /** The depth-only type drawn with a through-walls one, or null for any other type. */
    public static RenderType depthPass(RenderType type) {
        return type == FILLED_THRU ? FILLED_THRU_DEPTH : type == LINES_THRU ? LINES_THRU_DEPTH : null;
    }

    /** Forces the class to load (registers the pipelines). Safe to call any number of times. */
    public static void init() {
    }

    public static RenderType fill(boolean throughWalls) { return throughWalls ? FILLED_THRU : FILLED; }

    public static RenderType lines(boolean throughWalls) { return throughWalls ? LINES_THRU : LINES; }
}
