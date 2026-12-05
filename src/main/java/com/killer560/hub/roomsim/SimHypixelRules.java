package com.killer560.hub.roomsim;

/**
 * The Hypixel numbers SkyBlock 0.27.2 changed that the sim emulates, old and new side by side; {@link #POST_0_27_2} picks.
 */
public final class SimHypixelRules {

    /** Play SkyBlock 0.27.2's numbers (true) or the ones before it (false). */
    public static final boolean POST_0_27_2 = true;

    /** Ticks before a dropped secret item can be picked up: 11 before 0.27.2, 5 after. */
    public static final int SECRET_PICKUP_TICKS = POST_0_27_2 ? 5 : 11;

    /** How close a player must come for a Fel to wake: the sim's 4 blocks, +5 since 0.27.2. */
    public static final double FEL_WAKE_RADIUS = POST_0_27_2 ? 9.0 : 4.0;

    private SimHypixelRules() {
    }
}
