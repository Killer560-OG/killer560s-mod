package com.killer560.hub.scorecalc;

/**
 * Pure Catacombs score formula, with no Minecraft state: room/skill/secret/bonus math (completed rooms get +1 blood, +1 boss room; total rooms
 * {@code floor(completed / (cleared% / 100) + 0.4)}, 36-room fallback; puzzle penalty {@code (puzzleCount - completed) * 10}; first-death spirit-pet
 * assumption {@code max(0, deaths * 2 - 1)}; bonus = crypts (max 5) + mimic 2 + prince 1 + bat 1 per player (max {@link #BAT_BONUS_CAP}) + Paul 10),
 * the "min secrets" formula {@code ceil(totalSecrets * req * (40 - bonus + deathPenalty) / 40)}, per-floor time limits with the percentage-over-limit speed
 * deduction, secret score from the tab-list percentage ({@code floor(pct / req / 100 * 40)}), and rank letters
 * (D &lt;100, C &lt;160, B &lt;230, A &lt;270, S &lt;300, S+) with the Entrance x0.7 scaling.
 * <p>
 * The values match the three reference mods rather than the wiki's skill section ("-14 per failed puzzle") and tier speed table.
 */
public final class ScoreCalculator {

    public static final java.util.regex.Pattern PRINCE_KILLED = java.util.regex.Pattern.compile("^A Prince falls\\. \\+1 Bonus Score$");
    public static final java.util.regex.Pattern BAT_KILLED = java.util.regex.Pattern.compile("^A Bat has been slain\\. \\+1 Bonus Score$");

    private ScoreCalculator() {
    }

    /** Everything the formula needs, as read from the tab list / sidebar / chat for the current run. */
    public record Inputs(
            String floor,
            double secretsPercent,
            int secretsFound,
            int crypts,
            int completedRooms,
            int clearedPercent,
            int deaths,
            int puzzleCount,
            int puzzlesCompleted,
            int puzzlesFailed,
            int secondsElapsed,
            boolean bloodDone,
            boolean inBoss,
            boolean mimicKilled,
            boolean princeKilled,
            int batBonus,
            boolean paul,
            boolean assumeSpiritPet) {

        /** The old shape, a bat as one yes/no (worth 1), kept for callers that still pass it that way. */
        public Inputs(String floor, double secretsPercent, int secretsFound, int crypts, int completedRooms,
                      int clearedPercent, int deaths, int puzzleCount, int puzzlesCompleted, int puzzlesFailed,
                      int secondsElapsed, boolean bloodDone, boolean inBoss, boolean mimicKilled, boolean princeKilled,
                      boolean batKilled, boolean paul, boolean assumeSpiritPet) {
            this(floor, secretsPercent, secretsFound, crypts, completedRooms, clearedPercent, deaths, puzzleCount,
                    puzzlesCompleted, puzzlesFailed, secondsElapsed, bloodDone, inBoss, mimicKilled, princeKilled,
                    batKilled ? 1 : 0, paul, assumeSpiritPet);
        }

        public boolean batKilled() { return batBonus > 0; }

        /** What Hypixel will send once it counts that many more, by the totals {@code now} gives and its own rounding: secrets to a tenth of a percent, cleared to a whole one. */
        Inputs ahead(Result now, int moreSecrets, int moreCrypts, int moreRooms) {
            int found = secretsFound + moreSecrets;
            int rooms = completedRooms + moreRooms;
            double percent = moreSecrets == 0 || now.totalSecrets() <= 0 ? secretsPercent
                    : Math.min(100.0, Math.round(1000.0 * found / now.totalSecrets()) / 10.0);
            int cleared = moreRooms == 0 ? clearedPercent
                    : (int) Math.min(100, Math.round(100.0 * rooms / (now.totalRooms() > 0 ? now.totalRooms() : 36)));
            return new Inputs(floor, percent, found, crypts + moreCrypts, rooms, cleared, deaths, puzzleCount, puzzlesCompleted, puzzlesFailed,
                    secondsElapsed, bloodDone, inBoss, mimicKilled, princeKilled, batBonus, paul, assumeSpiritPet);
        }
    }

