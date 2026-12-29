package com.killer560.hub.roomtimes;

import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Room Times: in a real run, how long you are in each room until the map shows it cleared and until its secrets are all found, summed
 * over your visits. A time is kept ({@link RoomRecords}) only when it is surely yours: the run was watched from its first seconds and
 * no teammate worked in the room. Blood, Fairy and the Entrance are never timed.
 */
public final class RoomTimesFeature {

    private static final String NAME = "Room Times";
    private static final Set<String> NOT_TIMED = Set.of("BLOOD", "FAIRY", "ENTRANCE");
    /** The run's clock when first seen may be this high; above it the player joined, came back or switched this on later. */
    private static final int FIRST_SECONDS = 20;
    /** Teammates are looked for twice a second; seen in a room this often they worked there, running through does not reach it. */
    private static final int LOOK_TICKS = 10, SHARED_LOOKS = 4;
    /** The check mark of a room cleared on the way out may come this long after leaving. */
    private static final long AFTER_LEAVING_MS = 3000L;
    /** A full secret count must stay full this long: one counted on the click can be taken back. */
    private static final long FULL_MS = 1000L;
    private static final long MIN_MS = 1000L, MAX_MS = 600_000L;
    /** A clear or a set of secrets that cannot be timed: done before he came or while he was away. */
    private static final long NOT_HIS = -1L;

    private static final class Room {
        final String name;
        /** One of its map cells. */
        final int cell;
        final int total;
        /** Time inside before the visit that began at {@code since} (0 while he is out, {@code left} says since when). */
        long spent, since, left;
        boolean seenOpen;
        int mates;
        /** The secret count last seen, -1 before the first; when it was full first, by the room's own time and by the clock. */
        int found = -1;
        long full, fullAt;
        /** How long each took: 0 not done yet, or {@link #NOT_HIS}. */
        long clear, secrets;
        /** The best times before this one. */
        long bestClear, bestSecrets;

        Room(RoomEntry e, int cell) {
            this.name = e.name;
            this.cell = cell;
            this.total = e.secrets;
        }

        long time(long now) { return since == 0L ? spent : spent + now - since; }
    }

    private static Object level;
    private static int firstSeconds;
    private static final Map<String, Room> ROOMS = new HashMap<>();
    /** The room he is in and those he left a moment ago. */
    private static final List<Room> RECENT = new ArrayList<>();
    private static RoomEntry entry;
    private static Room here;
    /** Per map cell: looks that saw a teammate, and whether he stood there before the map knew the room. */
    private static final int[] MATES = new int[DungeonLayout.GRID * DungeonLayout.GRID];
    private static final boolean[] UNKNOWN = new boolean[MATES.length];
    private static int look;
    private static List<String> lines = List.of();
    private static long shownTenth;

    private RoomTimesFeature() {
    }

