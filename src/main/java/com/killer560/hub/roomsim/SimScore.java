package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModChat;

import java.util.Locale;

/**
 * The score side of a sim clear: crypts, the prince, bats, secrets and rooms. What depends on Hypixel's own bookkeeping
 * (puzzle fails, the exact secret total) is taken from the generated map or reported unknown, never invented.
 */
public final class SimScore {

    /** Bonus scoring: one point per crypt capped at five, two for the mimic on Floor VI and above, ten for Paul's EZPZ (a switch). */
    private static final int MAX_CRYPT_BONUS = 5;
    private static final int MIMIC_BONUS = 2;
    private static final int PAUL_EZPZ_BONUS = 10;

    /** Whether Paul's EZPZ is on for this run. */
    private static boolean paulEzpz;

    // Bumped from the render thread (SimMimic's chest open) and the server thread (secrets, bats, crypts, the
    // mimic), so every mutator is synchronized: two ++ landing together lost one.
    private static int cryptsBlown;
    private static boolean mimicKilled;
    private static int batsKilled;
    private static int secretsFound;
    private static int secretsTotal;
    private static int roomsCleared;
    private static int roomsTotal;
    private static int deaths;

    /** The share of a floor's secrets needed for full marks (Floor VII's is 100%); the sim only builds M7 today. */
    private static final double SECRET_REQUIREMENT = 1.0;

    private SimScore() {
    }

    /** Clears everything, for a new run. */
    public static synchronized void reset(int mapSecretTotal, int mapRoomTotal) {
        cryptsBlown = 0;
        mimicKilled = false;
        batsKilled = 0;
        secretsFound = 0;
        FOUND_BY_ROOM.clear();
        COUNTED_ONCE.clear();
        deaths = 0;
        BY_PLAYER.clear();
        roomsCleared = 0;
        secretsTotal = mapSecretTotal;
        roomsTotal = mapRoomTotal;
        paulEzpz = false;
    }

    public static synchronized void cryptBlown() { cryptsBlown++; }

    /** The mimic - "prince" - killed. Worth two bonus points and nothing else. */
    public static synchronized void mimicKilled() { mimicKilled = true; }

    /** A bat killed; bats count as SECRETS, tracked separately. */
    public static synchronized void batKilled(net.minecraft.core.BlockPos at) {
        batsKilled++;
        // Counted for the ROOM as well, like every secret: the per-room "x/y Secrets" line reads that count.
        secretFound(at);
    }

    public static synchronized void secretFound() {
        secretsFound++;
        SimBreakerState.secretFound();
    }

    /** A secret found AT {@code at}: counted for the run and for the room standing there ({@link SimActionBar} sends that count; Auto Routes' await reads it). */
    public static synchronized void secretFound(net.minecraft.core.BlockPos at) {
        secretsFound++;
        // Every secret gives the Dungeonbreaker 2 charges back (SimBreakerState).
        SimBreakerState.secretFound();
        String room = roomAt(at);
        if (room != null) {
            FOUND_BY_ROOM.merge(room, 1, Integer::sum);
        }
        // Paired with SimSecrets' "Sim secret placed" lines, so a run's missing secrets can be named by position.
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info("Sim secret counted: {} in {} ({} in the room)",
                at == null ? "?" : at.toShortString(), room, room == null ? 0 : FOUND_BY_ROOM.getOrDefault(room, 0));
    }

    /**
     * {@code n} secrets of {@code room} counted at once, none of them placed - the trap room counted as done
     * ({@link SimLiveMobs#setTrapCleared}): the run's total and the room's own count, as if each had been found there.
     */
    public static synchronized void creditRoomSecrets(String room, int n) {
        if (room == null || n <= 0) return;
        secretsFound += n;
        FOUND_BY_ROOM.merge(room, n, Integer::sum);
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info("Sim secrets credited: {} in {} ({} in the room)",
                n, room, FOUND_BY_ROOM.getOrDefault(room, 0));
    }

    /** Secrets found so far in the named room this run. */
    public static int foundInRoom(String room) { return room == null ? 0 : FOUND_BY_ROOM.getOrDefault(room, 0); }

    /** The placed room covering a world position, by the same tile rounding {@code DungeonLayout.roomAtWorld} uses. */
    public static String roomAt(net.minecraft.core.BlockPos at) {
        if (at == null) return null;
        int grid = com.killer560.hub.livemap.DungeonLayout.GRID;
        int gx = Math.max(0, Math.min(grid - 1, (int) Math.round((at.getX()
                - com.killer560.hub.livemap.LiveMapFeature.START_X) / 32.0) * 2));
        int gz = Math.max(0, Math.min(grid - 1, (int) Math.round((at.getZ()
                - com.killer560.hub.livemap.LiveMapFeature.START_Z) / 32.0) * 2));
        return SimRoomIndex.nameAtCell(gz * grid + gx);
    }

    private static final java.util.Map<String, Integer> FOUND_BY_ROOM = new java.util.concurrent.ConcurrentHashMap<>();

    public static synchronized void roomCleared() { roomsCleared++; }

    /** Rooms counted by {@link #countRoomOnce} this floor. */
    private static final java.util.Set<String> COUNTED_ONCE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Counts {@code room} as a completed room once a floor (a solved puzzle, which no mob death or entry counted).
     * @return true when this call counted it
     */
    public static synchronized boolean countRoomOnce(String room) {
        if (room == null || !COUNTED_ONCE.add(room)) return false;
        roomsCleared++;
        return true;
    }