    /**
     * The most the Murkbat bonus adds to one run: Hypixel's Rekindle says one per run, but in practice it is one per PLAYER who gets "A Bat has been slain. +1 Bonus Score",
     * up to 5 in all. If Hypixel makes it one per run like the Prince, set this to 1.
     */
    public static final int BAT_BONUS_CAP = 5;

    /** Result of one calculation. {@code secretsNeeded}/{@code secretsRemaining} are -1 when the total secret
     *  count isn't known yet, and {@code secretsNeeded} is {@link Integer#MAX_VALUE} when S+ can't be reached
     *  by secrets alone (e.g. too slow / too many deaths). */
    public record Result(int total, int skill, int explore, int roomScore, int secretScore, int speed, int bonus,
                         int totalRooms, int totalSecrets, int secretsNeeded, int secretsRemaining, String rank) {
    }

    /** Required secret percentage: E/F1 0.3, F2 0.4, F3 0.5, F4 0.6, F5 0.7, F6 0.85, F7 and every Master Mode floor 1.0. */
    public static double requiredSecretFraction(String floor) {
        if (floor == null) return 1.0;
        return switch (floor) {
            case "E", "F1" -> 0.3;
            case "F2" -> 0.4;
            case "F3" -> 0.5;
            case "F4" -> 0.6;
            case "F5" -> 0.7;
            case "F6" -> 0.85;
            default -> 1.0;
        };
    }

    /** Seconds before the speed score starts dropping. */
    public static int timeLimitSeconds(String floor) {
        if (floor == null) return 600;
        return switch (floor) {
            case "F4", "F6" -> 720;
            case "F7", "M7" -> 840;
            case "M1", "M2", "M3", "M4", "M5" -> 480;
            default -> 600; // E, F1-F3, F5, M6
        };
    }

    public static int floorNumber(String floor) {
        if (floor == null || floor.isEmpty()) return 0;
        char last = floor.charAt(floor.length() - 1);
        return Character.isDigit(last) ? last - '0' : 0;
    }

    /** Points lost for being {@code percentageOver}% past the limit: first 20% at 1 per 2%, next 20% at 1 per 3.5%, next 10% at 1 per 4%, next 10% at 1 per 5%, then 1 per 6%. */
    static float speedDeduction(float percentageOver) {
        float over = percentageOver;
        float deduction = 0f;
        float[][] tiers = {{20f, 2f}, {20f, 3.5f}, {10f, 4f}, {10f, 5f}};
        for (float[] tier : tiers) {
            if (over <= 0) return deduction;
            deduction += Math.min(over, tier[0]) / tier[1];
            over -= tier[0];
        }
        if (over > 0) {
            deduction += over / 6f;
        }
        return deduction;
    }

    public static int speedScore(String floor, int secondsElapsed) {
        int limit = timeLimitSeconds(floor);
        if (secondsElapsed <= limit) return 100;
        float over = (secondsElapsed - limit) * 100f / limit;
        return Math.max(0, (int) (100 - speedDeduction(over)));
    }

    public static String rank(int score) {
        if (score < 100) return "D";
        if (score < 160) return "C";
        if (score < 230) return "B";
        if (score < 270) return "A";
        return score < 300 ? "S" : "S+";
    }

    /** Bonus score for the run's first Prince kill. */
    public static final int PRINCE_BONUS = 1;

    public static Result calculate(Inputs in) {
        return calculate(in, 0);
    }

