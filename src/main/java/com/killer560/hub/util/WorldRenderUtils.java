package com.killer560.hub.util;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import com.killer560.hub.compat.McRender;


/** World-space (3D) box, line, cylinder and sphere rendering for highlights. */
public final class WorldRenderUtils {

    /** How far a shape is grown before the {@link #cullFrustum} test, in blocks: more than the 4 px a thickest line sticks out, at any room distance. */
    public static final double CULL_MARGIN = 1.0;

    /** The frustum vanilla culled this frame's entities and chunks with (world coordinates), or null. */
    public static Frustum cullFrustum(LevelRenderContext ctx) {
        try {
            var state = ctx.levelState();
            return state == null || state.cameraRenderState == null ? null : state.cameraRenderState.cullFrustum;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** False for a removed or dying (health 0, death animation) entity: its outline must not be drawn, it flashes one frame at the corpse. */
    public static boolean boxable(net.minecraft.world.entity.Entity e) {
        return e != null && !e.isRemoved() && !(e instanceof net.minecraft.world.entity.LivingEntity l && l.isDeadOrDying());
    }


    private WorldRenderUtils() {
    }

    /** Draws a solid box, respecting depth (won't show through walls). */
    public static void renderFilledBox(LevelRenderContext context, AABB box, float r, float g, float b, float a) {
        McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.FILLED, (pose, buffer) -> {

            float minX = (float) box.minX, minY = (float) box.minY, minZ = (float) box.minZ;
            float maxX = (float) box.maxX, maxY = (float) box.maxY, maxZ = (float) box.maxZ;
            addChainedFilledBoxVertices(pose, buffer, minX, minY, minZ, maxX, maxY, maxZ, r, g, b, a);
        });
    }

    /** One face of {@code box}, filled and depth-tested like {@link #renderFilledBox}, wound to face outward. */
    public static void renderFilledFace(LevelRenderContext context, AABB box, net.minecraft.core.Direction face,
                                        float r, float g, float b, float a) {
        renderFilledFace(context, com.killer560.hub.util.EspTypes.FILLED, box, face, r, g, b, a);
    }

    /** {@link #renderFilledFace} through the given fill render type. */
    public static void renderFilledFace(LevelRenderContext context, net.minecraft.client.renderer.rendertype.RenderType type,
                                        AABB box, net.minecraft.core.Direction face, float r, float g, float b, float a) {
        final float x0 = (float) box.minX, y0 = (float) box.minY, z0 = (float) box.minZ;
        final float x1 = (float) box.maxX, y1 = (float) box.maxY, z1 = (float) box.maxZ;
        McRender.inCameraSpace(context, type, (pose, buffer) -> {
            var m = pose.pose();
            switch (face) {
                case WEST -> quad(buffer, m, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a);
                case EAST -> quad(buffer, m, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, r, g, b, a);
                case NORTH -> quad(buffer, m, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, r, g, b, a);
                case SOUTH -> quad(buffer, m, x1, y0, z1, x1, y1, z1, x0, y1, z1, x0, y0, z1, r, g, b, a);
                case DOWN -> quad(buffer, m, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a);
                case UP -> quad(buffer, m, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, r, g, b, a);
            }
        });
    }

    private static void quad(VertexConsumer buffer, org.joml.Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             float r, float g, float b, float a) {
        vertex(buffer, m, ax, ay, az, r, g, b, a);
        vertex(buffer, m, bx, by, bz, r, g, b, a);
        vertex(buffer, m, cx, cy, cz, r, g, b, a);
        vertex(buffer, m, dx, dy, dz, r, g, b, a);
    }

    /**
     * Draws a solid upright cylinder (sides and both caps), depth-tested like {@link #renderFilledBox}. Every face is
     * emitted in both windings; a cap is a fan of quads whose last two corners coincide (a disc in a QUADS format).
     */
    public static void renderFilledCylinder(LevelRenderContext context, Vec3 centre, double radius, double y0, double y1,
                                            int segments, float r, float g, float b, float a) {
        int n = Math.max(3, segments);
        McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.FILLED, (pose, buffer) -> {
            var matrix = pose.pose();
            float cx = (float) centre.x, cz = (float) centre.z;
            float bottom = (float) y0, top = (float) y1;
            for (int i = 0; i < n; i++) {
                double t0 = (Math.PI * 2 * i) / n;
                double t1 = (Math.PI * 2 * (i + 1)) / n;
                float x0 = (float) (centre.x + Math.cos(t0) * radius), z0 = (float) (centre.z + Math.sin(t0) * radius);
                float x1 = (float) (centre.x + Math.cos(t1) * radius), z1 = (float) (centre.z + Math.sin(t1) * radius);
                twoSidedQuad(buffer, matrix, x0, bottom, z0, x1, bottom, z1, x1, top, z1, x0, top, z0, r, g, b, a);
                twoSidedQuad(buffer, matrix, cx, top, cz, x0, top, z0, x1, top, z1, x1, top, z1, r, g, b, a);
                if (top - bottom > 1.0e-4f) {
                    twoSidedQuad(buffer, matrix, cx, bottom, cz, x0, bottom, z0, x1, bottom, z1, x1, bottom, z1, r, g, b, a);
                }
            }
        });
    }

