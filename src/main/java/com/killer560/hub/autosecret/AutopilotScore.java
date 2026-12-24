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
        /** This run on a floor with {@code n} secrets. */
        State withTotalSecrets(int n) {
            return new State(floor, totalRooms, completedRooms, n, secretsFound, bonus, deathPenalty, puzzlesFailed, speed,
                    currentTotal, crypts);
        }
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
        int required = 40 - s.bonus() + undone + s.deathPenalty() + Math.max(0, s.puzzlesFailed()) * 10 + (100 - s.speed());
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

    /** Points the plan gives up by leaving a trap room undone ({@link AutopilotPlanner#workPlan}); secrets make them up. */
    private static int undone;

    public static void setUndone(int points) {
        undone = points;
    }

    /** Points lost for good with {@code tiles} map tiles uncleared: Hypixel counts a room by its tiles, and both room scores round down. */
    public static int pointsLost(State s, int tiles) {
        int total = Math.clamp(s.totalRooms(), 1, MAP_TILES);
        double cleared = (double) Math.max(0, total - tiles) / total;
        return 140 - (int) Math.floor(80 * cleared + 1e-9) - (int) Math.floor(60 * cleared + 1e-9);
    }

    /** Tiles of the biggest dungeon map (6 x 6). */
    public static final int MAP_TILES = 36;

    /** Secrets still worth score: what an S+ needs (plus the margin) less what is found; every one left while sweeping. */
    public static int usefulSecrets(State s) {
        int left = Math.max(0, s.totalSecrets() - s.secretsFound());
        int needed = sweep || s.totalSecrets() <= 0 ? -1 : secretsFor(s, undone);
        // -1: secrets alone cannot reach S+ any more, so every one still counts toward the best score left.
        return needed < 0 ? left : needed;
    }

    /** Secrets still to find for an S+ with {@code lost} points given up, margin included; -1 when secrets cannot make it. */
    static int secretsFor(State s, int lost) {
        int needed = ScoreCalculator.secretsNeededFor(s.floor(), s.totalSecrets(), s.bonus() - lost, s.deathPenalty(),
                s.puzzlesFailed(), s.speed());
        return needed == Integer.MAX_VALUE ? -1 : Math.clamp(needed + SECRET_MARGIN - s.secretsFound(), 0,
                Math.max(0, s.totalSecrets() - s.secretsFound()));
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