    public static void register() {
        LiveMapFeature.addScanConsumer("RoomTimes", () -> RoomTimesConfig.getInstance().isEnabled());
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("RoomTimes", RoomTimesFeature::tick));
    }

    /** The HUD's lines for the room he is in; empty when it is not timed. */
    static List<String> lines() {
        return lines;
    }

    private static void tick(Minecraft client) {
        boolean on = RoomTimesConfig.getInstance().isEnabled();
        if (!on || client.level != level) {
            // A rejoined run starts over as well: what the others did meanwhile was not seen.
            if (level != null) reset();
            if (!on) return;
            level = client.level;
        }
        if (client.player == null) return;
        long now = System.currentTimeMillis();
        boolean active = DungeonState.isInDungeon() && !DungeonState.simActive() && !LiveMapFeature.isInBoss() && !PartyTracker.selfDead(client);
        if (firstSeconds == 0 && DungeonRun.underway() && !DungeonRun.holding()) firstSeconds = DungeonRun.elapsedSeconds();
        int cell = active ? LiveMapFeature.currentRoomIndex() : -1;
        RoomEntry in = LiveMapFeature.roomEntryAt(cell);
        if (cell >= 0 && in == null) UNKNOWN[cell] = true;
        if (in != entry) {
            entry = in;
            move(in, cell, now);
        }
        if (active && ++look >= LOOK_TICKS) {
            look = 0;
            String self = client.player.getGameProfile().name();
            RoomStatus.forEachInRoom((name, tile) -> {
                if (!name.equals(self)) MATES[tile]++;
            });
            RECENT.forEach(RoomTimesFeature::countMates);
        }
        for (int i = RECENT.size() - 1; i >= 0; i--) {
            Room r = RECENT.get(i);
            if (r != here && now - r.left > AFTER_LEAVING_MS) RECENT.remove(i);
            else check(r, now);
        }
        if (here != null && here.time(now) / 100L != shownTenth) {
            shownTenth = here.time(now) / 100L;
            lines = linesOf(here, now);
        }
    }

    private static void reset() {
        level = null;
        firstSeconds = 0;
        ROOMS.clear();
        RECENT.clear();
        entry = null;
        here = null;
        Arrays.fill(MATES, 0);
        Arrays.fill(UNKNOWN, false);
        lines = List.of();
    }

    /** He went from {@link #here} into the room {@code in} (null: into none). */
    private static void move(RoomEntry in, int cell, long now) {
        if (here != null) {
            here.spent = here.time(now);
            here.since = 0L;
            here.left = now;
            here = null;
            lines = List.of();
        }
        if (in == null || in.name == null || in.type == null || NOT_TIMED.contains(in.type.toUpperCase(Locale.ROOT))) return;
        Room r = ROOMS.get(in.name);
        if (r == null) {
            ROOMS.put(in.name, r = new Room(in, cell));
            for (int c : LiveMapFeature.roomCellIndices(cell)) {
                if (UNKNOWN[c]) r.clear = r.secrets = NOT_HIS;
            }
            if (LiveMapFeature.foundSecretsForRoom(r.name) > 0) r.secrets = NOT_HIS;
        }
        if (r.clear == 0L && RoomStatus.isRoomDone(cell)) r.clear = NOT_HIS;
        countMates(r);
        r.since = now;
        shownTenth = -1L;
        here = r;
        if (!RECENT.contains(r)) RECENT.add(r);
    }

    private static void countMates(Room r) {
        r.mates = 0;
        for (int c : LiveMapFeature.roomCellIndices(r.cell)) r.mates += MATES[c];
    }

    private static void check(Room r, long now) {
        long time = r.time(now);
        if (r.clear == 0L) {
            if (RoomStatus.isRoomOpen(r.cell)) r.seenOpen = true;
            else if (RoomStatus.isRoomDone(r.cell)) r.clear = r.seenOpen ? done(r, false, time) : NOT_HIS;
        }
        if (r.secrets != 0L || r.total <= 0) return;
        int found = LiveMapFeature.foundSecretsForRoom(r.name);
        // Several at once, or one already there when the room's count is first read, are a teammate's if one was ever seen in here.
        int more = found - Math.max(0, r.found);
        if (r.mates > 0 && (more > 1 || more > 0 && r.found < 0 && time > FULL_MS)) {
            r.secrets = NOT_HIS;
            return;
        }
        r.found = found;
        if (found < r.total) {
            r.full = 0L;
        } else if (r.full == 0L) {
            r.full = time;
            r.fullAt = now;
        } else if (now - r.fullAt >= FULL_MS) {
            r.secrets = done(r, true, r.full);
        }
    }

    /** A clear or a set of secrets is done after {@code ms}: kept and said when it counts. */
    private static long done(Room r, boolean secrets, long ms) {
        if (ms < MIN_MS || ms > MAX_MS) return NOT_HIS;
        String floor = DungeonState.getFloor();
        if (floor == null || notKept(r) != null) return ms;
        long best = RoomRecords.of(floor, r.name, secrets).best();
        RoomRecords.add(floor, r.name, secrets, ms);
        RoomTimesConfig cfg = RoomTimesConfig.getInstance();
        boolean beaten = ms / 100L < best / 100L;
        if (cfg.isEveryRoom() || beaten && cfg.isNewBest()) {
            ModChat.send(NAME, ModChat.value(r.name), ModChat.text(secrets ? " secrets done in " : " cleared in "), ModChat.value(time(ms)),
                    beaten ? ModChat.good(", new best (was " + time(best) + ")") : ModChat.dim(best > 0L ? " (best " + time(best) + ")" : ", first time"));
        }
        return ms;
    }

    /** Why this room's times are only shown, or null when they are kept. */
    private static String notKept(Room r) {
        return r.mates >= SHARED_LOOKS ? "shared"
                : firstSeconds < 1 || firstSeconds > FIRST_SECONDS || Boolean.TRUE.equals(DungeonState.alphaBySidebar()) ? "not kept" : null;
    }

    private static List<String> linesOf(Room r, long now) {
        String floor = DungeonState.getFloor();
        if (floor != null) {
            if (r.clear == 0L) r.bestClear = RoomRecords.of(floor, r.name, false).best();
            if (r.secrets == 0L) r.bestSecrets = RoomRecords.of(floor, r.name, true).best();
        }
        String why = notKept(r);
        List<String> out = new ArrayList<>(3);
        out.add(why == null ? r.name : r.name + " §7(" + why + ")");
        if (r.clear != NOT_HIS) out.add(line("Clear: ", r.clear, r.time(now), r.bestClear));
        if (r.secrets != NOT_HIS && r.total > 0) out.add(line("Secrets: ", r.secrets, r.time(now), r.bestSecrets));
        return out.size() == 1 ? List.of() : out;
    }

    private static String line(String label, long done, long running, long best) {
        return (done > 0L ? "§a" : "§f") + label + time(done > 0L ? done : running) + (best > 0L ? " §7(best " + time(best) + ")" : "");
    }

    /** "9.8s", "1m 04.2s". */
    static String time(long ms) {
        long s = ms / 1000L;
        String rest = s % 60L + "." + ms / 100L % 10L + "s";
        return s < 60L ? rest : s / 60L + "m " + (s % 60L < 10L ? "0" : "") + rest;
    }
}