    private static void twoSidedQuad(VertexConsumer buffer, org.joml.Matrix4f matrix,
                                     float ax, float ay, float az, float bx, float by, float bz,
                                     float cx, float cy, float cz, float dx, float dy, float dz,
                                     float r, float g, float b, float a) {
        vertex(buffer, matrix, ax, ay, az, r, g, b, a);
        vertex(buffer, matrix, bx, by, bz, r, g, b, a);
        vertex(buffer, matrix, cx, cy, cz, r, g, b, a);
        vertex(buffer, matrix, dx, dy, dz, r, g, b, a);
        vertex(buffer, matrix, dx, dy, dz, r, g, b, a);
        vertex(buffer, matrix, cx, cy, cz, r, g, b, a);
        vertex(buffer, matrix, bx, by, bz, r, g, b, a);
        vertex(buffer, matrix, ax, ay, az, r, g, b, a);
    }

    /**
     * Draws a filled sphere (latitude/longitude quads), depth-tested like {@link #renderFilledBox}, as ONE layer
     * ({@link EspTypes#FILLED_SHELL}: the winding that faces the camera, inside or out), in one flat color.
     */
    public static void renderFilledSphere(LevelRenderContext context, Vec3 centre, double radius, int stacks, int slices,
                                          float r, float g, float b, float a) {
        renderFilledSphere(context, centre, radius, stacks, slices, r, g, b, a, false);
    }

    /** As above; {@code throughWalls} draws it with {@link EspTypes#FILLED_THRU} (both faces, no depth test) instead of the one-layer shell. */
    public static void renderFilledSphere(LevelRenderContext context, Vec3 centre, double radius, int stacks, int slices,
                                          float r, float g, float b, float a, boolean throughWalls) {
        int ns = Math.max(4, stacks);
        int nl = Math.max(6, slices);
        SphereTrig trig = sphereTrig(ns, nl);
        final double[] sinP = trig.sinP, cosP = trig.cosP, sinT = trig.sinT, cosT = trig.cosT;
        // Each quad once, back faces culled, no depth write; inside the ball the winding flips.
        Vec3 cam = McRender.cameraPos(context);
        double dxc = cam.x - centre.x, dyc = cam.y - centre.y, dzc = cam.z - centre.z;
        boolean camInside = dxc * dxc + dyc * dyc + dzc * dzc < radius * radius;
        McRender.inCameraSpace(context, throughWalls ? com.killer560.hub.util.EspTypes.FILLED_THRU : com.killer560.hub.util.EspTypes.FILLED_SHELL, (pose, buffer) -> {
            var matrix = pose.pose();
            for (int i = 0; i < ns; i++) {
                float sr = r, sg = g, sb = b;
                float y0 = (float) (centre.y + sinP[i] * radius);
                float y1 = (float) (centre.y + sinP[i + 1] * radius);
                double c0 = cosP[i] * radius;
                double c1 = cosP[i + 1] * radius;
                for (int j = 0; j < nl; j++) {
                    float ax = (float) (centre.x + cosT[j] * c0), az = (float) (centre.z + sinT[j] * c0);
                    float bx = (float) (centre.x + cosT[j + 1] * c0), bz = (float) (centre.z + sinT[j + 1] * c0);
                    float cx = (float) (centre.x + cosT[j + 1] * c1), cz = (float) (centre.z + sinT[j + 1] * c1);
                    float dx = (float) (centre.x + cosT[j] * c1), dz = (float) (centre.z + sinT[j] * c1);
                    if (camInside) {
                        vertex(buffer, matrix, ax, y0, az, sr, sg, sb, a);
                        vertex(buffer, matrix, bx, y0, bz, sr, sg, sb, a);
                        vertex(buffer, matrix, cx, y1, cz, sr, sg, sb, a);
                        vertex(buffer, matrix, dx, y1, dz, sr, sg, sb, a);
                    } else {
                        vertex(buffer, matrix, dx, y1, dz, sr, sg, sb, a);
                        vertex(buffer, matrix, cx, y1, cz, sr, sg, sb, a);
                        vertex(buffer, matrix, bx, y0, bz, sr, sg, sb, a);
                        vertex(buffer, matrix, ax, y0, az, sr, sg, sb, a);
                    }
                }
            }
        });
    }

