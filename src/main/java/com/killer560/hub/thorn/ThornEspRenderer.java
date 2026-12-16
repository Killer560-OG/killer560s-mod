package com.killer560.hub.thorn;

import static com.killer560.hub.util.BoxVerts.*;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.world.phys.AABB;

import com.killer560.hub.compat.McRender;

/** Thorn ESP box drawing: depth-tested or through-walls boxes from {@code EspTypes}. */
final class ThornEspRenderer {

    private ThornEspRenderer() {
    }

    /** Called from client init so the pipelines are registered before the renderer precompiles them. */
    static void init() { RenderType unused = com.killer560.hub.util.EspTypes.LINES_THRU; }

    static void outline(LevelRenderContext context, AABB box, int argb, float lineWidth, boolean throughWalls) {
        float[] c = rgba(argb, 1.0f);
        McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.lines(throughWalls), (pose, buffer) -> {
            lineBox(pose, buffer, box, c[0], c[1], c[2], c[3], lineWidth);
        });
    }

    /** Fill is drawn at 35% of the color's own alpha so the mob stays visible inside it. */
    static void filled(LevelRenderContext context, AABB box, int argb, boolean throughWalls) {
        float[] c = rgba(argb, 0.35f);
        McRender.inCameraSpace(context, com.killer560.hub.util.EspTypes.fill(throughWalls), (pose, buffer) -> {
            filledBox(pose.pose(), buffer, box, c[0], c[1], c[2], c[3]);
        });
    }

}
