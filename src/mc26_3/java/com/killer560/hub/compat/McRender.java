package com.killer560.hub.compat;

import net.minecraft.client.renderer.SubmitNodeCollector;
import org.joml.Matrix4fc;
import org.joml.Matrix4fStack;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import org.joml.Vector4f;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * World-space drawing for the 26.2+ render model: custom geometry goes through a submit collector, and the camera
 * is read from the render state, so every camera call site must be inside a render event.
 */
public final class McRender {

    private McRender() {
    }

    /** Whether {@link #inCameraSpace} runs its callback later than the call; a reused scratch buffer must be copied first. */
    public static final boolean CALLBACK_RUNS_LATER = true;

    /** What a caller draws once the pose is in camera space. */
    public interface Geometry {
        void draw(PoseStack.Pose pose, VertexConsumer buffer);
    }

    /** Sorted upload for a LINES render type where the version allows it: 26.1.2 sorts lines, 26.2 refuses. */
    public static RenderSetup.RenderSetupBuilder sortLinesOnUpload(RenderSetup.RenderSetupBuilder builder) {
        // Only QUADS sort: appendDraw throws "Cannot sort draw with LINES".
        return builder;
    }

    /**
     * Gives a no-depth-test render type its Improved Transparency (OIT) pipelines; a type without throws "does not have OIT
     * pipelines set up". {@code lines} picks vanilla's OIT lines or debug-filled snippet as the base (the plain snippets
     * carry a blend the OIT stages reject).
     */
    public static RenderSetup.RenderSetupBuilder withOitNoDepth(RenderSetup.RenderSetupBuilder builder, String name,
                                                                boolean lines) {
        return builder.setOitPipelines(net.minecraft.client.renderer.RenderPipelines.register(
                net.minecraft.client.renderer.oit.OitPipelineSet.builder(name, RenderPipeline.builder(lines
                        ? net.minecraft.client.renderer.RenderPipelines.OIT_LINES_SNIPPET
                        : net.minecraft.client.renderer.RenderPipelines.OIT_DEBUG_FILLED_SNIPPET).withCull(false))
                        .withoutDepthTest().build()));
    }

    /** As {@link #withOitNoDepth}, for a depth-tested type: every stage's depth test (GREATER_THAN_OR_EQUAL, no write) gets the bias. */
    public static RenderSetup.RenderSetupBuilder withOitDepthBias(RenderSetup.RenderSetupBuilder builder, String name,
                                                                  boolean lines, float slope, float constant) {
        return withOitDepthBias(builder, name, lines, slope, constant, false);
    }

    /** {@link #withOitDepthBias(RenderSetup.RenderSetupBuilder, String, boolean, float, float)}, back faces culled when {@code cull}. */
    public static RenderSetup.RenderSetupBuilder withOitDepthBias(RenderSetup.RenderSetupBuilder builder, String name,
                                                                  boolean lines, float slope, float constant, boolean cull) {
        com.mojang.renderpearl.api.pipeline.DepthStencilState test = new com.mojang.renderpearl.api.pipeline.DepthStencilState(
                com.mojang.renderpearl.api.pipeline.CompareOp.GREATER_THAN_OR_EQUAL, false, slope, constant);
        java.util.function.Consumer<RenderPipeline.Builder> bias = cull
                ? b -> b.withDepthStencilState(test).withCull(true) : b -> b.withDepthStencilState(test);
        return builder.setOitPipelines(net.minecraft.client.renderer.RenderPipelines.register(
                net.minecraft.client.renderer.oit.OitPipelineSet.builder(name, RenderPipeline.builder(lines
                        ? net.minecraft.client.renderer.RenderPipelines.OIT_LINES_SNIPPET
                        : net.minecraft.client.renderer.RenderPipelines.OIT_DEBUG_FILLED_SNIPPET))
                        .withDepthBoundsModifier(bias).withTransmittanceModifier(bias).withAccumulateModifier(bias).build()));
    }

    /** Where the camera is this frame. */
    public static Vec3 cameraPos(LevelRenderContext context) {
        return context.levelState().cameraRenderState.pos;
    }

    /** The camera's rotation quaternion, for billboarding. Vanilla reuses the instance between frames: never keep it. */
    public static Quaternionf cameraRotation(LevelRenderContext context) {
        return context.levelState().cameraRenderState.orientation;
    }