    /**
     * The sines and cosines {@link #renderFilledSphere} reads, worked out once per (stacks, slices) instead of per quad
     * per frame. The arrays are never written after they are built (on 26.2 the draw callback reads them later in the
     * frame), and a new size builds a new set. Render thread only.
     */
    private record SphereTrig(int ns, int nl, double[] sinP, double[] cosP, double[] sinT, double[] cosT) {
    }

    private static SphereTrig sphereTrig;

    private static SphereTrig sphereTrig(int ns, int nl) {
        SphereTrig t = sphereTrig;
        if (t != null && t.ns() == ns && t.nl() == nl) return t;
        double[] sinP = new double[ns + 1];
        double[] cosP = new double[ns + 1];
        for (int i = 0; i <= ns; i++) {
            double p = Math.PI * i / ns - Math.PI / 2;
            sinP[i] = Math.sin(p);
            cosP[i] = Math.cos(p);
        }
        double[] sinT = new double[nl + 1];
        double[] cosT = new double[nl + 1];
        for (int j = 0; j <= nl; j++) {
            double a = Math.PI * 2 * j / nl;
            sinT[j] = Math.sin(a);
            cosT[j] = Math.cos(a);
        }
        t = new SphereTrig(ns, nl, sinP, cosP, sinT, cosT);
        sphereTrig = t;
        return t;
    }

