package com.killer560.hub.teammates;

import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;

import java.util.Optional;

/** Teammate Highlight line and fill render types (depth-tested, or the no-depth copies through walls) from {@code EspTypes}. */
final class TeammatesEspRenderer {

    private TeammatesEspRenderer() {
    }

    /** Called from client init so the pipelines are in {@code RenderPipelines}' list before it precompiles. */
    static void init() { RenderType unused = com.killer560.hub.util.EspTypes.LINES_THRU; }

    static RenderType lineType(boolean throughWalls) {
        return com.killer560.hub.util.EspTypes.lines(throughWalls);
    }

    static RenderType fillType(boolean throughWalls) {
        return com.killer560.hub.util.EspTypes.fill(throughWalls);
    }

    /** Alpha as the box batch reads it (0 means opaque). */
    static float alpha(int argb) {
        float a = ((argb >>> 24) & 0xFF) / 255f;
        return a <= 0f ? 1f : a;
    }
}
