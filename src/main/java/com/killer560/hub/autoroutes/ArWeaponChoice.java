package com.killer560.hub.autoroutes;

/**
 * Crypt / Bat Weapon "Both" (killer560, 2026-12-01: "sometimes it may be better to use a hype because that instantly
 * kills the mob ... sometimes it's going to slightly miss a mob out of hype range ... or it's really low on mana so it's
 * better to use a spirit sceptre"): which of the Hyperion and the Spirit Sceptre a crypt or bat node uses, worked out once
 * when the node starts from what is in the hotbar and the mobs it can see. Pure arithmetic, no game types, so the cases
 * are plain unit calls. The Auto Clear counterpart is {@code autoclear.WeaponChoice}.
 * <ol>
 *   <li>Only one of the two in the hotbar: that one.</li>
 *   <li>Mana under the Wither Impact's cost plus a margin (a share of his maximum, as Auto Clear's low-mana rule): the
 *       sceptre, whose bats cost less.</li>
 *   <li>No mob seen yet: the Hyperion, straight down, as the node always did.</li>
 *   <li>Some mob outside the Hyperion's blast from where he stands: the sceptre when its bat reaches one of those,
 *       because the blast would catch only part of the group the bats get; the Hyperion when no bat reaches either.</li>
 *   <li>Every mob inside the blast: the cheaper in ticks, a swap tick when the item is not in hand, the Hyperion's cast
 *       at once against the sceptre's launch and the slowest bat's flight. The Hyperion wins every tie.</li>
 * </ol>
 */
public final class ArWeaponChoice {

    /** Wither Impact's mana as a share of his maximum (an estimate from Auto Clear's 25% low-mana figure). */
    public static final double HYPE_MANA_SHARE = 0.25;
    /** Extra share kept above the cost, so a cast is not started with the bar a hair short. */
    public static final double MANA_MARGIN_SHARE = 0.05;

    /** The choice and the line {@code ModChat.log} writes for it. */
    public record Pick(AutoRoutesConfig.CryptWeapon weapon, String why) {
    }

    private ArWeaponChoice() {
    }

    /**
     * @param hypeInHand      the Hyperion is the selected slot (no swap tick)
     * @param sceptreInHand   the sceptre is the selected slot
     * @param hypeHits        per mob, whether a blast straight down at his feet reaches it
     * @param sceptreReaches  per mob, whether a bat flown at it reaches it
     * @param batTicks        per mob, the bat's launch plus flight in ticks
     * @param mana            current mana, -1 when no figure has been seen
     * @param manaMax         maximum mana, -1 when none
     */
    public static Pick pick(boolean hypeHeld, boolean sceptreHeld, boolean hypeInHand, boolean sceptreInHand,
                            boolean[] hypeHits, boolean[] sceptreReaches, int[] batTicks, long mana, long manaMax) {
        if (hypeHeld != sceptreHeld) {
            return new Pick(hypeHeld ? AutoRoutesConfig.CryptWeapon.HYPERION : AutoRoutesConfig.CryptWeapon.SPIRIT_SCEPTRE,
                    "only the " + (hypeHeld ? "Hyperion" : "Spirit Sceptre") + " is in the hotbar");
        }
        if (!hypeHeld) {
            return new Pick(AutoRoutesConfig.CryptWeapon.HYPERION, "neither is in the hotbar");
        }
        if (mana >= 0 && manaMax > 0 && mana < manaMax * (HYPE_MANA_SHARE + MANA_MARGIN_SHARE)) {
            return new Pick(AutoRoutesConfig.CryptWeapon.SPIRIT_SCEPTRE, "mana " + mana + "/" + manaMax
                    + " is under the Hyperion's cost, the sceptre costs less");
        }
        int n = hypeHits.length;
        if (n == 0) {
            return new Pick(AutoRoutesConfig.CryptWeapon.HYPERION, "no mob seen yet");
        }
        boolean allHit = true;
        boolean batReachesOut = false;
        int flight = 0;
        for (int i = 0; i < n; i++) {
            allHit &= hypeHits[i];
            batReachesOut |= !hypeHits[i] && sceptreReaches[i];
            flight = Math.max(flight, batTicks[i]);
        }
        if (!allHit) {
            return batReachesOut
                    ? new Pick(AutoRoutesConfig.CryptWeapon.SPIRIT_SCEPTRE, "a mob is outside the Hyperion's blast and a bat reaches it")
                    : new Pick(AutoRoutesConfig.CryptWeapon.HYPERION, "a mob is outside the blast but no bat reaches it either");
        }
        int hype = 1 + (hypeInHand ? 0 : 1);
        int sceptre = flight + (sceptreInHand ? 0 : 1);
        return sceptre < hype
                ? new Pick(AutoRoutesConfig.CryptWeapon.SPIRIT_SCEPTRE, "every mob is in the blast, the bat is cheaper (" + sceptre + " vs " + hype + " ticks)")
                : new Pick(AutoRoutesConfig.CryptWeapon.HYPERION, "every mob is in the blast, it kills at once (" + hype + " vs " + sceptre + " ticks)");
    }
}