    /** Draws a wireframe outline box. */
    public static void renderOutlineBox(LevelRenderContext context, AABB box, float r, float g, float b, float a,
                                         float thickness) {
        McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.LINES, (pose, buffer) -> {

            renderLineBox(pose, buffer, box, r, g, b, a, thickness);
        });
    }

    /**
     * Where a player-anchored tracer line should start so it reads as leaving the crosshair: the camera's position
     * (the player's eye is only updated per tick and lags the interpolated camera), nudged half a block along the
     * camera's look so the line does not collapse to a dot.
     */
    public static Vec3 tracerOrigin(LevelRenderContext context) {
        return McRender.cameraPos(context).add(Vec3.directionFromRotation(
                McRender.cameraXRot(context), McRender.cameraYRot(context)).scale(0.5));
    }

    /** A flat closed ring of {@code segments} sides (segments + 1 points, the last repeating the first) around
     *  {@code cx, cz} at height {@code y}, for {@link #renderLineStrip}. Callers cache it until the ring moves. */
    public static Vec3[] ringPoints(double cx, double y, double cz, double radius, int segments) {
        Vec3[] pts = new Vec3[segments + 1];
        for (int i = 0; i <= segments; i++) {
            double a = Math.PI * 2.0 * i / segments;
            pts[i] = new Vec3(cx + Math.cos(a) * radius, y, cz + Math.sin(a) * radius);
        }
        return pts;
    }

    /** Draws a connected line strip through world-space points, one segment per consecutive pair. */
    public static void renderLineStrip(LevelRenderContext context, java.util.List<Vec3> points,
                                        float r, float g, float b, float a, float thickness) {
        if (points.size() < 2) return;
        // Copied now: on 26.2 the callback runs later in the frame and callers pass live lists.
        renderLineStrip(context, points.toArray(new Vec3[0]), r, g, b, a, thickness);
    }

    /**
     * {@link #renderLineStrip(LevelRenderContext, java.util.List, float, float, float, float, float)} for points the
     * caller already holds in an array it never changes afterward (on 26.2 the callback reads it later in the frame),
     * so nothing is copied.
     */
    public static void renderLineStrip(LevelRenderContext context, Vec3[] pts, float r, float g, float b, float a,
                                       float thickness) {
        renderLineStrip(context, pts, r, g, b, a, thickness, false);
    }

    /** As above; {@code throughWalls} draws with no depth test (needs {@link #initThroughWalls()} at init). */
    public static void renderLineStrip(LevelRenderContext context, Vec3[] pts, float r, float g, float b, float a,
                                       float thickness, boolean throughWalls) {
        if (pts.length < 2) {
            return;
        }
        McRender.inCameraSpace(context, throughWalls ? ThroughWalls.LINES : com.killer560.hub.util.EspTypes.LINES,
                (pose, buffer) -> {
            BoxVerts.lineStrip(pose, buffer, pts, r, g, b, a, thickness);
        });
    }

    /**
     * An outline of only the box's edges that bound a face turned toward {@code cam}, so back edges do not show through
     * a block that is not a full cube (a stair's open corner).
     */
    public static void renderFrontOutlineBox(LevelRenderContext context, AABB box, Vec3 cam, float r, float g, float b,
                                             float a, float thickness) {
        McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.LINES,
                (pose, buffer) -> frontOutlineVertices(pose, buffer, box, cam, r, g, b, a, thickness));
    }

    /**
     * The vertices {@link #renderFrontOutlineBox} draws (for {@code RenderTypes.LINES_TRANSLUCENT}), for a caller that
     * hands them to the renderer another way.
     */
    public static void frontOutlineVertices(PoseStack.Pose pose, VertexConsumer buffer, AABB box, Vec3 cam,
                                            float r, float g, float b, float a, float thickness) {
        float x0 = (float) box.minX, y0 = (float) box.minY, z0 = (float) box.minZ;
        float x1 = (float) box.maxX, y1 = (float) box.maxY, z1 = (float) box.maxZ;
        // Which of the six faces look at the camera: -x, +x, -y, +y, -z, +z.
        boolean[] faces = {cam.x < box.minX, cam.x > box.maxX, cam.y < box.minY, cam.y > box.maxY,
                cam.z < box.minZ, cam.z > box.maxZ};
        for (int i = 0; i < EDGES.length; i += 2) {
            int k0 = EDGES[i];
            int k1 = EDGES[i + 1];
            float sx = cornerX(k0, x0, x1), sy = cornerY(k0, y0, y1), sz = k0 >= 4 ? z1 : z0;
            float ex = cornerX(k1, x0, x1), ey = cornerY(k1, y0, y1), ez = k1 >= 4 ? z1 : z0;
            // The edge lies on each face whose coordinate both its corners share.
            boolean front = sx == ex && faces[sx == x0 ? 0 : 1]
                    || sy == ey && faces[sy == y0 ? 2 : 3]
                    || sz == ez && faces[sz == z0 ? 4 : 5];
            if (!front) continue;
            float dx = ex - sx, dy = ey - sy, dz = ez - sz;
            buffer.addVertex(pose, sx, sy, sz).setColor(r, g, b, a).setNormal(pose, dx, dy, dz).setLineWidth(thickness);
            buffer.addVertex(pose, ex, ey, ez).setColor(r, g, b, a).setNormal(pose, dx, dy, dz).setLineWidth(thickness);
        }
    }

    /**
     * The vertices {@link #renderFilledBox} draws (for {@code RenderTypes.debugFilledBox()}), for a caller that hands them
     * to the renderer another way.
     */
    public static void filledBoxVertices(PoseStack.Pose pose, VertexConsumer buffer, AABB box,
                                         float r, float g, float b, float a) {
        addChainedFilledBoxVertices(pose, buffer, (float) box.minX, (float) box.minY, (float) box.minZ,
                (float) box.maxX, (float) box.maxY, (float) box.maxZ, r, g, b, a);
    }

    /** One straight line, optionally through walls ({@link #initThroughWalls()} at init for that). */
    public static void renderLine(LevelRenderContext context, Vec3 start, Vec3 end, float r, float g, float b, float a,
                                  float thickness, boolean throughWalls) {
        final float sx = (float) start.x, sy = (float) start.y, sz = (float) start.z;
        final float ex = (float) end.x, ey = (float) end.y, ez = (float) end.z;
        McRender.inCameraSpace(context, throughWalls ? ThroughWalls.LINES : com.killer560.hub.util.EspTypes.LINES,
                (pose, buffer) -> {
                    float dx = ex - sx, dy = ey - sy, dz = ez - sz;
                    buffer.addVertex(pose, sx, sy, sz).setColor(r, g, b, a).setNormal(pose, dx, dy, dz).setLineWidth(thickness);
                    buffer.addVertex(pose, ex, ey, ez).setColor(r, g, b, a).setNormal(pose, dx, dy, dz).setLineWidth(thickness);
                });
    }

    private static final int[] EDGES = {
            0, 1, 1, 5, 5, 4, 4, 0,
            3, 2, 2, 6, 6, 7, 7, 3,
            0, 3, 1, 2, 5, 6, 4, 7
    };

    private static void renderLineBox(PoseStack.Pose pose, VertexConsumer buffer, AABB aabb,
                                       float r, float g, float b, float a, float thickness) {
        float x0 = (float) aabb.minX, y0 = (float) aabb.minY, z0 = (float) aabb.minZ;
        float x1 = (float) aabb.maxX, y1 = (float) aabb.maxY, z1 = (float) aabb.maxZ;

        // Corners 0-7: x0y0z0, x1y0z0, x1y1z0, x0y1z0, then the same four at z1, read off the index (no per-box allocation).
        for (int i = 0; i < EDGES.length; i += 2) {
            int k0 = EDGES[i];
            int k1 = EDGES[i + 1];
            float sx = cornerX(k0, x0, x1), sy = cornerY(k0, y0, y1), sz = k0 >= 4 ? z1 : z0;
            float ex = cornerX(k1, x0, x1), ey = cornerY(k1, y0, y1), ez = k1 >= 4 ? z1 : z0;
            float dx = ex - sx, dy = ey - sy, dz = ez - sz;

            buffer.addVertex(pose, sx, sy, sz).setColor(r, g, b, a).setNormal(pose, dx, dy, dz).setLineWidth(thickness);
            buffer.addVertex(pose, ex, ey, ez).setColor(r, g, b, a).setNormal(pose, dx, dy, dz).setLineWidth(thickness);
        }
    }

    private static float cornerX(int k, float x0, float x1) {
        int m = k & 3;
        return m == 1 || m == 2 ? x1 : x0;
    }

    private static float cornerY(int k, float y0, float y1) { return (k & 3) >= 2 ? y1 : y0; }

    private static void addChainedFilledBoxVertices(PoseStack.Pose pose, VertexConsumer buffer,
                                                      float minX, float minY, float minZ,
                                                      float maxX, float maxY, float maxZ,
                                                      float r, float g, float b, float a) {
        var matrix = pose.pose();

        vertex(buffer, matrix, minX, minY, minZ, r, g, b, a);
        vertex(buffer, matrix, minX, minY, maxZ, r, g, b, a);
        vertex(buffer, matrix, minX, maxY, maxZ, r, g, b, a);
        vertex(buffer, matrix, minX, maxY, minZ, r, g, b, a);

        vertex(buffer, matrix, maxX, minY, maxZ, r, g, b, a);
        vertex(buffer, matrix, maxX, minY, minZ, r, g, b, a);
        vertex(buffer, matrix, maxX, maxY, minZ, r, g, b, a);
        vertex(buffer, matrix, maxX, maxY, maxZ, r, g, b, a);

        vertex(buffer, matrix, minX, minY, minZ, r, g, b, a);
        vertex(buffer, matrix, minX, maxY, minZ, r, g, b, a);
        vertex(buffer, matrix, maxX, maxY, minZ, r, g, b, a);
        vertex(buffer, matrix, maxX, minY, minZ, r, g, b, a);

        vertex(buffer, matrix, maxX, minY, maxZ, r, g, b, a);
        vertex(buffer, matrix, maxX, maxY, maxZ, r, g, b, a);
        vertex(buffer, matrix, minX, maxY, maxZ, r, g, b, a);
        vertex(buffer, matrix, minX, minY, maxZ, r, g, b, a);

        vertex(buffer, matrix, minX, minY, minZ, r, g, b, a);
        vertex(buffer, matrix, maxX, minY, minZ, r, g, b, a);
        vertex(buffer, matrix, maxX, minY, maxZ, r, g, b, a);
        vertex(buffer, matrix, minX, minY, maxZ, r, g, b, a);

        vertex(buffer, matrix, minX, maxY, maxZ, r, g, b, a);
        vertex(buffer, matrix, maxX, maxY, maxZ, r, g, b, a);
        vertex(buffer, matrix, maxX, maxY, minZ, r, g, b, a);
        vertex(buffer, matrix, minX, maxY, minZ, r, g, b, a);
    }

    private static void vertex(VertexConsumer buffer, org.joml.Matrix4f matrix, float x, float y, float z,
                                float r, float g, float b, float a) {
        buffer.addVertex(matrix, x, y, z).setColor(r, g, b, a);
    }

    /**
     * Must run at client init (before the level renderer precompiles {@code RenderPipelines}' list) by any feature
     * that will call the batched methods below with {@code throughWalls = true}.
     */
    public static void initThroughWalls() { RenderType unused = ThroughWalls.LINES; }

    /** The through-walls line type the batched methods use, for a {@link BoxBatch} (needs {@link #initThroughWalls()}). */
    public static RenderType throughWallsLines() { return ThroughWalls.LINES; }

    /** The through-walls fill type the batched methods use, for a {@link BoxBatch} (needs {@link #initThroughWalls()}). */
    public static RenderType throughWallsFilled() { return ThroughWalls.FILLED; }

    /** Holder idiom for the no-depth render types. */
    private static final class ThroughWalls {
        static final RenderType LINES = com.killer560.hub.util.EspTypes.LINES_THRU;

        static final RenderType FILLED = com.killer560.hub.util.EspTypes.FILLED_THRU;
    }

    /**
     * Outlines the first {@code count} boxes in ONE camera-space pass (one pose push, one buffer), color
     * {@code rgba[4i..4i+3]} for box i. On 26.2 the callback runs later in the frame, so the caller must hand over
     * arrays it will not touch again - a fresh pair per frame, never a live list's backing store.
     * {@code throughWalls} needs {@link #initThroughWalls()} at init.
     */
    public static void renderOutlineBoxes(LevelRenderContext context, AABB[] boxes, float[] rgba, int count,
                                          float thickness, boolean throughWalls) {
        if (count <= 0) return;
        McRender.inCameraSpace(context, throughWalls ? ThroughWalls.LINES : com.killer560.hub.util.EspTypes.LINES,
                (pose, buffer) -> {
                    for (int i = 0; i < count; i++) {
                        int c = i * 4;
                        renderLineBox(pose, buffer, boxes[i], rgba[c], rgba[c + 1], rgba[c + 2], rgba[c + 3], thickness);
                    }
                });
    }

    /** Filled counterpart of {@link #renderOutlineBoxes}; each box's alpha is multiplied by {@code alphaScale}. */
    public static void renderFilledBoxes(LevelRenderContext context, AABB[] boxes, float[] rgba, int count,
                                         float alphaScale, boolean throughWalls) {
        if (count <= 0) return;
        McRender.inCameraSpace(context, throughWalls ? ThroughWalls.FILLED : com.killer560.hub.util.EspTypes.FILLED,
                (pose, buffer) -> {
                    for (int i = 0; i < count; i++) {
                        int c = i * 4;
                        AABB b = boxes[i];
                        addChainedFilledBoxVertices(pose, buffer, (float) b.minX, (float) b.minY, (float) b.minZ,
                                (float) b.maxX, (float) b.maxY, (float) b.maxZ,
                                rgba[c], rgba[c + 1], rgba[c + 2], rgba[c + 3] * alphaScale);
                    }
                });
    }

    /** Unpacks an ARGB int into 0-1 float components (alpha 0 reads as 1). */
    public static float[] argbToFloats(int argb) {
        float a = ((argb >> 24) & 0xFF) / 255f;
        float r = ((argb >> 16) & 0xFF) / 255f;
        float g = ((argb >> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        if (a <= 0f) {
            a = 1f;
        }
        return new float[]{r, g, b, a};
    }
}
