package com.killer560.hub.secretwaypoints;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.livemap.LiveMapFeature;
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
 * Real, preloaded per-room secret waypoints - killer560's "preloaded waypoints for each room" request.
 * Every position rendered here comes from the real room database (see {@link com.killer560.hub.roomdatabase})
 * once a room is identified AND its real rotation/corner is found, transformed with the exact same
 * rotate+translate math the {@code ScanUtils.getRealCoord} uses - not a guess, and not
 * hand-placed.
 *
 * <h2>Cost (2026-09-20 FPS pass)</h2>
 * This used to rebuild and draw <em>every secret of every identified room in the dungeon</em> on every
 * single frame: {@code identifiedRoomsWithRotation()} (a fresh {@code ArrayList} plus one {@code int[4]}
 * per room), then per secret a {@code RoomDatabase.toRealCoord}, a {@code new AABB} and two
 * {@code pushPose}/{@code popPose} + camera lookups - roughly 150 boxes in an F7, most of them on the far
 * side of the map. Now the transformed boxes are built at most once per second (or once per 8 blocks of
 * movement) on the client tick, only for rooms within the configured render distance, and the per-frame
 * path is a plain indexed walk of that snapshot with a squared-distance test and one matrix push for the
 * whole batch.
 *
 * <h2>Mimic detection</h2>
 * The ROOM-WIDE trapped-chest count this heading used to describe was removed 2026-09-20 at killer560's
 * request (change 62) - it walked a whole room's 33x33x41 block volume (~45k {@code getBlockState} calls)
 * once a second for every identified room within 48 blocks just to produce a number nothing consumed. What
 * replaced it 2026-09-27 is much narrower and cheap by comparison: "if a chest is ever a mimic then it
 * should be red on the cheat version. You can tell because it will be a trapped chest." That only ever
 * checks the world block at a secret CHEST's own already-known position (see {@link #addGroup}'s
 * {@code isMimic} call) - one lookup per chest secret in the current room, not a volume scan - and only on
 * the cheat build ({@code BuildVariant.CHEAT_FEATURES_ENABLED}).
 */
public final class SecretWaypointsFeature {

    /** What a waypoint actually marks - only used to pick the HITBOX-mode box shape. */
    enum Kind {
        /** Vanilla chest block shape: 14/16 wide and deep, 14/16 tall, inset 1/16. */
        CHEST,
        /** A dropped item (secret item, redstone key): 0.25 cube on the floor. */
        ITEM,
        /** A secret bat: 0.5 wide and deep, 0.9 tall. */
        BAT,
        /** killer560, 2026-09-27: "the wither essence one is too small and should be the size of a Minecraft
         *  skull" - a floor {@code SkullBlock}'s real shape ({@code Block.box(4,0,4,12,8,12)}), not the small
         *  dropped-item cube every other ITEM secret uses. */
        WITHER,
        /** killer560, 2026-09-27: "it also needs to highlight levers just like it does secrets but only during
         *  clear" - see the lever scan in {@link #rebuild}. Not part of the room database (the reference has no
         *  lever secret coords), so these are found live rather than preloaded from a room's known positions. */
        LEVER,
        /** killer560, 2026-10-05: crypt and prince waypoints, each behind its own toggle. Found from the room's
         *  blocks by {@link CryptScanner}; the box is the tomb itself. */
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

    /** Secrets already taken in this run (block positions from the room database) - their waypoints are gone
     *  (killer560, 2026-09-21: "if I click/get a secret then that waypoint should disappear"). Cleared on leaving
     *  the dungeon. */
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

    /**
     * Whether this room's waypoints render - now simply whether the feature is on.
     * <p>
     * There used to be a per-room override here, flipped by right-clicking a room on the Interactive Map, which
     * could even draw a room's waypoints while the feature itself was off. killer560 removed that control
     * (2026-09-27: "The toggle waypoint shouldn't exist", and "Do not have the map show the waypoints loaded or
     * anything"), so the override had no way left to be set and the two sets behind it could only ever be empty -
     * dead state that still had to be reasoned about at every call. Gone with it.
     */
    public static boolean isRoomShown(String roomName) {
        return roomName != null && SecretWaypointsConfig.getInstance().isEnabled();
    }

    /** Forces the next client tick to rebuild the waypoint snapshot (config change, room toggle, world change). */
    public static void invalidateCache() { cacheStampMs = 0L; }

