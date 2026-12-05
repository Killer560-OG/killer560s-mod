package com.killer560.hub.f7spots;

import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

/**
 * F7 Spots: F7/M7 walk-to waypoints ({@link WalkWaypoint}, drawn by {@link F7SpotsRenderer}) and aim spots ({@link AimSpot}; only the arrow-stack points ship built in, see {@link AimSpots}). All default OFF with empty lists. Floor and phase come from {@code DungeonState}, {@link Floor7Tracker} and {@code witherdragons/P5State}; no detection of its own.
 */
public final class F7SpotsFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-f7spots");

    private F7SpotsFeature() {
    }

    public static void register() {
        F7SpotsConfig.getInstance();
        StormBowFeature.register();
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeatures(
                com.killer560.hub.util.FeatureBits.register("F7 Spots render", () -> F7SpotsConfig.getInstance().getWalkWaypointsRaw() || F7SpotsConfig.getInstance().getAimSpotsRaw()), context -> {
            if (!SkyblockGate.allows()) {
                return;
            }
            F7SpotsRenderer.render(context);
        }));
        LOGGER.debug("[F7Spots] Registered (all features default OFF, waypoint/aim lists empty)");
    }

    /** In the F7/M7 boss arena - {@link Floor7Tracker#inF7Boss()} (floor from DungeonState + arena bounds). */
    public static boolean inF7Boss() {
        return Floor7Tracker.inF7Boss();
    }
}
