package com.killer560.hub.maxor;

import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * Optional highlight for the Energy Crystals really in the world during F7/M7 Phase 1: every box is the bounding box
 * of a live {@code END_CRYSTAL} entity, never a hardcoded position. Depth-tested through the shared
 * {@link WorldRenderUtils}; an informational marker, not an ESP.
 */
public final class MaxorCrystalsRenderer {

    private MaxorCrystalsRenderer() {
    }

    static void render(LevelRenderContext context) {
        // The crystal list comes from MaxorCrystalsFeature's client tick, not a per-frame entity walk.
        List<AABB> boxes = MaxorCrystalsFeature.highlightBoxes();
        if (boxes.isEmpty()) return;
        MaxorConfig cfg = MaxorConfig.getInstance();
        if (!cfg.isHighlightEnabled()) return;
        float[] c = WorldRenderUtils.argbToFloats(cfg.getHighlightColor());
        for (int i = 0; i < boxes.size(); i++) {
            AABB box = boxes.get(i);
            if (cfg.getHighlightStyle().outline()) {
                WorldRenderUtils.renderOutlineBox(context, box, c[0], c[1], c[2], 1f, 2f);
            }
            if (cfg.isHighlightFilled()) {
                WorldRenderUtils.renderFilledBox(context, box, c[0], c[1], c[2], 0.3f);
            }
        }
    }
}