    public static void register() {
        SecretWaypointsRenderer.init();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("SecretWaypointsFeature", client -> tick()));
        com.killer560.hub.util.ChatObserver.subscribe(SecretWaypointsFeature::onChat);
        // AFTER_TRANSLUCENT_FEATURES, not AFTER_TRANSLUCENT_TERRAIN.
        //
        // killer560 (2026-09-30): "the waypoints are not showing through blocks in esp mode like they always
        // should for secret waypoints." His config has throughWalls on and the render type does disable depth
        // testing, so the boxes were being drawn correctly - just too EARLY in the frame. Anything the game
        // draws after this pass covers them again, and depth being off does not help against geometry that
        // comes later.
        //
        // Mob ESP, the Mage beam and Breaker Aura all show through walls and all register on
        // AFTER_TRANSLUCENT_FEATURES, which is the later of the two; this was one of the handful still on the
        // earlier one. The puzzle solvers are on it too and may well have the same symptom - not changed here
        // because he has not reported it and their highlights are meant to be seen in the room you are in.
        LevelRenderEvents.COLLECT_SUBMITS.register(SecretWaypointsFeature::onWorldRender);
        // A chest, wither essence or redstone key is taken by right-clicking its block - exactly its waypoint's block.
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() && hit != null) {
                markCollected(hit.getBlockPos(), null, 0);
            }
            return net.minecraft.world.InteractionResult.PASS;
        });
    }

    /**
     * Marks a secret taken. {@code kind == null}: the exact block (a click). ITEM / BAT: the nearest waypoint of
     * that kind within {@code maxDist} blocks of where it happened - the radii (items 5, bats 12),
     * since an item can be kicked around and a bat flies before it dies.
     */
    private static void markCollected(BlockPos pos, Kind kind, double maxDist) {
        Waypoint best = null;
        double bestSq = maxDist * maxDist;
        for (Waypoint w : CACHED) {
            if (w.kind() == Kind.CRYPT || w.kind() == Kind.PRINCE) {
                continue; // opened by a Superboom, not taken by a click - see addCrypts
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
            LOGGER.info("[SecretWaypoints] collected: {} at {} by {} (event at {}, radius {})", best.label(),
                    best.pos().toShortString(), kind == null ? "block click" : kind.name().toLowerCase(java.util.Locale.ROOT),
                    pos.toShortString(), maxDist);
            invalidateCache();
        }
    }

    /** Last value logged per key (logging only): rebuilds run once a second, so a decision logs only when it changes.
     *  Cleared on a new run. */
    private static final java.util.Map<String, String> NOTED = new java.util.HashMap<>();

    /** Whether {@code value} differs from what was last logged under {@code key} (and records it). */
    private static boolean changed(String key, String value) {
        if (NOTED.size() > 2048) {
            NOTED.clear();
        }
        return !value.equals(NOTED.put(key, value));
    }

    /**
     * The dungeon sim collected a wither essence at {@code pos}.
     *
     * <p>killer560 (2026-10-04): "Collecting a wither essence does not remove its secret waypoint highlight."
     * On Hypixel the essence is taken by right-clicking its block, and the {@code UseBlockCallback} in
     * {@link #register} marks it. The sim collects an essence on its server (since 2026-10-05; it used to consume
     * the click client-side, so this listener never saw it) and still calls this when it does, because a buried
     * essence is placed up to two blocks above its database position and the exact-block match would miss it -
     * hence the nearest WITHER waypoint within three blocks.
     */
    public static void markSimEssenceCollected(BlockPos pos) { markCollected(pos, Kind.WITHER, 3.0); }

    /** An item entity lying at an ITEM waypoint: which waypoint, and where the item was last seen. */
    private record WatchedItem(BlockPos waypoint, net.minecraft.world.phys.Vec3 lastPos) {
    }

    /** How far from its waypoint an item entity may lie and still be that secret - the radius {@link #markCollected}
     *  has always used for an item. */
    private static final double ITEM_AT_WAYPOINT = 2.5;
    /** An item that leaves the client this close to you was removed by the server, not dropped from tracking - far
     *  inside any entity tracking range, and inside the room you stand in. */
    private static final double ITEM_GONE_RANGE = 24.0;

    /**
     * Items picked up and bats killed.
     *
     * <p>Items: killer560, 2026-10-19: "sometimes I pick up an item as I grab a chest or something and the item
     * waypoint doesn't disappear", and "the item issue is if I am too far away from it". This used to count an item only
     * when it vanished inside a box 3 blocks out from where YOU stood that tick, among the items within 8 blocks of you.
     * The server takes the item when you walk over it, but its removal reaches the client a round trip later, by which
     * time an etherwarp, a leap or a Secret Aura chest grab had carried him past 3 blocks, so the pickup was never seen.
     * Now each item entity lying at an ITEM waypoint is watched by its own id, and the waypoint goes when that entity is
     * REMOVED from the level (not merely out of some box around you), wherever you are by then, within
     * {@link #ITEM_GONE_RANGE}. A teammate taking it hides it too: the secret is gone either way.
     */
    private static void watchPickups(Minecraft client) {
        if (client.level == null || client.player == null) {
            WATCHED_ITEMS.clear();
            NEAR_BATS.clear();
            return;
        }
        var player = client.player;
        // Before the empty-snapshot return, not after it: killer560, 2026-11-01, "I just picked up an item and it didnt
        // register the waypoint removing. I picked it up as i walked away from it". Walking on out of the room empties
        // the snapshot (a corridor or an unidentified room has no waypoints), and that used to forget every item being
        // watched - so the pickup, whose removal reaches the client a round trip later, landed on nothing. An item
        // already being watched is now followed until it is removed or the run ends, whatever room he is in by then.
        watchItems(client);
        if (CACHED.isEmpty()) {
            NEAR_BATS.clear();
            return;
        }
        // No bat waypoint standing means a dying bat has nothing to hide (markCollected matches only a BAT waypoint),
        // so the entity query is skipped; most rooms have none.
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
        // Bats: a bat that flies out of range also leaves the entity list, so only a bat actually seen DYING
        // counts (its death animation keeps it around client-side for a moment) - once per bat.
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

    /** How far from an ITEM waypoint a picked-up item may have lain (the item radius, as {@link #markCollected}). */
    private static final double ITEM_TAKEN_RADIUS = 5.0;

    /**
     * An item entity was picked up (Hypixel's take-item packet, for him or a teammate; main thread, before vanilla removes
     * it). The waypoint goes on the pickup itself: an item being watched marks its own waypoint, and one that was never
     * watched (it lay further than {@link #ITEM_AT_WAYPOINT} from its database spot) marks the nearest ITEM waypoint within
     * {@link #ITEM_TAKEN_RADIUS}. killer560, 2026-11-01: "I just picked up an item and it didnt register the waypoint
     * removing. I picked it up as i walked away from it probably outside the range to remove it."
     */
    public static void onItemTaken(net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket packet,
                                   net.minecraft.client.multiplayer.ClientLevel level) {
        if (level == null || !DungeonState.isInDungeon()) return;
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
                next.putIfAbsent(e.getId(), new WatchedItem(w.pos(), e.position()));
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
        // Or a new run without leaving: a sim rebuild of the same room puts its secrets back on the same blocks, and
        // a remembered "collected" there would hide their waypoints (see SecretAuraFeature, 2026-10-06).
        int generation = LiveMapFeature.resetGeneration();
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
            LEVERS_BY_CHUNK.clear();
            WATCHED_ITEMS.clear();
            princeFallen = false;
            invalidateCache();
        }
        wasInDungeon = inDungeon;
        // A new room: rebuild now, not up to a second later, so the room he has just left stops drawing at once
        // (killer560, 2026-11-01: "if i leave trap then it still keeps their waypoints loaded").
        int roomNow = inDungeon ? LiveMapFeature.currentRoomIndex() : -1;
        boolean roomChanged = roomNow != lastRoomIdx;
        int roomBefore = lastRoomIdx;
        if (roomChanged) {
            lastRoomIdx = roomNow;
            invalidateCache();
        }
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


    /** Room changes logged, and when the last one was (at most one line a second: a doorway walked back and forth). */
    private static long lastRoomLogMs = 0L;
    static final long ROOM_LOG_GAP_MS = 1000L;
    /** The room he last left, and until when its waypoints are watched for still being drawn. */
    private static int leftRoomIdx = -1;
    private static long strayWatchUntilMs = 0L;
    private static boolean strayLogged = false;
    static final long STRAY_WATCH_MS = 5000L;

    private static String roomNameAt(int idx) {
        if (idx < 0) return "none";
        try {
            String name = com.killer560.hub.roomsim.SimState.isActive()
                    ? com.killer560.hub.roomsim.SimRoomIndex.nameAtCell(idx)
                    : java.util.Optional.ofNullable(LiveMapFeature.roomEntryAt(idx)).map(e -> e.name).orElse(null);
            return name == null ? "unidentified" : name;
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    /** Waypoints in the snapshot whose box center lies outside room {@code idx}'s world bounds (none when it has none). */
    private static List<Waypoint> outsideRoom(int idx) {
        List<Waypoint> out = new ArrayList<>();
        int[] b = idx < 0 ? null : LiveMapFeature.roomWorldBounds(idx);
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

    /**
     * Owner evidence for "if i leave trap then it still keeps their waypoints loaded" (to-do item 4, 2026-11-01): the cause
     * was not found from the code (the snapshot is rebuilt on every room change), so each room change logs the room he left
     * and the one he is in, what the rebuilt snapshot holds, and how many of its waypoints lie outside the room he is in.
     * At most one line a second. Logging only.
     */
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

    /**
     * For {@link #STRAY_WATCH_MS} after a room change, one line the first time the snapshot holds a waypoint outside the
     * room he is in: the left room's waypoints still drawn (or any other room's). Logging only.
     */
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
        // The "a per-room toggle draws even while the feature is off" case went with the map's toggle - see
        // isRoomShown. Off now simply means off.
        Minecraft client = Minecraft.getInstance();
        if (!cfg.isEnabled() || !inDungeon || client.player == null) {
            String why = !cfg.isEnabled() ? "feature off" : !inDungeon ? "not in a dungeon" : "no player";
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
        String counts = "room=" + LiveMapFeature.currentRoomIndex() + " chest=" + byKind[Kind.CHEST.ordinal()]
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
        // Only the room you are in (killer560, 2026-09-21: "only show the waypoints for the room I am currently in
        // and remove the render distance option"). Rooms spanning several tiles are listed once per tile, so the
        // name decides and duplicate positions are skipped.
        // The exact room INSTANCE you stand in, not its name - a run can hold two rooms of the same template.
        int currentIdx = LiveMapFeature.currentRoomIndex();
        if (changed("currentRoom", String.valueOf(currentIdx))) {
            LOGGER.debug("[SecretWaypoints] current room index now {}{}", currentIdx,
                    currentIdx < 0 ? " - not in a known room (boss, corridor or unmapped cell): no waypoints" : "");
        }
        if (currentIdx < 0) return;
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        // In the dungeon SIM the rooms come from the sim, not from a map item.
        //
        // killer560 (2026-09-29): "Then the secret waypoints need to show in rooms." They never could:
        // identifiedRoomsWithRotation() is built by reading the dungeon map Hypixel sends, and a singleplayer
        // sim has no such item, so the list was empty and this loop did nothing. The sim placed the rooms and
        // knows exactly where each one's clay corner is, so it answers instead - using the same corner it put
        // the secrets at, so a waypoint cannot point somewhere its secret is not.
        boolean sim = com.killer560.hub.roomsim.SimState.isActive();
        java.util.List<int[]> rooms = sim
                ? com.killer560.hub.roomsim.SimRoomIndex.identifiedRoomsWithRotation()
                : LiveMapFeature.identifiedRoomsWithRotation();
        boolean anyCell = false;
        for (int[] room : rooms) {
            RoomEntry entry = sim
                    ? com.killer560.hub.roomsim.SimRoomIndex.roomEntryAt(room[0])
                    : LiveMapFeature.roomEntryAt(room[0]);
            boolean hasCell = sim
                    ? com.killer560.hub.roomsim.SimRoomIndex.roomHasCell(room[0], currentIdx)
                    : roomHasCell(room[0], currentIdx);
            anyCell |= hasCell;
            if (entry == null || entry.secretCoords == null || !isRoomShown(entry.name) || !hasCell) {
                // Only the room he stands in is interesting: every other room fails hasCell on every rebuild.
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
            addGroup(entry.secretCoords.chest, clayX, clayZ, rotation, cfg.getChestColor(), Kind.CHEST, "chest", cfg, seen);
            addGroup(entry.secretCoords.item, clayX, clayZ, rotation, cfg.getItemColor(), Kind.ITEM, "item", cfg, seen);
            addGroup(entry.secretCoords.wither, clayX, clayZ, rotation, cfg.getWitherColor(), Kind.WITHER, "wither", cfg, seen);
            addGroup(entry.secretCoords.bat, clayX, clayZ, rotation, cfg.getBatColor(), Kind.BAT, "bat", cfg, seen);
            addGroup(entry.secretCoords.redstoneKey, clayX, clayZ, rotation, cfg.getRedstoneKeyColor(), Kind.ITEM, "key", cfg, seen);
            addCommunityRoute(entry.name, clayX, clayZ, rotation, cfg);
        }
        if (changed("anyCell:" + currentIdx, anyCell + "|" + rooms.size())) {
            if (!anyCell) {
                LOGGER.info("[SecretWaypoints] current room {} is not among the {} identified rooms with a rotation (sim={})"
                        + " - no database waypoints until it is identified and its corner found", currentIdx, rooms.size(), sim);
            }
        }
        // killer560, 2026-09-27: "it also needs to highlight levers just like it does secrets but only during
        // clear." Not in the room database, so scanned live - see scanLevers' own doc. "Only during clear" needs
        // no extra check here: currentRoomIndex() (the caller's currentIdx, above) is already -1 in boss, which
        // returned out of this method before this point was ever reached.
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
     * killer560, 2026-10-05: "add crypt and prince waypoints as toggleables for secret waypoints, that will perform
     * the exact same as secret waypoints just for princes and crypts."
     *
     * <p>Same rules as every other waypoint here: the room you are standing in only, during clear only (the caller
     * has already returned in boss), same box style, colors, names and through-walls. What differs is where the
     * positions come from - see {@link CryptScanner} for why it is the room's blocks and not the room database.
     *
     * <p>Done the way a secret is done: a shut tomb is drawn, and once most of its blocks are gone (the Superboom
     * opened it) the waypoint goes for the rest of the run, whether or not what came out has been killed.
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
        int[] bounds = LiveMapFeature.roomWorldBounds(currentIdx);
        if (bounds == null) {
            if (changed("crypts", "nobounds:" + currentIdx)) {
                LOGGER.info("[SecretWaypoints] crypt scan skipped: room {} has no world bounds yet", currentIdx);
            }
            return;
        }
        if (changed("crypts", "scan:" + currentIdx)) {
            LOGGER.info("[SecretWaypoints] crypt scan on room {} bounds={},{}..{},{} showCrypts={} showPrinces={}",
                    currentIdx, bounds[0], bounds[1], bounds[2], bounds[3], crypts, princes);
        }
        for (CryptScanner.Found f : CryptScanner.scan(client.level, bounds)) {
            if (f.type() == CryptScanner.Type.PRINCE) {
                // A crypt whose lid turns out to have the prince's gold beside it (CryptScanner.goldBeside) is that prince:
                // drop the crypt this run already holds for the same blocks, unless it was already opened.
                java.util.Set<BlockPos> mine = new java.util.HashSet<>(f.blocks());
                CRYPTS.entrySet().removeIf(e -> !e.getValue().done && e.getValue().found.type() == CryptScanner.Type.CRYPT
                        && !java.util.Collections.disjoint(mine, e.getValue().found.blocks()));
            }
            if (CRYPTS.putIfAbsent(f.anchor(), new CryptState(f)) == null) {
                LOGGER.info("[SecretWaypoints] {} added for the run: anchor={} blocks={} box={},{},{}..{},{},{}", f.type(),
                        f.anchor().toShortString(), f.blocks().size(), f.minX(), f.minY(), f.minZ(), f.maxX(), f.maxY(),
                        f.maxZ());
            }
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
            // The tomb as it stands: its legs under it and up to its tallest block's top (CryptScanner.tombBox; killer560,
            // 2026-11-01). HITBOX tops out at the real shapes (half a block over a bottom-slab lid); FULL_BLOCK at whole
            // blocks. This replaces the prince's old half-block drop (2026-10-19, "move this prince box down a bit"),
            // which reached only the top half of the stairs under it.
            double[] tb = CryptScanner.tombBox(client.level, f,
                    cfg.getBoxSize() != SecretWaypointsConfig.BoxSize.HITBOX);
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
     * <p>A tomb in a chunk the client does not have reads as all air - "opened" - and two seconds later, with no mob in
     * sight (none can be seen there either), it was marked done for the run and never drawn again. Unknown is not
     * opened: while any of it is unloaded it keeps its last state and is not judged.
     *
     * <p>Blown open: gone for the run, at once. killer560, 2026-10-19: when he blows up a crypt or a prince with a
     * Superboom it should disappear - he does not kill what comes out, he only opens it.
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
     * killer560, 2026-11-01: "the waypoints do go away over time after you break one but the instant it breaks I would
     * like for them to go away not half to a full second later." The snapshot is rebuilt once a second, so a crypt blown
     * open stayed drawn until the next rebuild. Every tick, each crypt and prince waypoint standing in the snapshot is
     * judged again (a few dozen block reads), and one that has opened leaves the snapshot that tick. The explosion's
     * block changes reach the client in the same packets that show the hole, so the box goes the tick the hole appears.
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

    /** killer560, 2026-11-01: no crypt waypoints once 5 crypts are counted ("after you get the 5 crypts"). */
    private static boolean cryptsEnough(SecretWaypointsConfig cfg, Minecraft client) {
        if (!cfg.isHideCryptsAfterFive()) return false;
        int n = com.killer560.hub.scorecalc.ScoreCalculatorFeature.tabCrypts(client);
        boolean enough = n >= CRYPTS_ENOUGH;
        if (changed("cryptsEnough", String.valueOf(enough))) {
            LOGGER.info("[SecretWaypoints] crypt waypoints {}: tab Crypts={}", enough ? "hidden (5 counted)" : "shown", n);
        }
        return enough;
    }

    /** killer560, 2026-11-01: no prince waypoints once a prince has fallen ("or 1 prince"). A party mate's kill counts:
     *  the bonus line is said to the whole party, and Party Interop's flag carries it from a mate's mod too. */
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
        if (!princeFallen && DungeonState.isInDungeon()
                && com.killer560.hub.scorecalc.ScoreCalculatorFeature.PRINCE_KILLED.matcher(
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
    public static List<BlockPos> currentRoomItemSecrets() { return currentRoomSecrets(c -> c.item, true); }

    /**
     * The room database's CHEST secrets of the room he stands in, as world blocks (the same rooms, corner and rotation as
     * {@link #currentRoomItemSecrets}). For Auto Secret's last-node wait: a secret chest is not there until he has been
     * near it a moment (killer560, 2026-10-18: chests spawn in like bats), so at a route's end one in reach can still be
     * air. Client thread.
     */
    public static List<BlockPos> currentRoomChestSecrets() { return currentRoomSecrets(c -> c.chest, false); }

    /** Every chest, item, essence, bat and redstone key spot of the room he stands in, as world blocks. Client thread. */
    public static List<BlockPos> currentRoomSecretSpots() {
        List<BlockPos> out = currentRoomItemSecrets();
        out.addAll(currentRoomChestSecrets());
        out.addAll(currentRoomSecrets(c -> c.wither, false));
        out.addAll(currentRoomSecrets(c -> c.bat, false));
        out.addAll(currentRoomSecrets(c -> c.redstoneKey, false));
        return out;
    }

    private static List<BlockPos> currentRoomSecrets(
            java.util.function.Function<RoomEntry.SecretCoords, List<RoomEntry.Pos>> kind, boolean items) {
        List<BlockPos> out = new ArrayList<>();
        int currentIdx = LiveMapFeature.currentRoomIndex();
        if (currentIdx < 0) return out;
        boolean sim = com.killer560.hub.roomsim.SimState.isActive();
        int shift = sim ? com.killer560.hub.roomsim.SimAltitude.offset() : 0;
        java.util.List<int[]> rooms = sim
                ? com.killer560.hub.roomsim.SimRoomIndex.identifiedRoomsWithRotation()
                : LiveMapFeature.identifiedRoomsWithRotation();
        for (int[] room : rooms) {
            RoomEntry entry = sim
                    ? com.killer560.hub.roomsim.SimRoomIndex.roomEntryAt(room[0])
                    : LiveMapFeature.roomEntryAt(room[0]);
            boolean hasCell = sim
                    ? com.killer560.hub.roomsim.SimRoomIndex.roomHasCell(room[0], currentIdx)
                    : roomHasCell(room[0], currentIdx);
            List<RoomEntry.Pos> list = entry == null || entry.secretCoords == null ? null
                    : kind.apply(entry.secretCoords);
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

    /** killer560, 2026-09-27: "it also needs to highlight levers just like it does secrets but only during
     *  clear... You can choose the color for levers." the room database has no lever secret coords at
     *  all (levers aren't one of its five secret types), so unlike every other group in {@link #rebuild} these
     *  can't be looked up - they're found by scanning the room's own real footprint for actual
     *  {@code minecraft:lever} blocks.
     *  <p>
     *  Cost: the removed mimic-chest check (see this class's own doc above) walked a whole room's 33x33x41
     *  volume once a second and that was flagged as expensive only because it ran for EVERY identified room
     *  within range at once; this walks the exact same shape of volume but only for the ONE room
     *  {@link #rebuild} already narrowed everything else down to, on the same once-a-second/8-block cache. Same
     *  fixed floor-relative Y band as that removed check: dungeon room floors sit at y=68 (see
     *  {@code LiveMapFeature.classifyDoor}, which reads the door-color block one above it) and 41 levels
     *  covers every normal and tall room without deriving a per-room ceiling.
     *  <p>
     *  It did not (2026-10-16): the room library's levers run from y 53 (Grass Ruin's basement) to y 142
     *  (Supertall's top), and 68..108 missed twenty-one of them in eleven rooms - Grass Ruin, Doors' four, Bridges,
     *  Redstone Warrior, Withermancer, Lots Of Floors, Atlas, New Trap, Ritual, Supertall's top two, and Water
     *  Board's seven - on
     *  Hypixel as in the sim. The
     *  scan skips every section whose palette holds no lever, so the whole build height costs a palette check per
     *  section and nothing else. */
    /** Rooms whose levers are a puzzle's controls, never secrets: no lever waypoints there. */
    private static final java.util.Set<String> NO_LEVER_ROOMS = java.util.Set.of("Water Board");

    private static final int LEVER_SCAN_MIN_Y = 0;
    private static final int LEVER_SCAN_MAX_Y = 255;

    private static void scanLevers(SecretWaypointsConfig cfg, int currentIdx, java.util.Set<BlockPos> seen) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return;
        int[] bounds = LiveMapFeature.roomWorldBounds(currentIdx);
        if (bounds == null) return;
        // killer560, 2026-11-01: "Secret waypoints for levers should not work in water board." Its seven levers are the
        // puzzle's controls (the capture's floor lever and six wall levers on the colored blocks), not secrets.
        String roomName = com.killer560.hub.roomsim.SimState.isActive()
                ? com.killer560.hub.roomsim.SimRoomIndex.nameAtCell(currentIdx)
                : java.util.Optional.ofNullable(LiveMapFeature.roomEntryAt(currentIdx)).map(e -> e.name).orElse(null);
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
        // Chunk by chunk, and skip a whole 16-block section when its PALETTE has no lever in it.
        //
        // This walked every block in the room across 41 y-levels, asking the level for the chunk each time:
        // 33x33x41 = 44,649 lookups for a 1x1 room and about 173,000 for a 1x4, every second, on the client
        // thread. A section's palette already knows whether a lever can possibly be inside it, and in a
        // dungeon room almost none of them contain one - so nearly all of that work was proving a negative
        // the chunk could have answered in one check.
        //
        // The result is identical: same bounds, same y range, same blocks found.
        // The band the rooms are actually in. On Hypixel that is the fixed 68..108 the constants name; in
        // the sim the floor is shifted bodily, so the same rooms are somewhere else entirely and a fixed band
        // finds no levers at all.
        int shiftY = com.killer560.hub.roomsim.SimState.isActive()
                ? com.killer560.hub.roomsim.SimAltitude.offset() : 0;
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
                    // A lever he has clicked stays hidden for the run, as a taken chest does (killer560,
                    // 2026-10-06: "clicking levers doesn't hide them from secret waypoints"). The click
                    // listener in register() always marked it; this scan put it straight back on the
                    // next rebuild because, unlike addGroup, it never asked COLLECTED.
                    if (COLLECTED.contains(real) || !seen.add(real)) continue;
                    // A dummy lever is no secret and opens nothing (Red Blue's cage nook, killer560 2026-10-17).
                    if (com.killer560.hub.secrets.DummyLevers.isDummy(real)) {
                        if (changed("dummy:" + real.toShortString(), "y")) {
                            LOGGER.info("[SecretWaypoints] lever at {} skipped: dummy lever", real.toShortString());
                        }
                        continue;
                    }
                    AABB box = boxFor(real, Kind.LEVER, cfg.getBoxSize());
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
     * The next uncollected leg of the room's community route: its path as a line, its etherwarp, mine and click
     * spots as boxes. A route of his own for the room wins, and the leg ends where its secret is already taken.
     */
    private static void addCommunityRoute(String room, int clayX, int clayZ, int rotation, SecretWaypointsConfig cfg) {
        if (!cfg.isCommunityRoutes() || com.killer560.hub.autoroutes.RouteStore.getInstance().ownRoute(room) != null) return;
        List<CommunityRoutes.Step> steps = CommunityRoutes.forRoom(room);
        if (steps == null) return;
        int shift = com.killer560.hub.roomsim.SimState.isActive() ? com.killer560.hub.roomsim.SimAltitude.offset() : 0;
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
        // In the SIM, the whole floor is shifted vertically - about 123 blocks down normally, and 185 up on a
        // floor carrying Higher Blaze - so a database y has to be shifted with it or every waypoint hangs in
        // the void at the height the room would have had on Hypixel. Zero everywhere else.
        int shift = com.killer560.hub.roomsim.SimState.isActive()
                ? com.killer560.hub.roomsim.SimAltitude.offset() : 0;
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
            // killer560, 2026-09-27: "if a chest is ever a mimic then it should be red on the cheat version.
            // You can tell because it will be a trapped chest." A real secret chest is always a plain
            // minecraft:chest; a Mimic disguises itself as the SAME secret position but as a trapped chest
            // block, which the room database's own hash-based room identification already treats as
            // cosmetic variance (see RoomDatabase.IGNORED_CORE_BLOCKS) - i.e. it can't tell them apart
            // either, so this has to be a live world check, same as every other cheat-build detector in this
            // mod. Cheat-only: knowing a chest is a monster before it attacks you is exactly the kind of
            // information advantage the rest of this mod's cheat features are already gated on.
            if (kind == Kind.CHEST && com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && isMimic(real)) {
                if (changed("mimic:" + real.toShortString(), "y")) {
                    LOGGER.info("[SecretWaypoints] chest at {} is a trapped chest: drawn red as a mimic", real.toShortString());
                }
                wr = 1f;
                wg = 0f;
                wb = 0f;
            }
            AABB box = boxFor(real, kind, cfg.getBoxSize());
            CACHED.add(new Waypoint(box,
                    (box.minX + box.maxX) * 0.5, (box.minY + box.maxY) * 0.5, (box.minZ + box.maxZ) * 0.5,
                    wr, wg, wb, a, real, kind, labelFor(kind, group)));
        }
    }

    /**
     * Where an ITEM secret really lies: the database block, or the block above it when the database block is a
     * full-height solid block with air on top. An item cannot lie inside the floor. Checked against the 135 room
     * captures (2026-10-19, every chest and essence of the database landing on its capture block): two rooms' items
     * are one block low, Black Flag's (database 22,59,27, inside coarse dirt) and Granite's (14,60,24, inside stone
     * bricks), so their waypoints sat buried in the floor. Every other room's items are in the open and are untouched.
     * An unloaded block reads as air, so it is left where the database says.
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

    /** killer560 (change 62): full-block waypoint vs hitbox-only waypoint. The HITBOX numbers are the real
     *  vanilla shapes of what the waypoint marks, not invented sizes. */
    private static AABB boxFor(BlockPos pos, Kind kind, SecretWaypointsConfig.BoxSize size) {
        double x = pos.getX();
        double y = pos.getY();
        double z = pos.getZ();
        if (size == SecretWaypointsConfig.BoxSize.FULL_BLOCK) return new AABB(x, y, z, x + 1, y + 1, z + 1);
        return switch (kind) {
            case CHEST -> new AABB(x + 0.0625, y, z + 0.0625, x + 0.9375, y + 0.875, z + 0.9375);
            // killer560, 2026-10-01: "can you make the item waypoints a bit larger for the secret waypoints."
            // Was the literal dropped-item cube, 0.25 wide and 0.25 tall, which is the item's real footprint
            // and much smaller than the item READS on screen once it is spinning and bobbing. Half a block
            // wide and 0.4 tall now - the same reasoning as the wither box on 2026-09-27, and still clearly
            // smaller than BAT or CHEST so the kinds stay tellable apart at a glance. FULL_BLOCK remains the
            // setting for anyone who wants the whole cube.
            //
            // This is the REDSTONE KEY box too: addGroup passes Kind.ITEM for keys as well as items.
            case ITEM -> new AABB(x + 0.25, y, z + 0.25, x + 0.75, y + 0.4, z + 0.75);
            case BAT -> new AABB(x + 0.25, y, z + 0.25, x + 0.75, y + 0.9, z + 0.75);
            // killer560, 2026-09-27: "the wither essence one is too small and should be the size of a
            // Minecraft skull" - vanilla's real floor SkullBlock shape (Block.box(4,0,4,12,8,12), i.e.
            // 8/16 wide and deep, 8/16 tall), not the small dropped-item cube ITEM uses.
            case WITHER -> new AABB(x + 0.25, y, z + 0.25, x + 0.75, y + 0.5, z + 0.75);
            // No vanilla footprint to copy (a lever's real hitbox depends on which face it's mounted on
            // and is thin either way) - close to ITEM's box but a little larger, closer to how big a lever
            // actually reads on screen.
            case LEVER -> new AABB(x + 0.3125, y, z + 0.3125, x + 0.6875, y + 0.375, z + 0.6875);
            // Never reached: crypts and princes are boxed by their whole tomb in addCrypts.
            case CRYPT, PRINCE, ROUTE -> new AABB(x, y, z, x + 1, y + 1, z + 1);
        };
    }

    /** Something to draw this frame: a snapshot, and Blood Rush Helper is not hiding it. */
    private static boolean drawing() {
        return (!CACHED.isEmpty() || !routeLines.isEmpty()) && !com.killer560.hub.bloodrush.BloodRushHelperFeature.hidesSecretWaypoints();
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
