package com.killer560.hub.util;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import com.killer560.hub.compat.McRender;


/**
 * This mod's first world-space (3D) box renderer - killer560s-mod had none before (every prior HUD
 * element is 2D screen-space GuiGraphics). Needed for Simon Says' button highlights, and written
 * generically enough for any future feature that wants to draw a box in the world (secret waypoints,
 * a real dungeon minimap, etc).
 * <p>
 * The actual vertex layout (which corners, in which order, for {@code RenderTypes.debugFilledBox()}'s
 * QUADS format and a plain LINES wireframe) is own
 * {@code PrimitiveRenderer.addChainedFilledBoxVertices}/{@code renderLineBox} - real, proven-compiling
 * code confirmed against this exact Minecraft version (the {@code gradle.properties} pins
 * {@code minecraft_version=26.1.2}), not a guess at this version's newer RenderPipeline-based API.
 */
public final class WorldRenderUtils {

    /** False for a removed or dying (health 0, death animation) entity: its outline must not be drawn, it flashes one frame at the corpse. */
    public static boolean boxable(net.minecraft.world.entity.Entity e) {
        return e != null && !e.isRemoved() && !(e instanceof net.minecraft.world.entity.LivingEntity l && l.isDeadOrDying());
    }


    private WorldRenderUtils() {
    }