    public static synchronized void died() { deaths++; }

    /** Per player in the run (co-op): {secrets, deaths}. The score counts the party's totals. Cleared with the run. */
    private static final java.util.Map<java.util.UUID, int[]> BY_PLAYER = new java.util.concurrent.ConcurrentHashMap<>();

    /** A death of player {@code who}: the team's count and his own. */
    public static synchronized void died(java.util.UUID who) {
        deaths++;
        BY_PLAYER.computeIfAbsent(who, k -> new int[2])[1]++;
    }

    /** Credits a secret just counted to {@code who}. */
    public static void creditSecret(java.util.UUID who) {
        if (who != null) BY_PLAYER.computeIfAbsent(who, k -> new int[2])[0]++;
    }

    /** Credits a secret just counted at {@code at} to the nearest player within 8 blocks (a picked-up item's taker). */
    public static void creditNearest(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos at) {
        net.minecraft.world.entity.player.Player p = level.getNearestPlayer(at.getX() + 0.5, at.getY() + 0.5,
                at.getZ() + 0.5, 8, e -> !SimMiniboss.isPlaced(e));
        if (p != null) creditSecret(p.getUUID());
    }

    public static int secretsBy(java.util.UUID who) { int[] c = BY_PLAYER.get(who); return c == null ? 0 : c[0]; }

    public static int deathsBy(java.util.UUID who) { int[] c = BY_PLAYER.get(who); return c == null ? 0 : c[1]; }

    /** Explore: rooms completed and secrets found, as a percentage pair. */
    /** Secrets found so far this run - read by the sim's sidebar. */
    public static int secretsFound() { return secretsFound; }

    /** Secrets the generated map contains, or 0 before a map has been built. */
    public static int secretsTotal() { return secretsTotal; }

    /** The rest of the run's counters, for the HUDs that read Hypixel's tab list, which a singleplayer sim lacks; the numbers the score uses. */
    public static int roomsCleared() { return roomsCleared; }

    public static int roomsTotal() { return roomsTotal; }

    public static int deaths() { return deaths; }

    /** Secrets found as a percentage of the floor's total, or 0 before a map has been built. */
    public static double secretsPercent() { return secretsTotal <= 0 ? 0.0 : 100.0 * secretsFound / secretsTotal; }

    public static int exploreScore() {
        if (roomsTotal <= 0) return 0;
        // floor(60 x clearedRooms/totalRooms) + floor(40 x secretsFound / (secretRequirement x totalSecrets)), the secret half
        // capped at 40, floored separately.
        double roomPart = Math.min(1.0, (double) roomsCleared / roomsTotal);
        int roomScore = (int) Math.floor(60 * roomPart);
        int secretScore = 40;
        if (secretsTotal > 0) {
            double needed = SECRET_REQUIREMENT * secretsTotal;
            secretScore = (int) Math.floor(40 * Math.min(1.0, secretsFound / needed));
        }
        return roomScore + Math.min(40, secretScore);
    }

    /** Skill: 100 less the death penalty. Puzzle fails are not modeled - the sim does not fail puzzles yet. */
    public static int skillScore() { return Math.max(0, 100 - deaths * 2); }

    /** Bonus: one per crypt to a maximum of five, two for the mimic, ten for Paul. */
    public static int bonusScore() {
        int bonus = Math.min(cryptsBlown, MAX_CRYPT_BONUS);
        if (mimicKilled) {
            bonus += MIMIC_BONUS;
        }
        if (paulEzpz) {
            bonus += PAUL_EZPZ_BONUS;
        }
        return bonus;
    }

    /** Paul's EZPZ, which is worth ten and decides plenty of 300 runs on its own. */
    public static void setPaulEzpz(boolean on) { paulEzpz = on; }

    public static boolean isPaulEzpz() { return paulEzpz; }

    public static int cryptsBlown() { return cryptsBlown; }

    public static int batsKilled() { return batsKilled; }

    public static boolean isMimicKilled() { return mimicKilled; }

    /** What is still missing for the bonus, in words ("two more crypts and the mimic"). */
    public static String whatIsMissing() {
        StringBuilder sb = new StringBuilder();
        if (cryptsBlown < MAX_CRYPT_BONUS) {
            sb.append(MAX_CRYPT_BONUS - cryptsBlown).append(" more crypt(s)");
        }
        if (!mimicKilled) {
            sb.append(sb.isEmpty() ? "" : ", ").append("the mimic");
        }
        if (secretsTotal > 0 && secretsFound < secretsTotal) {
            sb.append(sb.isEmpty() ? "" : ", ").append(secretsTotal - secretsFound).append(" more secret(s)");
        }
        if (roomsTotal > 0 && roomsCleared < roomsTotal) {
            sb.append(sb.isEmpty() ? "" : ", ").append(roomsTotal - roomsCleared).append(" more room(s)");
        }
        return sb.isEmpty() ? "nothing - this is a 300 run" : sb.toString();
    }

    /** One line for chat or a HUD. */
    public static String summary() {
        return String.format(Locale.US,
                "skill %d  explore %d  bonus %d   crypts %d/%d  mimic %s  bats %d  secrets %d/%d",
                skillScore(), exploreScore(), bonusScore(), cryptsBlown, MAX_CRYPT_BONUS,
                mimicKilled ? "yes" : "no", batsKilled, secretsFound, secretsTotal);
    }

    public static void announce() {
        ModChat.send("Sim", ModChat.text(summary()));
        ModChat.send("Sim", ModChat.dim("missing: " + whatIsMissing()));
    }
}
