package com.killer560.hub.roomsim;

/**
 * One attack cadence for every sim weapon, from Hypixel's own formulas.
 *
 * <p>Every weapon swings at 100 Attack Speed, fixed rather than modeled, so the rhythm is comparable across sessions.
 * The formulas are the Hypixel SkyBlock wiki's Attack Speed page, and the rounding differs by class:
 * <ul>
 *   <li><b>Melee:</b> invulnerability ticks = {@code round(10 / (1 + AS/100))}.</li>
 *   <li><b>Shortbow:</b> shot cooldown = {@code ceil(10 / (1 + AS/100))} (CEIL, not round).</li>
 *   <li><b>Spirit Shortbow:</b> {@code ceil(15 / (1 + AS/100))}.</li>
 * </ul>
 * Vanilla's own cooldown is not used: the sim's weapons are stand-ins whose base item was chosen for its look.
 */
public final class SimAttackSpeed {

    /** The Attack Speed every sim weapon assumes. Hypixel's normal cap is 100. */
    public static final int ATTACK_SPEED = 100;

    /** Ticks between melee swings: {@code round(10 / (1 + AS/100))}. Five at 100 Attack Speed. */
    public static final int BASE_ATTACK_INTERVAL_TICKS = melee(ATTACK_SPEED);

    /** Ticks between shortbow shots: {@code ceil(10 / (1 + AS/100))}. Five at 100 Attack Speed (4.00 shots a second, also vanilla's held right-click cap). */
    public static final int SHORTBOW_INTERVAL_TICKS = shortbow(ATTACK_SPEED);

    /**
     * Ticks between Terminator shots when LEFT-click spamming, from the wiki's Terminator "Fire Rate" table: 9 ticks
     * up to 11 Attack Speed, 7 up to 40, 5 up to 66, 4 from 67 (so 4 ticks, 5.00 shots a second, at 100). A left
     * click shoots faster than the 5-tick shortbow cooldown ({@link #SHORTBOW_INTERVAL_TICKS}), which is what a held
     * right-click is limited to (vanilla's 4.00 shots a second cap).
     */
    public static final int TERMINATOR_CLICK_INTERVAL_TICKS = terminatorClick(ATTACK_SPEED);

    /**
     * The Attack Speed the sim really uses: {@link #ATTACK_SPEED} (the normal cap), or the cap Thermodynamic Armor's
     * Newton's Demise raises it to (+50) when that armor is selected ({@link SimArmor}); the player is assumed to sit
     * at the cap.
     */
    public static int attackSpeed() {
        return ATTACK_SPEED + SimArmor.current().attackSpeedBonus();
    }

    /** {@link #BASE_ATTACK_INTERVAL_TICKS} at the live Attack Speed. */
    public static int meleeInterval() { return melee(attackSpeed()); }

    /** {@link #SHORTBOW_INTERVAL_TICKS} at the live Attack Speed. */
    public static int shortbowInterval() { return shortbow(attackSpeed()); }

    /** {@link #TERMINATOR_CLICK_INTERVAL_TICKS} at the live Attack Speed. */
    public static int terminatorClickInterval() { return terminatorClick(attackSpeed()); }

    private static int melee(int as) { return (int) Math.round(10.0 / (1.0 + as / 100.0)); }

    private static int shortbow(int as) { return (int) Math.ceil(10.0 / (1.0 + as / 100.0)); }

    private static int terminatorClick(int as) { return as <= 11 ? 9 : as <= 40 ? 7 : as <= 66 ? 5 : 4; }

    private SimAttackSpeed() {
    }
}