    /** {@code mapTotalSecrets}: the room database's total for a fully known floor (0 = unknown), used only until the
     *  tab list gives Hypixel's own. Only the total, needed and remaining secrets use it, never the score. */
    public static Result calculate(Inputs in, int mapTotalSecrets) {
        String floor = in.floor();
        int floorNum = floorNumber(floor);
        double req = requiredSecretFraction(floor);

        // Completed rooms plus blood (until its clear registers) and the boss room (until entered).
        int completed = in.completedRooms() + (in.bloodDone() ? 0 : 1) + (in.inBoss() ? 0 : 1);
        int totalRooms = (in.completedRooms() > 0 && in.clearedPercent() > 0)
                ? (int) Math.floor(in.completedRooms() / (in.clearedPercent() * 0.01) + 0.4)
                : 0;
        int roomsForMath = totalRooms != 0 ? totalRooms : 36;
        double clearFraction = (double) completed / roomsForMath;

        // totalSecrets: floor(100 / pct * found + 0.5).
        int totalSecrets = (in.secretsFound() > 0 && in.secretsPercent() > 0)
                ? (int) Math.floor(100.0 / in.secretsPercent() * in.secretsFound() + 0.5)
                : Math.max(0, mapTotalSecrets);

        // Secret score from the tab percentage directly, so it works before the count line loads.
        int secretScore = clamp((int) Math.floor(in.secretsPercent() / req / 100.0 * 40.0), 0, 40);
        int roomScore = clamp((int) Math.floor(clearFraction * 60.0), 0, 60);
        int skillRooms = clamp((int) Math.floor(clearFraction * 80.0), 0, 80);

        int puzzlePenalty = Math.max(0, in.puzzleCount() - in.puzzlesCompleted()) * 10;
        int deathPenalty = Math.max(0, in.deaths() * 2 - (in.assumeSpiritPet() ? 1 : 0));
        int skill = clamp(20 + skillRooms - puzzlePenalty - deathPenalty, 20, 100);
        int explore = roomScore + secretScore;
        int speed = speedScore(floor, in.secondsElapsed());

        int bonus = Math.min(5, Math.max(0, in.crypts()));
        if (in.mimicKilled() && floorNum >= 6) {
            bonus += 2;
        }
        if (in.princeKilled()) {
            bonus += PRINCE_BONUS;
        }
        // The Murkbat (Rekindle) bonus: one per player who got Hypixel's bat line, see BAT_BONUS_CAP.
        bonus += Math.max(0, Math.min(BAT_BONUS_CAP, in.batBonus()));
        if (in.paul()) {
            bonus += 10;
        }

        int total;
        if ("E".equals(floor)) {
            // Entrance scores are scaled to 70%.
            total = clamp((int) (skill * 0.7), 14, 70) + (int) (roomScore * 0.7) + (int) (secretScore * 0.7)
                    + (int) (speed * 0.7) + (int) Math.ceil(bonus * 0.7);
        } else {
            total = skill + explore + speed + bonus;
        }

        // Secrets for S+: assume every room + puzzle ends up done
        // (room 60, skill 100 - deaths - failed puzzles), keep the current speed and bonus.
        int secretsNeeded = -1;
        int secretsRemaining = -1;
        if (totalSecrets > 0 && !"E".equals(floor)) {
            secretsNeeded = secretsNeededFor(floor, totalSecrets, bonus, deathPenalty, in.puzzlesFailed(), speed);
            if (secretsNeeded != Integer.MAX_VALUE) {
                secretsRemaining = Math.max(0, secretsNeeded - in.secretsFound());
            }
        }

        return new Result(total, skill, explore, roomScore, secretScore, speed, bonus, totalRooms, totalSecrets,
                secretsNeeded, secretsRemaining, rank(total));
    }

    /** Secrets an S+ needs once every room and puzzle is done: room score 60, skill 100 less deaths and failed puzzles, speed and bonus as now;
     *  {@link Integer#MAX_VALUE} when secrets alone cannot get there. {@code deathPenalty} is the spirit-pet-adjusted one. */
    public static int secretsNeededFor(String floor, int totalSecrets, int bonus, int deathPenalty, int puzzlesFailed,
                                       int speed) {
        int failedPenalty = Math.max(0, puzzlesFailed) * 10;
        int requiredSecretScore = 40 - bonus + deathPenalty + failedPenalty + (100 - speed);
        if (requiredSecretScore > 40) return Integer.MAX_VALUE;
        return (int) Math.ceil(totalSecrets * requiredSecretFraction(floor) * Math.max(0, requiredSecretScore) / 40.0);
    }

    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }

    /** The tab list's name for a room database puzzle name: the two blaze rooms are one puzzle, "Higher Or Lower"; every other puzzle room is listed under its own name. */
    public static String tabPuzzleName(String roomName) {
        String lower = roomName.trim().toLowerCase(java.util.Locale.ROOT);
        return lower.equals("higher blaze") || lower.equals("lower blaze") ? "Higher Or Lower" : roomName;
    }
}
