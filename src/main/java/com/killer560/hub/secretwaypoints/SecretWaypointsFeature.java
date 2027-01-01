package com.killer560.hub.secretwaypoints;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McRender;

/**
 * Preloaded per-room secret waypoints. Every position comes from the room database
 * ({@link com.killer560.hub.roomdatabase}) once a room is identified and its rotation/corner found, transformed
 * with the same rotate+translate math as {@code ScanUtils.getRealCoord}.
 *
 * <p>Cost: the transformed boxes are built on the client tick at most once per second (or per 8 blocks of
 * movement), only for rooms within render distance; the per-frame path walks that snapshot with a squared-distance
 * test and one matrix push for the batch.
 *
 * <p>Mimics (cheat build only): a secret chest whose world block is a trapped chest is drawn red, one lookup per
 * chest secret in the current room (see {@link #addGroup}).
 */
public final class SecretWaypointsFeature {

    /** What a waypoint marks; only used to pick the HITBOX-mode box shape. */
    enum Kind {
        /** Vanilla chest block shape: 14/16 wide and deep, 14/16 tall, inset 1/16. */
        CHEST,
        /** A dropped item (secret item, redstone key): 0.25 cube on the floor. */
        ITEM,
        /** A secret bat: 0.5 wide and deep, 0.9 tall. */
        BAT,
        /** A floor {@code SkullBlock}'s real shape ({@code Block.box(4,0,4,12,8,12)}). */
        WITHER,
        /** Found live by the lever scan in {@link #rebuild}, not preloaded from the room database. */
        LEVER,
        /** Found from the room's blocks by {@link CryptScanner}; the box is the tomb itself. */
        CRYPT,
        PRINCE,
        /** A step of a community route: an etherwarp, a block to mine or a thing to click. */
        ROUTE
    }

    /** The name shown with Show Names on. */
    private static String labelFor(Kind kind, String group) {
        return switch (group) {
            case "key" -> "Redstone Key";
            case "lever" -> "Lever";
            default -> switch (kind) {
                case CHEST -> "Chest";
                case BAT -> "Bat";
                case ITEM -> "Item";
                case WITHER -> "Wither Essence";
                case LEVER -> "Lever";
                case CRYPT -> "Crypt";
                case PRINCE -> "Prince";
                case ROUTE -> "Route";
            };
        };
    }

    /** One ready-to-draw box. Built on the tick, consumed by {@link SecretWaypointsRenderer} on the frame. */
    public record Waypoint(AABB box, double centerX, double centerY, double centerZ,
                           float r, float g, float b, float a, BlockPos pos, Kind kind, String label) {
    }

    /** Secrets already taken in this run (room database positions); their waypoints are gone. Cleared on leaving the dungeon. */
    private static final java.util.Set<BlockPos> COLLECTED = new java.util.HashSet<>();
    /** Item entities lying at an ITEM waypoint, by entity id, to notice one being picked up (see {@link #watchPickups}). */
    private static final java.util.Map<Integer, WatchedItem> WATCHED_ITEMS = new java.util.HashMap<>();
    /** Dying bats near you last tick (id -> position), so each death counts once. */
    private static final java.util.Map<Integer, net.minecraft.world.phys.Vec3> NEAR_BATS = new java.util.HashMap<>();

    private static boolean wasInDungeon = false;
    /** The room cell the last tick stood in, to rebuild the moment it changes. */
    private static int lastRoomIdx = Integer.MIN_VALUE;
    private static int lastGeneration = 0;

    /** The per-tick snapshot the render path walks. Never rebuilt from inside a frame. */
    private static final List<Waypoint> CACHED = new ArrayList<>();
    /** Community route paths of the room, replaced whole on a rebuild (the frame may read it later than the tick). */
    private static volatile List<net.minecraft.world.phys.Vec3[]> routeLines = List.of();
    private static long cacheStampMs = 0L;
    private static double cacheX = Double.NaN;
    private static double cacheZ = Double.NaN;

    /** How long a snapshot may live before a room that has just been identified gets picked up. */
    private static final long CACHE_TTL_MS = 1000L;
    /** ...and how far the player may walk before it is rebuilt early. Squared. */
    private static final double CACHE_MOVE_SQ = 8.0 * 8.0;

    private SecretWaypointsFeature() {
    }

    /** Whether this room's waypoints render: whether the feature is on. */
    public static boolean isRoomShown(String roomName) {
        SecretWaypointsConfig c = SecretWaypointsConfig.getInstance();
        return roomName != null && (c.isEnabled() || c.isCommunityRoutes());
    }

    /** Forces the next client tick to rebuild the waypoint snapshot (config change, room toggle, world change). */
    public static void invalidateCache() { cacheStampMs = 0L; }

