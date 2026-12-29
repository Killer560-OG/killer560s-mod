package com.killer560.hub.compat;

import net.minecraft.client.renderer.SubmitNodeCollector;
import org.joml.Matrix4fc;
import org.joml.Matrix4fStack;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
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

    /** Sorted upload for a LINES render type where the version allows it. */
    public static RenderSetup.RenderSetupBuilder sortLinesOnUpload(RenderSetup.RenderSetupBuilder builder) {
        // Only QUADS sort: appendDraw throws "Cannot sort draw with LINES".
        return builder;
    }

    /** 26.3 gives a no-depth-test type OIT pipelines; 26.2 has no OIT, so the builder is returned unchanged. */
    public static RenderSetup.RenderSetupBuilder withOitNoDepth(RenderSetup.RenderSetupBuilder builder, String name,
                                                                boolean lines) {
        return builder;
    }

    /** 26.3 gives a depth-tested type biased OIT pipelines; 26.2 has no OIT, so the builder is returned unchanged. */
    public static RenderSetup.RenderSetupBuilder withOitDepthBias(RenderSetup.RenderSetupBuilder builder, String name,
                                                                  boolean lines, float slope, float constant) {
        return builder;
    }

    /** As above; 26.3 also culls the back faces of its OIT pipelines when {@code cull}. */
    public static RenderSetup.RenderSetupBuilder withOitDepthBias(RenderSetup.RenderSetupBuilder builder, String name,
                                                                  boolean lines, float slope, float constant, boolean cull) {
        return builder;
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

    // 26.3 answers text widths from a cache inside its open render pass (see mc26_3); 26.2 has no such pass: plain font.width.

    /** Client init: nothing to do on 26.2. */
    public static void registerTextWidths() {
    }

    /** Whether a render pass is open right now. 26.2's world render events run outside one. */
    public static boolean inRenderPass() {
        return false;
    }

    /** {@code font.width(text)}; on 26.3 safe inside an open render pass. */
    public static int textWidth(net.minecraft.client.gui.Font font, String text) {
        return text == null ? 0 : font.width(text);
    }

    /** {@code font.width(text)} for a component; on 26.3 safe inside an open render pass. */
    public static int textWidth(net.minecraft.client.gui.Font font, net.minecraft.network.chat.FormattedText text) {
        return text == null ? 0 : font.width(text);
    }

    /** How many {@link #textWidth} answers were estimates; always 0 on 26.2. */
    public static long textWidthEstimates() {
        return 0L;
    }

    /** Testkit: {estimates answered, strings measured at a safe point}. Both 0 on 26.2. */
    public static long[] textWidthStats() {
        return new long[]{0L, 0L};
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
        return com.killer560.hub.util.EspTypes.depthPass(type) != null ? 2 : 1;
    }

    /**
     * Submits world geometry. A through-walls type and its depth-only draw ({@code EspTypes.depthPass}) go to the phase
     * drawn AFTER translucent terrain: in the custom geometry phase, which runs before it, the depth they leave hid every
     * stained glass and water block behind the shape.
     */
    public static void submitGeometry(SubmitNodeCollector collector, PoseStack poseStack, RenderType type, Geometry geometry) {
        RenderType depth = com.killer560.hub.util.EspTypes.depthPass(type);
        SubmitNodeCollector.CustomGeometryRenderer draw = geometry::draw;
        if (depth != null && collector.order(0) instanceof net.minecraft.client.renderer.SubmitNodeCollection late) {
            PoseStack.Pose pose = poseStack.last().copy();
            late.afterTerrain.submit(new net.minecraft.client.renderer.feature.CustomFeatureRenderer.Submit(pose, type, draw));
            late.afterTerrain.submit(new net.minecraft.client.renderer.feature.CustomFeatureRenderer.Submit(pose, depth, draw));
            return;
        }
        collector.order(0).submitCustomGeometry(poseStack, type, draw);
        if (depth != null) collector.order(0).submitCustomGeometry(poseStack, depth, draw);
    }

    /** Makes a pipeline write no color. */
    public static RenderPipeline.Builder noColor(RenderPipeline.Builder builder) {
        return builder.withColorTargetState(new com.mojang.blaze3d.pipeline.ColorTargetState(
                java.util.Optional.of(com.mojang.blaze3d.pipeline.BlendFunction.TRANSLUCENT),
                com.mojang.blaze3d.pipeline.ColorTargetState.DEFAULT.format(),
                com.mojang.blaze3d.pipeline.ColorTargetState.WRITE_NONE));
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

    /** 26.2's LINES_SNIPPET already carries the translucent color target; 26.3's has none (see mc26_3). */
    public static RenderPipeline.Builder linesColorTarget(RenderPipeline.Builder builder) {
        return builder;
    }

    /** Declares that a pipeline samples texture unit 0. */
    public static RenderPipeline.Builder withSampler0(RenderPipeline.Builder builder) {
        return builder.withBindGroupLayout(BindGroupLayouts.SAMPLER0);
    }

    /** A pipeline that covers the whole target with one triangle and reads one picture ({@code InSampler}). */
    public static RenderPipeline.Builder screenPass() {
        return RenderPipeline.builder().withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
                .withPrimitiveTopology(com.mojang.blaze3d.PrimitiveTopology.TRIANGLES);
    }

    /** Draws {@code from} over all of {@code to}, smoothed, with a {@link #screenPass} pipeline. */
    public static void drawScreenPass(String label, RenderPipeline pipeline, RenderTarget from, RenderTarget to) {
        try (com.mojang.blaze3d.systems.RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> label, to.getColorTextureView(), java.util.Optional.empty())) {
            pass.setPipeline(pipeline);
            pass.bindTexture("InSampler", from.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(com.mojang.blaze3d.textures.FilterMode.LINEAR));
            pass.draw(3, 1, 0, 0);
        }
    }

    /** An off-screen target in the main target's format (it must match: it is a {@code copyTextureToTexture} destination). */
    public static TextureTarget newTextureTarget(String label, int width, int height, boolean useDepth) {
        return new TextureTarget(label, width, height, useDepth, GpuFormat.RGBA8_UNORM);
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

    /** Multiplies a rotation onto the pose ({@code mulPose} here, {@code PoseStack.rotate} on 26.3). */
    public static void rotate(com.mojang.blaze3d.vertex.PoseStack poseStack, org.joml.Quaternionfc rotation) {
        poseStack.mulPose(rotation);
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
     * depth, under the same model-view vanilla drew the hands with. 26.2 redirects every draw to the targets through
     * {@code RenderSystem.outputColorTextureOverride}/{@code outputDepthTextureOverride}.
     */
    public static void drawHandMask(Minecraft client, Matrix4fc handView, RenderTarget colorTarget,
                                    RenderTarget depthTarget) {
        if (handMaskStorage == null) {
            return;
        }
        com.mojang.blaze3d.textures.GpuTextureView oldColor = RenderSystem.outputColorTextureOverride;
        com.mojang.blaze3d.textures.GpuTextureView oldDepth = RenderSystem.outputDepthTextureOverride;
        RenderSystem.outputColorTextureOverride = colorTarget.getColorTextureView();
        RenderSystem.outputDepthTextureOverride = depthTarget.getDepthTextureView();
        Matrix4fStack mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        try {
            if (handView != null) {
                mv.mul(handView);
            }
            client.gameRenderer.featureRenderDispatcher().renderAllFeatures(handMaskStorage);
        } finally {
            mv.popMatrix();
            RenderSystem.outputColorTextureOverride = oldColor;
            RenderSystem.outputDepthTextureOverride = oldDepth;
        }
    }

    /** Compiles {@code pipeline} now and says whether it compiled. */
    public static boolean pipelineCompiles(RenderPipeline pipeline) {
        com.mojang.blaze3d.pipeline.CompiledRenderPipeline compiled = RenderSystem.getDevice().precompilePipeline(pipeline);
        return compiled != null && compiled.isValid();
    }

    /** The entity's arm-swing progress this frame, 0 at rest. */
    public static float swingProgress(net.minecraft.world.entity.LivingEntity entity, float partialTick) {
        return entity.getAttackAnim(partialTick);
    }

    /** Copies the arm-swing animation between two armed render states. */
    public static void copySwing(net.minecraft.client.renderer.entity.state.ArmedEntityRenderState to,
                                 net.minecraft.client.renderer.entity.state.ArmedEntityRenderState from) {
        to.attackTime = from.attackTime;
        to.attackArm = from.attackArm;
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