    /** The camera's pitch, in degrees - {@code Camera.xRot()}. */
    public static float cameraXRot(LevelRenderContext context) {
        return context.levelState().cameraRenderState.xRot;
    }

    /** The camera's yaw, in degrees - {@code Camera.yRot()}. */
    public static float cameraYRot(LevelRenderContext context) {
        return context.levelState().cameraRenderState.yRot;
    }

    /** Unit vector the camera looks along: Camera's FORWARDS is (0, 0, -1) rotated by the camera rotation. A fresh vector each call. */
    public static Vector3fc cameraForward(LevelRenderContext context) {
        return new Vector3f(0.0F, 0.0F, -1.0F).rotate(cameraRotation(context));
    }

    /** Client init hook: the submit collector already groups custom geometry by render type, so nothing to do. */
    public static void registerBatching() {
    }

    /** Testkit: {geometry callbacks batched, batches drawn}; always 0 (see {@link #registerBatching}). */
    public static long[] batchStats() {
        return new long[]{0L, 0L};
    }

    // Font.width bakes a glyph the first time it sees a code point, which throws "Close the existing render pass" while
    // the world render events run inside the open pass. So a world renderer asks here: outside a pass this measures as
    // normal; inside one it answers from earlier widths, and an unseen string is queued, measured at the next safe point
    // (next COLLECT_SUBMITS or client tick) and estimated for that frame. Drawing is unaffected.

    private static final java.util.Map<Object, Integer> TEXT_WIDTHS = new java.util.HashMap<>();
    private static final java.util.LinkedHashSet<Object> TEXT_PENDING = new java.util.LinkedHashSet<>();
    private static final int TEXT_WIDTHS_MAX = 4096;
    private static long textWidthEstimates;
    private static long textWidthsWarmed;
    private static final org.slf4j.Logger TEXT_LOG = com.killer560.hub.util.ModLog.get("killer560smod-render");

    /** Client init: measures queued strings at points where no render pass is open. */
    public static void registerTextWidths() {
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS
                .register(ctx -> warmPendingText());
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(com.killer560.hub.util.FeatureGuard.end("McRender", client -> warmPendingText()));
    }

    /** Whether a render pass is open on the device's (single) command encoder right now. */
    public static boolean inRenderPass() {
        Object encoder = RenderSystem.getDevice().createCommandEncoder();
        if (encoder instanceof com.mojang.renderpearl.frontend.FrontendCommandEncoder frontend) {
            return frontend.isInRenderPass();
        }
        return true; // an encoder we do not know: assume the worst and never bake
    }

    /** {@code font.width(text)}, safe to call inside an open render pass (see above). */
    public static int textWidth(net.minecraft.client.gui.Font font, String text) {
        if (text == null) {
            return 0;
        }
        return textWidthOf(font, text);
    }

    /** {@code font.width(text)} for a component, safe to call inside an open render pass (see above). */
    public static int textWidth(net.minecraft.client.gui.Font font, net.minecraft.network.chat.FormattedText text) {
        if (text == null) {
            return 0;
        }
        return textWidthOf(font, text);
    }

    /** How many {@link #textWidth} answers were estimates; a caller that caches a width re-measures when this moved. */
    public static long textWidthEstimates() {
        return textWidthEstimates;
    }

    /** Testkit: {estimates answered, strings measured at a safe point}. */
    public static long[] textWidthStats() {
        return new long[]{textWidthEstimates, textWidthsWarmed};
    }

    private static int textWidthOf(net.minecraft.client.gui.Font font, Object text) {
        if (!inRenderPass()) {
            int w = measure(font, text);
            remember(text, w);
            return w;
        }
        Integer known = TEXT_WIDTHS.get(text);
        if (known != null) {
            return known;
        }
        TEXT_PENDING.add(text);
        if (textWidthEstimates++ == 0) {
            TEXT_LOG.info("[McRender] first text width asked inside an open render pass: estimated, measured at the next safe point");
        }
        return estimate(text instanceof String s ? s : ((net.minecraft.network.chat.FormattedText) text).getString());
    }

    private static int measure(net.minecraft.client.gui.Font font, Object text) {
        return text instanceof String s ? font.width(s) : font.width((net.minecraft.network.chat.FormattedText) text);
    }

    private static void remember(Object text, int width) {
        if (TEXT_WIDTHS.size() >= TEXT_WIDTHS_MAX && !TEXT_WIDTHS.containsKey(text)) {
            TEXT_WIDTHS.clear();
        }
        TEXT_WIDTHS.put(text, width);
    }

