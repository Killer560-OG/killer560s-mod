package com.killer560.hub.autosecret;

import com.killer560.hub.scorecalc.ScoreCalculator;

/**
 * Dungeon Autopilot's score model: pure, no Minecraft state. Turns {@link ScoreCalculator}'s formula into "what is one more of this worth".
 * Room: 140 / totalRooms. Puzzle: its room plus the 10 skill points. Secret: 40 over the required secrets, only up to what an S+ still needs plus {@link #SECRET_MARGIN};
 * past that Solo values it at nothing and Party a quarter (insurance against a death or failed puzzle). Crypt: a bonus point each, up to the 5 the bonus counts.
 */
public final class AutopilotScore {

    /** Secrets past the formula's bare minimum: the buffer against a secret the count has but Hypixel does not. Under one point on F7. */
    public static final int SECRET_MARGIN = 1;
    /** Skill points an unfinished puzzle costs (the puzzle penalty). */
    public static final double PUZZLE_POINTS = 10.0;
    /** Party: what a secret past the S+ need is still worth, as a share of a needed one. */
    public static final double PARTY_SPARE_SECRET_WEIGHT = 0.25;

    private AutopilotScore() {
    }

    /**
     * The run as far as the planner cares. {@code currentTotal} is the score calculator's total (it already counts the
     * blood and boss rooms in), -1 when it has none.
     */
    public record State(String floor, int totalRooms, int completedRooms, int totalSecrets, int secretsFound, int bonus,
                        int deathPenalty, int puzzlesFailed, int speed, int currentTotal, int crypts) {
    }

    /** Crypts the bonus still pays for (it counts five). */
    public static final int CRYPT_CAP = 5;

    /**
     * What a route with {@code cryptNodes} crypt nodes adds in crypt bonus: one a crypt, up to the five left. A crypt only pays by replacing secrets,
     * so once the S+ needs none it is spare work that overshoots 300.
     */
    public static double cryptGain(State s, int cryptNodes) {
        if (!sweep && s.totalSecrets() > 0 && s.currentTotal() >= 0 && usefulSecrets(s) <= 0) {
            return 0;
        }
        return Math.max(0, Math.min(cryptNodes, CRYPT_CAP - Math.max(0, s.crypts())));
    }

    /**
     * Points the S+ is still short of once every room and puzzle is done, with the secrets found, the bonus, the deaths
     * and the speed as they are now. Zero: nothing more is needed, so Auto Crypt plans no crypt.
     */
    public static double pointsShort(State s) {
        int required = 40 - s.bonus() + s.deathPenalty() + Math.max(0, s.puzzlesFailed()) * 10 + (100 - s.speed());
        double all = s.totalSecrets() * ScoreCalculator.requiredSecretFraction(s.floor());
        double have = all <= 0 ? 0 : Math.min(40.0, Math.floor(40.0 * s.secretsFound() / all));
        return Math.max(0, required - have);
    }

    /** Score for one more completed room. */
    public static double roomValue(State s) {
        return 140.0 / Math.max(1, s.totalRooms());
    }

    /** Score for one finished puzzle: its room and the penalty it lifts. */
    public static double puzzleValue(State s) {
        return roomValue(s) + PUZZLE_POINTS;
    }

    /** Score for one secret while secrets are still needed. */
    public static double secretValue(State s) {
        double required = Math.max(1.0, s.totalSecrets() * ScoreCalculator.requiredSecretFraction(s.floor()));
        return 40.0 / required;
    }

    /**
     * Solo's second phase: set while the score reads 300 or more, or when the plan ran dry short of 300. Every secret left then counts, whatever the S+ need says.
     */
    private static boolean sweep;

    public static void setSweep(boolean on) {
        sweep = on;
    }

    public static boolean sweeping() {
        return sweep;
    }

    /** Secrets still worth score: what an S+ needs (plus the margin) less what is found; every one left while sweeping. */
    public static int usefulSecrets(State s) {
        int left = Math.max(0, s.totalSecrets() - s.secretsFound());
        if (sweep) {
            return left;
        }
        if (s.totalSecrets() <= 0) {
            return left;
        }
        int needed = ScoreCalculator.secretsNeededFor(s.floor(), s.totalSecrets(), s.bonus(), s.deathPenalty(),
                s.puzzlesFailed(), s.speed());
        if (needed == Integer.MAX_VALUE) {
            // Secrets alone cannot reach S+ any more: every one still counts toward the best score left.
            return left;
        }
        return Math.min(left, Math.max(0, needed + SECRET_MARGIN - s.secretsFound()));
    }

    /** What finding {@code n} more secrets is worth to this mode. */
    public static double secretGain(State s, int n, boolean party) {
        if (n <= 0) {
            return 0.0;
        }
        int useful = usefulSecrets(s);
        double v = secretValue(s);
        double gain = Math.min(n, useful) * v;
        if (party) {
            gain += Math.max(0, n - useful) * v * PARTY_SPARE_SECRET_WEIGHT;
        }
        return gain;
    }

    /**
     * Solo: a running secret route can stop now (below 300 only; from 300 the Autopilot sweeps every secret left): the S+ needs none of its remaining secrets
     * (margin included) and none of its crypt nodes left still pays.
     */
    public static boolean routeDoneAtNeed(State s, boolean party, int cryptNodesLeft) {
        return !party && s.currentTotal() >= 0 && s.currentTotal() < 300 && s.totalSecrets() > 0 && usefulSecrets(s) <= 0
                && cryptGain(s, cryptNodesLeft) <= 0;
    }

    /** The calculator already reads 300 (S+). */
    public static boolean reached300(State s) {
        return s.currentTotal() >= 300;
    }
}
