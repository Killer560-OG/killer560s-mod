package com.killer560.hub.secretwaypoints;

import static com.killer560.hub.util.BoxVerts.*;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.rendertype.RenderType;
import com.killer560.hub.util.BlockOutline;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import java.util.Optional;
import com.killer560.hub.compat.McRender;

/**
 * Box drawing for Secret Waypoints, through walls or depth-tested. The whole batch is drawn in one camera-relative
 * pass, one buffer per render type, filled in a single uninterrupted pass (see the note in {@link #draw}).
 */
public final class SecretWaypointsRenderer {

    private static final Logger LOGGER = ModLog.get("killer560smod-secretwaypoints");

    private SecretWaypointsRenderer() {
    }

    /** Called from {@link SecretWaypointsFeature#register()} so the pipelines exist before the renderer precompiles. */
    static void init() { RenderType unused = com.killer560.hub.util.EspTypes.LINES_THRU; }

    /**
     * Draws every waypoint in {@code waypoints} whose center is within {@code maxDistance} blocks of the camera.
     *
     * @return how many boxes were actually drawn (the rest were distance-culled).
     */
    static int draw(LevelRenderContext context, List<SecretWaypointsFeature.Waypoint> waypoints,
                    SecretWaypointsConfig.Style style, boolean throughWalls, double maxDistance) {
        if (waypoints.isEmpty()) return 0;
        boolean fill = style != SecretWaypointsConfig.Style.OUTLINE;
        boolean outline = style != SecretWaypointsConfig.Style.FILL;
        float fillAlphaScale = style == SecretWaypointsConfig.Style.FILL_OUTLINE ? 0.5f : 1.0f;

        Vec3 cam = McRender.cameraPos(context);
        double maxSq = maxDistance * maxDistance;

        // Distance cull once into a reusable scratch array; both passes walk the same set.
        if (visible.length < waypoints.size()) {
            visible = new int[waypoints.size()];
        }
        int[] vis = visible;
        int drawn = 0;
        for (int i = 0; i < waypoints.size(); i++) {
            SecretWaypointsFeature.Waypoint wp = waypoints.get(i);
            double dx = wp.centerX() - cam.x;
            double dy = wp.centerY() - cam.y;
            double dz = wp.centerZ() - cam.z;
            if (dx * dx + dy * dy + dz * dz <= maxSq) {
                vis[drawn++] = i;
            }
        }
        // Logged only when the draw decision changes.
        if (style != lastStyle || throughWalls != lastThroughWalls || waypoints.size() != lastSize
                || (drawn == 0) != lastNone) {
            lastStyle = style;
            lastThroughWalls = throughWalls;
            lastSize = waypoints.size();
            lastNone = drawn == 0;
            LOGGER.info("[SecretWaypoints] drawing: waypoints={} visible={} style={} throughWalls={} maxDistance={}{}",
                    waypoints.size(), drawn, style, throughWalls, maxDistance,
                    drawn == 0 ? " - every waypoint is beyond the render distance" : "");
        }
        if (drawn == 0) return 0;

        // `drawn` is reassigned in the catch, so the lambdas capture a copy.
        final int count = drawn;
        // Snapshot of what passed the cull: on 26.2 inCameraSpace queues its callback and runs it later in the
        // frame, after the tick may have changed the live list and the shared `visible` scratch.
        final float lineWidth = SecretWaypointsConfig.getInstance().getLineWidth();
        final boolean precise = SecretWaypointsConfig.getInstance().isPreciseOutline();
        final SecretWaypointsFeature.Waypoint[] snap = new SecretWaypointsFeature.Waypoint[count];
        for (int i = 0; i < count; i++) {
            snap[i] = waypoints.get(vis[i]);
        }
        try {
            // One full pass PER RENDER TYPE, never interleaved per box: both types draw out of the BufferSource's
            // single shared buffer, and getBuffer builds whatever shared type was started before, so
            // alternating per box wrote into an already-built builder ("Not building!").
            if (fill) {
                McRender.inCameraSpace(context,
                        com.killer560.hub.util.EspTypes.fill(throughWalls),
                        (pose, fillBuffer) -> {
                            for (SecretWaypointsFeature.Waypoint wp : snap) {
                                BlockOutline.fill(pose.pose(), fillBuffer, precise ? blockOf(wp) : null, wp.box(), wp.r(), wp.g(), wp.b(),
                                        wp.a() * fillAlphaScale);
                            }
                        });
            }
            if (outline) {
                McRender.inCameraSpace(context,
                        com.killer560.hub.util.EspTypes.lines(throughWalls),
                        (pose, lineBuffer) -> {
                            for (SecretWaypointsFeature.Waypoint wp : snap) {
                                BlockOutline.lines(pose, lineBuffer, precise ? blockOf(wp) : null, wp.box(), wp.r(), wp.g(), wp.b(), 1f, lineWidth);
                            }
                        });
            }
        } catch (Throwable t) {
            // An exception escaping here would skip the endBatch() that closes the builders and carry a
            // half-filled one into the next frame.
            if (!renderFailureLogged) {
                renderFailureLogged = true;
                LOGGER.error("[SecretWaypoints] Box rendering failed - waypoints will not be drawn this frame", t);
            }
            drawn = 0;
        }
        return drawn;
    }

    /** The block Precise Outline traces for a waypoint; null for one that marks no single block (item, bat, tomb, route). */
    private static net.minecraft.core.BlockPos blockOf(SecretWaypointsFeature.Waypoint wp) {
        return switch (wp.kind()) {
            case CHEST, WITHER, LEVER -> wp.pos();
            default -> null;
        };
    }

    /** Community route paths: one strip per path. {@code lines} is never changed after it is handed over. */
    static void drawLines(LevelRenderContext context, List<Vec3[]> lines, boolean throughWalls) {
        if (lines.isEmpty()) return;
        McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.lines(throughWalls), (pose, buffer) -> {
            for (Vec3[] strip : lines) {
                lineStrip(pose, buffer, strip, 1f, 1f, 0.2f, 1f, 2f);
            }
        });
    }

    /** Test hook (util/EspDepthTestHook): one fill drawn exactly as a waypoint fill is, through walls or depth-tested. */
    public static void drawForTest(LevelRenderContext context, net.minecraft.world.phys.AABB box, boolean throughWalls) {
        McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.fill(throughWalls),
                (pose, buffer) -> filledBox(pose.pose(), buffer, box, 0f, 1f, 0f, 0.5f));
    }

    /** Indices of the waypoints that passed this frame's distance cull. Render thread only; reused per frame. */
    private static int[] visible = new int[256];

    /** One report per session: a broken frame repeats at the frame rate. */
    private static boolean renderFailureLogged = false;

    /** The draw decision last logged (logging only). */
    private static SecretWaypointsConfig.Style lastStyle;
    private static boolean lastThroughWalls;
    private static int lastSize = -1;
    private static boolean lastNone;

}
