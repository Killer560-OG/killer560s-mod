package com.killer560.hub.luck;

import java.util.Locale;

/**
 * The numbers behind How Lucky Are You. Pure functions, no Minecraft.
 *
 * <p>Expected drops = the sum of each attempt's chance. Luck is the mid-P value {@code P(X < got) + P(X = got) / 2} of the
 * count over its attempts (binomial, Poisson when the attempts are unknown): 50% is average, 90% means luckier than 90 of
 * 100 players.
 */
public final class LuckMath {

    private LuckMath() {
    }

    /** {@code chance} of drop {@code d} at {@code magicFind}%. Mob and slayer drops scale by (1 + MF/100) whatever their size; other activities keep the table's flag. Capped at 1 (one drop per kill). */
    public static double withMagicFind(DropTable.Drop d, double chance, double magicFind) {
        if (magicFind <= 0 || Double.isNaN(chance) || !magicFindApplies(d)) {
            return chance;
        }
        return Math.min(1.0, chance * (1.0 + magicFind / 100.0));
    }

    /** Whether Magic Find raises this drop. */
    public static boolean magicFindApplies(DropTable.Drop d) {
        return d.mf() || d.activity().startsWith("mob:") || d.activity().startsWith("slayer:");
    }

    /**
     * What raised the odds of one attempt.
     *
     * @param magicFind     Magic Find %
     * @param looting       Looting level of the weapon held at the kill (mob drops only)
     * @param slayerLevel   his slayer level for the boss killed, -1 when not known (every drop counted as unlocked)
     * @param meterItem     the RNG Meter's selected drop for this activity, or null
     * @param meterProgress that meter's fill, 0..1 (1 = full: the drop is guaranteed)
     */
    public record Bonus(int magicFind, int looting, int slayerLevel, String meterItem, double meterProgress) {
        public static Bonus mf(int magicFind) {
            return new Bonus(magicFind, 0, -1, null, 0);
        }
    }

    /** Whether a drop can drop at all: a slayer drop above his slayer level cannot. */
    public static boolean unlocked(DropTable.Drop d, Bonus b) {
        return b.slayerLevel() < 0 || d.req() <= b.slayerLevel();
    }

    /** A drop's chance for one attempt with {@code b}: Magic Find, then the RNG Meter (the selected drop's rate goes 1x to 3x as it fills, 100% when full; a slayer Separate-pool drop only when full). Capped at 1. */
    public static double adjusted(DropTable.Drop d, Bonus b) {
        double c = d.chance();
        if (Double.isNaN(c)) {
            return c;
        }
        c = withMagicFind(d, c, b.magicFind());
        if (b.meterItem() != null && DropTable.normalize(b.meterItem()).equals(DropTable.normalize(d.name()))) {
            c = b.meterProgress() >= 1.0 ? 1.0 : c * (1.0 + 2.0 * Math.max(0, b.meterProgress()));
        }
        return Math.min(1.0, c);
    }

    /**
     * Where {@code got} sits: its mid-P percentile (0..1), and the variance that percentile has for a player who is exactly
     * average, {@code (1 - sum P(X = k)^3) / 12}: 0 for a drop nobody could have yet, 1/12 for one with many expected.
     */
    record Spread(double percentile, double variance) {
    }

    /** Exact binomial of {@code attempts} (an 80% a chest item makes Poisson twice too wide), Poisson when the attempts do not fit, a normal curve above 2,000. */
    static Spread spread(long got, double expected, long attempts) {
        if (expected <= 0) {
            return new Spread(0.5, 0);
        }
        boolean binomial = attempts >= got && attempts > expected;
        double p = binomial ? expected / attempts : 0;
        double sd = Math.sqrt(expected * (1 - p));
        if (got > 2_000 || expected > 2_000) {
            return new Spread(normalCdf((got - expected) / sd), 1 / 12.0);
        }
        double log = binomial ? attempts * Math.log1p(-p) : -expected;
        double below = 0;
        double cubes = 0;
        long last = Math.max(got, (long) (expected + 10 * sd + 10));
        for (long k = 0; k <= last && (!binomial || k <= attempts); k++) {
            if (k > 0) {
                log += binomial ? Math.log((attempts - k + 1.0) / k * (p / (1 - p))) : Math.log(expected / k);
            }
            double pmf = Math.exp(log);
            below += k < got ? pmf : k == got ? pmf / 2 : 0;
            cubes += pmf * pmf * pmf;
        }
        return new Spread(Math.max(0, Math.min(1, below)), Math.max(0, (1 - cubes) / 12));
    }

