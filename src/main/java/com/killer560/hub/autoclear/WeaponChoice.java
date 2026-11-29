package com.killer560.hub.autoclear;

/**
 * Clear Weapon "Both" (killer560, 2026-11-29: "it can choose whatever it thinks is best for the scenario"): which of the
 * Hyperion and the Spirit Sceptre kills a mob, from what is in the hotbar. Pure arithmetic over prices the caller takes
 * from Auto Clear's own figures (the measured trip ticks, the hop count, the bat's flight), worked out once per plan key
 * in {@code AutoClearFeature.attack} - never per tick.
 * <ul>
 *   <li>Only one of the two in the hotbar: Both is that one.</li>
 *   <li>Both in the hotbar: the room is planned for the Hyperion (stand blocks by Wither Impact reach, the kill plan), and
 *       a mob that needs a move gets a bat from where he stands instead when the mob is alone (the move's block or blast
 *       reaches no other mob) and the bat is at least {@link #SWAP_MARGIN_TICKS} ticks cheaper than the cheaper of the hop
 *       and the etherwarp trip plus its cast. A bat trusted to kill in one hit (One-Tap Warp At Once) with other mobs
 *       left is priced by the part of its flight the next mob's own work does not cover, as with the Sceptre alone.</li>
 *   <li>A mob whose hop the server refused ("There are blocks in the way") gets the bat as soon as it is cheaper than the
 *       trip at all: the Hyperion already failed there.</li>
 * </ul>
 */
public final class WeaponChoice {

    /**
     * Ticks a bat must win by before Both leaves the Hyperion for one mob: the swap to the Sceptre is in the bat's price
     * already, this is the swap back and a tick of doubt, so two mobs priced a tick apart never flip the hand back and
     * forth.
     */
    public static final int SWAP_MARGIN_TICKS = 2;

    private WeaponChoice() {
    }

    /** The weapon the room is planned and stood for: the setting, or with Both the one in the hotbar (the Hyperion with
     *  both there, and with neither, so the missing-weapon wait names it). */
    public static AutoClearConfig.Weapon base(AutoClearConfig.Weapon setting, boolean hyperion, boolean sceptre) {
        if (setting != AutoClearConfig.Weapon.BOTH) {
            return setting;
        }
        return sceptre && !hyperion ? AutoClearConfig.Weapon.SPIRIT_SCEPTRE : AutoClearConfig.Weapon.HYPERION;
    }

    /** Whether Both chooses per mob: the setting is Both and both weapons are in the hotbar. */
    public static boolean chooses(AutoClearConfig.Weapon setting, boolean hyperion, boolean sceptre) {
        return setting == AutoClearConfig.Weapon.BOTH && hyperion && sceptre;
    }

    /**
     * A bat's price in ticks: a swap tick when the Sceptre is not in hand, then its launch and flight
     * ({@code flightTicks}, launch included) - or, for a bat trusted to kill alone while other mobs are left, only what
     * of that the next mob's own work ({@code nextWorkTicks}) does not cover, never under the launch.
     */
    public static int batCost(int flightTicks, int launchTicks, boolean inHand, boolean trusted, boolean othersLeft,
                              int nextWorkTicks) {
        int fly = trusted && othersLeft ? Math.max(launchTicks, flightTicks - nextWorkTicks) : flightTicks;
        return fly + (inHand ? 0 : 1);
    }

    /**
     * Whether the bat goes instead of the Hyperion's move. {@code tripKillTicks}: the etherwarp trip plus the cast after
     * it; {@code hopTicks}: the hops ({@code Integer.MAX_VALUE} with none); {@code group}: mobs the move's block or blast
     * reaches, this one included. With {@code choosing} false (Clear Weapon Hyperion, a Sceptre in the hotbar) the old
     * rule stands: strictly cheaper than both.
     */
    public static boolean batWins(boolean choosing, int batCost, int tripKillTicks, int hopTicks, int group,
                                  boolean hopRefused) {
        int hyperion = Math.min(tripKillTicks, hopTicks);
        if (!choosing) {
            return batCost < hyperion;
        }
        if (group > 1) {
            return false;
        }
        return hopRefused ? batCost < hyperion : batCost <= hyperion - SWAP_MARGIN_TICKS;
    }
}
