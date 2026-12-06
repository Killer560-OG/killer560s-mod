package com.killer560.hub.bloodcamp;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Best Weapon (killer560, 2026-11-29: "for blood make sure it swaps to whatever weapon you would do the most damage
 * holding"): the hotbar slot whose item hits hardest, by its own lore stats and Hypixel's damage formula,
 * (5 + Damage) x (1 + Strength / 100) x (1 + Crit Damage / 100) (a crit every hit: blood mobs die to one).
 * The rest of his stats are the same whatever he holds, so they are left out. A bow counts only when it is a shortbow
 * (its click shoots; any other bow's click is a weak hit). A slot's score is worked out once per stack it holds.
 */
final class BloodWeapon {

    private static final ItemStack[] SEEN = new ItemStack[9];
    private static final double[] SCORE = new double[9];

    private BloodWeapon() {
    }

    /**
     * Items held for their ability, never to hit blood mobs with (killer560, 2026-12-04: "will not attack the things if I
     * am holding things like Ice Spray, Last Breath, Ragnarok Axe, a gyro"): Trigger Bot sends no attack while one is in
     * hand. By SkyBlock id ("STARRED_" stripped); any bow that is not a shortbow is held back too (its click is no melee hit).
     */
    private static final java.util.Set<String> UTILITY = java.util.Set.of("ICE_SPRAY_WAND", "LAST_BREATH", "RAGNAROCK_AXE",
            "GYROKINETIC_WAND", "BONZO_STAFF", "JERRY_STAFF", "FIRE_VEIL_WAND", "FIRE_FREEZE_STAFF");

    static boolean isUtility(ItemStack s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        String id = com.killer560.hub.cheatutils.CheatUtils.skyblockId(s);
        if (id != null && UTILITY.contains(id.startsWith("STARRED_") ? id.substring(8) : id)) {
            return true;
        }
        return (s.is(Items.BOW) || s.is(Items.CROSSBOW)) && !com.killer560.hub.util.AttackCooldown.isShortbow(s);
    }

    /** The hotbar slot to hold (the held one on a tie), or -1 when no slot holds a weapon. */
    static int bestSlot(Player player) {
        int held = player.getInventory().getSelectedSlot();
        int best = -1;
        double top = 0;
        for (int i = 0; i < 9; i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (s != SEEN[i]) {
                SEEN[i] = s;
                SCORE[i] = score(s);
            }
            if (SCORE[i] > top || SCORE[i] > 0 && SCORE[i] == top && i == held) {
                top = SCORE[i];
                best = i;
            }
        }
        return best;
    }

    static double score(ItemStack s) {
        if (s == null || s.isEmpty() || (s.is(Items.BOW) || s.is(Items.CROSSBOW)) && !com.killer560.hub.util.AttackCooldown.isShortbow(s)) {
            return 0;
        }
        double dmg = -1;
        double str = 0;
        double cd = 0;
        for (String line : com.killer560.hub.cheatutils.CheatUtils.lore(s)) {
            if (line.startsWith("Damage: ")) {
                dmg = stat(line, 8);
            } else if (line.startsWith("Strength: ")) {
                str = stat(line, 10);
            } else if (line.startsWith("Crit Damage: ")) {
                cd = stat(line, 13);
            }
        }
        return dmg <= 0 ? 0 : (5 + dmg) * (1 + Math.max(0, str) / 100) * (1 + Math.max(0, cd) / 100);
    }

    /** "+1,234.5" (then anything, e.g. "% (+20)") read from {@code from}; 0 when unreadable. */
    static double stat(String line, int from) {
        int i = from;
        boolean neg = false;
        if (i < line.length() && (line.charAt(i) == '+' || line.charAt(i) == '-')) {
            neg = line.charAt(i) == '-';
            i++;
        }
        double v = 0;
        double frac = 0;
        boolean any = false;
        for (; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch >= '0' && ch <= '9') {
                any = true;
                if (frac > 0) {
                    v += (ch - '0') * frac;
                    frac /= 10;
                } else {
                    v = v * 10 + (ch - '0');
                }
            } else if (ch == '.' && frac == 0) {
                frac = 0.1;
            } else if (ch != ',') {
                break;
            }
        }
        return !any ? 0 : neg ? -v : v;
    }

    static void reset() {
        java.util.Arrays.fill(SEEN, null);
    }

    /** Testkit: the score of every hotbar slot. */
    static double[] scores(Player player) {
        double[] out = new double[9];
        for (int i = 0; i < 9; i++) {
            out[i] = score(player.getInventory().getItem(i));
        }
        return out;
    }
}
