package com.killer560.hub.witherdoors;

import com.killer560.hub.util.WorldRenderUtils;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.StringDecomposer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import com.killer560.hub.compat.McRender;

/**
 * Box drawing for {@link WitherDoorsFeature}. The depth-tested path reuses the shared
 * {@link WorldRenderUtils#renderOutlineBox}; the no-depth "Through Walls" path uses the shared
 * {@code EspTypes.LINES_THRU} pipeline. The Fill / Filled Outline styles draw through
 * {@link WorldRenderUtils#renderFilledBoxes}.
 */
final class WitherDoorsRenderer {

    private WitherDoorsRenderer() {
    }

    /** Called from {@link WitherDoorsFeature#register()} so the pipeline exists before the renderer precompiles its list. */
    static void init() { RenderType unused = ThroughWalls.LINES; }

    private static final class ThroughWalls {
        static final RenderType LINES = com.killer560.hub.util.EspTypes.LINES_THRU;
    }

    private static final int[] EDGES = {
            0, 1, 1, 5, 5, 4, 4, 0,
            3, 2, 2, 6, 6, 7, 7, 3,
            0, 3, 1, 2, 5, 6, 4, 7
    };

    /**
     * Fill first, then the outline: two flat passes, never interleaved per box. The fill is
     * {@link WorldRenderUtils#renderFilledBoxes} (shared no-depth pipeline with Through Walls); each box's fill alpha
     * is the Fill Opacity setting.
     */
    static void draw(LevelRenderContext context, List<WitherDoorsFeature.DoorBox> boxes, boolean throughWalls,
                     WitherDoorsConfig.Style style, float fillAlpha) {
        if (boxes.isEmpty()) return;
        if (style.fills()) {
            // Fresh arrays every frame: on 26.2 the callback runs later in the frame (renderFilledBoxes' contract).
            int n = boxes.size();
            AABB[] fillBoxes = new AABB[n];
            float[] rgba = new float[n * 4];
            for (int i = 0; i < n; i++) {
                WitherDoorsFeature.DoorBox box = boxes.get(i);
                fillBoxes[i] = box.box();
                rgba[i * 4] = box.fr();
                rgba[i * 4 + 1] = box.fg();
                rgba[i * 4 + 2] = box.fb();
                rgba[i * 4 + 3] = fillAlpha;
            }
            WorldRenderUtils.renderFilledBoxes(context, fillBoxes, rgba, n, 1f, throughWalls);
        }
        if (!style.outlines()) return;
        final float lineWidth = WitherDoorsConfig.getInstance().getLineWidth();
        if (!throughWalls) {
            for (WitherDoorsFeature.DoorBox box : boxes) {
                WorldRenderUtils.renderOutlineBox(context, box.box(), box.r(), box.g(), box.b(), 1f, lineWidth);
            }
            return;
        }
        // A COPY, made now: on 26.2 the callback runs later in the frame, after the tick may have cleared and
        // rebuilt the live list (WitherDoorsFeature.CACHED) this method was handed.
        final WitherDoorsFeature.DoorBox[] snap = boxes.toArray(new WitherDoorsFeature.DoorBox[0]);
        McRender.inCameraSpace(context, ThroughWalls.LINES, (pose, buffer) -> {
                for (WitherDoorsFeature.DoorBox box : snap) {
                    lineBox(pose, buffer, box.box(), box.r(), box.g(), box.b(), lineWidth);
                }
        });
    }

    /**
     * The held-map doors' waypoint labels, camera-facing and readable through walls. Only doors the held map shows.
     */
    static void drawLabels(LevelRenderContext context, List<WitherDoorsFeature.DoorLabel> labels) {
        PoseStack poseStack = context.poseStack();
        if (poseStack == null || labels.isEmpty()) return;
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        Vec3 cam = McRender.cameraPos(context);
        WitherDoorsFeature.DoorLabel[] all = labels.toArray(new WitherDoorsFeature.DoorLabel[0]);
        if (labelText.length < all.length) {
            labelFor = new WitherDoorsFeature.DoorLabel[all.length];
            labelMetres = new long[all.length];
            labelText = new String[all.length];
            labelSeq = new FormattedCharSequence[all.length];
            labelWidth = new int[all.length];
            labelEstimates = new long[all.length];
        }
        for (int i = 0; i < all.length; i++) {
            WitherDoorsFeature.DoorLabel l = all[i];
            double dist = Math.sqrt(cam.distanceToSqr(l.pos()));
            // The text changes only when the rounded distance does: built then, not every frame (FPS pass).
            long metres = Math.round(dist);
            if (labelFor[i] != l || labelMetres[i] != metres) {
                labelFor[i] = l;
                labelMetres[i] = metres;
                String text = l.text() + " " + metres + "m";
                labelText[i] = text;
                labelSeq[i] = sink -> StringDecomposer.iterateFormatted(text, Style.EMPTY, sink);
                labelEstimates[i] = -1;
            }
            // A width estimated inside a render pass is asked again once it has been measured.
            if (labelEstimates[i] != McRender.textWidthEstimates()) {
                labelWidth[i] = McRender.textWidth(font, labelText[i]);
                labelEstimates[i] = McRender.textWidthEstimates();
            }
            float s = 0.025f * (float) Math.min(8.0, Math.max(1.0, dist / 12.0));
            poseStack.pushPose();
            try {
                poseStack.translate(l.pos().x - cam.x, l.pos().y - cam.y, l.pos().z - cam.z);
                com.killer560.hub.compat.McRender.rotate(poseStack, McRender.cameraRotation(context));
                poseStack.scale(s, -s, s);
                McRender.drawText(context, font, labelSeq[i], -labelWidth[i] / 2f, -font.lineHeight / 2f,
                        0xFF000000 | l.argb(), false, poseStack, net.minecraft.client.gui.Font.DisplayMode.SEE_THROUGH,
                        0x40000000, 0xF000F0);
            } finally {
                poseStack.popPose();
            }
        }
    }

    /** Render-thread cache for {@link #drawLabels}: the label each slot last showed, its meters, text and width. */
    private static WitherDoorsFeature.DoorLabel[] labelFor = new WitherDoorsFeature.DoorLabel[0];
    private static long[] labelMetres = new long[0];
    private static String[] labelText = new String[0];
    private static FormattedCharSequence[] labelSeq = new FormattedCharSequence[0];
    private static int[] labelWidth = new int[0];
    private static long[] labelEstimates = new long[0];

    private static void lineBox(PoseStack.Pose pose, VertexConsumer buffer, AABB b, float r, float g, float bl,
                                float width) {
        float x0 = (float) b.minX, y0 = (float) b.minY, z0 = (float) b.minZ;
        float x1 = (float) b.maxX, y1 = (float) b.maxY, z1 = (float) b.maxZ;
        float[] corners = {
                x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0,
                x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1
        };
        for (int i = 0; i < EDGES.length; i += 2) {
            int i0 = EDGES[i] * 3;
            int i1 = EDGES[i + 1] * 3;
            float sx = corners[i0], sy = corners[i0 + 1], sz = corners[i0 + 2];
            float ex = corners[i1], ey = corners[i1 + 1], ez = corners[i1 + 2];
            float dx = ex - sx, dy = ey - sy, dz = ez - sz;
            buffer.addVertex(pose, sx, sy, sz).setColor(r, g, bl, 1f).setNormal(pose, dx, dy, dz).setLineWidth(width);
            buffer.addVertex(pose, ex, ey, ez).setColor(r, g, bl, 1f).setNormal(pose, dx, dy, dz).setLineWidth(width);
        }
    }
}
