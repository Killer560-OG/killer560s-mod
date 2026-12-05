package com.killer560.hub.scoreboard;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.ColoredRectangleRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.compat.McRender;

/**
 * Real background blur behind the Custom Scoreboard: {@link #submit} queues one {@link ColoredRectangleRenderState} per row of the rounded
 * box with the {@code killer560smod:pipeline/scoreboard_blur} pipeline (radius in the vertex color's red channel), before the background fill;
 * {@code CustomScoreboardBlurMixin} copies the world's color texture into {@link #target} at the head of {@code GuiRenderer#draw};
 * {@code shaders/core/scoreboard_blur.fsh} samples that copy with a small gaussian kernel.
 * A runtime failure turns the blur off for the session and logs once.
 * <p>
 * A broken or missing {@code scoreboard_blur.vsh}/{@code .fsh} fails the whole resource reload (the pipeline is precompiled with the
 * vanilla ones): keep them valid GLSL 330.
 */
public final class ScoreboardBlur {

    private static final Logger LOGGER = ModLog.get("killer560smod-customscoreboard");

    private static RenderPipeline pipeline;
    private static TextureTarget target;
    private static TextureSetup setup = null;
    private static volatile boolean needsCopy = false;
    /** Set once a copy really happened; until then the quads are submitted with alpha 0 (the shader discards them). */
    private static volatile boolean copyConfirmed = false;
    private static int missedCopies = 0;
    private static boolean failed = false;

    private ScoreboardBlur() {
    }

    /** Registers the pipeline at client init so it's in {@code RenderPipelines}' static list before precompiling. */
    static void register() {
        if (pipeline != null || failed) return;
        if (FabricLoader.getInstance().isModLoaded("vulkanmod")) {
            failed = true;
            LOGGER.info("[CustomScoreboard] VulkanMod detected, background blur disabled.");
            return;
        }
        try {
            Identifier shader = Identifier.fromNamespaceAndPath("killer560smod", "core/scoreboard_blur");
            pipeline = RenderPipelines.register(McRender.withSampler0(RenderPipeline.builder(RenderPipelines.GUI_SNIPPET)
                    .withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/scoreboard_blur"))
                    .withVertexShader(shader)
                    .withFragmentShader(shader))
                    .build());
        } catch (RuntimeException | LinkageError e) {
            fail("pipeline registration", e);
        }
    }

    public static boolean available() { return pipeline != null && !failed; }

    private static void fail(String what, Throwable e) {
        if (!failed) {
            failed = true;
            LOGGER.warn("[CustomScoreboard] Background blur disabled ({} failed): {}", what, e.toString());
        }
    }

    /** Queues the blur for a rounded rectangle in the current pose (GUI units); {@code strength} 1-20 scales with the GUI scale. */
    static void submit(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int strength) {
        if (!available() || w <= 0 || h <= 0) return;
        if (needsCopy) {
            // The previous frame's request was never consumed: the GuiRenderer hook isn't running.
            if (++missedCopies >= 3) {
                fail("GuiRenderer hook", new IllegalStateException("framebuffer copy never ran"));
                return;
            }
        } else {
            missedCopies = 0;
        }
        try {
            Minecraft client = Minecraft.getInstance();
            RenderTarget main = McRender.mainRenderTarget(client);
            if (target == null || target.width != main.width || target.height != main.height) {
                // Resized here (extraction), never in GuiRenderer#draw, so no queued element still holds an old view.
                if (target == null) {
                    target = McRender.newTextureTarget("killer560smod scoreboard blur", main.width, main.height, false);
                } else {
                    target.resize(main.width, main.height);
                }
                McRender.clearToZero(target.getColorTexture());
                setup = null;
                // The copy for the new size hasn't happened: hide the quads this frame (the texture is cleared opaque black).
                copyConfirmed = false;
            }
            if (setup == null) {
                setup = TextureSetup.singleTexture(target.getColorTextureView(),
                        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            }
            double guiScale = client.getWindow().getGuiScale();
            Matrix3x2f pose = new Matrix3x2f(g.pose());
            float poseScale = (float) Math.sqrt(Math.abs(pose.determinant()));
            int radiusPx = (int) Math.round(Math.max(1, Math.min(20, strength)) * guiScale * Math.max(0.25f, poseScale));
            // allocateColorAttachment returns null when out of GPU memory and the copy is skipped: check here, while the quads can still be hidden.
            int alpha = copyConfirmed && main.getColorTexture() != null ? 0xFF000000 : 0;
            int color = alpha | (Math.max(1, Math.min(255, radiusPx)) << 16);
            for (int row = 0; row < h; row++) {
                int in = CustomScoreboardFeature.roundedInset(row, h, r);
                int rowEnd = row + 1;
                if (in == 0) {
                    // Merge the straight middle section into one quad.
                    while (rowEnd < h && CustomScoreboardFeature.roundedInset(rowEnd, h, r) == 0) {
                        rowEnd++;
                    }
                }
                g.guiRenderState.addGuiElement(new ColoredRectangleRenderState(pipeline, setup, pose,
                        x + in, y + row, x + w - in, y + rowEnd, color, color, g.scissorStack.peek()));
                row = rowEnd - 1;
            }
            needsCopy = true;
        } catch (RuntimeException | LinkageError e) {
            fail("submit", e);
        }
    }

    /** Called at the head of {@code GuiRenderer#draw}, before its render passes open. */
    public static void copyIfNeeded() {
        if (!needsCopy) return;
        needsCopy = false;
        if (failed || target == null) return;
        try {
            RenderTarget main = McRender.mainRenderTarget(Minecraft.getInstance());
            if (main.width != target.width || main.height != target.height
                    || main.getColorTexture() == null || target.getColorTexture() == null) {
                // Nothing copied: keep the quads invisible until a copy lands.
                copyConfirmed = false;
                return;
            }
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(main.getColorTexture(),
                    target.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
            copyConfirmed = true;
        } catch (RuntimeException | LinkageError e) {
            fail("framebuffer copy", e);
        }
    }
}
