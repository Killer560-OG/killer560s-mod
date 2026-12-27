package com.killer560.hub.bosssim;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.roomsim.SimClasses;
import com.killer560.hub.roomsim.SimMenuPrefs;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;

import static com.killer560.hub.dungeonclass.DungeonClass.ARCHER;
import static com.killer560.hub.dungeonclass.DungeonClass.BERSERKER;
import static com.killer560.hub.dungeonclass.DungeonClass.HEALER;
import static com.killer560.hub.dungeonclass.DungeonClass.MAGE;
import static com.killer560.hub.dungeonclass.DungeonClass.TANK;

/**
 * Sim Settings "Only My Class's Terminals": in P3 only the entries a real player's class does wait for him; teammates of
 * the other classes do the rest. The pace is from real P3 sections (first about 3 s in, the whole team done in 13-15 s),
 * and once his part is done the rest land at once. A class with no entry in a section never hurries it.
 */
final class SimClassTerms {

    private static final int FIRST = 60, STEP = 30;

    private static int section, start, done;

    private SimClassTerms() {
    }

    /** Who does each entry, keyed as the stations are; the first is the teammate named when neither is a player. */
    static List<DungeonClass> owners(BossStations.Station s) {
        return switch (s.section() + " " + s.label()) {
            case "1 SS", "2 T1", "3 T3", "4 T4" -> List.of(HEALER);
            case "1 T1", "1 T2", "2 high lever", "3 T1", "4 T1" -> List.of(TANK);
            case "1 T3", "1 T4", "2 T4", "2 low lever", "3 T4", "3 west lever", "3 east lever", "4 T2" -> List.of(ARCHER);
            case "1 east lever", "1 west lever", "2 T2", "2 Lights" -> List.of(MAGE);
            case "2 T3", "2 T5", "3 T2", "4 T3", "4 Target" -> List.of(BERSERKER);
            case "3 Arrows", "4 low lever", "4 high lever" -> List.of(HEALER, BERSERKER);
            default -> throw new IllegalStateException("no owner for S" + s.section() + " " + s.label());
        };
    }

    static void reset() {
        section = 0;
    }

    /** Server thread, every P3 tick; {@code now} is P3's tick and {@code sec} the section in progress. */
    static void tick(ServerLevel level, int sec, int now) {
        if (sec < 1 || sec > 4 || !SimMenuPrefs.cached().myClassTerms) {
            return;
        }
        if (sec != section) {
            section = sec;
            start = now;
            done = 0;
        }
        List<DungeonClass> players = new ArrayList<>();
        for (ServerPlayer p : level.getServer().getPlayerList().getPlayers()) {
            players.add(SimClasses.classOf(p));
        }
        List<BossStations.Station> others = new ArrayList<>();
        boolean any = false, waiting = false;
        for (BossStations.Station s : BossStations.all()) {
            if (s.section() != sec) {
                continue;
            }
            if (owners(s).stream().anyMatch(players::contains)) {
                any = true;
                waiting |= !BossStations.isDone(s);
            } else if (!BossStations.isDone(s) && BossTerminals.userOf(level.getServer(), s) == null) {
                others.add(s);
            }
        }
        boolean rush = any && !waiting;
        if (others.isEmpty() || !rush && now - start < FIRST + STEP * done) {
            return;
        }
        for (BossStations.Station s : rush ? others : others.subList(0, 1)) {
            done++;
            if (s.kind() == BossStations.Kind.DEVICE) {
                BossDevices.teammateDone(level, sec);
            }
            BossStations.complete(level, s, SimClasses.name(owners(s).get(0)));
        }
    }
}
