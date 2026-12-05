package com.killer560.hub.f7spots;

import java.util.List;

/**
 * The built-in aim spots and why each is trusted: {@link #ARROW_STACK} (the reference's "Dragon Arrow Stack" target: fixed stack position or spawn + (0.5, 3.5, 0.5); the un-led target point, not a crosshair) and {@link #DEVONIAN_LB} (its Last Breath dragon waypoints: X/Z exact, Y = 17.0, the top of its beam; all ANY_CLASS). Per-class Last Breath, P2 Storm and P3 terminal spots are not published anywhere, so those lists start empty and the player fills them (Add Aim Spot Here, or aimSpotList in killer560smod-f7spots.json).
 */
public final class AimSpots {

    // Same dragon colors the Wither Dragons feature uses (the WitherDragonsEnum argb values).
    private static final int RED = 0xFFFF5555;
    private static final int ORANGE = 0xFFFFAA00;
    private static final int GREEN = 0xFF55FF55;
    private static final int BLUE = 0xFF55FFFF;
    private static final int PURPLE = 0xFFAA00AA;

    /** The arrow-stack aim points (see class doc). Toggled by "Arrow Stack Spots", default OFF. */
    public static final List<AimSpot> ARROW_STACK = List.of(
            // fixed stack position (28, 14, 58) + (0.5, 3.5, 0.5)
            new AimSpot(28.5, 17.5, 58.5, "Red Stack", AimSituation.P5_RED, AimSpot.ANY_CLASS, RED),
            // no fixed position - Orange spawn (85, 14, 56) + (0.5, 3.5, 0.5)
            new AimSpot(85.5, 17.5, 56.5, "Orange Stack", AimSituation.P5_ORANGE, AimSpot.ANY_CLASS, ORANGE),
            // fixed stack position (27, 14, 90) + (0.5, 3.5, 0.5)
            new AimSpot(27.5, 17.5, 90.5, "Green Stack", AimSituation.P5_GREEN, AimSpot.ANY_CLASS, GREEN),
            // fixed stack position (84, 14, 97) + (0.5, 3.5, 0.5)
            new AimSpot(84.5, 17.5, 97.5, "Blue Stack", AimSituation.P5_BLUE, AimSpot.ANY_CLASS, BLUE),
            // no fixed position - Purple spawn (56, 14, 125) + (0.5, 3.5, 0.5)
            new AimSpot(56.5, 17.5, 125.5, "Purple Stack", AimSituation.P5_PURPLE, AimSpot.ANY_CLASS, PURPLE));

    /**
     * The Last Breath waypoints ({@code M7Dragon.waypoints}): exact X/Z, Y the top of the reference's beam (17.0). Default OFF.
     */
    public static final List<AimSpot> DEVONIAN_LB = List.of(
            // M7Dragon.POWER.waypoints = [BlockPos(27, 0, 56)]
            new AimSpot(27.0, 17.0, 56.0, "Red LB", AimSituation.P5_RED, AimSpot.ANY_CLASS, RED),
            // M7Dragon.FLAME.waypoints = [BlockPos(82, 0, 56)]
            new AimSpot(82.0, 17.0, 56.0, "Orange LB", AimSituation.P5_ORANGE, AimSpot.ANY_CLASS, ORANGE),
            // M7Dragon.APEX.waypoints = [BlockPos(27, 0, 92)]
            new AimSpot(27.0, 17.0, 92.0, "Green LB", AimSituation.P5_GREEN, AimSpot.ANY_CLASS, GREEN),
            // M7Dragon.ICE.waypoints = [BlockPos(82, 0, 96)]
            new AimSpot(82.0, 17.0, 96.0, "Blue LB", AimSituation.P5_BLUE, AimSpot.ANY_CLASS, BLUE),
            // M7Dragon.SOUL.waypoints = [BlockPos(56, 0, 124)]
            new AimSpot(56.0, 17.0, 124.0, "Purple LB", AimSituation.P5_PURPLE, AimSpot.ANY_CLASS, PURPLE));

    private AimSpots() {
    }
}
