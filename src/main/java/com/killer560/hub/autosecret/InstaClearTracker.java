package com.killer560.hub.autosecret;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.autoroutes.RouteCoords;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Measures which room entries make Hypixel count a room cleared without its starred mobs being killed ("insta clear"), so Auto Secret only tries one it has evidence for.
 * Passive (own position, client entities, the Live Map's map item), sends nothing, cheat build only. Known: at least N INSTA observations (default 2) and no failure for that room + entry key.
 * Persisted to {@code config/killer560/dungeons/autosecret/insta-clear.json}.
 */
public final class InstaClearTracker {

    private static final Logger LOGGER = ModLog.get("killer560smod-autosecret");
    private static final String STAR = "✯";
    private static final String HEART = "❤";
    /** A stand whose health reads 0 is a mob that just died; Hypixel removes the stand right after. */
    private static final Pattern ZERO_HEALTH = Pattern.compile("(?<![\\d.,])0" + HEART);
    private static final Pattern KEY = Pattern.compile(
            "^from=(\\?|-?\\d{1,3},-?\\d{1,3});land=(walk|-?\\d{1,4},-?\\d{1,4},-?\\d{1,4})$");
    /** A stand that disappears within this many blocks of him is a kill; farther, it may only have left his view. */
    private static final double KILL_SEEN_RANGE = 40.0;
    private static final int SCAN_EVERY_TICKS = 2;
    /** Leaving a room sooner than this after entering it, with no flip, is a pass-through, not a stop. */
    static final long STOP_MS = 3000;
    /** A flip this soon after he left (map updates lag) still belongs to the entry; later, it is someone else's. */
    static final long FLIP_GRACE_MS = 1500;
    /** Standing in the room this long after a flip with no starred stand in it: the room has none (NO_STARS). */
    static final long SETTLE_MS = 1500;
    /** How long after a flip that came before any starred mob was seen to keep looking for them. Not persisted. */
    private static int verifySeconds = 60;

    private static final InstaClearStore STORE = new InstaClearStore();
    /** The newest save not written yet: the file is megabytes, so a busy writer writes it once, not once per room. */
    private static final AtomicReference<Runnable> NEXT_SAVE = new AtomicReference<>();
    private static Path file;
    private static volatile boolean loaded;
    private static boolean registered;

    private static Object lastLevel;
    private static int lastGeneration = Integer.MIN_VALUE;
    private static String prevRoom;
    private static Vec3 prevPos;
    private static int tick;
    /** Set by the position-packet hook; the room change seen on the next tick came by teleport from {@link #teleportFrom}. */
    private static boolean teleportPending;
    private static Vec3 teleportFrom;
    private static String teleportMethod;
    /** Who was driving when the position packet came (read then, not on the next tick, when a path may be done). */
    private static String teleportDriver;
    private static long automatedUntilMs;
    private static String automatedBy;
    private static final Map<String, Pending> PENDING = new LinkedHashMap<>();
    /** Test hook: room name -> forced map state, used instead of the dungeon map when present. */
    private static final Map<String, Integer> FORCED_STATE = new HashMap<>();

    private InstaClearTracker() {
    }

    /** One open observation: the room entered and what has been seen in it since. */
    private static final class Pending {
        final String room;
        final String key;
        final InstaClearStore.Obs obs = new InstaClearStore.Obs();
        final long startMs;
        final Map<Integer, Vec3> standsAlive = new HashMap<>();
        final Set<Integer> standsSeen = new HashSet<>();
        final Set<Integer> killed = new HashSet<>();
        /** When he was first seen outside the room after the entry, or -1. */
        long leftMs = -1;
        /** When the room flipped with no starred mob visible, so it is waiting to see them; -1 otherwise. */
        long flipAtMs = -1;
        /** While waiting: when he last came to stand inside the room, or -1 while he is outside it. */
        long insideSinceMs = -1;

        Pending(String room, String key, long startMs) {
            this.room = room;
            this.key = key;
            this.startMs = startMs;
        }
    }

    /** Hooks up the client tick and the position-packet hook ({@code LiveMapPacketListenerMixin}). Safe to call more than once; a no-op in the legit build. */
    public static void register() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED || registered) {
            return;
        }
        registered = true;
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("InstaClearTracker", client -> tick(client)));
        // The file is megabytes: parse it before the first room needs it.
        com.killer560.hub.shared.SharedWriter.submit(InstaClearTracker::ensureLoaded);
        LOGGER.info("[InstaClear] recorder registered, evidence at {}", path());
    }

    /** @return true only when the evidence says entering {@code roomName} by {@code entryKey} clears it (at least {@link #minSuccesses()} insta clears, no failure). */
    public static boolean knownToInstaClear(String roomName, String entryKey) {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return false;
        }
        ensureLoaded();
        return STORE.known(roomName, entryKey);
    }

    /** @return the entry keys known to insta clear {@code roomName}, most successes first; empty when none. */
    public static List<String> knownEntries(String roomName) {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return new ArrayList<>();
        }
        ensureLoaded();
        return STORE.knownKeys(roomName);
    }

    /**
     * How an entry is identified, equal across runs and room rotations: {@code from=<fx>,<fz>;land=<x>,<y>,<z>} in the ENTERED room's relative frame ({@link RouteCoords}).
     * {@code from} is the relative 32-block tile he came from ({@code ?} if unknown); {@code land} the room-relative landing block, or {@code walk} when {@code landing} is null.
     * @param landing the real world block he lands ON, or null for a walk-in
     * @return the key, or null while {@code roomName} is not on the current map with a known rotation
     */
    public static String entryKeyFor(String roomName, BlockPos landing, String fromRoomName) {
        DungeonLayout layout = DungeonLayout.current();
        return entryKeyFor(layout, roomName, landing,
                fromRoomName == null || fromRoomName.equals(roomName) ? -1 : roomIdByName(layout, fromRoomName));
    }

    /** {@link #entryKeyFor(String, BlockPos, String)} with the from room by map id, so a room the map has not named yet still gives its tile; -1 for none. */
    public static String entryKeyFor(DungeonLayout layout, String roomName, BlockPos landing, int from) {
        int room = roomIdByName(layout, roomName);
        if (room < 0) {
            return null;
        }
        RouteCoords.Frame frame = frameOf(layout, room);
        if (frame == null) {
            return null;
        }
        String land;
        if (landing == null) {
            land = "walk";
        } else {
            BlockPos rel = RouteCoords.toRelativeBlock(frame, landing);
            land = rel.getX() + "," + rel.getY() + "," + rel.getZ();
        }
        String fromPart = "?";
        if (from >= 0 && from != room) {
            int[] pair = nearestTiles(layout, from, room);
            if (pair != null) {
                BlockPos centre = DungeonLayout.cellCenter(pair[0]);
                Vec3 rel = RouteCoords.toRelative(frame, new Vec3(centre.getX() + 0.5, centre.getY(), centre.getZ() + 0.5));
                fromPart = Math.floorDiv((int) Math.floor(rel.x), 32) + "," + Math.floorDiv((int) Math.floor(rel.z), 32);
            }
        }
        return "from=" + fromPart + ";land=" + land;
    }

    /** The real world block an entry key lands on in this run's copy of {@code roomName}, or null; the inverse of {@link #entryKeyFor}'s {@code land} half. */
    public static BlockPos realLandingFor(String roomName, String entryKey) {
        Matcher m = entryKey == null ? null : KEY.matcher(entryKey);
        if (m == null || !m.matches() || m.group(2).equals("walk")) {
            return null;
        }
        DungeonLayout layout = DungeonLayout.current();
        int room = roomIdByName(layout, roomName);
        RouteCoords.Frame frame = room < 0 ? null : frameOf(layout, room);
        if (frame == null) {
            return null;
        }
        String[] p = m.group(2).split(",");
        return RouteCoords.toRealBlock(frame, new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                Integer.parseInt(p[2])));
    }

    /** Optional: automation calls this just before it warps so the next entry is recorded with {@code driver=<who>} rather than guessed. */
    public static void noteAutomatedEntry(String who) {
        automatedBy = who == null ? "automated" : who;
        automatedUntilMs = System.currentTimeMillis() + 3000;
    }

    public static int minSuccesses() {
        ensureLoaded();
        return STORE.minSuccesses();
    }

    /** {@code LiveMapFeature.scanConsumers}: keep the dungeon map sampled while the recorder needs its states. */
    public static boolean wantsMapScan() {
        return BuildVariant.CHEAT_FEATURES_ENABLED && registered;
    }

    /** {@code LiveMapPacketListenerMixin#handleMovePlayer}, client thread, BEFORE the position is applied. */
    public static void onServerPositionPacket() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED || !registered) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        teleportPending = true;
        teleportFrom = player.position();
        teleportDriver = driver();
        boolean etherItem = ItemIdentity.isEtherwarpItem(player.getMainHandItem());
        // An Interactive Map path only etherwarps and its forced sneak is released before the last landing comes back, so that landing is not judged by the sneak key.
        boolean mapPath = "interactivemap".equals(teleportDriver);
        teleportMethod = etherItem && (player.isShiftKeyDown() || mapPath) ? "etherwarp" : "teleport";
    }

    private static void tick(Minecraft client) {
        tick++;
        if (client.level != lastLevel || DungeonModel.resetGeneration() != lastGeneration) {
            lastLevel = client.level;
            lastGeneration = DungeonModel.resetGeneration();
            if (!PENDING.isEmpty()) {
                LOGGER.info("[InstaClear] dropped {} open observation(s): world or map reset", PENDING.size());
            }
            PENDING.clear();
            prevRoom = null;
            prevPos = null;
            teleportPending = false;
        }
        LocalPlayer player = client.player;
        if (player == null || client.level == null || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) {
            prevRoom = null;
            prevPos = player == null ? null : player.position();
            teleportPending = false;
            return;
        }
        DungeonLayout layout = DungeonLayout.current();
        Vec3 pos = player.position();
        int roomId = layout.roomAtWorld(pos.x, pos.z);
        // Between two rooms or on a roof he has entered neither: a landing there is never learned as an entry.
        String room = identified(layout, roomId) && !com.killer560.hub.livemap.autoclear.TeleportUtils.outside(pos)
                ? layout.name(roomId) : null;

        if (room != null && !room.equals(prevRoom)) {
            boolean teleported = teleportPending;
            Vec3 from = teleported && teleportFrom != null ? teleportFrom : prevPos;
            String fromRoom = prevRoom;
            if (teleported && teleportFrom != null) {
                int fromId = layout.roomAtWorld(teleportFrom.x, teleportFrom.z);
                fromRoom = identified(layout, fromId) ? layout.name(fromId) : null;
            }
            String method = teleported ? teleportMethod : "walk";
            String driver = teleported && teleportDriver != null ? teleportDriver : driver();
            BlockPos landing = teleported ? player.blockPosition().below() : null;
            try {
                onEntry(client, layout, roomId, room, fromRoom, from, pos, landing, method, driver);
            } catch (RuntimeException e) {
                LOGGER.warn("[InstaClear] could not open an observation for {}", room, e);
            }
        }
        if (room != null) {
            prevRoom = room;
        }
        prevPos = pos;
        teleportPending = false;

        if (!PENDING.isEmpty() && tick % SCAN_EVERY_TICKS == 0) {
            scan(client, layout);
        }
    }

    private static void onEntry(Minecraft client, DungeonLayout layout, int roomId, String room, String fromRoom,
                                Vec3 from, Vec3 to, BlockPos landing, String method, String driver) {
        ensureLoaded();
        if (PENDING.containsKey(room)) {
            return; // back in a room already being watched - the first entry is the one that counts
        }
        if (isEntrance(layout, roomId, room)) {
            return; // never insta clears: nothing to learn
        }
        String key = entryKeyFor(room, landing, fromRoom);
        if (key == null) {
            return;
        }
        int before = roomState(layout, roomId, room);
        Pending p = new Pending(room, key, System.currentTimeMillis());
        InstaClearStore.Obs o = p.obs;
        o.t = p.startMs;
        o.floor = DungeonState.getFloor();
        o.from = fromRoom;
        int fromId = roomIdByName(layout, fromRoom);
        o.fromState = fromId >= 0 ? stateName(roomState(layout, fromId, fromRoom)) : null;
        o.before = stateName(before);
        o.method = method;
        o.driver = driver;
        o.travel = from == null ? 0.0 : from.distanceTo(to);
        o.skip = fromId >= 0 ? skipBetween(layout, fromId, roomId) : -1;
        if (before == LiveMapFeature.MAP_CLEARED || before == LiveMapFeature.MAP_GREEN) {
            // Already cleared: there is nothing to learn, and every walk back through would flood the file.
            return;
        }
        PENDING.put(room, p);
        scanRoom(client, layout, p, roomId, true);
    }

    private static void scan(Minecraft client, DungeonLayout layout) {
        long now = System.currentTimeMillis();
        List<String> done = new ArrayList<>();
        for (Pending p : PENDING.values()) {
            int roomId = roomIdByName(layout, p.room);
            if (roomId < 0) {
                done.add(p.room);
                continue;
            }
            boolean inside = nearRoom(client, layout, roomId, 0);
            if (!inside && p.leftMs < 0) {
                p.leftMs = now;
                p.obs.dwellMs = now - p.startMs;
            }
            int alive = scanRoom(client, layout, p, roomId, inside);
            InstaClearStore.Obs o = p.obs;
            o.stars = p.standsSeen.size();
            o.kills = p.killed.size();
            if (p.flipAtMs >= 0) {
                if (!verify(p, now, alive, inside)) {
                    continue;
                }
                done.add(p.room);
                close(p);
                continue;
            }
            int state = roomState(layout, roomId, p.room);
            boolean flipped = state == LiveMapFeature.MAP_CLEARED || state == LiveMapFeature.MAP_GREEN;
            // A pass: he left soon after entering. Its flip only counts while he is in the room or just out of it.
            boolean passed = p.leftMs >= 0 && p.leftMs - p.startMs < STOP_MS;
            boolean pastGrace = passed && now - p.leftMs > FLIP_GRACE_MS;
            if (flipped) {
                o.flipMs = now - p.startMs;
                o.aliveAtFlip = alive;
                if (pastGrace) {
                    // Flipped long after he passed through.
                    o.outcome = InstaClearStore.Outcome.PASS_THROUGH;
                } else if (alive == 0 && !p.standsSeen.isEmpty() && p.killed.containsAll(p.standsSeen)) {
                    o.outcome = InstaClearStore.Outcome.KILLED;
                } else if (alive > 0 || p.standsSeen.isEmpty() || !nearRoom(client, layout, roomId, 16)) {
                    // Not decided yet. A mob just killed keeps its name stand past the flip, so only one still standing
                    // {@link #SETTLE_MS} later proves an insta clear; with none in sight (or too far) wait to see them.
                    p.flipAtMs = now;
                    LOGGER.info("[InstaClear] {} flipped {} ms after entry with {} starred mob(s) in sight - waiting up"
                            + " to {} s to see its mobs", p.room, o.flipMs, alive, verifySeconds);
                    continue;
                } else {
                    o.outcome = InstaClearStore.Outcome.KILLED;
                }
            } else if (pastGrace) {
                o.aliveAtFlip = -1;
                o.outcome = InstaClearStore.Outcome.PASS_THROUGH;
            } else if (now - p.startMs >= STORE.windowSeconds() * 1000L) {
                o.aliveAtFlip = -1;
                if (state < 0) {
                    o.outcome = InstaClearStore.Outcome.NO_MAP;
                } else if (p.standsSeen.isEmpty()) {
                    o.outcome = InstaClearStore.Outcome.NO_STARS;
                } else {
                    o.outcome = InstaClearStore.Outcome.NO_CLEAR;
                }
            } else {
                continue;
            }
            done.add(p.room);
            close(p);
        }
        for (String r : done) {
            PENDING.remove(r);
        }
    }

    /**
     * A flip that did not decide itself: a starred mob still standing after the settle proves an insta clear.
     * @return true when the observation is decided (outcome set)
     */
    private static boolean verify(Pending p, long now, int alive, boolean inside) {
        InstaClearStore.Obs o = p.obs;
        if (alive > 0) {
            // Hypixel leaves an insta-cleared room's mobs standing, so starred mobs alive in a cleared room are the
            // proof - however late they came into view.
            if (now - p.flipAtMs < SETTLE_MS) {
                return false;
            }
            o.outcome = InstaClearStore.Outcome.INSTA;
            if (o.aliveAtFlip == 0) {
                o.lateStars = alive;
                o.verifyMs = now - p.flipAtMs;
            }
            return true;
        }
        if (!p.standsSeen.isEmpty() && p.killed.containsAll(p.standsSeen)) {
            o.outcome = InstaClearStore.Outcome.KILLED;
            return true;
        }
        if (inside) {
            if (p.insideSinceMs < 0) {
                p.insideSinceMs = now;
            } else if (now - p.insideSinceMs >= SETTLE_MS) {
                // Standing in it, entities long loaded, not one starred mob: it had none (or they died since).
                o.outcome = p.standsSeen.isEmpty() ? InstaClearStore.Outcome.NO_STARS
                        : InstaClearStore.Outcome.UNOBSERVED;
                o.verifyMs = now - p.flipAtMs;
                return true;
            }
        } else {
            p.insideSinceMs = -1;
        }
        if (now - p.flipAtMs >= verifySeconds * 1000L) {
            o.outcome = InstaClearStore.Outcome.UNOBSERVED;
            o.verifyMs = now - p.flipAtMs;
            return true;
        }
        return false;
    }

    private static boolean isEntrance(DungeonLayout layout, int roomId, String room) {
        if (InstaClearStore.excludedRoom(room)) {
            return true;
        }
        var entry = roomId < 0 ? null : layout.entry(roomId);
        return entry != null && "ENTRANCE".equalsIgnoreCase(entry.type);
    }

    private static void close(Pending p) {
        InstaClearStore.Obs o = p.obs;
        STORE.add(p.room, p.key, o);
        int[] c = STORE.counts(p.room, p.key);
        LOGGER.info("[InstaClear] {} via {} ({} by {}, from {}): {} - stars {}, kills {}, alive at flip {}, flip {} ms,"
                        + " stayed {} ms{}; entry now {} ok / {} fail", p.room, p.key, o.method, o.driver, o.from,
                o.outcome, o.stars, o.kills, o.aliveAtFlip, o.flipMs, o.dwellMs,
                o.verifyMs >= 0 ? ", seen " + Math.max(0, o.lateStars) + " starred " + o.verifyMs + " ms after the flip"
                        : "", c[0], c[1]);
        save();
    }

    /**
     * Updates the room's starred stands; @return how many are standing in it right now.
     * @param inside whether he is in the room: a stand that disappears counts as a kill only then (from outside it may have left his view or be a teammate's kill).
     */
    private static int scanRoom(Minecraft client, DungeonLayout layout, Pending p, int roomId, boolean inside) {
        int[] tiles = layout.tiles(roomId);
        Set<Integer> present = new HashSet<>();
        int alive = 0;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (!(entity instanceof ArmorStand stand) || !stand.hasCustomName()) {
                continue;
            }
            if (!inTiles(tiles, stand.getX(), stand.getZ(), 0)) {
                continue;
            }
            String name = stand.getName().getString();
            if (!name.contains(STAR) || !name.contains(HEART)) {
                continue;
            }
            int id = stand.getId();
            if (ZERO_HEALTH.matcher(name).find() || com.killer560.hub.modules.Modules.installed("mobesp")
                    && com.killer560.hub.mobesp.GhostMobs.dead(stand)) {
                if (inside && p.standsSeen.contains(id)) {
                    p.killed.add(id);
                }
                p.standsAlive.remove(id);
                continue;
            }
            present.add(id);
            p.standsSeen.add(id);
            p.standsAlive.put(id, new Vec3(stand.getX(), stand.getY(), stand.getZ()));
            alive++;
        }
        LocalPlayer player = client.player;
        var it = p.standsAlive.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (present.contains(e.getKey())) {
                continue;
            }
            Vec3 at = e.getValue();
            if (inside && player != null && sq(player.getX() - at.x) + sq(player.getY() - at.y) + sq(player.getZ() - at.z)
                    <= KILL_SEEN_RANGE * KILL_SEEN_RANGE) {
                p.killed.add(e.getKey());
            }
            it.remove();
        }
        return alive;
    }

    private static double sq(double v) {
        return v * v;
    }

    private static boolean identified(DungeonLayout layout, int roomId) {
        if (roomId < 0) {
            return false;
        }
        String name = layout.name(roomId);
        return name != null && !name.equals("Unknown") && layout.clayRotation(roomId) != null;
    }

    private static int roomIdByName(DungeonLayout layout, String name) {
        if (name == null) {
            return -1;
        }
        for (int r = 0; r < layout.roomCount(); r++) {
            if (name.equals(layout.name(r)) && identified(layout, r)) {
                return r;
            }
        }
        return -1;
    }

    private static RouteCoords.Frame frameOf(DungeonLayout layout, int room) {
        int[] cr = layout.clayRotation(room);
        return cr == null ? null : new RouteCoords.Frame(layout.name(room), cr[0], cr[1], cr[2]);
    }

    /** @return {@code {fromTileIdx, toTileIdx}}: the pair of tiles, one per room, closest to each other. */
    private static int[] nearestTiles(DungeonLayout layout, int fromRoom, int toRoom) {
        int[] best = null;
        int bestD = Integer.MAX_VALUE;
        for (int a : layout.tiles(fromRoom)) {
            for (int b : layout.tiles(toRoom)) {
                int dx = a % DungeonLayout.GRID - b % DungeonLayout.GRID;
                int dz = a / DungeonLayout.GRID - b / DungeonLayout.GRID;
                int d = dx * dx + dz * dz;
                if (d < bestD) {
                    bestD = d;
                    best = new int[]{a, b};
                }
            }
        }
        return best;
    }

    /** Room tiles strictly between the two rooms' nearest tiles (grid steps of 2 per tile), 0 when adjacent. */
    private static int skipBetween(DungeonLayout layout, int fromRoom, int toRoom) {
        int[] pair = nearestTiles(layout, fromRoom, toRoom);
        if (pair == null) {
            return -1;
        }
        int dx = Math.abs(pair[0] % DungeonLayout.GRID - pair[1] % DungeonLayout.GRID) / 2;
        int dz = Math.abs(pair[0] / DungeonLayout.GRID - pair[1] / DungeonLayout.GRID) / 2;
        return Math.max(0, dx + dz - 1);
    }

    private static boolean inTiles(int[] tiles, double x, double z, double margin) {
        for (int t : tiles) {
            BlockPos c = DungeonLayout.cellCenter(t);
            if (x >= c.getX() - 16 - margin && x < c.getX() + 16 + margin
                    && z >= c.getZ() - 16 - margin && z < c.getZ() + 16 + margin) {
                return true;
            }
        }
        return false;
    }

    private static boolean nearRoom(Minecraft client, DungeonLayout layout, int roomId, double margin) {
        return client.player != null && inTiles(layout.tiles(roomId), client.player.getX(), client.player.getZ(), margin);
    }

    /** Most progressed map state over the room's tiles, or -1 with no calibrated map. A test may force one. */
    static int roomState(DungeonLayout layout, int roomId, String name) {
        Integer forced = name == null ? null : FORCED_STATE.get(name);
        if (forced != null) {
            return forced;
        }
        int best = Integer.MAX_VALUE;
        for (int t : layout.tiles(roomId)) {
            int s = LiveMapFeature.mapStateAt(t);
            if (s < 0) {
                return -1;
            }
            best = Math.min(best, s);
        }
        return best == Integer.MAX_VALUE ? -1 : best;
    }

    static String stateName(int state) {
        if (state == LiveMapFeature.MAP_GREEN) return "green";
        if (state == LiveMapFeature.MAP_CLEARED) return "cleared";
        if (state == LiveMapFeature.MAP_DISCOVERED) return "discovered";
        if (state == LiveMapFeature.MAP_FAILED) return "failed";
        if (state == LiveMapFeature.MAP_UNOPENED) return "unopened";
        if (state == LiveMapFeature.MAP_UNDISCOVERED) return "undiscovered";
        return "nomap";
    }

    private static String driver() {
        if (System.currentTimeMillis() < automatedUntilMs && automatedBy != null) {
            return automatedBy;
        }
        if (Activities.isRunning("autoroutes")) {
            return "autoroutes";
        }
        // isBusy, not isActive: isActive drops two ticks after the last hop is SENT, before its landing comes back
        // (any real ping), while isBusy holds through the arrival sync.
        if (Activities.isRunning("mapwarps")
                || com.killer560.hub.livemap.autoclear.ClearExecutor.isActive()) {
            return "interactivemap";
        }
        return "manual";
    }

    private static Path path() {
        if (file == null) {
            file = ModPaths.config("killer560smod-autosecret/insta-clear.json");
        }
        return file;
    }

    private static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    private static synchronized void load() {
        if (loaded) {
            return;
        }
        try {
            if (STORE.load(path())) {
                LOGGER.info("[InstaClear] loaded {} observation(s) from {}", STORE.size(), path());
                if (STORE.migratedFrom() > 0) {
                    migrateFile(STORE.migratedFrom());
                }
            }
        } catch (Exception e) {
            // Keep the unreadable file: never overwrite evidence because one read failed.
            LOGGER.warn("[InstaClear] could not read {} - recording into a fresh file beside it", path(), e);
            file = path().resolveSibling("insta-clear.unreadable-" + System.currentTimeMillis() + ".json");
            STORE.fromJson(null);
        }
        loaded = true;
    }

    /** An older file was just migrated in memory: the original is copied aside unchanged first, then the migrated store is written over it. */
    private static void migrateFile(int fromVersion) {
        Path original = path();
        Path aside = original.resolveSibling("insta-clear.v" + fromVersion + "-" + System.currentTimeMillis() + ".json");
        try {
            java.nio.file.Files.copy(original, aside);
        } catch (Exception e) {
            // Without a copy the file is left as it was; the migration still applies in memory, and is redone at
            // the next load, but nothing is written over the only copy of his evidence.
            LOGGER.warn("[InstaClear] could not copy {} aside - leaving it unmigrated on disk", original, e);
            file = original.resolveSibling("insta-clear.unmigrated-" + System.currentTimeMillis() + ".json");
            return;
        }
        save();
        LOGGER.info("[InstaClear] migrated {} from version {} to {}: old failures are now LEGACY (not counted), Entrance"
                + " entries dropped; the original is kept as {}", original.getFileName(), fromVersion,
                InstaClearStore.VERSION, aside.getFileName());
    }

    /** Only the copy is made here (a close lands on the client tick); the JSON and the write run on the shared writer. */
    private static void save() {
        Path target = path();
        InstaClearStore copy = STORE.copy();
        Runnable write = () -> {
            try {
                copy.save(target);
            } catch (Exception e) {
                LOGGER.warn("[InstaClear] could not save {}", target, e);
            }
        };
        if (NEXT_SAVE.getAndSet(write) == null) {
            com.killer560.hub.shared.SharedWriter.submit(() -> NEXT_SAVE.getAndSet(null).run());
        }
    }

    private static List<String> summaryLines() {
        ensureLoaded();
        List<String> out = new ArrayList<>();
        List<String> rooms = STORE.roomNames();
        out.add(rooms.size() + " room(s), " + STORE.size() + " entr(ies) recorded; known = >= "
                + STORE.minSuccesses() + " insta clears and 0 failures; window " + STORE.windowSeconds() + " s");
        for (String room : rooms) {
            int ok = 0;
            int fail = 0;
            int other = 0;
            int known = 0;
            List<String> keys = STORE.keys(room);
            for (String key : keys) {
                int[] c = STORE.counts(room, key);
                ok += c[0];
                fail += c[1];
                other += c[2];
                if (STORE.known(room, key)) {
                    known++;
                }
            }
            long median = STORE.medianFlipMs(room, null);
            out.add(room + ": " + keys.size() + " entr(ies), " + ok + " insta / " + fail + " fail (" + other
                    + " not counted), median " + (median < 0 ? "-" : median + " ms") + ", known " + known);
        }
        return out;
    }

    // For the testkit's logic and sim cases (reflection). None of these is used by the mod itself.

    /** Points the store at {@code path} (any file) and loads it; null goes back to the real file. */
    public static void testUseFile(String path) {
        com.killer560.hub.shared.SharedWriter.drain(2000);
        file = path == null ? null : Path.of(path);
        loaded = false;
        PENDING.clear();
        ensureLoaded();
        // the load may migrate and save on SharedWriter; a test reads the file right after
        com.killer560.hub.shared.SharedWriter.drain(2000);
    }

    /** Overrides the dungeon map's state for a room by name ({@code LiveMapFeature.MAP_*}); null removes it. */
    public static void testForceMapState(String room, Integer state) {
        if (state == null) {
            FORCED_STATE.remove(room);
        } else {
            FORCED_STATE.put(room, state);
        }
    }

    public static void testClearForcedStates() {
        FORCED_STATE.clear();
    }

    /** Adds one closed observation, as if measured, and saves. {@code outcome} is an {@code Outcome} name. */
    public static void testAdd(String room, String key, String outcome, long flipMs) {
        ensureLoaded();
        InstaClearStore.Obs o = new InstaClearStore.Obs();
        o.t = System.currentTimeMillis();
        o.method = "test";
        o.driver = "test";
        o.outcome = InstaClearStore.Outcome.valueOf(outcome);
        o.flipMs = flipMs;
        STORE.add(room, key, o);
        save();
    }

    /** Sets the threshold N and saves. */
    public static void testSetMinSuccesses(int n) {
        ensureLoaded();
        STORE.setMinSuccesses(n);
        save();
    }

    public static void testSetWindowSeconds(int s) {
        ensureLoaded();
        STORE.setWindowSeconds(s);
        save();
    }

    /** Drops everything recorded (in memory and in the current file). */
    public static void testClearAll() {
        ensureLoaded();
        STORE.clear();
        PENDING.clear();
        save();
    }

    /** Waits until every queued save is on disk (the testkit reads the file right after a write). */
    public static void testFlush() {
        com.killer560.hub.shared.SharedWriter.drain(2000);
    }

    /** Reloads the current file from disk, as a restart would. */
    public static void testReload() {
        com.killer560.hub.shared.SharedWriter.drain(2000);
        loaded = false;
        ensureLoaded();
    }

    public static List<String> testSummaryLines() {
        return summaryLines();
    }

    /** Open observations as {@code room|key|method|stars|kills|driver|waiting} (waiting: flipped, looking for mobs). */
    public static List<String> testPending() {
        List<String> out = new ArrayList<>();
        for (Pending p : PENDING.values()) {
            out.add(p.room + "|" + p.key + "|" + p.obs.method + "|" + p.standsSeen.size() + "|" + p.killed.size()
                    + "|" + p.obs.driver + "|" + (p.flipAtMs >= 0));
        }
        return out;
    }

    /** How long a flip with no starred mob in sight waits to see them (default 60 s; not persisted). */
    public static void testSetVerifySeconds(int s) {
        verifySeconds = Math.max(1, s);
    }

    /** {@code {successes, failures, notCounted}} for one room + key. */
    public static int[] testCounts(String room, String key) {
        ensureLoaded();
        return STORE.counts(room, key);
    }

    /** The newest observation for one room as {@code room|key|json}, or null. */
    public static String testLastFor(String room) {
        String s = STORE.newestIn(room);
        return s == null ? null : room + "|" + s;
    }

    public static String testFilePath() {
        return path().toString();
    }

    public static int testSize() {
        ensureLoaded();
        return STORE.size();
    }
}
