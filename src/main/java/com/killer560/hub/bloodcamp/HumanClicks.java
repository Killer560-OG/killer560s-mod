package com.killer560.hub.bloodcamp;

import java.util.concurrent.ThreadLocalRandom;

/**
 * When the next between-hits click may go: a spam-clicker's pace, never a metronome. Each engagement rolls 7-10 clicks a
 * second; every gap is that interval with log-normal jitter (sigma 0.35), in whole ticks, at least 2, and about one gap in
 * twelve is a 3-6 tick pause. The registering hits count as clicks too.
 */
final class HumanClicks {

    private static final int MIN_GAP_TICKS = 2;

    private boolean engaged;
    private double intervalTicks;
    private long next = Long.MIN_VALUE;

    /** Nothing to click: the next engagement rolls a new pace. */
    void idle(long now) {
        if (engaged) {
            BloodCampFeature.LOGGER.debug("[BloodCamp] between-hits clicks: engagement ended tick={}", now);
        }
        engaged = false;
    }

    /** Whether a between-hits click may go on tick {@code now}. */
    boolean due(long now) {
        if (!engaged) {
            engaged = true;
            ThreadLocalRandom r = ThreadLocalRandom.current();
            intervalTicks = 20.0 / (7.0 + 3.0 * r.nextDouble());
            next = Math.max(next, now + gap());
            BloodCampFeature.LOGGER.info("[BloodCamp] between-hits clicks: engagement started, pace {} clicks/s, first at tick {} "
                    + "(now {})", String.format(java.util.Locale.ROOT, "%.1f", 20.0 / intervalTicks), next, now);
        }
        return now >= next;
    }

    /** A click (registering or not) went on {@code now}. */
    void clicked(long now) {
        next = now + gap();
    }

    /** Miss Percent's rolls in a row that came up a miss. */
    private int missStreak;

    void resetMisses() {
        missStreak = 0;
    }

    /**
     * Whether this kill gets an early miss at {@code percent} (1-100). Never a third miss in a row under 50, never a
     * fourth under 75 (a streak reads as a pattern); the roll is raised by the share those caps take away, so the
     * long-run rate is still the percent.
     */
    boolean rollMiss(int percent) {
        double p = percent / 100.0;
        int cap = percent >= 75 ? Integer.MAX_VALUE : percent >= 50 ? 3 : 2;
        if (missStreak >= cap) {
            missStreak = 0;
            return false;
        }
        // With a cap of n a roll of q comes out at q(1-q^n)/(1-q^(n+1)); this first-order inverse is within 5 points.
        double q = cap == Integer.MAX_VALUE ? p : Math.min(1.0, p * (1 - Math.pow(p, cap + 1)) / (1 - Math.pow(p, cap)));
        boolean miss = ThreadLocalRandom.current().nextDouble() < q;
        missStreak = miss ? missStreak + 1 : 0;
        return miss;
    }

    private int gap() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double base = intervalTicks <= 0 ? 2.5 : intervalTicks;
        double g = base * Math.exp(r.nextGaussian() * 0.35);
        if (r.nextDouble() < 0.08) {
            g += 3 + r.nextInt(4);
        }
        return Math.max(MIN_GAP_TICKS, (int) Math.round(g));
    }
}
