package com.killer560.hub.util;

import com.killer560.hub.compat.McRender;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Precise Outline: a block's exact shape in world coordinates, every edge of it as vanilla's selection outline draws
 * them, and its boxes for a fill. Cached per position until the block there changes. Render thread only.
 */
public final class BlockOutline {

    /** Room for a screenful of Breaker Aura picks, or they would be rebuilt every frame. */
    private static final int CACHE_MAX = 4096;
    private static final Map<BlockPos, BlockOutline> CACHE = new HashMap<>();

    private final BlockState state;
    private final AABB[] boxes;
    /** Six floats an edge: start x, y, z, end x, y, z. */
    private final float[] edges;

    private static BlockOutline lastDrawn;
    private static int draws;

    private BlockOutline(Level level, BlockPos pos, BlockState state) {
        this.state = state;
        var shape = state.getShape(level, pos);
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        boxes = shape.toAabbs().stream().map(b -> b.move(pos)).toArray(AABB[]::new);
        List<float[]> list = new ArrayList<>();
        shape.forAllEdges((x1, y1, z1, x2, y2, z2) -> list.add(new float[]{(float) (x + x1), (float) (y + y1),
                (float) (z + z1), (float) (x + x2), (float) (y + y2), (float) (z + z2)}));
        edges = new float[list.size() * 6];
        for (int i = 0; i < list.size(); i++) {
            System.arraycopy(list.get(i), 0, edges, i * 6, 6);
        }
    }

    /** The outline of the block at {@code pos}, or null where there is none (air): the caller draws its plain box. */
    public static BlockOutline of(Level level, BlockPos pos) {
        if (level == null || pos == null) {
            return null;
        }
        BlockState state = level.getBlockState(pos);
        BlockOutline o = CACHE.get(pos);
        if (o == null || o.state != state) {
            o = new BlockOutline(level, pos, state);
            if (CACHE.size() >= CACHE_MAX) {
                CACHE.clear();
            }
            CACHE.put(pos.immutable(), o);
        }
        return o.boxes.length == 0 ? null : o;
    }

    public AABB[] boxes() {
        return boxes;
    }

    public void drawLines(PoseStack.Pose pose, VertexConsumer buf, float r, float g, float b, float a, float width) {
        float[] e = edges;
        for (int i = 0; i < e.length; i += 6) {
            float dx = e[i + 3] - e[i], dy = e[i + 4] - e[i + 1], dz = e[i + 5] - e[i + 2];
            buf.addVertex(pose, e[i], e[i + 1], e[i + 2]).setColor(r, g, b, a).setNormal(pose, dx, dy, dz).setLineWidth(width);
            buf.addVertex(pose, e[i + 3], e[i + 4], e[i + 5]).setColor(r, g, b, a).setNormal(pose, dx, dy, dz).setLineWidth(width);
        }
        lastDrawn = this;
        draws++;
    }

    public void drawFill(Matrix4f m, VertexConsumer buf, float r, float g, float b, float a) {
        for (AABB box : boxes) {
            BoxVerts.filledBox(m, buf, box, r, g, b, a);
        }
    }

    /** The exact outline of the block at {@code precise}; the plain {@code box} when that is null or has no shape. */
    public static void lines(PoseStack.Pose pose, VertexConsumer buf, BlockPos precise, AABB box,
                             float r, float g, float b, float a, float width) {
        BlockOutline o = of(Minecraft.getInstance().level, precise);
        if (o != null) {
            o.drawLines(pose, buf, r, g, b, a, width);
        } else {
            BoxVerts.lineBox(pose, buf, box, r, g, b, a, width);
        }
    }

    /** {@link #lines} for the fill. */
    public static void fill(Matrix4f m, VertexConsumer buf, BlockPos precise, AABB box, float r, float g, float b, float a) {
        BlockOutline o = of(Minecraft.getInstance().level, precise);
        if (o != null) {
            o.drawFill(m, buf, r, g, b, a);
        } else {
            BoxVerts.filledBox(m, buf, box, r, g, b, a);
        }
    }

    /** {@link WorldRenderUtils#renderOutlineBox} with a Precise Outline position (null = the box). */
    public static void renderLines(LevelRenderContext context, BlockPos precise, AABB box,
                                   float r, float g, float b, float a, float width) {
        if (precise == null) {
            WorldRenderUtils.renderOutlineBox(context, box, r, g, b, a, width);
            return;
        }
        McRender.inCameraSpace(context, EspTypes.LINES, (pose, buf) -> lines(pose, buf, precise, box, r, g, b, a, width));
    }

    /** {@link WorldRenderUtils#renderFilledBox} with a Precise Outline position (null = the box). */
    public static void renderFill(LevelRenderContext context, BlockPos precise, AABB box, float r, float g, float b, float a) {
        if (precise == null) {
            WorldRenderUtils.renderFilledBox(context, box, r, g, b, a);
            return;
        }
        McRender.inCameraSpace(context, EspTypes.FILLED, (pose, buf) -> fill(pose.pose(), buf, precise, box, r, g, b, a));
    }

    /** Testkit: the edges (six floats each) of the last exact outline put into a line buffer. */
    public static float[] lastDrawnEdges() {
        return lastDrawn == null ? new float[0] : lastDrawn.edges.clone();
    }

    /** Testkit: exact outlines drawn since launch. */
    public static int draws() {
        return draws;
    }
}