    /** The luck percentile (0..1) of {@code got} when {@code expected} were due; 0.5 when nothing was expected. */
    public static double percentile(long got, double expected) {
        return spread(got, expected, 0).percentile();
    }

    /**
     * One percentile for many drops: how far their percentiles together lean from 50%, against how far chance alone moves
     * that sum. A plain average of them sits near 50% for everyone (60 average drops: 46-54% two times in three).
     */
    static double overall(java.util.List<Spread> spreads) {
        if (spreads.size() == 1) {
            return spreads.get(0).percentile();
        }
        double lean = 0;
        double variance = 0;
        for (Spread s : spreads) {
            lean += s.percentile() - 0.5;
            variance += s.variance();
        }
        return variance <= 0 ? 0.5 : normalCdf(lean / Math.sqrt(variance));
    }

    static double normalCdf(double z) {
        // Abramowitz-Stegun 7.1.26 on erf: |error| < 1.5e-7, plenty for a percentage shown to one decimal.
        double x = Math.abs(z) / Math.sqrt(2);
        double t = 1 / (1 + 0.3275911 * x);
        double erf = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t
                * Math.exp(-x * x);
        return z >= 0 ? 0.5 * (1 + erf) : 0.5 * (1 - erf);
    }

    /** Chance of at least one drop in {@code attempts} tries at {@code chance} each. */
    public static double atLeastOne(double chance, long attempts) {
        if (chance <= 0 || attempts <= 0) {
            return 0;
        }
        return chance >= 1 ? 1 : 1 - Math.exp(attempts * Math.log1p(-chance));
    }

    /** Attempts needed for a {@code target} (0..1) chance of at least one drop; -1 when it never gets there. */
    public static long attemptsFor(double chance, double target) {
        if (chance <= 0 || target <= 0 || target >= 1) {
            return -1;
        }
        return chance >= 1 ? 1 : (long) Math.ceil(Math.log1p(-target) / Math.log1p(-chance));
    }

    /** "1/7,348" for a chance, or "-" for none. */
    public static String oneIn(double chance) {
        if (Double.isNaN(chance) || chance <= 0) {
            return "-";
        }
        double n = 1 / chance;
        return n < 10 ? String.format(Locale.US, "1/%.1f", n) : String.format(Locale.US, "1/%,d", Math.round(n));
    }

    /** "luckier than 83% of players" / "unluckier than 70%" / "right on the odds". */
    public static String describe(double percentile) {
        int p = (int) Math.round(percentile * 100);
        if (p >= 45 && p <= 55) {
            return "right on the odds";
        }
        return p > 50 ? "luckier than " + p + "% of players" : "unluckier than " + (100 - p) + "% of players";
    }

    /** "+42%" / "-18%": got against expected as a ratio; "-" when nothing was expected. */
    public static String ratio(long got, double expected) {
        if (expected <= 0) {
            return "-";
        }
        long pct = Math.round((got / expected - 1) * 100);
        return (pct >= 0 ? "+" : "") + pct + "%";
    }

    public static String expected(double e) {
        if (e <= 0) {
            return "0";
        }
        if (e < 0.01) {
            return String.format(Locale.US, "%.4f", e);
        }
        return e < 100 ? String.format(Locale.US, "%.2f", e) : String.format(Locale.US, "%,.0f", e);
    }
}
