package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The sim floor's key rooms, as Hypixel's room in front of a wither or Blood door. Armed by a floor with mobs
 * ({@link SimMobFloor}) or a test ({@link #armForTest}); nothing happens for an unarmed room. Judged on the SERVER from
 * the server player's positions:
 * <ul>
 *   <li>a first entry by teleport (a jump over {@link #TELEPORT_BLOCKS} in one server tick) insta clears the room with
 *       its mobs standing, and its key is LOST;</li>
 *   <li>a first entry on foot changes nothing: the room clears when its last starred mob dies
 *       ({@code SimMobs.markClearedRooms}) and its key drops where that mob stood ({@link SimKeys#drop}).</li>
 * </ul>
 */
public final class SimKeyRoom {

    private static final Logger LOGGER = ModLog.get("killer560smod-sim");
    /** A move longer than this in one server tick is a teleport, not a step (sprint-jumping covers under 1). */
    static final double TELEPORT_BLOCKS = 2.5;
    /** Server ticks a teleport must stay in a room before it insta clears it; a hop through clears nothing. */
    static final int INSTA_STAY_TICKS = 3;
    /** Server ticks the player stands in the tile in front of a key room's door until Hypixel has made its mobs (it looks every 10 ticks); a door opened sooner loses the key. Each armed room draws 1 to this many. */
    static final int MADE_TICKS_MAX = 11;
    /** Server ticks the player stands next door until Hypixel's map shows a room. */
    static final int SEEN_TICKS = 8;
    /** The longest map delay: each armed room draws its own in SEEN_TICKS..SEEN_TICKS_MAX. */
    static final int SEEN_TICKS_MAX = 15;

    /** Server ticks from a wither door's click until Hypixel's map shows the room behind it (2 to 8, 11 at most; the blocks go 10 later). */
    static final int SHOWN_AFTER_CLICK_TICKS = 8;

    /** One armed room. */
    private static final class Armed {
        final String name;
        final boolean blood;
        /** The room's tiles as world boxes {minX, minZ, maxX, maxZ}, from the map at arming. */
        final List<int[]> boxes;
        volatile boolean entered;
        volatile String enteredBy;
        /** Ticks since a teleport landed in this room (0: none pending); it insta clears at {@link #INSTA_STAY_TICKS}. */
        int stay;
        volatile boolean lost;
        volatile boolean dropped;
        long dropAt = -1;
        /** The room before it on the path to Blood (its tile boxes) and the door between, or empty / -1 (a test room). */
        List<int[]> before = List.of();
        int doorIn = -1;
        /** Discovered (the map would show it): he stood in the room before it with the door between open or {@link #SHOWN_AFTER_CLICK_TICKS} into its opening. */
        volatile boolean discovered;
        /** Made: he has stood {@link #madeAfter} ticks in the tile in front of its door, so its mobs exist. */
        volatile boolean made;
        int madeAfter = java.util.concurrent.ThreadLocalRandom.current().nextInt(1, MADE_TICKS_MAX + 1);
        /** The tile of the room before it that {@link #doorIn} opens from, or null. */
        int[] front;
        int frontTicks;
        int beforeTicks;
        /** The door between read open last tick (null before the first tick). */
        Boolean doorWasOpen;
        /** This room's map delay, and the server ticks its mobs were made and its door was first clicked with a key (-1: not yet). */
        final int seenAfter = java.util.concurrent.ThreadLocalRandom.current().nextInt(SEEN_TICKS, SEEN_TICKS_MAX + 1);
        volatile long revealTick = -1;
        volatile long clickTick = -1;
        /** An insta room with no key: {@link #before} holds every room next door, standing in one for {@link #seenAfter} ticks shows it, and a first teleport in before that clears it with its mobs standing. */
        boolean keyless;

        Armed(String name, boolean blood, List<int[]> boxes) {
            this.name = name;
            this.blood = blood;
            this.boxes = boxes;
        }

        boolean insideBefore(double x, double z) {
            for (int[] b : before) {
                if (x >= b[0] && x < b[2] && z >= b[1] && z < b[3]) return true;
            }
            return false;
        }

        boolean inside(double x, double z) {
            for (int[] b : boxes) {
                if (x >= b[0] && x < b[2] && z >= b[1] && z < b[3]) return true;
            }
            return false;
        }
    }

    /** Tests: the sim's map is held back, as Hypixel's map item is read a few ticks into the run. */
    private static volatile boolean mapHeld;

    public static void holdMapForTest(boolean held) {
        mapHeld = held;
    }

    public static boolean mapHeldForTest() {
        return mapHeld;
    }

    private static final Map<String, Armed> ARMED = new ConcurrentHashMap<>();
    private static Vec3 lastPos;
    private static boolean registered;

    private SimKeyRoom() {
    }

    static void register() {
        if (registered) return;
        registered = true;
        ServerTickEvents.END_SERVER_TICK.register(SimKeyRoom::tick);
    }

    /** Arms {@code roomName} as the floor's (only) Wither Key room. Client thread. Returns false when the sim cannot act or the room is not on the map. */
    public static boolean armForTest(Minecraft client, String roomName) {
        ARMED.clear();
        return arm(client, roomName, false);
    }

    /** Arms {@code roomName} beside any room already armed (a Blood Key when {@code blood}). Client thread. Returns false when the sim cannot act or the room is not on the map. */
    static boolean arm(Minecraft client, String roomName, boolean blood) { return arm(client, roomName, blood, null, -1); }

    /** {@link #arm} for a floor with mobs: {@code beforeRoom} is the room before it on the path to Blood, {@code doorIn} the door between. Once the player has stood there with the door open the key room is DISCOVERED and a teleport in no longer insta clears it. */
    static boolean arm(Minecraft client, String roomName, boolean blood, String beforeRoom, int doorIn) {
        if (!SimState.canAct(client) || roomName == null) return false;
        DungeonLayout layout = DungeonLayout.capture();
        List<int[]> out = boxes(layout, roomName);
        if (out.isEmpty()) return false;
        Armed armed = new Armed(roomName, blood, out);
        if (beforeRoom != null) {
            armed.before = boxes(layout, beforeRoom);
            armed.doorIn = doorIn;
            for (int c : com.killer560.hub.livemap.DungeonLayout.sideCells(doorIn)) {
                BlockPos at = c < 0 ? null : DungeonLayout.cellCenter(c);
                if (at != null && armed.insideBefore(at.getX(), at.getZ())) {
                    armed.front = new int[]{at.getX() - 15, at.getZ() - 15, at.getX() + 16, at.getZ() + 16};
                }
            }
        }
        ARMED.put(key(roomName), armed);
        lastPos = null;
        LOGGER.info("Sim key room: {} holds the {} ({} tile(s)) - a first entry by teleport insta clears it and loses the"
                + " key", roomName, blood ? "Blood Key" : "Wither Key", out.size());
        return true;
    }

    private static List<int[]> boxes(DungeonLayout layout, String roomName) {
        List<int[]> out = new ArrayList<>();
        for (int r = 0; r < layout.roomCount(); r++) {
            if (!roomName.equalsIgnoreCase(layout.name(r))) continue;
            for (int t : layout.tiles(r)) {
                BlockPos c = DungeonLayout.cellCenter(t);
                out.add(new int[]{c.getX() - 15, c.getZ() - 15, c.getX() + 16, c.getZ() + 16});
            }
        }
        return List.copyOf(out);
    }

    private static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    public static void disarm() { ARMED.clear(); flipAtClickForTest = false; }

    /** Tests: arms {@code roomName} as an insta room with no key: a first entry by teleport before the map delay clears it outright. Client thread. Returns false when the sim cannot act or the room is not on the map. */
    public static boolean armInstaForTest(Minecraft client, String roomName) {
        if (!SimState.canAct(client) || roomName == null) return false;
        DungeonLayout layout = DungeonLayout.capture();
        List<int[]> out = boxes(layout, roomName);
        if (out.isEmpty()) return false;
        Armed armed = new Armed(roomName, false, out);
        armed.keyless = true;
        List<int[]> next = new ArrayList<>();
        for (int r = 0; r < layout.roomCount(); r++) {
            if (!roomName.equalsIgnoreCase(layout.name(r))) continue;
            for (int[] n : com.killer560.hub.livemap.autoclear.DungeonMapPathfinder.neighbours(layout, r, true)) {
                next.addAll(boxes(layout, layout.name(n[0])));
            }
        }
        armed.before = List.copyOf(next);
        ARMED.put(key(roomName), armed);
        lastPos = null;
        LOGGER.info("Sim insta room: {} ({} tile(s), {} tile(s) next door) - a first entry by teleport before the map shows it"
                + " clears it", roomName, out.size(), next.size());
        return true;
    }

    /** True while {@code roomName} is an armed keyless insta room the map has not shown and nobody has entered. */
    public static boolean instaReady(String roomName) {
        Armed a = roomName == null || ARMED.isEmpty() ? null : ARMED.get(key(roomName));
        return a != null && a.keyless && !a.discovered && !a.entered && !a.lost;
    }

    /** Tests: arms {@code roomName} alone, with {@code beforeRoom} before it and {@code doorIn} between. Client thread. Returns false when the sim cannot act or a room is not on the map. */
    public static boolean armForTest(Minecraft client, String roomName, String beforeRoom, int doorIn) {
        ARMED.clear();
        return arm(client, roomName, false, beforeRoom, doorIn);
    }

    /** For {@code KeyRooms.unmadeBehind}: whether this armed key room's mobs are made (they stand there from the start), or null when it is not armed with a door in. */
    public static Boolean made(String roomName) {
        Armed a = roomName == null || ARMED.isEmpty() ? null : ARMED.get(key(roomName));
        if (a == null || a.doorIn < 0) {
            return null;
        }
        return a.made || a.entered || a.lost || a.dropped;
    }

    /** For {@code KeyRooms.entered}: this armed key room is discovered, as Hypixel's map item would show it. */
    public static boolean shown(String roomName) {
        Armed a = roomName == null || ARMED.isEmpty() ? null : ARMED.get(key(roomName));
        return a != null && !a.keyless && a.discovered;
    }

    /** Tests: this armed room's mobs are made {@code ticks} server ticks after the player enters the tile in front of its door. */
    public static boolean madeAfterForTest(String roomName, int ticks) {
        Armed a = roomName == null ? null : ARMED.get(key(roomName));
        if (a == null || a.front == null) return false;
        a.madeAfter = ticks;
        return true;
    }

    /** {@code room|entered|enteredBy|lost|dropped} for tests (the first armed room), or null when none is armed. */
    public static String testState() {
        for (Armed a : ARMED.values()) {
            return state(a);
        }
        return null;
    }

    /** {@link #testState} of the named room, or null when it is not armed. */
    public static String testState(String roomName) {
        Armed a = roomName == null ? null : ARMED.get(key(roomName));
        return a == null ? null : state(a);
    }

    private static String state(Armed a) {
        return a.name + "|" + a.entered + "|" + a.enteredBy + "|" + a.lost + "|" + a.dropped + "|" + (a.blood ? "blood" : "wither")
                + "|" + a.revealTick + "|" + a.clickTick;
    }

    /** The door with these blocks was clicked open (SimDoors, server thread): the first click on an armed room's door is stamped and logged against the tick its mobs were made. */
    static void doorClicked(MinecraftServer server, List<BlockPos> blocks) {
        for (Armed a : ARMED.values()) {
            if (a.doorIn < 0 || a.clickTick >= 0) continue;
            BlockPos c = DungeonLayout.cellCenter(a.doorIn);
            if (blocks.stream().noneMatch(p -> p.getX() == c.getX() && p.getZ() == c.getZ())) continue;
            a.clickTick = server.getTickCount();
            LOGGER.info("Sim key room: the wither door into {} clicked {} its mobs were made (click tick {}, made tick {})",
                    a.name, a.revealTick >= 0 ? "after" : "BEFORE", a.clickTick, a.revealTick);
            if ((!a.made || flipAtClickForTest) && !a.entered && !a.lost && !a.dropped) {
                // Hypixel judges the insta clear at the click, not when the blocks go a few ticks later.
                a.lost = true;
                clearWithoutKills(a.name);
                LOGGER.info("Sim key room: {} insta cleared at the click - its {} is lost", a.name, a.blood ? "Blood Key" : "Wither Key");
            }
        }
    }

    private static volatile boolean flipAtClickForTest;

    /** Test hook: an armed room is insta cleared at its door's click even when its mobs were made. */
    public static void flipAtClickForTest(boolean on) {
        flipAtClickForTest = on;
    }

    /** Every armed room's name, for tests and the log. */
    public static List<String> armedRooms() {
        List<String> out = new ArrayList<>();
        for (Armed a : ARMED.values()) {
            out.add(a.name);
        }
        return out;
    }

    private static volatile double dropFarForTest;
    private static volatile int clearLagForTest;

    /** Test hook: a key room's clear mark comes this many ticks after its key drops, as Hypixel's checkmark trails the last death (0 = at once). */
    public static void clearLagForTest(int ticks) {
        clearLagForTest = ticks;
    }

    /** Client thread: drops the key on the room's last death and says whether its clear mark must still wait for the test lag. */
    static boolean clearWaits(String name, double[] at) {
        Armed a = name == null ? null : ARMED.get(key(name));
        var level = Minecraft.getInstance().level;
        if (clearLagForTest <= 0 || a == null || a.keyless || a.lost || level == null) return false;
        if (a.dropAt < 0) {
            a.dropAt = level.getGameTime();
            onClearedByKills(name, at);
        }
        return level.getGameTime() - a.dropAt < clearLagForTest;
    }

    /** Test hook: a dropped key lands this many blocks further from the player than its mob stood (0 = off, negative = under the player). */
    public static void dropFarForTest(double blocks) {
        dropFarForTest = blocks;
    }

    /** Server thread: Hypixel drops a room's key in the server tick its last starred mob dies, ahead of the map's clear. */
    static void onStarredDeath(double x, double y, double z, Map<java.util.UUID, double[]> starred, java.util.Set<java.util.UUID> killed) {
        for (Armed a : ARMED.values()) {
            if (a.dropped || dropFarForTest != 0 || !a.inside(x, z)) continue;
            boolean all = starred.entrySet().stream().allMatch(e -> killed.contains(e.getKey()) || !a.inside(e.getValue()[0], e.getValue()[2]));
            if (all) onClearedByKills(a.name, new double[]{x, y, z});
        }
    }

    /** {@code SimMobs.markClearedRooms}: {@code name} just cleared because its last starred mob died, at {@code at}. */
    static void onClearedByKills(String name, double[] at) {
        Armed a = name == null ? null : ARMED.get(key(name));
        if (a == null || a.keyless || a.lost || a.dropped || at == null) return;
        a.dropped = true;
        Vec3 pos = new Vec3(at[0], at[1], at[2]);
        var player = Minecraft.getInstance().player;
        if (dropFarForTest < 0 && player != null) {
            pos = player.position();
        } else if (dropFarForTest > 0 && player != null) {
            // Away from the player (along an axis when he stands on the spot), inside the mob's room: a key in a wall is unreachable.
            Vec3 away = pos.subtract(player.position()).multiply(1, 0, 1);
            DungeonLayout layout = DungeonLayout.capture();
            int room = layout.roomAtWorld(pos.x, pos.z);
            Vec3[] dirs = {away.lengthSqr() < 1.0E-4 ? new Vec3(1, 0, 0) : away.normalize(), new Vec3(1, 0, 0),
                    new Vec3(-1, 0, 0), new Vec3(0, 0, 1), new Vec3(0, 0, -1)};
            for (Vec3 d : dirs) {
                Vec3 to = pos.add(d.scale(dropFarForTest));
                if (layout.roomAtWorld(to.x, to.z) == room) {
                    pos = to;
                    break;
                }
            }
        }
        LOGGER.info("Sim key room: {}'s last starred mob died - its {} drops at {}", name,
                a.blood ? "Blood Key" : "Wither Key", BlockPos.containing(pos).toShortString());
        SimKeys.drop(Minecraft.getInstance(), pos, a.blood);
    }

    /** A key room with no starred mob to kill (placement found no spot): its key drops at {@code at} straight away. */
    static void dropWithoutMobs(String name, Vec3 at) {
        Armed a = name == null ? null : ARMED.get(key(name));
        if (a == null || a.keyless || a.dropped || a.lost || at == null) return;
        a.dropped = true;
        LOGGER.warn("Sim key room: {} has no starred mob - its {} drops at {} at once", name,
                a.blood ? "Blood Key" : "Wither Key", BlockPos.containing(at).toShortString());
        SimKeys.drop(Minecraft.getInstance(), at, a.blood);
    }

    /** An insta clear counts toward Cleared % and score like any other, once a room. */
    private static void clearWithoutKills(String name) {
        if (SimRoomState.markCleared(name)) SimScore.countRoomOnce(name);
    }

    private static void instaClear(Armed a, boolean keyless, String why) {
        a.lost = true;
        clearWithoutKills(a.name);
        LOGGER.info("Sim {}: {} insta cleared - {}{}", keyless ? "insta room" : "key room", a.name, why,
                keyless ? "" : "; its " + (a.blood ? "Blood Key" : "Wither Key") + " is lost");
    }

    /** A walk and a warp can reach the server in one tick: the step he walked in by counts, not only where the tick ends. */
    static void beforeTeleport(ServerPlayer sp) {
        Vec3 pos = sp.position();
        Vec3 before = lastPos;
        if (before == null || Math.hypot(pos.x - before.x, pos.z - before.z) > TELEPORT_BLOCKS) return;
        for (Armed a : ARMED.values()) {
            if (!a.lost && !a.entered && a.inside(pos.x, pos.z)) walkedIn(a, pos);
        }
    }

    private static void walkedIn(Armed a, Vec3 pos) {
        a.entered = true;
        a.enteredBy = "walk";
        LOGGER.info(String.format(Locale.US, "Sim key room: %s entered on foot at %.1f %.1f %.1f - it"
                + " clears when its starred mobs die", a.name, pos.x, pos.y, pos.z));
    }

    private static void tick(MinecraftServer server) {
        if (ARMED.isEmpty() || !SimState.isActive()) return;
        try {
            List<ServerPlayer> players = server.getPlayerList().getPlayers();
            if (players.isEmpty()) return;
            ServerPlayer sp = players.get(0);
            Vec3 pos = sp.position();
            Vec3 before = lastPos;
            lastPos = pos;
            if (before == null) return;
            for (Armed a : ARMED.values()) {
                if (a.doorIn >= 0 && !a.lost) {
                    boolean open = SimDoors.isOpenAtCell(server.overworld(), a.doorIn);
                    if (!a.made) {
                        a.frontTicks = a.front != null && pos.x >= a.front[0] && pos.x < a.front[2] && pos.z >= a.front[1]
                                && pos.z < a.front[3] ? a.frontTicks + 1 : 0;
                        if (a.frontTicks >= a.madeAfter) {
                            a.made = true;
                            a.revealTick = server.getTickCount();
                            LOGGER.info("Sim key room: {}'s mobs made ({} tick(s) in the tile in front of its door)", a.name,
                                    a.madeAfter);
                        }
                    }
                    if (Boolean.FALSE.equals(a.doorWasOpen) && open && !a.made && !a.entered && !a.dropped) {
                        a.lost = true;
                        clearWithoutKills(a.name);
                        LOGGER.info("Sim key room: {} insta cleared - the wither door into it opened before its mobs were"
                                + " made ({} tick(s) in the tile in front); its {} is lost", a.name, a.frontTicks,
                                a.blood ? "Blood Key" : "Wither Key");
                    }
                    a.doorWasOpen = open;
                }
                if (a.lost) continue;
                if (a.keyless && !a.discovered && !a.entered) {
                    a.beforeTicks = a.insideBefore(pos.x, pos.z) ? a.beforeTicks + 1 : 0;
                    if (a.beforeTicks >= a.seenAfter) {
                        a.discovered = true;
                        LOGGER.info("Sim insta room: {} shown on the map (he stood next door {} ticks)", a.name, a.seenAfter);
                    }
                }
                if (!a.discovered && a.doorIn >= 0 && a.insideBefore(pos.x, pos.z)
                        && (a.clickTick >= 0 && server.getTickCount() - a.clickTick >= SHOWN_AFTER_CLICK_TICKS
                        || SimDoors.isOpenAtCell(server.overworld(), a.doorIn))) {
                    a.discovered = true;
                    LOGGER.info("Sim key room: {} discovered (he is in the room before it and its door is open or opening)", a.name);
                }
                if (a.stay > 0) {
                    if (a.inside(pos.x, pos.z)) {
                        if (++a.stay >= INSTA_STAY_TICKS) {
                            a.stay = 0;
                            instaClear(a, a.keyless, "stayed " + INSTA_STAY_TICKS + " ticks after a teleport");
                        }
                    } else {
                        a.stay = 0;
                        a.entered = false;
                        LOGGER.info("Sim key room: {} was only hopped through - no insta clear", a.name);
                    }
                    continue;
                }
                if (a.entered || !a.inside(pos.x, pos.z)) continue;
                a.entered = true;
                double jump = Math.hypot(pos.x - before.x, pos.z - before.z);
                boolean teleport = jump > TELEPORT_BLOCKS && !a.inside(before.x, before.z);
                a.enteredBy = teleport ? "teleport" : "walk";
                if (teleport && a.discovered) {
                    LOGGER.info(String.format(Locale.US, "Sim key room: %s entered by a teleport of %.1f blocks, but it was"
                            + " discovered - no insta clear; it clears when its starred mobs die", a.name, jump));
                } else if (teleport) {
                    a.stay = 1;
                } else {
                    walkedIn(a, pos);
                }
            }
        } catch (RuntimeException e) {
            // never stall the server tick
        }
    }
}