    /** Draws a solid box, respecting depth (won't show through walls) - same choice the Simon Says
     *  highlight uses by default, since this is meant to highlight a button you can already see. */
    public static void renderFilledBox(LevelRenderContext context, AABB box, float r, float g, float b, float a) {
        McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.FILLED, (pose, buffer) -> {

            float minX = (float) box.minX, minY = (float) box.minY, minZ = (float) box.minZ;
            float maxX = (float) box.maxX, maxY = (float) box.maxY, maxZ = (float) box.maxZ;
            addChainedFilledBoxVertices(pose, buffer, minX, minY, minZ, maxX, maxY, maxZ, r, g, b, a);
        });
    }

    /**
     * One face of {@code box}, filled and depth-tested like {@link #renderFilledBox}, wound to face outward (the same
     * corner order {@code addChainedFilledBoxVertices} uses for that face), so it is drawn whichever way the
     * pipeline culls when seen from outside the box.
     */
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
     * Draws a solid upright cylinder (sides and both caps) around a vertical axis, depth-tested like
     * {@link #renderFilledBox}. Every face is emitted in both windings so it reads the same from inside and outside
     * whatever the pipeline's culling; a cap is a fan of quads whose last two corners coincide (one triangle each),
     * which is how a disc is drawn in a QUADS format. Nothing is drawn outside the circle, unlike a box fill.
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
                // side
                twoSidedQuad(buffer, matrix, x0, bottom, z0, x1, bottom, z1, x1, top, z1, x0, top, z0, r, g, b, a);
                // caps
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
     * ({@link EspTypes#FILLED_SHELL}: the winding that faces the camera, inside or out). One flat color: the bands were shaded darker toward
     * the bottom until 2026-11-01, when killer560 asked for the Door Keys sphere to be all one color.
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
        // One layer (keysphere-1121): each quad once, back faces culled, no depth write. Inside the ball the winding flips.
        Vec3 cam = McRender.cameraPos(context);
        double dxc = cam.x - centre.x, dyc = cam.y - centre.y, dzc = cam.z - centre.z;
        boolean camInside = dxc * dxc + dyc * dyc + dzc * dzc < radius * radius;
        McRender.inCameraSpace(context, throughWalls ? com.killer560.hub.util.EspTypes.FILLED_THRU : com.killer560.hub.util.EspTypes.FILLED_SHELL, (pose, buffer) -> {
            var matrix = pose.pose();
            for (int i = 0; i < ns; i++) {
                // One flat color, no per-band shading (killer560, 2026-11-01, Door Keys: "Make it all the same color").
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
     * The sines and cosines {@link #renderFilledSphere} reads, worked out once per (stacks, slices) instead of eight
     * trig calls per quad per frame (2,300 a frame for Door Keys' 12 x 24 ball). Each entry is the very expression
     * the loop used to evaluate - {@code Math.PI * i / ns - Math.PI / 2} for a stack edge, {@code Math.PI * 2 * j / nl}
     * for a slice edge, with edge {@code i + 1} / {@code j + 1} being the next entry - so every vertex is the same
     * double before its float cast. The arrays are never written after they are built (on 26.2 the draw callback
     * reads them later in the frame), and a new size builds a new set. Render thread only.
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
     * Where a player-anchored tracer line should actually start so it reads as leaving the crosshair.
     * <p>
     * killer560, 2026-09-27: "Door keys tracer line is still jacked up" / "the wwither tracer ... looks like
     * it is being drawn to my players head instead of their crosshair" - a line built from
     * {@code Entity#getEyePosition()} anchors to the PLAYER, which is only repositioned once per game tick,
     * while the camera itself moves every frame (interpolated, plus anything else that offsets it from the
     * raw eye position). At any FPS above the tick rate that mismatch reads as the line lagging behind and
     * swinging from the wrong spot - "attached to the head" - instead of tracking the crosshair.
     * <p>
     * Anchoring to the camera's own position fixes that, but a line that starts exactly AT the camera looks
     * straight down its own length from the viewer's eye and can collapse to a dot at some angles - the same
     * thing killer560 hit in {@code puzzlesolvers.TeleportMazeSolverFeature} (2026-09-21: "the line ... doesn't
     * really show up"). So this nudges the origin half a block forward along the camera's own look vector
     * first, exactly like that fix and {@code routes.WaypointRoutesFeature}'s "Line to Next" line already do -
     * this is just the shared version of both, for every other tracer to call instead of re-deriving it.
     */
    public static Vec3 tracerOrigin(LevelRenderContext context) {
        return McRender.cameraPos(context).add(Vec3.directionFromRotation(
                McRender.cameraXRot(context), McRender.cameraYRot(context)).scale(0.5));
    }

    /** A flat closed ring of {@code segments} sides (segments + 1 points, the last repeating the first) around
     *  {@code cx, cz} at height {@code y}, for {@link #renderLineStrip}: Door Keys, Gyro Overlay and Deployables draw it.
     *  Callers cache the array and build it again only when the ring moves. */
    public static Vec3[] ringPoints(double cx, double y, double cz, double radius, int segments) {
        Vec3[] pts = new Vec3[segments + 1];
        for (int i = 0; i <= segments; i++) {
            double a = Math.PI * 2.0 * i / segments;
            pts[i] = new Vec3(cx + Math.cos(a) * radius, y, cz + Math.sin(a) * radius);
        }
        return pts;
    }

    /** Draws a connected line strip through a real sequence of world-space points (e.g. a real puzzle
     *  solve path) - each consecutive pair of points gets one line segment, in order. */
    public static void renderLineStrip(LevelRenderContext context, java.util.List<Vec3> points,
                                        float r, float g, float b, float a, float thickness) {
        if (points.size() < 2) return;
        // Copied now: on 26.2 the callback runs later in the frame, and callers pass live path lists the tick
        // rewrites (Ice Fill's currentPath, the solvers' routes).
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
     * An outline of only the box's edges that bound a face turned toward {@code cam}. The back edges are left out, so
     * where the block itself is not a full cube (a stair's open corner) they cannot show through it and make the box
     * look as if it sat behind the block. killer560 (2026-10-13), the Etherwarp Overlay on a stair.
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

        // Corners 0-7 in the order x0y0z0, x1y0z0, x1y1z0, x0y1z0, then the same four at z1 - read straight off
        // the index rather than from a per-box float[24], so a batch of thousands of boxes allocates nothing.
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

    /** Holder idiom. Same no-depth construction as SecretWaypointsRenderer / EtherwarpWaypointsRenderer, with
     *  its own pipeline ids so the registrations cannot collide. */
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

    /** Unpacks an ARGB int (as used by this mod's existing color-cycle settings) into 0-1 float
     *  components for the render methods above. */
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
