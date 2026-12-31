package com.killer560.hub.bosssim;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.roomsim.SimClasses;
import com.killer560.hub.roomsim.SimMenuPrefs;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.killer560.hub.dungeonclass.DungeonClass.ARCHER;
import static com.killer560.hub.dungeonclass.DungeonClass.BERSERKER;
import static com.killer560.hub.dungeonclass.DungeonClass.HEALER;
import static com.killer560.hub.dungeonclass.DungeonClass.MAGE;
import static com.killer560.hub.dungeonclass.DungeonClass.TANK;

/**
 * Sim Settings "Only My Class's Terminals": every P3 entry no real player's class does was done by a teammate before P3
 * began, so each section waits only for the players' own and nothing turns done in front of them. A teammate also
 * Superbooms gates 1-3, each by the class that does it in a real run, unless a player has that class.
 */
final class SimClassTerms {

    /** The entries teammates had done when this P3 began. */
    private static final Set<BossStations.Station> mates = new HashSet<>();

    /** Who booms gates 1-3, and how long into the section: the median of the owner's real runs (3, 6 and 8 s). */
    private static final DungeonClass[] BOOMER = {MAGE, TANK, ARCHER};
    private static final int[] BOOM_AT = {60, 120, 160};
    /** The players' classes as this P3 began; null with the setting off. */
    private static Set<DungeonClass> players;

    private SimClassTerms() {
    }

    /** Who does each entry, keyed as the stations are; the first is the teammate named in chat. */
    static List<DungeonClass> owners(BossStations.Station s, boolean ee3Heal) {
        return switch (s.section() + " " + s.label()) {
            case "1 SS", "3 T2", "4 T4" -> List.of(HEALER);
            case "2 T1" -> List.of(ee3Heal ? TANK : HEALER);
            case "2 high lever" -> List.of(ee3Heal ? HEALER : TANK);
            case "1 T1", "1 T2", "3 T1", "4 T1" -> List.of(TANK);
            case "1 T3", "1 T4", "2 T4", "2 low lever", "3 T4", "3 west lever", "3 east lever", "4 T2" -> List.of(ARCHER);
            case "1 east lever", "1 west lever", "2 T2", "2 Lights" -> List.of(MAGE);
            case "2 T3", "2 T5", "3 T3", "4 T3", "4 Target" -> List.of(BERSERKER);
            case "3 Arrows", "4 low lever", "4 high lever" -> List.of(HEALER, BERSERKER);
            default -> throw new IllegalStateException("no owner for S" + s.section() + " " + s.label());
        };
    }

    /** Server thread, as P3 begins: the entries already done, for the players' classes now (none with the setting off). */
    static Set<BossStations.Station> pick(ServerLevel level) {
        mates.clear();
        players = null;
        SimMenuPrefs prefs = SimMenuPrefs.cached();
        if (!prefs.myClassTerms) {
            return mates;
        }
        players = level.getServer().getPlayerList().getPlayers().stream().map(SimClasses::classOf)
                .collect(Collectors.toSet());
        for (BossStations.Station s : BossStations.all()) {
            boolean early = s.kind() == BossStations.Kind.DEVICE
                    && (s.section() == 3 && prefs.i3Done || s.section() == 4 && prefs.i4Done);
            if (early || owners(s, prefs.ee3Heal).stream().noneMatch(players::contains)) {
                mates.add(s);
            }
        }
        return mates;
    }

    /**
     * As a section opens: the teammate's Superboom of its gate is timed, and a section with nothing left gets one line (the
     * mod's section trackers go by the counts in chat).
     */
    static void sectionOpened(ServerLevel level, int sec) {
        if (players != null && sec <= BOOMER.length && !players.contains(BOOMER[sec - 1])) {
            BossFight.later(BOOM_AT[sec - 1], "teammate boom " + sec, () -> BossFight.teammateBoom(sec));
        }
        List<BossStations.Station> in = BossStations.all().stream().filter(s -> s.section() == sec).toList();
        if (mates.containsAll(in)) {
            BossStations.Station first = in.get(0);
            BossStations.announce(level, first,
                    SimClasses.name(owners(first, SimMenuPrefs.cached().ee3Heal).get(0)), BossStations.total(sec));
        }
    }
}
