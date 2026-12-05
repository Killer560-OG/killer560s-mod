package com.killer560.hub.runstats;

import com.killer560.hub.dungeonclass.DungeonClass;

import java.util.List;

/**
 * One party member's per-run numbers, as printed by {@link RunStatsFeature}'s end-of-run summary; read through
 * {@link RunStatsTracker#lastRun()} rather than re-parsing chat.
 * <ul>
 * <li>{@link #soloRooms} / {@link #stackedRooms} - room-clear attribution derived from the dungeon map
 *     (see {@link com.killer560.hub.livemap.RunStatsBridge}); a room finished with two people in it is "stacked" for both
 *     and shown as a range ({@code solo}-{@code solo+stacked}). {@code -1} means "not tracked".
 * <li>{@link #secrets} - the player's own count is exact (the Stats block); others are a lifetime-secret delta, shown only
 *     once the party adds up to the team total ({@link SecretRun}). {@code -1} means "unknown".
 * <li>{@link #deaths} - from the run's "{@code ☠}" chat lines, which are per player.
 * </ul>
 */
public record PlayerRunStats(String name, DungeonClass dungeonClass, int soloRooms, int stackedRooms, int secrets,
                             List<String> deaths) {

    public PlayerRunStats {
        deaths = deaths == null ? List.of() : List.copyOf(deaths);
    }

    public boolean hasRooms() { return soloRooms >= 0; }

    public boolean hasSecrets() { return secrets >= 0; }

    /** "{@code 4}" when nobody stacked with them, otherwise "{@code 4-7}" (certain - possible). */
    public String roomsLabel() {
        if (!hasRooms()) return "?";
        return stackedRooms <= 0 ? String.valueOf(soloRooms) : soloRooms + "-" + (soloRooms + stackedRooms);
    }
}
