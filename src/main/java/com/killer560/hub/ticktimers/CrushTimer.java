package com.killer560.hub.ticktimers;

import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.world.phys.AABB;

import java.util.Set;

/** Storm's crush pad outlines in F7/M7 Phase 2; Storm's timing itself is {@link StormLine}. */
public final class CrushTimer {

    /** Storm's lines when a teammate crushes him on a pad. */
    static final Set<String> CRUSH_LINES = Set.of("[BOSS] Storm: Oof", "[BOSS] Storm: Ouch, that hurt!");

    private static final AABB PURPLE_PAD = new AABB(95.0, 165.0, 86.0, 123.0, 172.0, 103.0);
    private static final AABB GREEN_PAD = new AABB(24.0, 170.0, 4.0, 41.0, 172.0, 21.0);
    private static final AABB YELLOW_PAD = new AABB(24.0, 170.0, 86.0, 41.0, 172.0, 103.0);

    private CrushTimer() {
    }

    /** P2 only; purple only unless "Show All Pads" is on. */
    static void renderPads(LevelRenderContext context) {
        if (currentPhase() != Floor7Tracker.Phase.P2) return;
        TickTimersConfig cfg = TickTimersConfig.getInstance();
        float[] c = WorldRenderUtils.argbToFloats(cfg.getCrushPadColor());
        com.killer560.hub.util.BoxStyles.Key key = com.killer560.hub.util.BoxStyles.CRUSH_TIMER;
        com.killer560.hub.util.StyledBoxes.box(context, key, PURPLE_PAD, c[0], c[1], c[2], 0.35f, 1f, 2f, false);
        if (!cfg.isCrushAllPads()) return;
        com.killer560.hub.util.StyledBoxes.box(context, key, GREEN_PAD, c[0], c[1], c[2], 0.25f, 0.7f, 2f, false);
        com.killer560.hub.util.StyledBoxes.box(context, key, YELLOW_PAD, c[0], c[1], c[2], 0.25f, 0.7f, 2f, false);
    }

    /** Chat-driven phase first, falling back to the y-level phase. */
    private static Floor7Tracker.Phase currentPhase() {
        Floor7Tracker.Phase phase = Floor7Tracker.getPhase();
        return phase == Floor7Tracker.Phase.UNKNOWN ? Floor7Tracker.getPhaseAt() : phase;
    }
}