    public static void register() {
        SecretWaypointsRenderer.init();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("SecretWaypointsFeature", client -> tick()));
        com.killer560.hub.util.ChatObserver.subscribe(SecretWaypointsFeature::onChat);
        // Must run late in the frame: anything drawn after this pass covers through-walls boxes again.
        LevelRenderEvents.COLLECT_SUBMITS.register(SecretWaypointsFeature::onWorldRender);
        // A chest, wither essence or redstone key is taken by right-clicking its waypoint's block.
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() && hit != null) {
                markCollected(hit.getBlockPos(), null, 0);
            }
            return net.minecraft.world.InteractionResult.PASS;
        });
    }

    /**
     * Marks a secret taken. {@code kind == null}: the exact block (a click). ITEM / BAT: the nearest waypoint of
     * that kind within {@code maxDist} blocks of where it happened (an item can be kicked around, a bat flies
     * before it dies).
     */
    private static void markCollected(BlockPos pos, Kind kind, double maxDist) {
        Waypoint best = null;
        double bestSq = maxDist * maxDist;
        for (Waypoint w : CACHED) {
            if (w.kind() == Kind.CRYPT || w.kind() == Kind.PRINCE) {
                continue; // opened by a Superboom, not a click
            }
            if (kind == null) {
                if (w.pos().equals(pos)) {
                    best = w;
                    break;
                }
                continue;
            }
            if (w.kind() != kind || COLLECTED.contains(w.pos())) continue;
            double d = w.pos().distSqr(pos);
            if (d <= bestSq) {
                bestSq = d;
                best = w;
            }
        }
        if (best != null && COLLECTED.add(best.pos())) {
            if (kind == null && best.kind() == Kind.CHEST) {
                clickedChest = best.pos();
                clickedChestMs = System.currentTimeMillis();
            }
            LOGGER.info("[SecretWaypoints] collected: {} at {} by {} (event at {}, radius {})", best.label(),
                    best.pos().toShortString(), kind == null ? "block click" : kind.name().toLowerCase(java.util.Locale.ROOT),
                    pos.toShortString(), maxDist);
            invalidateCache();
        }
    }

    /** The chest waypoint last taken by a click, put back if Hypixel answers that it is locked. */
    private static BlockPos clickedChest;
    private static long clickedChestMs;

    /** Last value logged per key, so a decision logs only when it changes. Cleared on a new run. */
    private static final java.util.Map<String, String> NOTED = new java.util.HashMap<>();

    /** Whether {@code value} differs from what was last logged under {@code key} (and records it). */
    private static boolean changed(String key, String value) {
        if (NOTED.size() > 2048) {
            NOTED.clear();
        }
        return !value.equals(NOTED.put(key, value));
    }

    /**
     * The dungeon sim collected a wither essence at {@code pos}. A buried essence sits up to two blocks above its
     * database position and would miss the click callback's exact-block match, hence the nearest WITHER waypoint
     * within three blocks.
     */
    public static void markSimEssenceCollected(BlockPos pos) { markCollected(pos, Kind.WITHER, 3.0); }

    /** An item entity lying at an ITEM waypoint: which waypoint, and where the item was last seen. */
    private record WatchedItem(BlockPos waypoint, net.minecraft.world.phys.Vec3 lastPos) {
    }

    /** How far from its waypoint an item entity may lie and still be that secret. */
    private static final double ITEM_AT_WAYPOINT = 2.5;
    /** An item that leaves the client this close to you was removed by the server, not dropped from tracking. */
    private static final double ITEM_GONE_RANGE = 24.0;

    /**
     * Items picked up and bats killed.
     *
     * <p>Items: the server's removal reaches the client a round trip after the pickup, by which time a warp may have
     * carried the player away, so each item entity lying at an ITEM waypoint is watched by id and the waypoint goes
     * when that entity is REMOVED from the level, within {@link #ITEM_GONE_RANGE}. A teammate taking it hides it too.
     */
    private static void watchPickups(Minecraft client) {
        if (client.level == null || client.player == null) {
            WATCHED_ITEMS.clear();
            NEAR_BATS.clear();
            return;
        }
        var player = client.player;
        // Before the empty-snapshot return: leaving the room empties the snapshot, and a watched item's removal
        // arrives a round trip later.
        watchItems(client);
        if (CACHED.isEmpty()) {
            NEAR_BATS.clear();
            return;
        }
        // With no bat waypoint standing the entity query is skipped.
        boolean anyBat = false;
        for (Waypoint w : CACHED) {
            if (w.kind() == Kind.BAT && !COLLECTED.contains(w.pos())) {
                anyBat = true;
                break;
            }
        }
        if (!anyBat) {
            NEAR_BATS.clear();
            return;
        }
        AABB around = player.getBoundingBox().inflate(8.0);
        // A bat that flies out of range also leaves the entity list, so only one seen DYING counts, once.
        java.util.Map<Integer, net.minecraft.world.phys.Vec3> bats = SCRATCH_BATS;
        bats.clear();
        for (var e : client.level.getEntitiesOfClass(net.minecraft.world.entity.ambient.Bat.class, around.inflate(8.0))) {
            if (e.isDeadOrDying()) {
                if (!NEAR_BATS.containsKey(e.getId())) {
                    markCollected(e.blockPosition(), Kind.BAT, 12.0);
                }
                bats.put(e.getId(), e.position());
            }
        }
        NEAR_BATS.clear();
        NEAR_BATS.putAll(bats);
    }

    /** How far from an ITEM waypoint a picked-up item may have lain. */
    private static final double ITEM_TAKEN_RADIUS = 5.0;

    /**
     * An item entity was picked up (take-item packet, for the player or a teammate; main thread, before vanilla removes
     * it). A watched item marks its own waypoint; one never watched (it lay further than {@link #ITEM_AT_WAYPOINT}
     * from its database spot) marks the nearest ITEM waypoint within {@link #ITEM_TAKEN_RADIUS}.
     */
    public static void onItemTaken(net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket packet,
                                   net.minecraft.client.multiplayer.ClientLevel level) {
        if (level == null || !DungeonState.isInDungeon()
                || com.killer560.hub.dungeon.SecretDrops.chestOf(packet.getItemId()) != null) return;
        WatchedItem watched = WATCHED_ITEMS.get(packet.getItemId());
        if (watched != null) {
            if (COLLECTED.add(watched.waypoint())) {
                LOGGER.info("[SecretWaypoints] collected: item at {} - item entity {} picked up",
                        watched.waypoint().toShortString(), packet.getItemId());
                invalidateCache();
            }
            return;
        }
        var entity = level.getEntity(packet.getItemId());
        if (entity instanceof net.minecraft.world.entity.item.ItemEntity) {
            markCollected(entity.blockPosition(), Kind.ITEM, ITEM_TAKEN_RADIUS);
        }
    }

    /** See {@link #watchPickups}: follow every item entity lying at an ITEM waypoint by id until it is removed. */
    private static void watchItems(Minecraft client) {
        var level = client.level;
        var player = client.player;
        java.util.Map<Integer, WatchedItem> next = SCRATCH_ITEMS;
        next.clear();
        double goneSq = ITEM_GONE_RANGE * ITEM_GONE_RANGE;
        boolean changed = false;
        for (var watched : WATCHED_ITEMS.entrySet()) {
            WatchedItem w = watched.getValue();
            if (COLLECTED.contains(w.waypoint())) continue;
            var entity = level.getEntity(watched.getKey());
            if (entity instanceof net.minecraft.world.entity.item.ItemEntity && !entity.isRemoved()) {
                next.put(watched.getKey(), new WatchedItem(w.waypoint(), entity.position()));
            } else if (player.position().distanceToSqr(w.lastPos()) <= goneSq && COLLECTED.add(w.waypoint())) {
                LOGGER.info("[SecretWaypoints] collected: item at {} - item entity {} removed {} blocks from you",
                        w.waypoint().toShortString(), watched.getKey(),
                        String.format(java.util.Locale.ROOT, "%.1f", Math.sqrt(player.position().distanceToSqr(w.lastPos()))));
                changed = true;
            }
        }
        for (Waypoint w : CACHED) {
            if (w.kind() != Kind.ITEM || COLLECTED.contains(w.pos())) continue;
            AABB at = new AABB(w.pos()).inflate(ITEM_AT_WAYPOINT);
            for (var e : level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, at)) {
                if (com.killer560.hub.dungeon.SecretDrops.chestOf(e.getId()) == null) {
                    next.putIfAbsent(e.getId(), new WatchedItem(w.pos(), e.position()));
                }
            }
        }
        WATCHED_ITEMS.clear();
        WATCHED_ITEMS.putAll(next);
        if (changed) {
            invalidateCache();
        }
    }

    private static final java.util.Map<Integer, WatchedItem> SCRATCH_ITEMS = new java.util.HashMap<>();
    private static final java.util.Map<Integer, net.minecraft.world.phys.Vec3> SCRATCH_BATS = new java.util.HashMap<>();

    private static void tick() {
        boolean inDungeon = DungeonState.isInDungeon();
        // A new run without leaving also resets: a sim rebuild puts secrets back on the same blocks.
        int generation = DungeonModel.resetGeneration();
        boolean newRun = generation != lastGeneration;
        lastGeneration = generation;
        if ((!inDungeon && wasInDungeon && !DungeonRun.holding()) || newRun) {
            LOGGER.info("[SecretWaypoints] run state cleared: reason={} collected={} crypts={} leverChunks={} generation={}",
                    newRun ? "new run (map reset generation)" : "left the dungeon", COLLECTED.size(), CRYPTS.size(),
                    LEVERS_BY_CHUNK.size(), generation);
            NOTED.clear();
            lastLoggedFrame = null;
            COLLECTED.clear();
            CRYPTS.clear();
            CRYPT_SCANS.clear();
            cryptJob = null;
            LEVERS_BY_CHUNK.clear();
            WATCHED_ITEMS.clear();
            princeFallen = false;
            invalidateCache();
        }
        wasInDungeon = inDungeon;
        // A new room rebuilds at once, so the room just left stops drawing.
        int roomNow = inDungeon ? DungeonModel.currentRoomIndex() : -1;
        boolean roomChanged = roomNow != lastRoomIdx;
        int roomBefore = lastRoomIdx;
        if (roomChanged) {
            lastRoomIdx = roomNow;
            invalidateCache();
        }
        scanCrypts(inDungeon);
        refreshCacheIfStale(inDungeon);
        dropOpenedCrypts(Minecraft.getInstance());
        watchPickups(Minecraft.getInstance());
        if (inDungeon && SecretWaypointsConfig.getInstance().isEnabled()) {
            if (roomChanged) {
                logRoomChange(roomBefore, roomNow);
            }
            watchStrayWaypoints(roomNow);
        }
    }


    /** When the last room change was logged (at most one line a second). */
    private static long lastRoomLogMs = 0L;
    static final long ROOM_LOG_GAP_MS = 1000L;
    /** The room last left, and until when its waypoints are watched for still being drawn. */
    private static int leftRoomIdx = -1;
    private static long strayWatchUntilMs = 0L;
    private static boolean strayLogged = false;
    static final long STRAY_WATCH_MS = 5000L;

    private static String roomNameAt(int idx) {
        if (idx < 0) return "none";
        try {
            String name = com.killer560.hub.dungeon.SimHooks.isActive()
                    ? com.killer560.hub.dungeon.SimHooks.roomNameAtCell(idx)
                    : java.util.Optional.ofNullable(DungeonModel.roomEntryAt(idx)).map(e -> e.name).orElse(null);
            return name == null ? "unidentified" : name;
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    /** Waypoints in the snapshot whose box center lies outside room {@code idx}'s world bounds (none when it has none). */
    private static List<Waypoint> outsideRoom(int idx) {
        List<Waypoint> out = new ArrayList<>();
        int[] b = idx < 0 ? null : DungeonModel.roomWorldBounds(idx);
        for (Waypoint w : CACHED) {
            if (b == null || w.centerX() < b[0] - 1 || w.centerX() > b[2] + 2 || w.centerZ() < b[1] - 1
                    || w.centerZ() > b[3] + 2) {
                out.add(w);
            }
        }
        return out;
    }

    private static String describe(List<Waypoint> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(8, list.size()); i++) {
            Waypoint w = list.get(i);
            sb.append(i == 0 ? "" : ", ").append(w.kind()).append('@').append(w.pos().toShortString());
        }
        if (list.size() > 8) {
            sb.append(", +").append(list.size() - 8).append(" more");
        }
        return sb.toString();
    }

    /** Logs each room change: rooms left and entered, the snapshot size and how many waypoints lie outside the new room. Logging only. */
    private static void logRoomChange(int from, int to) {
        leftRoomIdx = from;
        strayWatchUntilMs = System.currentTimeMillis() + STRAY_WATCH_MS;
        strayLogged = false;
        long now = System.currentTimeMillis();
        if (now - lastRoomLogMs < ROOM_LOG_GAP_MS) return;
        lastRoomLogMs = now;
        List<Waypoint> stray = outsideRoom(to);
        LOGGER.info("[SecretWaypoints] room change {} ({}) -> {} ({}): snapshot {} waypoint(s), {} outside the room he is in{}",
                from, roomNameAt(from), to, roomNameAt(to), CACHED.size(), stray.size(),
                stray.isEmpty() ? "" : ": " + describe(stray));
    }

    /** For {@link #STRAY_WATCH_MS} after a room change, logs once when the snapshot holds a waypoint outside the current room. Logging only. */
    private static void watchStrayWaypoints(int roomNow) {
        if (strayLogged || strayWatchUntilMs == 0L || System.currentTimeMillis() > strayWatchUntilMs || CACHED.isEmpty()) return;
        List<Waypoint> stray = outsideRoom(roomNow);
        if (stray.isEmpty()) return;
        strayLogged = true;
        LOGGER.info("[SecretWaypoints] still drawing {} waypoint(s) outside room {} ({}) after leaving room {} ({}): {}",
                stray.size(), roomNow, roomNameAt(roomNow), leftRoomIdx, roomNameAt(leftRoomIdx), describe(stray));
    }

    /** Rebuilds {@link #CACHED} at most once per {@link #CACHE_TTL_MS} / {@link #CACHE_MOVE_SQ}, on the tick. */
    private static void refreshCacheIfStale(boolean inDungeon) {
        SecretWaypointsConfig cfg = SecretWaypointsConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (!(cfg.isEnabled() || cfg.isCommunityRoutes()) || !inDungeon || client.player == null) {
            String why = !(cfg.isEnabled() || cfg.isCommunityRoutes()) ? "feature off" : !inDungeon ? "not in a dungeon" : "no player";
            if (changed("idle", why)) {
                LOGGER.info("[SecretWaypoints] no waypoints: {}", why);
            }
            CACHED.clear();
            routeLines = List.of();
            cacheStampMs = 0L;
            return;
        }
        double px = client.player.getX();
        double pz = client.player.getZ();
        long now = System.currentTimeMillis();
        double movedSq = Double.isNaN(cacheX) ? Double.MAX_VALUE
                : (px - cacheX) * (px - cacheX) + (pz - cacheZ) * (pz - cacheZ);
        if (cacheStampMs != 0L && now - cacheStampMs < CACHE_TTL_MS && movedSq < CACHE_MOVE_SQ) return;
        if (changed("idle", "active")) {
            LOGGER.info("[SecretWaypoints] active: in a dungeon with the feature on");
        }
        cacheStampMs = now;
        cacheX = px;
        cacheZ = pz;
        rebuild(cfg, px, pz);
        int[] byKind = new int[Kind.values().length];
        for (Waypoint w : CACHED) {
            byKind[w.kind().ordinal()]++;
        }
        String counts = "room=" + DungeonModel.currentRoomIndex() + " chest=" + byKind[Kind.CHEST.ordinal()]
                + " item=" + byKind[Kind.ITEM.ordinal()] + " bat=" + byKind[Kind.BAT.ordinal()]
                + " wither=" + byKind[Kind.WITHER.ordinal()] + " lever=" + byKind[Kind.LEVER.ordinal()]
                + " crypt=" + byKind[Kind.CRYPT.ordinal()] + " prince=" + byKind[Kind.PRINCE.ordinal()]
                + " collected=" + COLLECTED.size();
        if (changed("rebuild", counts)) {
            LOGGER.debug("[SecretWaypoints] waypoints changed: {}", counts);
        }
    }

    private static void rebuild(SecretWaypointsConfig cfg, double px, double pz) {
        CACHED.clear();
        routeLines = List.of();
        // Only the room you stand in, by instance not name (a run can hold two rooms of one template). Rooms
        // spanning several tiles are listed once per tile, so duplicate positions are skipped.
        int currentIdx = DungeonModel.currentRoomIndex();
        if (changed("currentRoom", String.valueOf(currentIdx))) {
            LOGGER.debug("[SecretWaypoints] current room index now {}{}", currentIdx,
                    currentIdx < 0 ? " - not in a known room (boss, corridor or unmapped cell): no waypoints" : "");
        }
        if (currentIdx < 0) return;
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        // In the sim the rooms come from the sim (it has no map item), using the corner it placed the secrets at.
        boolean sim = com.killer560.hub.dungeon.SimHooks.isActive();
        java.util.List<int[]> rooms = sim
                ? com.killer560.hub.dungeon.SimHooks.identifiedRoomsWithRotation()
                : DungeonModel.identifiedRoomsWithRotation();
        boolean anyCell = false;
        for (int[] room : rooms) {
            RoomEntry entry = sim
                    ? com.killer560.hub.dungeon.SimHooks.roomEntryAt(room[0])
                    : DungeonModel.roomEntryAt(room[0]);
            boolean hasCell = sim
                    ? com.killer560.hub.dungeon.SimHooks.roomHasCell(room[0], currentIdx)
                    : roomHasCell(room[0], currentIdx);
            anyCell |= hasCell;
            if (entry == null || entry.secretCoords == null || !isRoomShown(entry.name) || !hasCell) {
                // Only the current room is logged: every other room fails hasCell on every rebuild.
                if (hasCell) {
                    String why = entry == null ? "no room database entry" : entry.secretCoords == null
                            ? "entry " + entry.name + " has no secret coords" : "room not shown";
                    if (changed("skip:" + room[0], why)) {
                        LOGGER.info("[SecretWaypoints] current room main={} skipped: {} (sim={} clay={},{} rotation={})",
                                room[0], why, sim, room[1], room[2], room[3]);
                    }
                }
                continue;
            }
            int clayX = room[1];
            int clayZ = room[2];
            int rotation = room[3];
            logRoomFrame(entry.name, clayX, clayZ, rotation);
            if (changed("frameSrc:" + room[0], entry.name + "|" + clayX + "|" + clayZ + "|" + rotation)) {
                LOGGER.info("[SecretWaypoints] room matched: {} main={} current={} source={} secrets chest={} item={} wither={} bat={} key={}",
                        entry.name, room[0], currentIdx, sim ? "sim room index" : "live map (identified + rotation found)",
                        sizeOf(entry.secretCoords.chest), sizeOf(entry.secretCoords.item),
                        sizeOf(entry.secretCoords.wither), sizeOf(entry.secretCoords.bat),
                        sizeOf(entry.secretCoords.redstoneKey));
            }
            if (cfg.isEnabled()) {
                addGroup(com.killer560.hub.secrets.TicTacToeSecret.chests(entry, clayX, clayZ, rotation), clayX, clayZ, rotation,
                        cfg.getChestColor(), Kind.CHEST, "chest", cfg, seen);
                addGroup(entry.secretCoords.item, clayX, clayZ, rotation, cfg.getItemColor(), Kind.ITEM, "item", cfg, seen);
                addGroup(entry.secretCoords.wither, clayX, clayZ, rotation, cfg.getWitherColor(), Kind.WITHER, "wither", cfg, seen);
                addGroup(entry.secretCoords.bat, clayX, clayZ, rotation, cfg.getBatColor(), Kind.BAT, "bat", cfg, seen);
                addGroup(entry.secretCoords.redstoneKey, clayX, clayZ, rotation, cfg.getRedstoneKeyColor(), Kind.ITEM, "key", cfg, seen);
            }
            addCommunityRoute(entry.name, clayX, clayZ, rotation, cfg);
        }
        if (changed("anyCell:" + currentIdx, anyCell + "|" + rooms.size())) {
            if (!anyCell) {
                LOGGER.info("[SecretWaypoints] current room {} is not among the {} identified rooms with a rotation (sim={})"
                        + " - no database waypoints until it is identified and its corner found", currentIdx, rooms.size(), sim);
            }
        }
        // Levers are not in the room database, so scanned live. currentIdx is -1 in boss, so this is clear-only.
        if (!cfg.isEnabled()) return;
        scanLevers(cfg, currentIdx, seen);
        addCrypts(cfg, currentIdx);
    }

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-secretwaypoints");

    private static int sizeOf(List<?> list) { return list == null ? 0 : list.size(); }

    /** The room frame last logged, so the line is written once per room entry (and again if the frame changes). */
    private static String lastLoggedFrame;

    /** One INFO line per room entry: which room, and the rotation and clay origin its waypoints are placed from. */
    private static void logRoomFrame(String name, int clayX, int clayZ, int rotation) {
        String key = name + "|" + clayX + "|" + clayZ + "|" + rotation;
        if (key.equals(lastLoggedFrame)) return;
        lastLoggedFrame = key;
        LOGGER.info("[SecretWaypoints] Room {} - rotation {}, origin (clay) {},{}", name, rotation, clayX, clayZ);
    }

    /** One crypt or prince seen this run, keyed by {@link CryptScanner.Found#anchor}. */
    private static final class CryptState {
        final CryptScanner.Found found;
        /** Blown open: never drawn again this run. */
        boolean done;

        CryptState(CryptScanner.Found found) {
            this.found = found;
        }
    }

    /** Every crypt and prince seen this run. Cleared on leaving the dungeon, like {@link #COLLECTED}. */
    private static final java.util.Map<BlockPos, CryptState> CRYPTS = new java.util.HashMap<>();

    /** The levers each chunk held when it was last READ (chunk key -> lever positions inside the scanned band), so a
     *  chunk the client has let go of - which reads as air - keeps showing what was really there. */
    private static final java.util.Map<Long, List<BlockPos>> LEVERS_BY_CHUNK = new java.util.HashMap<>();

    /**
     * A scanned room is read again after 1 s, then 2, 4, 8 and every 10 while nothing new turns up (its blocks can
     * still be arriving at first), or as soon as more of its chunks are loaded.
     */
    private static final long CRYPT_RESCAN_MIN_MS = 1_000L;
    private static final long CRYPT_RESCAN_MAX_MS = 10_000L;
    private static final long CRYPT_SCAN_NANOS_PER_TICK = 3_000_000L;
    /** Room corner -> {when it was last read whole, how many of its chunks were loaded then, wait before the next}. */
    private static final java.util.Map<Long, long[]> CRYPT_SCANS = new java.util.HashMap<>();
    private static CryptScanner.Job cryptJob;
    private static int cryptJobChunks;
    /** Whole-room reads finished, for the testkit. */
    private static int cryptScans;

    /** Finds the current room's tombs into {@link #CRYPTS}, a few milliseconds a tick. */
    private static void scanCrypts(boolean inDungeon) {
        SecretWaypointsConfig cfg = SecretWaypointsConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        int room = inDungeon && cfg.isEnabled() && (cfg.isShowCrypts() || cfg.isShowPrinces()) && client.level != null
                && client.player != null ? DungeonModel.currentRoomIndex() : -1;
        int[] bounds = room < 0 ? null : DungeonModel.roomWorldBounds(room);
        if (bounds == null) {
            cryptJob = null;
            return;
        }
        long key = ((long) bounds[0] << 32) ^ (bounds[1] & 0xFFFFFFFFL);
        if (cryptJob == null || cryptJob.level != client.level || !java.util.Arrays.equals(cryptJob.bounds, bounds)) {
            int loaded = 0;
            for (int cx = bounds[0] >> 4; cx <= bounds[2] >> 4; cx++) {
                for (int cz = bounds[1] >> 4; cz <= bounds[3] >> 4; cz++) {
                    if (com.killer560.hub.util.ClientChunks.isLoaded(client.level, cx, cz)) loaded++;
                }
            }
            long[] last = CRYPT_SCANS.get(key);
            if (last != null && last[1] == loaded && System.currentTimeMillis() - last[0] < last[2]) {
                cryptJob = null;
                return;
            }
            if (last == null) {
                LOGGER.info("[SecretWaypoints] crypt scan on room {} bounds={},{}..{},{}", room, bounds[0], bounds[1],
                        bounds[2], bounds[3]);
            }
            cryptJob = new CryptScanner.Job(client.level, bounds);
            cryptJobChunks = loaded;
        }
        List<CryptScanner.Found> found = cryptJob.step(CRYPT_SCAN_NANOS_PER_TICK);
        if (found == null) return;
        cryptJob = null;
        cryptScans++;
        boolean added = false;
        for (CryptScanner.Found f : found) {
            if (f.type() == CryptScanner.Type.PRINCE) {
                // A crypt whose lid turns out to have the prince's gold beside it (CryptScanner.goldBeside) is that prince:
                // drop the crypt this run already holds for the same blocks, unless it was already opened.
                java.util.Set<BlockPos> mine = new java.util.HashSet<>(f.blocks());
                added |= CRYPTS.entrySet().removeIf(e -> !e.getValue().done && e.getValue().found.type() == CryptScanner.Type.CRYPT
                        && !java.util.Collections.disjoint(mine, e.getValue().found.blocks()));
            }
            if (CRYPTS.putIfAbsent(f.anchor(), new CryptState(f)) == null) {
                added = true;
                LOGGER.info("[SecretWaypoints] {} added for the run: anchor={} blocks={} box={},{},{}..{},{},{}", f.type(),
                        f.anchor().toShortString(), f.blocks().size(), f.minX(), f.minY(), f.minZ(), f.maxX(), f.maxY(),
                        f.maxZ());
            }
        }
        long[] last = CRYPT_SCANS.get(key);
        CRYPT_SCANS.put(key, new long[]{System.currentTimeMillis(), cryptJobChunks,
                added || last == null ? CRYPT_RESCAN_MIN_MS : Math.min(last[2] * 2, CRYPT_RESCAN_MAX_MS)});
        if (added) {
            invalidateCache();
        }
    }

    /**
     * Crypt and prince waypoints: same rules as every other waypoint here, but positions come from the room's blocks
     * (see {@link CryptScanner}). A shut tomb is drawn; once most of its blocks are gone the waypoint goes for the run.
     */
    private static void addCrypts(SecretWaypointsConfig cfg, int currentIdx) {
        boolean crypts = cfg.isShowCrypts();
        boolean princes = cfg.isShowPrinces();
        Minecraft client = Minecraft.getInstance();
        if ((!crypts && !princes) || client.level == null) {
            if (changed("crypts", "off")) {
                LOGGER.info("[SecretWaypoints] crypt scan skipped: showCrypts={} showPrinces={} level={}", crypts, princes,
                        client.level != null);
            }
            return;
        }
        int[] bounds = DungeonModel.roomWorldBounds(currentIdx);
        if (bounds == null) {
            if (changed("crypts", "nobounds:" + currentIdx)) {
                LOGGER.info("[SecretWaypoints] crypt scan skipped: room {} has no world bounds yet", currentIdx);
            }
            return;
        }
        boolean cryptsDone = crypts && cryptsEnough(cfg, client);
        boolean princesDone = princes && princesEnough(cfg);
        for (CryptState s : CRYPTS.values()) {
            CryptScanner.Found f = s.found;
            if (s.done || f.maxX() < bounds[0] || f.minX() > bounds[2] || f.maxZ() < bounds[1] || f.minZ() > bounds[3]) continue;
            boolean isPrince = f.type() == CryptScanner.Type.PRINCE;
            if (isPrince ? !princes || princesDone : !crypts || cryptsDone) continue;
            if (judgeOpened(client, s)) continue;
            int argb = isPrince ? cfg.getPrinceColor() : cfg.getCryptColor();
            float a = ((argb >> 24) & 0xFF) / 255f;
            float r = ((argb >> 16) & 0xFF) / 255f;
            float g = ((argb >> 8) & 0xFF) / 255f;
            float b = (argb & 0xFF) / 255f;
            if (a <= 0f) {
                a = 1f;
            }
            // The tomb as it stands, legs to tallest top.
            double[] tb = CryptScanner.tombBox(client.level, f);
            AABB box = new AABB(tb[0], tb[1], tb[2], tb[3], tb[4], tb[5]);
            Kind kind = isPrince ? Kind.PRINCE : Kind.CRYPT;
            CACHED.add(new Waypoint(box,
                    (box.minX + box.maxX) * 0.5, (box.minY + box.maxY) * 0.5, (box.minZ + box.maxZ) * 0.5,
                    r, g, b, a, f.anchor(), kind, labelFor(kind, "")));
        }
    }

    /**
     * Whether a crypt or prince has been blown open (and marks it done for the run when it has).
     *
     * <p>A tomb in an unloaded chunk reads as air, so unknown is not opened: while any of it is unloaded it keeps its
     * last state and is not judged. Blown open means gone for the run, at once.
     */
    private static boolean judgeOpened(Minecraft client, CryptState s) {
        if (s.done) return true;
        CryptScanner.Found f = s.found;
        boolean readable = com.killer560.hub.util.ClientChunks.allLoaded(client.level, f.minX(), f.minZ(),
                f.maxX(), f.maxZ());
        if (!readable) {
            if (changed("unreadable:" + f.anchor().toShortString(), "y")) {
                LOGGER.info("[SecretWaypoints] {} at {} not judged: part of it is in an unloaded chunk, keeps its last state",
                        f.type(), f.anchor().toShortString());
            }
            return false;
        }
        NOTED.remove("unreadable:" + f.anchor().toShortString());
        int standing = 0;
        for (BlockPos p : f.blocks()) {
            if (CryptScanner.stillThere(client.level, f.type(), p)) {
                standing++;
            }
        }
        if (standing * 2 < f.blocks().size()) {
            LOGGER.info("[SecretWaypoints] {} at {} opened: standing={} of {} blocks - hidden for the run", f.type(),
                    f.anchor().toShortString(), standing, f.blocks().size());
            s.done = true;
            return true;
        }
        return false;
    }

    /**
     * The snapshot is rebuilt once a second, so every tick each crypt and prince waypoint in it is judged again (a few
     * dozen block reads) and an opened one leaves that tick.
     */
    private static void dropOpenedCrypts(Minecraft client) {
        if (client.level == null || CACHED.isEmpty()) return;
        boolean any = false;
        for (Waypoint w : CACHED) {
            if (w.kind() == Kind.CRYPT || w.kind() == Kind.PRINCE) {
                any = true;
                break;
            }
        }
        if (!any) return;
        java.util.Set<BlockPos> gone = new java.util.HashSet<>();
        for (Waypoint w : CACHED) {
            if (w.kind() != Kind.CRYPT && w.kind() != Kind.PRINCE) continue;
            CryptState s = CRYPTS.get(w.pos());
            if (s == null || judgeOpened(client, s)) {
                gone.add(w.pos());
            }
        }
        if (!gone.isEmpty()) {
            CACHED.removeIf(w -> (w.kind() == Kind.CRYPT || w.kind() == Kind.PRINCE) && gone.contains(w.pos()));
        }
    }

    /** The tab list's "Crypts:" at or over this hides the crypt waypoints when {@code hideCryptsAfterFive} is on. */
    static final int CRYPTS_ENOUGH = 5;

    /** "A Prince falls. +1 Bonus Score" was said this run (cleared with the rest of the run state). */
    private static boolean princeFallen = false;

    /** No crypt waypoints once 5 crypts are counted. */
    private static boolean cryptsEnough(SecretWaypointsConfig cfg, Minecraft client) {
        if (!cfg.isHideCryptsAfterFive()) return false;
        int n = com.killer560.hub.modules.Modules.installed("scorecalc") ? com.killer560.hub.scorecalc.ScoreCalculatorFeature.tabCrypts(client) : -1;
        boolean enough = n >= CRYPTS_ENOUGH;
        if (changed("cryptsEnough", String.valueOf(enough))) {
            LOGGER.info("[SecretWaypoints] crypt waypoints {}: tab Crypts={}", enough ? "hidden (5 counted)" : "shown", n);
        }
        return enough;
    }

    /** No prince waypoints once a prince has fallen. A party mate's kill counts (the bonus line goes to the party; Party Interop's flag too). */
    private static boolean princesEnough(SecretWaypointsConfig cfg) {
        if (!cfg.isHidePrincesAfterOne()) return false;
        boolean enough = princeFallen
                || com.killer560.hub.interop.PartyInteropState.flag(com.killer560.hub.interop.PartyInteropState.Flag.PRINCE_KILLED);
        if (changed("princesEnough", String.valueOf(enough))) {
            LOGGER.info("[SecretWaypoints] prince waypoints {}", enough ? "hidden (a prince has fallen)" : "shown");
        }
        return enough;
    }

    private static void onChat(net.minecraft.network.chat.Component message) {
        if (clickedChest != null && System.currentTimeMillis() - clickedChestMs <= 1500L
                && com.killer560.hub.util.ChestWindows.LOCKED_LINE.equals(
                com.killer560.hub.util.ChatObserver.strip(message).trim())) {
            COLLECTED.remove(clickedChest);
            LOGGER.info("[SecretWaypoints] chest at {} was locked: waypoint back", clickedChest.toShortString());
            clickedChest = null;
            invalidateCache();
        }
        if (!princeFallen && DungeonState.isInDungeon()
                && com.killer560.hub.scorecalc.ScoreCalculator.PRINCE_KILLED.matcher(
                com.killer560.hub.util.ChatObserver.strip(message).trim()).matches()) {
            princeFallen = true;
            LOGGER.info("[SecretWaypoints] a prince has fallen this run");
            invalidateCache();
        }
    }

    /**
     * The room database's ITEM secrets of the room he stands in, as world blocks - by the same rooms, corner and rotation
     * the waypoints are drawn from, whether or not the waypoints are on. For Auto Secret, which waits at a route's end
     * for an item it stands by (an item secret appears only once he has been near it a moment, and is picked up a moment
     * after that). Client thread.
     */
    public static List<BlockPos> currentRoomItemSecrets() { return currentRoomSecrets((e, r) -> e.secretCoords.item, true); }

    /**
     * The room database's CHEST secrets of the room he stands in, as world blocks (the same rooms, corner and rotation as
     * {@link #currentRoomItemSecrets}). For Auto Secret's last-node wait: a secret chest is not there until he has been
     * near it a moment (chests spawn in like bats), so at a route's end one in reach can still be air. Client thread.
     */
    public static List<BlockPos> currentRoomChestSecrets() {
        return currentRoomSecrets((e, r) -> com.killer560.hub.secrets.TicTacToeSecret.chests(e, r[1], r[2], r[3]), false);
    }

    /** The room database's wither essences of the room he stands in, as world blocks ({@link #currentRoomChestSecrets}). Client thread. */
    public static List<BlockPos> currentRoomEssenceSecrets() { return currentRoomSecrets((e, r) -> e.secretCoords.wither, false); }

    /** The room database's bats of the room he stands in, as world blocks ({@link #currentRoomChestSecrets}). Client thread. */
    public static List<BlockPos> currentRoomBatSecrets() { return currentRoomSecrets((e, r) -> e.secretCoords.bat, false); }

    /** Every chest, item, essence, bat and redstone key spot of the room he stands in, as world blocks. Client thread. */
    public static List<BlockPos> currentRoomSecretSpots() {
        List<BlockPos> out = currentRoomItemSecrets();
        out.addAll(currentRoomChestSecrets());
        out.addAll(currentRoomEssenceSecrets());
        out.addAll(currentRoomBatSecrets());
        out.addAll(currentRoomSecrets((e, r) -> e.secretCoords.redstoneKey, false));
        return out;
    }

    private static List<BlockPos> currentRoomSecrets(
            java.util.function.BiFunction<RoomEntry, int[], List<RoomEntry.Pos>> kind, boolean items) {
        List<BlockPos> out = new ArrayList<>();
        int currentIdx = DungeonModel.currentRoomIndex();
        if (currentIdx < 0) return out;
        boolean sim = com.killer560.hub.dungeon.SimHooks.isActive();
        int shift = sim ? com.killer560.hub.secrets.DungeonState.simYOffset() : 0;
        java.util.List<int[]> rooms = sim
                ? com.killer560.hub.dungeon.SimHooks.identifiedRoomsWithRotation()
                : DungeonModel.identifiedRoomsWithRotation();
        for (int[] room : rooms) {
            RoomEntry entry = sim
                    ? com.killer560.hub.dungeon.SimHooks.roomEntryAt(room[0])
                    : DungeonModel.roomEntryAt(room[0]);
            boolean hasCell = sim
                    ? com.killer560.hub.dungeon.SimHooks.roomHasCell(room[0], currentIdx)
                    : roomHasCell(room[0], currentIdx);
            List<RoomEntry.Pos> list = entry == null || entry.secretCoords == null ? null
                    : kind.apply(entry, room);
            if (list == null || !hasCell) continue;
            for (RoomEntry.Pos relative : list) {
                BlockPos at = RoomDatabase.toRealCoord(relative, room[1], room[2], room[3]).above(shift);
                BlockPos real = items ? itemRestingBlock(at) : at;
                if (!out.contains(real)) {
                    out.add(real);
                }
            }
        }
        return out;
    }

    /**
     * The crypt or prince waypoints in the current snapshot, as their anchor blocks - for tests, which read the
     * feature's own list rather than re-deriving it.
     *
     * @param kind "CRYPT" or "PRINCE"
     */
    public static List<BlockPos> cachedPositions(String kind) {
        List<BlockPos> out = new ArrayList<>();
        for (Waypoint w : CACHED) {
            if (w.kind().name().equals(kind)) {
                out.add(w.pos());
            }
        }
        return out;
    }

    /** The drawn box of each crypt or prince waypoint, as {minX, minY, minZ, maxX, maxY, maxZ}. For tests. */
    public static List<double[]> cachedBoxes(String kind) {
        List<double[]> out = new ArrayList<>();
        for (Waypoint w : CACHED) {
            if (w.kind().name().equals(kind)) {
                AABB b = w.box();
                out.add(new double[]{b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ});
            }
        }
        return out;
    }

    /** Levers are not in the room database, so they are found by scanning the current room's footprint for lever
     *  blocks. The room library's levers run from y 53 to y 142, so the whole build height is scanned; sections whose
     *  palette holds no lever are skipped, so it costs a palette check per section. */
    /** Rooms whose levers are a puzzle's controls, never secrets: no lever waypoints there. */
    private static final java.util.Set<String> NO_LEVER_ROOMS = java.util.Set.of("Water Board");

    private static final int LEVER_SCAN_MIN_Y = 0;
    private static final int LEVER_SCAN_MAX_Y = 255;

    private static void scanLevers(SecretWaypointsConfig cfg, int currentIdx, java.util.Set<BlockPos> seen) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return;
        int[] bounds = DungeonModel.roomWorldBounds(currentIdx);
        if (bounds == null) return;
        String roomName = com.killer560.hub.dungeon.SimHooks.isActive()
                ? com.killer560.hub.dungeon.SimHooks.roomNameAtCell(currentIdx)
                : java.util.Optional.ofNullable(DungeonModel.roomEntryAt(currentIdx)).map(e -> e.name).orElse(null);
        if (roomName != null && NO_LEVER_ROOMS.contains(roomName)) { // Set.of throws on contains(null)
            if (changed("leverRoom:" + currentIdx, roomName)) {
                LOGGER.info("[SecretWaypoints] lever scan skipped: {} has no lever secrets", roomName);
            }
            return;
        }
        int argb = cfg.getLeverColor();
        float a = ((argb >> 24) & 0xFF) / 255f;
        float r = ((argb >> 16) & 0xFF) / 255f;
        float g = ((argb >> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        if (a <= 0f) {
            a = 1f;
        }
        // Chunk by chunk, skipping a section whose palette has no lever. In the sim the floor is shifted, so the band shifts too.
        int shiftY = com.killer560.hub.dungeon.SimHooks.isActive()
                ? com.killer560.hub.secrets.DungeonState.simYOffset() : 0;
        int leverMinY = LEVER_SCAN_MIN_Y + shiftY;
        int leverMaxY = LEVER_SCAN_MAX_Y + shiftY;
        int minChunkX = bounds[0] >> 4;
        int maxChunkX = bounds[2] >> 4;
        int minChunkZ = bounds[1] >> 4;
        int maxChunkZ = bounds[3] >> 4;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                long key = net.minecraft.world.level.ChunkPos.pack(cx, cz);
                List<BlockPos> levers;
                if (!com.killer560.hub.util.ClientChunks.isLoaded(client.level, cx, cz)) {
                    // Not loaded: unknown, not empty. Show what it held when it was last read.
                    levers = LEVERS_BY_CHUNK.get(key);
                    if (changed("leverChunk:" + cx + "," + cz, "unloaded:" + (levers == null ? -1 : levers.size()))) {
                        LOGGER.debug("[SecretWaypoints] lever scan chunk {},{} not loaded: {}", cx, cz, levers == null
                                ? "never read, no levers known" : "showing " + levers.size() + " remembered lever(s)");
                    }
                    if (levers == null) continue;
                } else {
                    int sectionCount = 0;
                    int leverSections = 0;
                    levers = new ArrayList<>();
                    net.minecraft.world.level.chunk.LevelChunk chunk = client.level.getChunk(cx, cz);
                    int x0 = Math.max(bounds[0], cx << 4);
                    int x1 = Math.min(bounds[2], (cx << 4) + 15);
                    int z0 = Math.max(bounds[1], cz << 4);
                    int z1 = Math.min(bounds[3], (cz << 4) + 15);
                    var sections = chunk.getSections();
                    for (int i = 0; i < sections.length; i++) {
                        int sectionMinY = chunk.getSectionYFromSectionIndex(i) << 4;
                        int sectionMaxY = sectionMinY + 15;
                        if (sectionMaxY < leverMinY || sectionMinY > leverMaxY) continue;
                        var section = sections[i];
                        sectionCount++;
                        if (section == null || section.hasOnlyAir()
                                || !section.maybeHas(state -> state.is(Blocks.LEVER))) {
                            continue;
                        }
                        leverSections++;
                        int y0 = Math.max(leverMinY, sectionMinY);
                        int y1 = Math.min(leverMaxY, sectionMaxY);
                        for (int x = x0; x <= x1; x++) {
                            for (int z = z0; z <= z1; z++) {
                                for (int y = y0; y <= y1; y++) {
                                    if (section.getBlockState(x & 15, y & 15, z & 15).getBlock() == Blocks.LEVER) {
                                        levers.add(new BlockPos(x, y, z));
                                    }
                                }
                            }
                        }
                    }
                    if (changed("leverChunk:" + cx + "," + cz, "read:" + leverSections + ":" + levers.size())) {
                        LOGGER.debug("[SecretWaypoints] lever scan chunk {},{}: sections in band={} with a lever in the palette={} levers={} band y={}..{}",
                                cx, cz, sectionCount, leverSections, levers.size(), leverMinY, leverMaxY);
                    }
                    if (levers.isEmpty()) {
                        LEVERS_BY_CHUNK.remove(key);
                    } else {
                        LEVERS_BY_CHUNK.put(key, levers);
                    }
                }
                for (BlockPos real : levers) {
                    if (real.getX() < bounds[0] || real.getX() > bounds[2] || real.getZ() < bounds[1]
                            || real.getZ() > bounds[3]) {
                        continue; // remembered for another room's bounds
                    }
                    // A clicked lever stays hidden for the run, as a taken chest does.
                    if (COLLECTED.contains(real) || !seen.add(real)) continue;
                    // A dummy lever is no secret and opens nothing.
                    if (com.killer560.hub.secrets.DummyLevers.isDummy(real)) {
                        if (changed("dummy:" + real.toShortString(), "y")) {
                            LOGGER.info("[SecretWaypoints] lever at {} skipped: dummy lever", real.toShortString());
                        }
                        continue;
                    }
                    AABB box = boxFor(real, Kind.LEVER);
                    CACHED.add(new Waypoint(box,
                            (box.minX + box.maxX) * 0.5, (box.minY + box.maxY) * 0.5,
                            (box.minZ + box.maxZ) * 0.5,
                            r, g, b, a, real, Kind.LEVER, "Lever"));
                }
            }
        }
    }

    /** Whether {@code cell} is one of the tiles of the room whose main tile is {@code mainIdx} (2x2, L and 1x4 rooms). */
    private static boolean roomHasCell(int mainIdx, int cell) {
        if (mainIdx == cell) return true;
        int[] cells = LiveMapFeature.roomCellIndices(mainIdx);
        if (cells != null) {
            for (int c : cells) {
                if (c == cell) return true;
            }
        }
        return false;
    }

    private static BlockPos realOf(int[] p, int clayX, int clayZ, int rotation, int shift) {
        RoomEntry.Pos rel = new RoomEntry.Pos();
        rel.x = p[0];
        rel.y = p[1];
        rel.z = p[2];
        return RoomDatabase.toRealCoord(rel, clayX, clayZ, rotation).above(shift);
    }

    private static void routeBox(int[][] spots, int clayX, int clayZ, int rotation, int shift, float r, float g, float b,
                                 String label) {
        for (int[] p : spots) {
            BlockPos real = realOf(p, clayX, clayZ, rotation, shift);
            CACHED.add(new Waypoint(new AABB(real), real.getX() + 0.5, real.getY() + 0.5, real.getZ() + 0.5,
                    r, g, b, 0.55f, real, Kind.ROUTE, label));
        }
    }

    /**
     * The room's Secret Route: the player's own (/route add) where he has one, else the next uncollected leg of the
     * downloaded community route (its path as a line, its etherwarp, mine and click spots as boxes; the leg ends where its secret is already taken).
     */
    private static void addCommunityRoute(String room, int clayX, int clayZ, int rotation, SecretWaypointsConfig cfg) {
        if (!cfg.isCommunityRoutes()) return;
        int shift = com.killer560.hub.dungeon.SimHooks.isActive() ? com.killer560.hub.secrets.DungeonState.simYOffset() : 0;
        List<OwnRoutes.Point> own = OwnRoutes.forRoom(room);
        if (own != null) {
            List<net.minecraft.world.phys.Vec3> pts = new ArrayList<>();
            for (OwnRoutes.Point p : own) {
                BlockPos b = realOf(new int[]{p.x(), p.y(), p.z()}, clayX, clayZ, rotation, shift);
                pts.add(new net.minecraft.world.phys.Vec3(b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5));
                CACHED.add(new Waypoint(new AABB(b), b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5,
                        0.2f, 0.9f, 1f, 0.55f, b, Kind.ROUTE, p.name().isEmpty() ? "Route" : p.name()));
            }
            if (pts.size() > 1) routeLines = java.util.Collections.singletonList(pts.toArray(new net.minecraft.world.phys.Vec3[0]));
            return;
        }
        List<CommunityRoutes.Step> steps = CommunityRoutes.forRoom(room);
        if (steps == null) return;
        for (CommunityRoutes.Step s : steps) {
            if (s.secret() != null) {
                BlockPos end = realOf(s.secret(), clayX, clayZ, rotation, shift);
                boolean taken = false;
                for (BlockPos c : COLLECTED) taken |= c.distSqr(end) <= 12;
                if (taken) continue;
            }
            List<net.minecraft.world.phys.Vec3> pts = new ArrayList<>();
            for (int[] p : s.path()) {
                BlockPos b = realOf(p, clayX, clayZ, rotation, shift);
                pts.add(new net.minecraft.world.phys.Vec3(b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5));
            }
            if (s.secret() != null) {
                BlockPos b = realOf(s.secret(), clayX, clayZ, rotation, shift);
                pts.add(new net.minecraft.world.phys.Vec3(b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5));
            }
            if (pts.size() > 1) routeLines = java.util.Collections.singletonList(pts.toArray(new net.minecraft.world.phys.Vec3[0]));
            routeBox(s.etherwarps(), clayX, clayZ, rotation, shift, 0.2f, 0.9f, 1f, "Etherwarp");
            routeBox(s.mines(), clayX, clayZ, rotation, shift, 1f, 0.55f, 0.1f, "Mine");
            routeBox(s.interacts(), clayX, clayZ, rotation, shift, 1f, 1f, 0.2f, "Interact");
            return;
        }
    }

    /** Test hook: points in the community route line drawn this frame. */
    public static int routePointsForTest() {
        List<net.minecraft.world.phys.Vec3[]> l = routeLines;
        return l.isEmpty() ? 0 : l.get(0).length;
    }

    /** Test hook: the first (or last) point of the route line, or null. */
    public static net.minecraft.world.phys.Vec3 routePointForTest(boolean last) {
        List<net.minecraft.world.phys.Vec3[]> l = routeLines;
        return l.isEmpty() ? null : l.get(0)[last ? l.get(0).length - 1 : 0];
    }

    private static void addGroup(List<RoomEntry.Pos> positions, int clayX, int clayZ, int rotation, int argb,
                                 Kind kind, String group, SecretWaypointsConfig cfg, java.util.Set<BlockPos> seen) {
        if (positions == null || positions.isEmpty()) return;
        float a = ((argb >> 24) & 0xFF) / 255f;
        float r = ((argb >> 16) & 0xFF) / 255f;
        float g = ((argb >> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        if (a <= 0f) {
            a = 1f;
        }
        // In the sim the whole floor is shifted vertically, so a database y shifts with it. Zero elsewhere.
        int shift = com.killer560.hub.dungeon.SimHooks.isActive()
                ? com.killer560.hub.secrets.DungeonState.simYOffset() : 0;
        for (RoomEntry.Pos relative : positions) {
            BlockPos real = RoomDatabase.toRealCoord(relative, clayX, clayZ, rotation)
                    .above(shift);
            if ("item".equals(group)) {
                real = itemRestingBlock(real);
            }
            if (COLLECTED.contains(real) || !seen.add(real)) continue;
            float wr = r;
            float wg = g;
            float wb = b;
            // A Mimic sits at a secret position as a trapped chest; the room database cannot tell them apart
            // (RoomDatabase.IGNORED_CORE_BLOCKS), so this is a live world check. Cheat-only.
            if (kind == Kind.CHEST && com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && isMimic(real)) {
                if (changed("mimic:" + real.toShortString(), "y")) {
                    LOGGER.info("[SecretWaypoints] chest at {} is a trapped chest: drawn red as a mimic", real.toShortString());
                }
                wr = 1f;
                wg = 0f;
                wb = 0f;
            }
            AABB box = boxFor(real, kind);
            CACHED.add(new Waypoint(box,
                    (box.minX + box.maxX) * 0.5, (box.minY + box.maxY) * 0.5, (box.minZ + box.maxZ) * 0.5,
                    wr, wg, wb, a, real, kind, labelFor(kind, group)));
        }
    }

    /**
     * Where an ITEM secret really lies: the database block, or the block above it when the database block is a
     * full-height solid block with air on top (an item cannot lie inside the floor; Black Flag and Granite
     * have items one block low in the database). An unloaded block reads as air, so it is left where the database says.
     */
    private static BlockPos itemRestingBlock(BlockPos pos) {
        var level = Minecraft.getInstance().level;
        if (level == null || !level.isLoaded(pos)) return pos;
        var state = level.getBlockState(pos);
        var shape = state.getCollisionShape(level, pos);
        if (shape.isEmpty() || shape.max(net.minecraft.core.Direction.Axis.Y) < 1.0) return pos;
        BlockPos up = pos.above();
        return level.getBlockState(up).isAir() ? up : pos;
    }

    /** See the mimic note in {@link #addGroup}. */
    private static boolean isMimic(BlockPos pos) {
        var level = Minecraft.getInstance().level;
        return level != null && level.isLoaded(pos) && level.getBlockState(pos).getBlock() == Blocks.TRAPPED_CHEST;
    }

    /** A box the size of what the waypoint marks, after the vanilla shapes. */
    private static AABB boxFor(BlockPos pos, Kind kind) {
        double x = pos.getX();
        double y = pos.getY();
        double z = pos.getZ();
        return switch (kind) {
            case CHEST -> new AABB(x + 0.0625, y, z + 0.0625, x + 0.9375, y + 0.875, z + 0.9375);
            // Larger than the dropped item's real footprint, which reads small on screen; also the redstone key box.
            case ITEM -> new AABB(x + 0.25, y, z + 0.25, x + 0.75, y + 0.4, z + 0.75);
            case BAT -> new AABB(x + 0.25, y, z + 0.25, x + 0.75, y + 0.9, z + 0.75);
            // Vanilla's floor SkullBlock shape (Block.box(4,0,4,12,8,12)).
            case WITHER -> new AABB(x + 0.25, y, z + 0.25, x + 0.75, y + 0.5, z + 0.75);
            // A lever's real hitbox depends on its mounting face, so this is a fixed box near ITEM's size.
            case LEVER -> new AABB(x + 0.3125, y, z + 0.3125, x + 0.6875, y + 0.375, z + 0.6875);
            // Never reached: crypts and princes are boxed by their whole tomb in addCrypts.
            case CRYPT, PRINCE, ROUTE -> new AABB(x, y, z, x + 1, y + 1, z + 1);
        };
    }

    private static final boolean BLOOD_RUSH = com.killer560.hub.modules.Modules.installed("bloodrush");

    /** Something to draw this frame: a snapshot, and Blood Rush Helper is not hiding it. */
    private static boolean drawing() {
        return (!CACHED.isEmpty() || !routeLines.isEmpty()) && !(BLOOD_RUSH && com.killer560.hub.bloodrush.BloodRushHelperFeature.hidesSecretWaypoints());
    }

    /** Test hook: how many waypoints the next frame draws. */
    public static int drawnForTest() {
        return drawing() ? CACHED.size() : 0;
    }

    private static void onWorldRender(LevelRenderContext context) {
        // The tick decides what is in here; an empty snapshot means "off, not in a dungeon, or nothing near".
        if (!drawing()) return;
        SecretWaypointsConfig cfg = SecretWaypointsConfig.getInstance();
        // Everything cached is in your room, so no distance limit is applied any more.
        SecretWaypointsRenderer.draw(context, CACHED, cfg.getStyle(), cfg.isThroughWalls(), SecretWaypointsConfig.MAX_RENDER_DISTANCE);
        SecretWaypointsRenderer.drawLines(context, routeLines, cfg.isThroughWalls());
        if (cfg.isShowNames()) {
            drawNames(context);
        }
    }

    /** The secret's name floating just above its box, always facing you, drawn through walls. */
    private static void drawNames(LevelRenderContext ctx) {
        var poseStack = ctx.poseStack();
        if (poseStack == null) return;
        Minecraft mc = Minecraft.getInstance();
        var cam = McRender.cameraPos(ctx);
        var font = mc.font;
        for (Waypoint w : CACHED) {
            double x = w.centerX();
            double y = w.box().maxY + 0.35;
            double z = w.centerZ();
            double dist = Math.sqrt(cam.distanceToSqr(x, y, z));
            float s = 0.025f * (float) Math.min(6.0, Math.max(1.0, dist / 10.0));
            int color = 0xFF000000 | ((int) (w.r() * 255) << 16) | ((int) (w.g() * 255) << 8) | (int) (w.b() * 255);
            if ((color & 0xFFFFFF) == 0) {
                color = 0xFFAAAAAA; // a black (essence) label would be invisible
            }
            poseStack.pushPose();
            try {
                poseStack.translate(x - cam.x, y - cam.y, z - cam.z);
                com.killer560.hub.compat.McRender.rotate(poseStack, McRender.cameraRotation(ctx));
                poseStack.scale(s, -s, s);
                McRender.drawText(ctx, font, w.label(), -McRender.textWidth(font, w.label()) / 2f, -font.lineHeight / 2f, color, false,
                        poseStack, net.minecraft.client.gui.Font.DisplayMode.SEE_THROUGH,
                        0, 0xF000F0);
            } finally {
                poseStack.popPose();
            }
        }
    }
}
