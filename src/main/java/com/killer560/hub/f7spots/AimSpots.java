package com.killer560.hub.f7spots;

import java.util.List;

/**
 * The built-in P5 aim points. {@link #ARROW_STACK}: each dragon's stack point (fixed stack position or spawn + (0.5, 3.5, 0.5)),
 * the un-led target for Berserker and Archer. {@link #DRAGON_LB}: the Last Breath points (exact X/Z, Y 17.0) for Mage, Healer
 * and Tank. Both are drawn by Last Breath Helper.
 */
public final class AimSpots {

    // The Wither Dragons feature's dragon colors.
    private static final int RED = 0xFFFF5555;
    private static final int ORANGE = 0xFFFFAA00;
    private static final int GREEN = 0xFF55FF55;
    private static final int BLUE = 0xFF55FFFF;
    private static final int PURPLE = 0xFFAA00AA;

    static final String STACKERS = "BERSERKER,ARCHER";
    static final String LB_CLASSES = "MAGE,HEALER,TANK";

    /** Shown with Arrow Stack Spots on, default OFF. */
    public static final List<AimSpot> ARROW_STACK = List.of(
            new AimSpot(28.5, 17.5, 58.5, "Red Stack", AimSituation.P5_RED, STACKERS, RED),
            new AimSpot(85.5, 17.5, 56.5, "Orange Stack", AimSituation.P5_ORANGE, STACKERS, ORANGE),
            new AimSpot(27.5, 17.5, 90.5, "Green Stack", AimSituation.P5_GREEN, STACKERS, GREEN),
            new AimSpot(84.5, 17.5, 97.5, "Blue Stack", AimSituation.P5_BLUE, STACKERS, BLUE),
            new AimSpot(56.5, 17.5, 125.5, "Purple Stack", AimSituation.P5_PURPLE, STACKERS, PURPLE));

    public static final List<AimSpot> DRAGON_LB = List.of(
            new AimSpot(27.0, 17.0, 56.0, "Red LB", AimSituation.P5_RED, LB_CLASSES, RED),
            new AimSpot(82.0, 17.0, 56.0, "Orange LB", AimSituation.P5_ORANGE, LB_CLASSES, ORANGE),
            new AimSpot(27.0, 17.0, 92.0, "Green LB", AimSituation.P5_GREEN, LB_CLASSES, GREEN),
            new AimSpot(82.0, 17.0, 96.0, "Blue LB", AimSituation.P5_BLUE, LB_CLASSES, BLUE),
            new AimSpot(56.0, 17.0, 124.0, "Purple LB", AimSituation.P5_PURPLE, LB_CLASSES, PURPLE));

    private AimSpots() {
    }
}
