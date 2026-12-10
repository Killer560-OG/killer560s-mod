package com.killer560.hub.etherwarp;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import com.killer560.hub.compat.McRender;

/**
 * Box drawing for Etherwarp Waypoints: a small copy of {@code com.killer560.hub.secretwaypoints.SecretWaypointsRenderer}
 * (same no-depth pipeline with its own ids, same fill/outline layout, and its rule of one getBuffer + one full pass PER
 * render type, never interleaved per box: both types share the level BufferSource's one SHARED buffer). No distance-cull
 * batching: the list is a handful of boxes in one room.
 */
public final class EtherwarpWaypointsRenderer {

    private static final Logger LOGGER = ModLog.get("killer560smod-etherwarp");

    private EtherwarpWaypointsRenderer() {
    }

    /** One box to draw - built by {@link EtherwarpFeature} for the waypoints of the room you're in. */
    public record Entry(net.minecraft.core.BlockPos pos, AABB box, float r, float g, float b, float a) {
    }

    /** Called from {@link EtherwarpFeature#register()} so the pipelines exist before the renderer's first draw. */
    static void init() {
        RenderType unused = ThroughWalls.LINES;
    }

    /** Holder idiom - built once, on {@link #init()}. */
    private static final class ThroughWalls {
        static final RenderType LINES = com.killer560.hub.util.EspTypes.LINES_THRU;

        static final RenderType FILLED = com.killer560.hub.util.EspTypes.FILLED_THRU;
    }

    public static void draw(LevelRenderContext context, List<Entry> entries, EtherwarpWaypointsConfig.Style style,
                     boolean throughWalls) {
        if (entries.isEmpty()) {
            return;
        }
        boolean fill = style != EtherwarpWaypointsConfig.Style.OUTLINE;
        boolean outline = style != EtherwarpWaypointsConfig.Style.FILLED;
        final float lineWidth = EtherwarpWaypointsConfig.getInstance().getLineWidth();
        float fillAlphaScale = style == EtherwarpWaypointsConfig.Style.FILL_AND_OUTLINE ? 0.5f : 1.0f;
        final boolean precise = EtherwarpWaypointsConfig.getInstance().isPreciseOutline();

        try {
            // Two flat passes, never interleaved - see this class's doc for why. Two separate inCameraSpace
            // calls keep that: one render type each, one uninterrupted pass each.
            if (fill) {
                McRender.inCameraSpace(context,
                        throughWalls ? ThroughWalls.FILLED : com.killer560.hub.util.EspTypes.FILLED,
                        (pose, fillBuffer) -> {
                            for (Entry e : entries) {
                                com.killer560.hub.util.BlockOutline.fill(pose.pose(), fillBuffer, precise ? e.pos() : null, e.box(), e.r(), e.g(), e.b(),
                                        e.a() * fillAlphaScale);
                            }
                        });
            }
            if (outline) {
                McRender.inCameraSpace(context,
                        throughWalls ? ThroughWalls.LINES : com.killer560.hub.util.EspTypes.LINES,
                        (pose, lineBuffer) -> {
                            for (Entry e : entries) {
                                com.killer560.hub.util.BlockOutline.lines(pose, lineBuffer, precise ? e.pos() : null, e.box(), e.r(), e.g(), e.b(), 1f, lineWidth);
                            }
                        });
            }
        } catch (Throwable t) {
            if (!renderFailureLogged) {
                renderFailureLogged = true;
                LOGGER.error("[Etherwarp] Box rendering failed - waypoints will not be drawn this frame", t);
            }
        }
    }

    private static boolean renderFailureLogged = false;
}
