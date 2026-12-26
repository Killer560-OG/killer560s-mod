package com.killer560.hub.autosecret;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.RoomStatus;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The party loop - CHEAT BUILD ONLY, on whenever Dungeons Autopilot is. In a party this player's pilot state goes to the
 * other members over the party data channel ({@code partydata.PartyDataFeature}, key {@code dg.v1.loop}) and the state of
 * theirs comes back here; every decide then asks
 * {@link PartyLoopPlan} which tasks are another member's and leaves them out. Nothing here changes a setting.
 * <p>
 * Bounded: at most {@link #MAX_PEERS} members, each dropped {@link #STALE_MS} after its last state, all cleared when the
 * dungeon changes.
 */
public final class PartyLoop {

    static final long STALE_MS = 12_000L;
    static final int MAX_PEERS = 4;

    private record Peer(PartyLoopPlan.Member member, long atMs) {
    }

    private static final Map<String, Peer> PEERS = new LinkedHashMap<>();
    private static Map<String, String> owners = Map.of();
    private static List<PartyLoopPlan.Member> members = List.of();
    private static PartyLoopPlan.Distance distance = (c, t) -> -1;
    private static String selfName = "";
    /** What this player's pilot is on and plans next, kept by {@link Autopilot}. */
    private static String target = "";
    private static List<String> next = List.of();

    private PartyLoop() {
    }

    /** Dungeons Autopilot is on (cheat build only): nothing is sent or planned around without it. */
    public static boolean on() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && DungeonsAutopilot.isOn();
    }

    public static void reset() {
        PEERS.clear();
        owners = Map.of();
        members = List.of();
        target = "";
        next = List.of();
    }

    /** A party member's state, already checked by the protocol and from a verified teammate. Client thread. Kept with the
     *  Autopilot off too, so its first pick after a start knows what the others are on. */
    public static void offer(PartyLoopPlan.Member m) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || m == null) {
            return;
        }
        String key = m.name().toLowerCase(Locale.ROOT);
        if (PEERS.size() >= MAX_PEERS && !PEERS.containsKey(key)) {
            return;
        }
        PEERS.put(key, new Peer(m, System.currentTimeMillis()));
    }

    /** Set by Autopilot each time it begins a task; {@code planned} its tour after it. */
    static void setTask(String task, List<String> planned) {
        target = task == null ? "" : task;
        next = planned == null ? List.of() : planned.subList(0, Math.min(PartyLoopPlan.NEXT_MAX, planned.size()));
    }

    /** This player's own state, built from his own settings and his pilot. Null without a player. */
    public static PartyLoopPlan.Member self() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return null;
        }
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        Set<String> autos = new TreeSet<>();
        for (String p : PUZZLES) {
            if (Autopilot.autoFor(p)) {
                autos.add(p);
            }
        }
        String phase = DungeonsAutopilot.loopPhase();
        boolean running = !PartyLoopPlan.DONE.equals(phase);
        return new PartyLoopPlan.Member(client.player.getGameProfile().name(), phase, cfg.isBloodRushOn(),
                cfg.isDisableAfterBloodRush(), cfg.getMode().name(), cfg.isDoPuzzles(), autos,
                com.killer560.hub.autoroutes.AutoRoutesConfig.getInstance().isEnabled(),
                com.killer560.hub.autoclear.AutoClearFeature.isAvailable(), running ? target : "",
                running ? next : List.of(), RoomStatus.cellOf(client.player.getX(), client.player.getZ()));
    }

    private static final List<String> PUZZLES = List.of("quiz", "three weirdos", "water board", "teleport maze", "boulder",
            "tic tac toe", "ice fill", "ice path", "creeper beams", "higher blaze", "lower blaze");

    /** Once per decide: the members heard from (and him) and who owns each task. Off: nobody owns anything. */
    static void plan(DungeonLayout layout, List<RoomStatus.Room> rooms) {
        PartyLoopPlan.Member me = on() ? self() : null;
        if (me == null) {
            owners = Map.of();
            members = List.of();
            return;
        }
        long now = System.currentTimeMillis();
        PEERS.values().removeIf(p -> now - p.atMs() > STALE_MS);
        List<PartyLoopPlan.Member> all = new ArrayList<>();
        all.add(me);
        for (Peer p : PEERS.values()) {
            if (!p.member().name().equalsIgnoreCase(me.name())) {
                all.add(p.member());
            }
        }
        Map<String, int[]> cells = new HashMap<>();
        for (RoomStatus.Room r : rooms) {
            cells.put(Autopilot.keyOf(r), r.cells());
        }
        distance = (from, task) -> cellsBetween(from, task, cells);
        selfName = me.name();
        members = all;
        owners = PartyLoopPlan.owners(all, distance);
    }

    /** Fewest grid steps (rows plus columns) from {@code from} to the task's room or door cell, -1 unknown. */
    static int cellsBetween(int from, String task, Map<String, int[]> cells) {
        if (from < 0) {
            return -1;
        }
        int[] to;
        if ("DOOR".equals(PartyLoopPlan.kind(task))) {
            try {
                to = new int[]{Integer.parseInt(PartyLoopPlan.room(task))};
            } catch (NumberFormatException e) {
                return -1;
            }
        } else {
            to = cells.get(PartyLoopPlan.room(task));
        }
        if (to == null) {
            return -1;
        }
        int best = -1;
        for (int c : to) {
            int d = Math.abs(c % DungeonLayout.GRID - from % DungeonLayout.GRID)
                    + Math.abs(c / DungeonLayout.GRID - from / DungeonLayout.GRID);
            best = best < 0 ? d : Math.min(best, d);
        }
        return best;
    }

    /** {@code task} is another member's (by {@link #plan}). */
    static boolean takenByOther(String task) {
        return members.size() > 1 && PartyLoopPlan.ownedByOther(owners, selfName, task);
    }

    /** He is not rushing while another member is: the rush path is theirs. */
    static boolean leaveRush() {
        return members.size() > 1 && PartyLoopPlan.leaveRushToOthers(members, selfName);
    }

    /** A one-secret room another member is nearer to, while he has a bigger one. */
    static boolean leaveSmall(String room, int secretsLeft, boolean bigger) {
        return members.size() > 1 && PartyLoopPlan.leaveSmallRoom(members, selfName, "SECRET:" + room, secretsLeft, bigger,
                distance);
    }

    /** Members in the last plan, him included (1 = alone). */
    static int memberCount() {
        return members.size();
    }

    /** For the testkit: a member as if heard from the relay. */
    public static void testOffer(PartyLoopPlan.Member m) {
        offer(m);
    }
}