    private static void warmPendingText() {
        if (TEXT_PENDING.isEmpty() || inRenderPass()) {
            return;
        }
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        for (Object text : TEXT_PENDING) {
            remember(text, measure(font, text));
            if (textWidthsWarmed++ == 0) {
                TEXT_LOG.info("[McRender] first queued text width measured outside the render pass");
            }
        }
        TEXT_PENDING.clear();
    }

    /** About what the default font gives: 6 px a character (5 + 1 spacing), section-sign codes skipped. */
    private static int estimate(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '§' && i + 1 < s.length()) {
                i++;
                continue;
            }
            w += 6;
        }
        return w;
    }

    /** Runs {@code geometry} with the pose translated into camera space and a consumer for {@code type}. */
    public static void inCameraSpace(LevelRenderContext context, RenderType type, Geometry geometry) {
        if (com.killer560.hub.util.HighlightSuppression.hides()) return;
        if (com.killer560.hub.util.StreamSafeOverlay.capturing) {
            com.killer560.hub.util.StreamSafeOverlay.capture(context, geometry);
            return;
        }
        PoseStack poseStack = context.poseStack();
        Vec3 cam = cameraPos(context);
        poseStack.pushPose();
        poseStack.translate(-cam.x, -cam.y, -cam.z);
        // submitCustomGeometry captures the pose at submit time, so popping at once is correct although the callback runs later.
        submitGeometry(context.submitNodeCollector(), poseStack, type, geometry);
        poseStack.popPose();
    }

    /** How many times {@link #submitGeometry} calls a geometry of this type back. */
    public static int passes(RenderType type) {
        return com.killer560.hub.util.EspTypes.depthPass(type) != null
                && !net.minecraft.client.Minecraft.getInstance().options.improvedTransparency().get() ? 2 : 1;
    }

    /**
     * Submits world geometry. A through-walls type and its depth-only draw ({@code EspTypes.depthPass}) go to the phase
     * drawn AFTER translucent terrain: in the custom geometry phase, which runs before it, the depth they leave hid every
     * stained glass and water block behind the shape.
     */
    public static void submitGeometry(SubmitNodeCollector collector, PoseStack poseStack, RenderType type, Geometry geometry) {
        RenderType depth = com.killer560.hub.util.EspTypes.depthPass(type);
        boolean throughWalls = depth != null;
        if (throughWalls && net.minecraft.client.Minecraft.getInstance().options.improvedTransparency().get()) depth = null;
        SubmitNodeCollector.CustomGeometryRenderer draw = geometry::draw;
        if (throughWalls && collector.order(0) instanceof net.minecraft.client.renderer.SubmitNodeCollection late) {
            PoseStack.Pose pose = poseStack.last().copy();
            late.afterTerrain.submit(new net.minecraft.client.renderer.feature.CustomFeatureRenderer.Submit(pose, type, draw));
            if (depth != null) late.afterTerrain.submit(new net.minecraft.client.renderer.feature.CustomFeatureRenderer.Submit(pose, depth, draw));
            return;
        }
        collector.order(0).submitCustomGeometry(poseStack, type, draw);
        if (depth != null) collector.order(0).submitCustomGeometry(poseStack, depth, draw);
    }

    /** Makes a pipeline write no color. */
    public static RenderPipeline.Builder noColor(RenderPipeline.Builder builder) {
        return builder.withColorTargetState(new com.mojang.renderpearl.api.pipeline.ColorTargetState(
                java.util.Optional.of(com.mojang.renderpearl.api.pipeline.BlendFunction.TRANSLUCENT),
                com.mojang.renderpearl.api.pipeline.ColorTargetState.DEFAULT.format(),
                com.mojang.renderpearl.api.pipeline.ColorTargetState.WRITE_NONE));
    }

    /** Draws text in the world. {@code font} is unused but stays so both versions' copies match. */
    public static void drawText(LevelRenderContext context, net.minecraft.client.gui.Font font,
                                net.minecraft.network.chat.Component text, float x, float y, int colour,
                                boolean shadow, PoseStack poseStack, net.minecraft.client.gui.Font.DisplayMode mode,
                                int background, int light) {
        drawText(context, font, text.getVisualOrderText(), x, y, colour, shadow, poseStack, mode, background,
                light);
    }

    /** As {@link #drawText}, for a plain string; section-sign color codes are applied (plain {@code forward} would print them). */
    public static void drawText(LevelRenderContext context, net.minecraft.client.gui.Font font, String text,
                                float x, float y, int colour, boolean shadow, PoseStack poseStack,
                                net.minecraft.client.gui.Font.DisplayMode mode, int background, int light) {
        net.minecraft.util.FormattedCharSequence seq = sink -> net.minecraft.util.StringDecomposer.iterateFormatted(
                text, net.minecraft.network.chat.Style.EMPTY, sink);
        drawText(context, font, seq, x, y, colour, shadow, poseStack, mode, background, light);
    }

    /** As {@link #drawText}, for an already-ordered sequence. */
    public static void drawText(LevelRenderContext context, net.minecraft.client.gui.Font font,
                                net.minecraft.util.FormattedCharSequence text, float x, float y, int colour,
                                boolean shadow, PoseStack poseStack,
                                net.minecraft.client.gui.Font.DisplayMode mode, int background, int light) {
        if (com.killer560.hub.util.HighlightSuppression.hides()) return;
        if (com.killer560.hub.util.StreamSafeOverlay.capturing) {
            com.killer560.hub.util.StreamSafeOverlay.worldText(poseStack, font, text, x, y, colour);
            return;
        }
        context.submitNodeCollector().order(0).submitText(poseStack, x, y, text, shadow, mode, light, colour,
                background, 0);
    }

    /** The framebuffer the world was drawn into this frame (not {@code windowSurface()}, the swapchain). */
    public static RenderTarget mainRenderTarget(Minecraft client) {
        return client.gameRenderer.mainRenderTarget();
    }

    /**
     * Gives a pipeline built from {@code RenderPipelines.LINES_SNIPPET} a translucent color target: 26.3's snippet has none,
     * and a pipeline without crashes on its first draw ("color attachment count must match pipeline color target state count").
     */
    public static RenderPipeline.Builder linesColorTarget(RenderPipeline.Builder builder) {
        return builder.withColorTargetState(new com.mojang.renderpearl.api.pipeline.ColorTargetState(
                com.mojang.renderpearl.api.pipeline.BlendFunction.TRANSLUCENT));
    }

    /** Declares that a pipeline samples texture unit 0. */
    public static RenderPipeline.Builder withSampler0(RenderPipeline.Builder builder) {
        return builder.withBindGroupLayout(BindGroupLayouts.SAMPLER0);
    }

    /** A pipeline that covers the whole target with one triangle and reads one picture ({@code InSampler}). */
    public static RenderPipeline.Builder screenPass() {
        return RenderPipeline.builder().withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
                .withPrimitiveTopology(com.mojang.renderpearl.api.pipeline.PrimitiveTopology.TRIANGLES).withColorTargetState(com.mojang.renderpearl.api.pipeline.ColorTargetState.DEFAULT);
    }

    /** Draws {@code from} over all of {@code to}, smoothed, with a {@link #screenPass} pipeline. */
    public static void drawScreenPass(String label, RenderPipeline pipeline, RenderTarget from, RenderTarget to) {
        try (com.mojang.renderpearl.api.commands.RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> label, to.getColorTextureView(), java.util.Optional.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
            pass.setUniform("InSampler", from.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(com.mojang.renderpearl.api.textures.FilterMode.LINEAR));
            pass.draw(3, 1, 0, 0);
        }
    }

    /** An off-screen target in the main target's format (it must match: it is a {@code copyTextureToTexture} destination). */
    public static TextureTarget newTextureTarget(String label, int width, int height, boolean useDepth) {
        // A null depth format makes no depth texture.
        return new TextureTarget(label, width, height, GpuFormat.RGBA8_UNORM, useDepth ? GpuFormat.D32_FLOAT : null);
    }

    /** Clears a color texture to transparent black. */
    public static void clearToZero(GpuTexture texture) {
        RenderSystem.getDevice().createCommandEncoder()
                .clearColorTexture(texture, new Vector4f(0.0F, 0.0F, 0.0F, 0.0F));
    }

    /** Writes one std140 vec4 into a mapped uniform buffer (the view type differs per version, so the mapping lives here). */
    public static void writeUniformVec4(GpuBuffer buffer, float x, float y, float z, float w) {
        try (GpuBufferSlice.MappedView view = buffer.map(false, true)) {
            Std140Builder.intoBuffer(view.data()).putVec4(x, y, z, w);
        }
    }

    /** Multiplies a rotation onto the pose ({@code PoseStack.rotate} here, {@code mulPose} on 26.2). */
    public static void rotate(com.mojang.blaze3d.vertex.PoseStack poseStack, org.joml.Quaternionfc rotation) {
        poseStack.rotate(rotation);
    }

    private static net.minecraft.client.renderer.SubmitNodeStorage handMaskStorage;

    /** The depth a cleared target holds where nothing was drawn: depth is reverse-Z, so clearing to 1.0 would reject every fragment. */
    public static final double FAR_DEPTH = 0.0;

    /** Where an extra first-person item submit goes so that {@link #drawHandMask} draws it: a storage of our own. */
    public static SubmitNodeCollector handMaskCollector(Minecraft client) {
        if (handMaskStorage == null) {
            handMaskStorage = new net.minecraft.client.renderer.SubmitNodeStorage();
        }
        return handMaskStorage;
    }

    /**
     * Draws what was submitted to {@link #handMaskCollector} into {@code colorTarget}'s color and {@code depthTarget}'s
     * depth, under the same model-view vanilla drew the hands with (mirrors {@code GameRenderer.renderItemInHand}).
     * The dispatcher reuses ONE PreparedFrame, so this must not run while vanilla holds it open.
     */
    public static void drawHandMask(Minecraft client, Matrix4fc handView, RenderTarget colorTarget,
                                    RenderTarget depthTarget) {
        if (handMaskStorage == null) {
            return;
        }
        Matrix4fStack mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        try {
            if (handView != null) {
                mv.mul(handView);
            }
            try (net.minecraft.client.renderer.feature.FeatureRenderDispatcher.PreparedFrame frame =
                         client.gameRenderer.featureRenderDispatcher().prepareFrame(handMaskStorage);
                 com.mojang.renderpearl.api.commands.RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
                         .createRenderPass(() -> "killer560smod held outline mask", colorTarget.getColorTextureView(),
                                 java.util.Optional.empty(), depthTarget.getDepthTextureView(),
                                 java.util.OptionalDouble.empty())) {
                RenderSystem.bindDefaultUniforms(pass);
                net.minecraft.client.renderer.feature.FeatureRenderDispatcher.renderAllFeatures(pass, frame);
            }
        } finally {
            mv.popMatrix();
        }
    }

    /** Compiles {@code pipeline} now (the cache compiles a miss synchronously) and says whether it compiled. */
    public static boolean pipelineCompiles(RenderPipeline pipeline) {
        return RenderSystem.getCompiledPipelineNullable(pipeline) != null;
    }

    /** The entity's arm-swing progress this frame, 0 at rest. */
    public static float swingProgress(net.minecraft.world.entity.LivingEntity entity, float partialTick) {
        return entity.getSwingAnimation(partialTick);
    }

    /** Copies the arm-swing animation between two armed render states. */
    public static void copySwing(net.minecraft.client.renderer.entity.state.ArmedEntityRenderState to,
                                 net.minecraft.client.renderer.entity.state.ArmedEntityRenderState from) {
        to.swingAnimation = from.swingAnimation;
        to.currentSwing = from.currentSwing;
    }

    /** Writes consecutive std140 vec4s (four floats each) into a mapped uniform buffer. */
    public static void writeUniformVec4s(GpuBuffer buffer, float[] values) {
        try (GpuBufferSlice.MappedView view = buffer.map(false, true)) {
            Std140Builder b = Std140Builder.intoBuffer(view.data());
            for (int i = 0; i + 3 < values.length; i += 4) {
                b.putVec4(values[i], values[i + 1], values[i + 2], values[i + 3]);
            }
        }
    }

    /** One extra nametag line, drawn as vanilla draws {@code nameTag} in {@code EntityRenderer.submitNameDisplay}. */
    public static void submitNameTag(SubmitNodeCollector collector, PoseStack poseStack, Vec3 attachment, int yOffset,
                                     net.minecraft.network.chat.Component text, boolean seeThrough, int light,
                                     double distanceToCameraSq,
                                     net.minecraft.client.renderer.state.level.CameraRenderState camera) {
        collector.submitNameTag(poseStack, attachment, yOffset, text, seeThrough, light, camera);
    }

}
