package com.killer560.hub.livemap.predict;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.HeldMap;
import com.killer560.hub.livemap.MapInference;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.roomsim.RoomLShape;
import com.killer560.hub.roomsim.RoomLibrary;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Predictive Rooms: names a room he has not entered from what he has SEEN of it, and fills in only as much of it as that settles.
 *
 * <p><b>What it sees.</b> Every {@link #SAMPLE_EVERY_TICKS} ticks ({@link #SAMPLE_WHILE_SEEING_TICKS} while the last sweep
 * met an unopened room, with extra rays round the ones that did, {@link #FOCUS_MAX_RAYS}) a grid of rays leaves his eyes
 * across his field of view ({@link ClipContext}). The first block each ray hits, if it stands inside a room tile the held
 * map does not show opened, is recorded with its block id. No other block is ever looked at.
 *
 * <p><b>What it knows.</b> The room library in the jar (the sim's captured rooms, {@link RoomLibrary}). A candidate is one
 * room, turned one of four ways, placed so its footprint covers the tile the block was seen in and no opened tile. Every
 * seen block inside a candidate's footprint is compared with the block that room has there (block ids only; tile edges,
 * chests, heads, doors and a puzzle's moving parts are skipped: {@link #VOLATILE}). A candidate that disagrees with more
 * than {@link #MISMATCH_FLOOR} plus {@link #MISMATCH_RATE} of what it was compared with is ruled out, for good.
 *
 * <p><b>What it says.</b> For a tile with at least {@link #MIN_EVIDENCE} seen blocks: if every candidate still standing is
 * the same room, and each has matched at least {@link #MIN_MATCHES} blocks, that is the room. Tiles EVERY standing candidate
 * covers are certain and filled in; tiles only some cover are "?". Two different rooms still standing: nothing. Doors are
 * never predicted.
 */
public final class RoomPredictor {

    private static final Logger LOGGER = ModLog.get("killer560smod-livemap");

    // Not final: tests sweep them through {@link #tune}. Nothing in the mod writes them.
    /** Ticks between sweeps; while the previous sweep met an unopened room, {@link #SAMPLE_WHILE_SEEING_TICKS}. Short, since most of a glance's time to a name is the wait for the next sweep. */
    static int SAMPLE_EVERY_TICKS = 2;
    /** The sweep interval while the previous sweep met an unopened room ({@link #FOCUS_MAX_RAYS}). */
    static int SAMPLE_WHILE_SEEING_TICKS = 1;
    private static boolean lastSweepProductive = false;
    static final int RAYS_X = 24;
    static final int RAYS_Y = 14;
    /** How far a ray reaches: 96 covers two whole tiles ahead from anywhere in the tile he stands in (31 + 2 x 32), so the second room through a doorway gets a name. A ray records only the first block it meets. */
    static double RAY_RANGE = 96.0;
    /** Seen blocks a tile needs before anything is said about it. Low, since a player glancing through a doorway gives a tile 50-120 blocks; what makes a name safe is that every other room has been ruled out ({@link #decide}) and the one left matched {@link #MIN_MATCHES} blocks. */
    static int MIN_EVIDENCE = 20;
    /** Blocks every placement still standing must have matched before its room is named. Tested with 5-8% of seen blocks read as other blocks, once a {@link Candidate#soft} match stopped counting here ({@link #SOFT_COUNTS}). */
    static int MIN_MATCHES = 15;
    static int MISMATCH_FLOOR = 3;
    static double MISMATCH_RATE = 0.04;
    /** Blocks from a tile's edge that are never compared: its wall and doorways. */
    static final int EDGE = 2;
    static final int MAX_OBSERVATIONS = 80_000;
    /** (candidate, seen block) comparisons per client tick. */
    static final int WORK_PER_TICK = 250_000;

    private static final int TILES = 6;
    private static final int TILE_PITCH = 32;
    /** World x (or z) where tile 0's 31 blocks begin. */
    private static final int ORIGIN = DungeonModel.START_X - RoomLibrary.TILE / 2;

    /** Prediction for one target tile. Tiles are 11x11 grid indices (even cells). */
    public record Prediction(int tile, String name, String type, int[] certainTiles, int[] uncertainTiles,
                             boolean turnKnown, int candidates, int evidence) {
    }

    // What he has seen: append-only, one entry per block.
    private static long[] obsPos = new long[4096];
    private static int[] obsBlock = new int[4096];
    private static int[] obsTile = new int[4096];
    private static float[] obsEye = new float[4096 * 3];
    private static float[] obsHit = new float[4096 * 3];
    private static int obsCount = 0;
    /** Packed position -> observation index; primitive, so a ray's lookup boxes no Long. */
    private static final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap OBS_INDEX = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
    private static final int[] EVIDENCE = new int[TILES * TILES];

    private static final Map<String, Integer> BLOCK_IDS = new HashMap<>();
    private static final List<String> BLOCK_NAMES = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** {@link #blockId} of a block's registry name, by the block itself (one entry per block type). */
    private static final it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap<net.minecraft.world.level.block.Block> BLOCK_OF =
            new it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap<>();

    static {
        BLOCK_OF.defaultReturnValue(-1);
    }
    private static boolean[] ignored = new boolean[64];

    private static final class Candidate {
        final RoomLibrary.Room room;
        final int[] norm;        // palette index -> block id, -1 = never compared
        final int rot;
        final int ax;
        final int az;
        final long tiles;        // bit tz * 6 + tx
        final int worldX0;
        final int worldZ0;
        /** {@link #VOLATILE} boxes of this room, or null. */
        final int[][] volatileBoxes;
        /** {@link #volatilePalette} of this room, or null. */
        final java.util.BitSet volatilePalette;
        int matches;
        /** Seen blocks inside a {@link #VOLATILE} box that are one of the blocks the moving parts are made of. */
        int soft;
        int mismatches;
        int cursor;
        boolean dead;

        Candidate(RoomLibrary.Room room, int[] norm, int rot, int ax, int az, long tiles) {
            this.room = room;
            this.norm = norm;
            this.rot = rot;
            this.ax = ax;
            this.az = az;
            this.tiles = tiles;
            this.worldX0 = ORIGIN + ax * TILE_PITCH - room.margin;
            this.worldZ0 = ORIGIN + az * TILE_PITCH - room.margin;
            this.volatileBoxes = volatileBoxes(room);
            this.volatilePalette = volatilePalette(room);
        }

        String key() {
            return room.name + "@" + rot + "@" + ax + "," + az;
        }
    }

    private static final Map<String, Candidate> ALL = new HashMap<>();
    @SuppressWarnings("unchecked")
    private static final List<Candidate>[] BY_TILE = new List[TILES * TILES];
    /** By capture, like {@link #VOLATILE_PALETTE}: a library reload replaces a room with one whose palette differs. */
    private static final Map<RoomLibrary.Room, int[]> NORM_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<Integer, Prediction> PREDICTIONS = new HashMap<>();
    /** Bumped whenever {@link #PREDICTIONS} is replaced or cleared (the Dungeon Map's draw cache keys on it). */
    private static int predictionsVersion = 0;

    private static int generation = Integer.MIN_VALUE;
    private static Object level = null;
    private static int ticks = 0;
    private static int sampleSeed = 0;
    private static String status = "idle";
    private static boolean dirty = false;

    private RoomPredictor() {
    }

    /** Logging only: tiles whose "every placement ruled out" was logged this floor, the full store, and the gate. */
    private static final boolean[] LOGGED_RULED_OUT = new boolean[TILES * TILES];
    private static boolean loggedFull = false;
    private static String loggedGate;

    private static void logGate(String gate) {
        if (!gate.equals(loggedGate)) {
            loggedGate = gate;
            LOGGER.info("[Predict] predictive rooms: {}", gate);
        }
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("RoomPredictor", RoomPredictor::tick));
    }

    private static void tick(Minecraft client) {
        int gen = DungeonModel.resetGeneration();
        if (gen != generation || client.level != level) {
            generation = gen;
            level = client.level;
            reset();
        }
        if (!PredictiveRoomsConfig.getInstance().isEnabled() || client.player == null || client.level == null) {
            logGate(!PredictiveRoomsConfig.getInstance().isEnabled() ? "off" : "no player or level");
            return;
        }
        if (!namesRead && RoomLibrary.isReady()) {
            // The part of infos() that needs no room database, ahead of the first dungeon: it took that tick 12 to 18 ms.
            namesRead = true;
            warm();
        }
        boolean sim = com.killer560.hub.dungeon.SimHooks.isActive();
        if (!(sim || com.killer560.hub.secrets.DungeonState.isInDungeon()) || DungeonModel.isInBoss()) {
            logGate(DungeonModel.isInBoss() ? "in boss" : "not in a dungeon");
            setStatus("not in a dungeon clear");
            return;
        }
        if (!RoomLibrary.isReady()) {
            logGate("waiting for the room library");
            RoomLibrary.loadAsync();
            setStatus("waiting for the room library");
            return;
        }
        logGate(!RoomDatabase.isReady() ? "running (room database not loaded yet)" : sim ? "running (sim)" : "running");
        if (!RoomDatabase.isReady()) {
            RoomDatabase.ensureLoading();
        } else {
            warm();
        }
        noteStartTile(client.player.getEyePosition());
        noteOpenedChange();
        step(client, client.player.getEyePosition(), client.player.getViewVector(1.0f));
    }

    /**
     * The tile (tz * TILES + tx) he stood in when the floor began, before any held map existed: the start room, or -1.
     *
     * <p>Before the run Hypixel has given no map, so {@link HeldMap#available()} is false and nothing was known to be
     * opened: the start room itself was a tile to look into from its doorway gap, and a wrong room could be named over
     * it. The start room is the one room a player knows is opened before the map does: he is in it.
     */
    private static int startTile = -1;

    /** Records {@link #startTile} the first time he is inside a tile's walls with no held map. */
    private static void noteStartTile(Vec3 eye) {
        if (startTile >= 0 || HeldMap.available()) {
            return;
        }
        int tx = Math.floorDiv((int) Math.floor(eye.x) - ORIGIN, TILE_PITCH);
        int tz = Math.floorDiv((int) Math.floor(eye.z) - ORIGIN, TILE_PITCH);
        int[] floor = HeldMap.floorTiles();
        if (tx < 0 || tz < 0 || tx >= floor[0] || tz >= floor[1]) {
            return; // the (0, 100, 0) placeholder before the server places him, or off the floor
        }
        int gridIdx = tz * 2 * DungeonLayout.GRID + tx * 2;
        BlockPos c = DungeonLayout.cellCenter(gridIdx);
        if (Math.abs(eye.x - (c.getX() + 0.5)) < 15.5 && Math.abs(eye.z - (c.getZ() + 0.5)) < 15.5) {
            startTile = tz * TILES + tx;
            LOGGER.info("[Predict] no held map yet: tile {},{} is the start room (he is in it) - never looked into or"
                    + " covered by a placement until the map arrives", tx, tz);
        }
    }

    /** Whether a room tile (grid index) is opened: the held map's answer, or before it exists the start room. */
    private static boolean opened(int gridIdx) {
        if (HeldMap.available()) {
            return HeldMap.roomOpened(gridIdx);
        }
        int t = (gridIdx / DungeonLayout.GRID / 2) * TILES + (gridIdx % DungeonLayout.GRID) / 2;
        return t == startTile;
    }

    /** The opened tiles as last decided on (bit tz * TILES + tx), with bit 63 = a held map was there. */
    private static long openedSeen = Long.MIN_VALUE + 1;

    /** The tile the map proves to be the Blood Room ({@link MapInference#bloodTile}) as last decided on: no other room covers it. */
    private static int bloodTile = -1;

    /** Re-decides every prediction when the opened tiles (the held map arriving at the start of the run above all) or the Blood Room's tile change, since {@link #decide} only ran when something new was seen or compared. */
    private static void noteOpenedChange() {
        int blood = MapInference.bloodTile(true);
        if (blood != bloodTile) {
            bloodTile = blood;
            dirty = true;
        }
        long mask = HeldMap.available() ? 1L << 63 : 0L;
        for (int t = 0; t < TILES * TILES; t++) {
            if (opened((t / TILES) * 2 * DungeonLayout.GRID + (t % TILES) * 2)) {
                mask |= 1L << t;
            }
        }
        if (mask != openedSeen) {
            if (openedSeen != Long.MIN_VALUE + 1 && (mask & (1L << 63)) != (openedSeen & (1L << 63))) {
                LOGGER.info("[Predict] held map {}: {} opened tile(s) - every prediction decided again",
                        (mask & (1L << 63)) != 0 ? "arrived" : "gone", Long.bitCount(mask & ~(1L << 63)));
            }
            openedSeen = mask;
            dirty = true;
        }
    }

    /** Test hook: the start tile recorded before the held map ({@code tz * 6 + tx}), or -1. */
    public static int startTile() {
        return startTile;
    }

    /** One tick's work, seen from {@code eye} looking along {@code view}. */
    private static void step(Minecraft client, Vec3 eye, Vec3 view) {
        // Every tick while the last sweep found a room he can see into, every other tick otherwise.
        if (++ticks >= (lastSweepProductive ? SAMPLE_WHILE_SEEING_TICKS : SAMPLE_EVERY_TICKS)) {
            ticks = 0;
            sample(client, eye, view);
        }
        evaluate();
        if (dirty) {
            dirty = false;
            decide();
        }
    }

    /** Forgets everything seen: a new floor or a new world. */
    public static void reset() {
        if (obsCount > 0 || !PREDICTIONS.isEmpty()) {
            LOGGER.info("[Predict] reset (new floor or world): forgetting {} block(s) seen, {} placement(s), {} prediction(s)",
                    obsCount, ALL.size(), PREDICTIONS.size());
        }
        Arrays.fill(LOGGED_RULED_OUT, false);
        Arrays.fill(LOGGED_DISAGREE, false);
        startTile = -1;
        openedSeen = Long.MIN_VALUE + 1;
        loggedFull = false;
        ticks = 0;
        lastSweepProductive = false;
        sampleSeed = 0;
        obsCount = 0;
        OBS_INDEX.clear();
        PredictClip.reset();
        Arrays.fill(EVIDENCE, 0);
        Arrays.fill(REPORTED, false);
        ALL.clear();
        Arrays.fill(BY_TILE, null);
        PREDICTIONS.clear();
        predictionsVersion++;
        dirty = false;
    }

    /** One sweep of rays across his view. Only the first block each ray hits is read. */
    static void sample(Minecraft client, Vec3 eye, Vec3 f) {
        lastSweepProductive = false;
        Vec3 right = f.cross(new Vec3(0, 1, 0));
        if (right.lengthSqr() < 1.0e-6) {
            right = new Vec3(1, 0, 0);
        }
        right = right.normalize();
        Vec3 up = right.cross(f).normalize();
        double vfov = Math.toRadians(Math.max(30, Math.min(110, client.options.fov().get())));
        double aspect = client.getWindow() == null || client.getWindow().getHeight() == 0 ? 16.0 / 9.0
                : (double) client.getWindow().getWidth() / client.getWindow().getHeight();
        double tanV = Math.tan(vfov / 2);
        double tanH = tanV * aspect;
        // A different sub-grid offset each sweep, so successive sweeps land between the last one's rays.
        sampleSeed = (sampleSeed + 1) % 16;
        double jx = ((sampleSeed % 4) + 0.5) / 4.0;
        double jy = ((sampleSeed / 4) + 0.5) / 4.0;
        int[] floor = HeldMap.floorTiles();
        if (obsCount >= MAX_OBSERVATIONS) {
            if (!loggedFull) {
                loggedFull = true;
                LOGGER.info("[Predict] observation store full ({} blocks): no more sweeps this floor", obsCount);
            }
            return; // record() keeps nothing more, whatever a ray meets
        }
        // Which tiles a hit may be recorded in, for this sweep (he does not move during it): isTarget, once per tile.
        boolean anyTarget = false;
        int minTx = TILES;
        int maxTx = -1;
        int minTz = TILES;
        int maxTz = -1;
        for (int tz = 0; tz < TILES; tz++) {
            for (int tx = 0; tx < TILES; tx++) {
                boolean t = tx < floor[0] && tz < floor[1] && isTarget(eye, tz * 2 * DungeonLayout.GRID + tx * 2);
                if (!t && BY_TILE[tz * TILES + tx] != null && !REPORTED[tz * TILES + tx]) {
                    reportClosed(tz * TILES + tx);
                }
                SWEEP_TARGET[tz * TILES + tx] = t;
                anyTarget |= t;
                if (t) {
                    minTx = Math.min(minTx, tx);
                    maxTx = Math.max(maxTx, tx);
                    minTz = Math.min(minTz, tz);
                    maxTz = Math.max(maxTz, tz);
                }
            }
        }
        if (!anyTarget) {
            return; // every hit would be thrown away (all opened, or only the tile he stands in)
        }
        // The blocks a hit can count in (record: its tile must be a target), for PredictClip's early end of a ray.
        sweepMinX = ORIGIN + minTx * TILE_PITCH;
        sweepMaxX = ORIGIN + (maxTx + 1) * TILE_PITCH - 1;
        sweepMinZ = ORIGIN + minTz * TILE_PITCH;
        sweepMaxZ = ORIGIN + (maxTz + 1) * TILE_PITCH - 1;
        sweepClip = new ClipContext(eye, eye, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, client.player);
        int hits = 0;
        for (int i = 0; i < RAYS_X; i++) {
            for (int j = 0; j < RAYS_Y; j++) {
                double u = ((i + jx) / RAYS_X) * 2 - 1;
                double v = ((j + jy) / RAYS_Y) * 2 - 1;
                int t = castRay(client, eye, f, right, up, tanH, tanV, u, v, floor);
                if (t >= 0) {
                    HIT_U[hits] = u;
                    HIT_V[hits] = v;
                    HIT_TILE[hits] = t;
                    hits++;
                }
            }
        }
        lastSweepProductive = hits > 0;
        // Which of those rays get the extra rays round them: the ones into the tile that has the least to go on, first.
        int productive = Math.min(hits, FOCUS_SEEDS.length / 2);
        // A stable insertion sort on primitive keys (same order as a stable Arrays.sort by need), with no boxing or lambda per sweep.
        int[] order = HIT_ORDER;
        int[] need = HIT_NEED;
        for (int k = 0; k < hits; k++) {
            int key = focusNeed(HIT_TILE[k]);
            int at = k;
            while (at > 0 && need[at - 1] > key) {
                need[at] = need[at - 1];
                order[at] = order[at - 1];
                at--;
            }
            need[at] = key;
            order[at] = k;
        }
        for (int k = 0; k < productive; k++) {
            FOCUS_SEEDS[k * 2] = HIT_U[order[k]];
            FOCUS_SEEDS[k * 2 + 1] = HIT_V[order[k]];
        }
        // Where the grid found a room he can see into (in a corridor, through a doorway that is a narrow slot in his view)
        // the gaps round each of those rays are filled in, eight more rays a third of the grid's spacing apart. They go
        // only where the room is already known to show, at most {@link #FOCUS_MAX_RAYS} more; a second round
        // ({@link #FOCUS_LEVELS}) puts eight more a ninth of the spacing apart round each extra ray that met the room.
        double du = 2.0 / RAYS_X / 3.0;
        double dv = 2.0 / RAYS_Y / 3.0;
        int extra = 0;
        double[] seeds = FOCUS_SEEDS;
        double[] next = FOCUS_NEXT;
        int count = productive;
        for (int level = 1; level <= FOCUS_LEVELS && count > 0; level++) {
            int nextCount = 0;
            boolean deeper = level < FOCUS_LEVELS;
            for (int k = 0; k < count && extra + 8 <= FOCUS_MAX_RAYS; k++) {
                double u0 = seeds[k * 2];
                double v0 = seeds[k * 2 + 1];
                for (int a = -1; a <= 1; a++) {
                    for (int b = -1; b <= 1; b++) {
                        if (a != 0 || b != 0) {
                            double u = u0 + a * du;
                            double v = v0 + b * dv;
                            if (castRay(client, eye, f, right, up, tanH, tanV, u, v, floor) >= 0 && deeper
                                    && nextCount < next.length / 2) {
                                next[nextCount * 2] = u;
                                next[nextCount * 2 + 1] = v;
                                nextCount++;
                            }
                            extra++;
                        }
                    }
                }
            }
            double[] swap = seeds;
            seeds = next;
            next = swap;
            count = nextCount;
            du /= 3;
            dv /= 3;
        }
    }

    /** Extra rays a sweep may cast round the grid rays that met an unopened room ({@link #sample}). */
    static int FOCUS_MAX_RAYS = 1024;
    /** Rounds of extra rays: 1 is the eight round each grid ray; 2 adds eight a third as far round each of those that met the room, and so on, within {@link #FOCUS_MAX_RAYS}. */
    static int FOCUS_LEVELS = 2;
    /** Room for {@link #FOCUS_MAX_RAYS} up to 2048 (testkit tuning). */
    private static final double[] FOCUS_SEEDS = new double[2 * (2048 / 8)];
    private static final double[] FOCUS_NEXT = new double[2 * (2048 / 8)];
    /** Test only, 0 outside tests: the share of seen blocks {@link #record} reads as another. */
    static double TEST_NOISE = 0;
    /** Whether {@link Candidate#soft} matches count toward {@link #MIN_MATCHES}. Off: noise in seen blocks plus Water Board's board planes (which match whatever stone a look meets) could name Water Board wrongly. */
    static boolean SOFT_COUNTS = false;
    /** Test only: the old comparison budget, every block in a span charged ({@link #evaluate}). */
    static boolean LEGACY_WORK = false;

    /** Test hook: sets one tunable by its field name; {@code "defaults"} puts every one back as shipped. Returns the tuning now in force, as {@link #tuning} prints it. */
    public static String tune(String key, double value) {
        switch (key) {
            case "defaults" -> {
                SAMPLE_EVERY_TICKS = 2;
                SAMPLE_WHILE_SEEING_TICKS = 1;
                RAY_RANGE = 96.0;
                MIN_EVIDENCE = 20;
                MIN_MATCHES = 15;
                MISMATCH_FLOOR = 3;
                MISMATCH_RATE = 0.04;
                FOCUS_MAX_RAYS = 1024;
                FOCUS_LEVELS = 2;
                TEST_NOISE = 0;
                SOFT_COUNTS = false;
                LEGACY_WORK = false;
            }
            case "LEGACY_WORK" -> LEGACY_WORK = value != 0;
            case "SAMPLE_EVERY_TICKS" -> SAMPLE_EVERY_TICKS = Math.max(1, (int) value);
            case "SAMPLE_WHILE_SEEING_TICKS" -> SAMPLE_WHILE_SEEING_TICKS = Math.max(1, (int) value);
            case "RAY_RANGE" -> RAY_RANGE = value;
            case "MIN_EVIDENCE" -> MIN_EVIDENCE = (int) value;
            case "MIN_MATCHES" -> MIN_MATCHES = (int) value;
            case "MISMATCH_FLOOR" -> MISMATCH_FLOOR = (int) value;
            case "MISMATCH_RATE" -> MISMATCH_RATE = value;
            case "FOCUS_MAX_RAYS" -> FOCUS_MAX_RAYS = Math.max(0, Math.min(2048, (int) value));
            case "FOCUS_LEVELS" -> FOCUS_LEVELS = Math.max(0, Math.min(4, (int) value));
            case "TEST_NOISE" -> TEST_NOISE = Math.max(0, Math.min(1, value));
            case "SOFT_COUNTS" -> SOFT_COUNTS = value != 0;
            default -> throw new IllegalArgumentException("no tunable " + key);
        }
        return tuning();
    }

    /** Test hook: the tunables in force. */
    public static String tuning() {
        return "every " + SAMPLE_EVERY_TICKS + "/" + SAMPLE_WHILE_SEEING_TICKS + " ticks, rays " + RAYS_X + "x" + RAYS_Y
                + " +" + FOCUS_MAX_RAYS + " in " + FOCUS_LEVELS + " level(s), range " + RAY_RANGE + ", evidence "
                + MIN_EVIDENCE + ", matches " + MIN_MATCHES + ", mismatch " + MISMATCH_FLOOR + "+" + MISMATCH_RATE
                + (SOFT_COUNTS ? ", soft matches counted" : "") + (LEGACY_WORK ? ", legacy work budget" : "") + (TEST_NOISE > 0 ? ", TEST NOISE " + TEST_NOISE : "");
    }
    /** This sweep's grid rays that met a tile being looked into: screen position and tile. */
    private static final double[] HIT_U = new double[RAYS_X * RAYS_Y];
    private static final double[] HIT_V = new double[RAYS_X * RAYS_Y];
    private static final int[] HIT_TILE = new int[RAYS_X * RAYS_Y];
    /** {@link #sample}'s scratch: hit indices by focus need, and their keys. */
    private static final int[] HIT_ORDER = new int[RAYS_X * RAYS_Y];
    private static final int[] HIT_NEED = new int[RAYS_X * RAYS_Y];

    /**
     * How little a tile has to go on, lowest first: a tile with no name yet before one that has one, and among those the
     * one with the fewest blocks seen. Orders which rays get the extra rays ({@link #sample}).
     */
    private static int focusNeed(int t) {
        boolean named = PREDICTIONS.containsKey((t / TILES) * 2 * DungeonLayout.GRID + (t % TILES) * 2);
        return (named ? MAX_OBSERVATIONS : 0) + EVIDENCE[t];
    }

    /** Casts one ray at screen position {@code u, v} (each -1..1 across the view) and records what it meets. Returns the tile (tz * TILES + tx) when it met a block inside a tile being looked into, else -1. */
    private static int castRay(Minecraft client, Vec3 eye, Vec3 f, Vec3 right, Vec3 up, double tanH, double tanV,
                                   double u, double v, int[] floor) {
        // The same arithmetic as f.add(right.scale(u * tanH)).add(up.scale(v * tanV)).normalize() and eye.add(dir.scale(RAY_RANGE)), without the Vec3 allocations.
        double su = u * tanH;
        double sv = v * tanV;
        double dx = f.x + right.x * su + up.x * sv;
        double dy = f.y + right.y * su + up.y * sv;
        double dz = f.z + right.z * su + up.z * sv;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-5F) {
            dx = 0;
            dy = 0;
            dz = 0;
        } else {
            dx /= len;
            dy /= len;
            dz /= len;
        }
        double ex = eye.x + dx * RAY_RANGE;
        double ey = eye.y + dy * RAY_RANGE;
        double ez = eye.z + dz * RAY_RANGE;
        // A ray whose whole reach lies over tiles none of which is a target can only meet blocks record() throws away: not cast.
        if (!reachesTarget(Math.min(eye.x, ex), Math.min(eye.z, ez), Math.max(eye.x, ex), Math.max(eye.z, ez))) {
            return -1;
        }
        boolean hit = PredictClip.clip(client.level, sweepClip, eye, ex, ey, ez, sweepMinX, sweepMaxX, sweepMinZ,
                sweepMaxZ);
        if (VERIFY_CLIP) {
            verifyClip(client, eye, new Vec3(ex, ey, ez), hit);
        }
        if (!hit) {
            return -1;
        }
        return record(client, PredictClip.HIT_POS, eye, PredictClip.hitX, PredictClip.hitY, PredictClip.hitZ, floor);
    }

    /** This sweep's {@link PredictClip} inputs: the target tiles' block box and one shared shape context. */
    private static int sweepMinX;
    private static int sweepMaxX;
    private static int sweepMinZ;
    private static int sweepMaxZ;
    private static ClipContext sweepClip;

    /** Test only (testkit): every ray is also cast with vanilla's {@code level.clip} and the answers compared. */
    public static boolean VERIFY_CLIP = false;
    private static long verifiedRays;
    private static long clipMismatches;

    /** Rays compared and mismatches found since {@link #VERIFY_CLIP} went on (testkit). */
    public static long[] clipVerifyCounts() {
        return new long[] {verifiedRays, clipMismatches};
    }

    private static void verifyClip(Minecraft client, Vec3 eye, Vec3 end, boolean fastHit) {
        verifiedRays++;
        HitResult v = client.level.clip(new ClipContext(eye, end, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE,
                client.player));
        BlockHitResult vb = v instanceof BlockHitResult b && v.getType() == HitResult.Type.BLOCK ? b : null;
        boolean same;
        Vec3 fastAt = fastHit ? new Vec3(PredictClip.hitX, PredictClip.hitY, PredictClip.hitZ) : null;
        if (!fastHit) {
            // A miss, or the ray left the target box: vanilla's hit (if any) must lie in a tile that cannot count.
            same = vb == null || !hitTileIsTarget(vb.getBlockPos());
        } else {
            same = vb != null && vb.getBlockPos().equals(PredictClip.HIT_POS) && vb.getLocation().equals(fastAt)
                    && vb.getDirection() == PredictClip.hitDir && vb.isInside() == PredictClip.hitInside;
        }
        if (!same) {
            clipMismatches++;
            if (clipMismatches <= 5) {
                LOGGER.warn("[Predict] clip mismatch: eye {} end {} fast {} vanilla {}", eye, end,
                        !fastHit ? "none" : PredictClip.HIT_POS + " " + fastAt + " " + PredictClip.hitDir,
                        vb == null ? "none" : vb.getBlockPos() + " " + vb.getLocation() + " " + vb.getDirection());
            }
        }
    }

    /** Whether a block lies in a tile this sweep records hits in (record's tile test, without its side effects). */
    private static boolean hitTileIsTarget(BlockPos pos) {
        int tx = Math.floorDiv(pos.getX() - ORIGIN, TILE_PITCH);
        int tz = Math.floorDiv(pos.getZ() - ORIGIN, TILE_PITCH);
        return tx >= 0 && tz >= 0 && tx < TILES && tz < TILES && SWEEP_TARGET[tz * TILES + tx];
    }

    /** Tiles whose outcome {@link #reportClosed} has logged, once a floor. */
    private static final boolean[] REPORTED = new boolean[TILES * TILES];

    /** One line when a tile he looked into stops being looked into (he walked in, or the map opened it): what Predictive Rooms made of it and, when nothing, why (too little seen, comparisons still running, every placement ruled out, too few matches, or more than one room fitting). */
    private static void reportClosed(int t) {
        REPORTED[t] = true;
        String where = (t % TILES) + "," + (t / TILES);
        Prediction p = PREDICTIONS.get((t / TILES) * 2 * DungeonLayout.GRID + (t % TILES) * 2);
        if (p != null) {
            LOGGER.info("[Predict] tile {} closed: named {} from {} block(s) seen", where, p.name(), EVIDENCE[t]);
            return;
        }
        int alive = 0;
        int behind = 0;
        int fewestMatches = Integer.MAX_VALUE;
        Set<String> names = new LinkedHashSet<>();
        for (Candidate c : BY_TILE[t]) {
            if (c.dead) {
                continue;
            }
            alive++;
            behind += c.cursor < obsCount ? 1 : 0;
            fewestMatches = Math.min(fewestMatches, c.matches + (SOFT_COUNTS ? c.soft : 0));
            if (names.size() < 4) {
                names.add(c.room.name);
            }
        }
        String why = EVIDENCE[t] < MIN_EVIDENCE ? "too little seen"
                : behind > 0 ? "comparisons still running"
                : alive == 0 ? "every placement ruled out"
                : names.size() > 1 ? "more than one room fits"
                : "too few matches";
        LOGGER.info("[Predict] tile {} closed: no answer ({}) - {} block(s) seen, {} of {} placement(s) standing{}", where,
                why, EVIDENCE[t], alive, BY_TILE[t].size(),
                names.isEmpty() ? "" : ", rooms " + names + ", fewest matches " + fewestMatches);
        if (EVIDENCE[t] >= MIN_EVIDENCE) {
            logRuledOutRooms(t);
        }
    }

    /** Tiles whose ruled-out rooms {@link #logRuledOutRooms} has logged, once a floor. */
    private static final boolean[] LOGGED_DISAGREE = new boolean[TILES * TILES];
    /** How many ruled-out rooms, and how many differing blocks of each, one tile's diagnostic names. */
    static final int DISAGREE_ROOMS = 3;
    static final int DISAGREE_BLOCKS = 6;

    /** Diagnostic logging only: once per tile a floor, when the tile ends with no answer, the rooms ruled out there that came closest are logged with the seen blocks that disagreed with them. */
    private static void logRuledOutRooms(int t) {
        if (LOGGED_DISAGREE[t] || BY_TILE[t] == null) {
            return;
        }
        LOGGED_DISAGREE[t] = true;
        Map<String, Candidate> best = new HashMap<>();
        for (Candidate c : BY_TILE[t]) {
            if (!c.dead) {
                continue;
            }
            Candidate b = best.get(c.room.name);
            if (b == null || mismatchShare(c) < mismatchShare(b)) {
                best.put(c.room.name, c);
            }
        }
        List<Candidate> ranked = new ArrayList<>(best.values());
        ranked.sort(java.util.Comparator.comparingDouble(RoomPredictor::mismatchShare));
        String where = (t % TILES) + "," + (t / TILES);
        if (ranked.isEmpty()) {
            LOGGER.info("[Predict] tile {} ruled out: no room was ruled out here", where);
            return;
        }
        for (int i = 0; i < Math.min(DISAGREE_ROOMS, ranked.size()); i++) {
            Candidate c = ranked.get(i);
            LOGGER.info("[Predict] tile {} ruled out {} ({} matches, {} mismatches; closest {} of {} room(s) ruled out here): {}",
                    where, c.key(), c.matches + c.soft, c.mismatches, i + 1, ranked.size(),
                    disagreements(c.key(), DISAGREE_BLOCKS));
        }
    }

    private static double mismatchShare(Candidate c) {
        int n = c.matches + c.soft + c.mismatches;
        return n == 0 ? 1.0 : (double) c.mismatches / n;
    }

    /** {@link #isTarget} per tile (tz * TILES + tx) for the sweep in progress; false off the floor. */
    private static final boolean[] SWEEP_TARGET = new boolean[TILES * TILES];

    /** Whether any tile under the x/z box (widened a block each way) is a target this sweep. */
    private static boolean reachesTarget(double minX, double minZ, double maxX, double maxZ) {
        int tx0 = Math.max(0, Math.floorDiv((int) Math.floor(minX) - 1 - ORIGIN, TILE_PITCH));
        int tz0 = Math.max(0, Math.floorDiv((int) Math.floor(minZ) - 1 - ORIGIN, TILE_PITCH));
        int tx1 = Math.min(TILES - 1, Math.floorDiv((int) Math.floor(maxX) + 1 - ORIGIN, TILE_PITCH));
        int tz1 = Math.min(TILES - 1, Math.floorDiv((int) Math.floor(maxZ) + 1 - ORIGIN, TILE_PITCH));
        for (int tz = tz0; tz <= tz1; tz++) {
            for (int tx = tx0; tx <= tx1; tx++) {
                if (SWEEP_TARGET[tz * TILES + tx]) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Records the block a ray met; returns its tile when it lies inside a tile being looked into (seen before or not),
     *  else -1. */
    private static int record(Minecraft client, BlockPos pos, Vec3 eye, double hitX, double hitY, double hitZ,
                              int[] floor) {
        int tx = Math.floorDiv(pos.getX() - ORIGIN, TILE_PITCH);
        int tz = Math.floorDiv(pos.getZ() - ORIGIN, TILE_PITCH);
        if (tx < 0 || tz < 0 || tx >= floor[0] || tz >= floor[1]) {
            return -1;
        }
        int lx = pos.getX() - ORIGIN - tx * TILE_PITCH;
        int lz = pos.getZ() - ORIGIN - tz * TILE_PITCH;
        if (lx < EDGE || lz < EDGE || lx > RoomLibrary.TILE - 1 - EDGE || lz > RoomLibrary.TILE - 1 - EDGE) {
            return -1;
        }
        if (!SWEEP_TARGET[tz * TILES + tx]) {
            return -1; // isTarget, worked out once for the sweep
        }
        long key = pos.asLong();
        if (OBS_INDEX.containsKey(key) || obsCount >= MAX_OBSERVATIONS) {
            return tz * TILES + tx;
        }
        net.minecraft.world.level.block.Block b = client.level.getBlockState(pos).getBlock();
        int block = BLOCK_OF.getInt(b);
        if (block < 0) {
            block = blockId(BuiltInRegistries.BLOCK.getKey(b).toString());
            BLOCK_OF.put(b, block);
        }
        if (TEST_NOISE > 0 && !ignored(block)) {
            // Test only: a fixed share of seen blocks read as another block, picked by position so every variant sees the same noise.
            long h = key * 0x9E3779B97F4A7C15L;
            h ^= h >>> 29;
            h *= 0xBF58476D1CE4E5B9L;
            h ^= h >>> 32;
            if ((h & 0xFFFF) < TEST_NOISE * 65536) {
                int other = (int) ((h >>> 16) & 0x7FFFFFFF) % BLOCK_NAMES.size();
                if (other != block && !ignored(other)) {
                    block = other;
                }
            }
        }
        if (obsCount == obsPos.length) {
            int n = obsPos.length * 2;
            obsPos = Arrays.copyOf(obsPos, n);
            obsBlock = Arrays.copyOf(obsBlock, n);
            obsTile = Arrays.copyOf(obsTile, n);
            obsEye = Arrays.copyOf(obsEye, n * 3);
            obsHit = Arrays.copyOf(obsHit, n * 3);
        }
        int t = tz * TILES + tx;
        obsPos[obsCount] = key;
        obsBlock[obsCount] = block;
        obsTile[obsCount] = t;
        obsEye[obsCount * 3] = (float) eye.x;
        obsEye[obsCount * 3 + 1] = (float) eye.y;
        obsEye[obsCount * 3 + 2] = (float) eye.z;
        obsHit[obsCount * 3] = (float) hitX;
        obsHit[obsCount * 3 + 1] = (float) hitY;
        obsHit[obsCount * 3 + 2] = (float) hitZ;
        OBS_INDEX.put(key, obsCount);
        obsCount++;
        if (!ignored(block)) {
            EVIDENCE[t]++;
        }
        if (BY_TILE[t] == null) {
            buildCandidates(client, tx, tz, floor);
        }
        dirty = true;
        return t;
    }

    /** A tile is worth looking at when the held map does not show it opened and he is not standing in it. */
    private static boolean isTarget(Vec3 eye, int gridIdx) {
        if (opened(gridIdx)) {
            return false;
        }
        // Inside the tile's own 31 blocks; standing in the doorway gap between two tiles is in neither.
        BlockPos c = DungeonLayout.cellCenter(gridIdx);
        return !(Math.abs(eye.x - (c.getX() + 0.5)) < 15.5 && Math.abs(eye.z - (c.getZ() + 0.5)) < 15.5);
    }

    /** What a room contributes to every tile's candidates, worked out once (a scan of every column, its size in tiles, whether it is an L and its missing quarter per turn, its block ids), not rebuilt on each first look into a tile (render thread). */
    private record RoomInfo(RoomLibrary.Room room, int tilesX, int tilesZ, boolean noEntry, boolean isL, int[][] missing,
                            int[] norm) {
    }

    /** The usable rooms' {@link RoomInfo}, kept only once the room database is in (an L is told from a 2x2 through it). */
    private static volatile List<RoomInfo> infoCache;
    private static final java.util.concurrent.atomic.AtomicBoolean WARMING = new java.util.concurrent.atomic.AtomicBoolean();
    private static boolean namesRead;

    private static List<RoomInfo> infos() {
        List<RoomInfo> cached = infoCache;
        if (cached != null && (cached.isEmpty() || RoomLibrary.get(cached.get(0).room().name) == cached.get(0).room())) {
            return cached;
        }
        List<RoomInfo> out = new ArrayList<>();
        for (String name : RoomLibrary.names()) {
            RoomLibrary.Room room = RoomLibrary.get(name);
            if (room == null || !room.usable()) {
                continue;
            }
            int tilesX = Math.max(1, (room.sizeX - 1) / (RoomLibrary.TILE + 1));
            int tilesZ = Math.max(1, (room.sizeZ - 1) / (RoomLibrary.TILE + 1));
            RoomEntry entry = RoomDatabase.lookupByName(room.name);
            boolean isL = entry != null && entry.shape != null && "L".equalsIgnoreCase(entry.shape.trim());
            int[][] missing = null;
            if (isL) {
                missing = new int[4][];
                for (int r = 0; r < 4; r++) {
                    missing[r] = RoomLShape.missingTilePasted(room, r * 90);
                }
            }
            if (RoomDatabase.isReady() && VOLATILE.containsKey(room.name)) {
                volatilePalette(room); // the capture's turn and its moving parts' blocks, off the tick that first needs them
            }
            out.add(new RoomInfo(room, tilesX, tilesZ, entry == null, isL, missing,
                    NORM_CACHE.computeIfAbsent(room, RoomPredictor::normalise)));
        }
        if (RoomDatabase.isReady()) {
            infoCache = out;
        }
        return out;
    }

    /** Fills {@link #NORM_CACHE} on a background thread, and {@link #infoCache} too once the room database is in. */
    private static void warm() {
        if (infoCache == null && WARMING.compareAndSet(false, true)) {
            Thread t = new Thread(() -> {
                try {
                    infos();
                } finally {
                    WARMING.set(false);
                }
            }, "killer560smod-predict-warm");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void buildCandidates(Minecraft client, int tx, int tz, int[] floor) {
        List<Candidate> list = new ArrayList<>();
        BY_TILE[tz * TILES + tx] = list;
        for (RoomInfo info : infos()) {
            RoomLibrary.Room room = info.room();
            int tilesX = info.tilesX();
            int tilesZ = info.tilesZ();
            boolean isL = info.isL();
            if (tilesX == 2 && tilesZ == 2 && info.noEntry()) {
                continue; // an L or a 2x2 cannot be told apart before the room database is in
            }
            if (VOLATILE.containsKey(room.name) && !RoomDatabase.isReady()) {
                continue; // its moving parts are placed through the capture's turn, which needs the database
            }
            int[] norm = info.norm();
            for (int rot = 0; rot < 360; rot += 90) {
                int w = rot % 180 == 0 ? tilesX : tilesZ;
                int h = rot % 180 == 0 ? tilesZ : tilesX;
                int[] missing = isL ? info.missing()[rot / 90] : null;
                if (isL && missing == null) {
                    continue;
                }
                for (int ax = tx - w + 1; ax <= tx; ax++) {
                    for (int az = tz - h + 1; az <= tz; az++) {
                        if (ax < 0 || az < 0 || ax + w > floor[0] || az + h > floor[1]) {
                            continue;
                        }
                        long mask = 0;
                        boolean ok = true;
                        for (int i = 0; i < w && ok; i++) {
                            for (int k = 0; k < h; k++) {
                                if (missing != null && missing[0] == i && missing[1] == k) {
                                    continue;
                                }
                                int gx = ax + i;
                                int gz = az + k;
                                if (opened(gz * 2 * DungeonLayout.GRID + gx * 2)) {
                                    ok = false;
                                    break;
                                }
                                mask |= 1L << (gz * TILES + gx);
                            }
                        }
                        if (!ok || (mask & (1L << (tz * TILES + tx))) == 0) {
                            continue;
                        }
                        Candidate c = new Candidate(room, norm, rot, ax, az, mask);
                        Candidate existing = ALL.putIfAbsent(c.key(), c);
                        list.add(existing != null ? existing : c);
                    }
                }
            }
        }
        LOGGER.info("[Predict] tile {},{}: {} candidate placement(s)", tx, tz, list.size());
    }

    /** Palette index to block id, block-state properties dropped and every kind of air folded into one. */
    private static int[] normalise(RoomLibrary.Room room) {
        int[] out = new int[room.palette.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = blockId(room.palette.get(i));
        }
        return out;
    }

    /** Runs every standing candidate over what has been seen since it last looked, within a budget. */
    static void evaluate() {
        evaluate(EVAL_NANOS);
    }

    /** Longest one tick's comparisons run (the rest wait for the next tick: they resume from each candidate's cursor). */
    private static final long EVAL_NANOS = 5_000_000L;

    private static void evaluate(long limitNanos) {
        long start = System.nanoTime();
        int work = 0;
        int off = DungeonLayout.simYOffset();
        for (Candidate c : ALL.values()) {
            if (c.dead || c.cursor >= obsCount) {
                continue;
            }
            // The budget counts what a candidate really does: a seen block in one of its tiles is one unit, one elsewhere a
            // sixteenth, and a candidate ruled out stops counting where it was ruled out.
            int budget = Math.max(1, WORK_PER_TICK - work);
            int end = LEGACY_WORK ? Math.min(obsCount, c.cursor + budget) : obsCount;
            int compared = 0;
            int skipped = 0;
            int i = c.cursor;
            for (; i < end; i++) {
                if (!LEGACY_WORK && compared + (skipped >> 4) >= budget) {
                    break;
                }
                if ((c.tiles & (1L << obsTile[i])) == 0) {
                    skipped++;
                    continue;
                }
                compared++;
                int observed = obsBlock[i];
                if (ignored(observed)) {
                    continue;
                }
                // The packed position is read in place: a BlockPos per observation per candidate was most of the tick's allocation.
                long packed = obsPos[i];
                int expected = expectedAt(c, BlockPos.getX(packed), BlockPos.getY(packed) - off, BlockPos.getZ(packed));
                if (expected == VOLATILE_EXPECTED) {
                    // A puzzle's moving part: its arrangement differs run to run, the blocks it is made of do not. One
                    // of those blocks agrees with the room; anything else says nothing (never a mismatch).
                    if (c.volatilePalette != null && c.volatilePalette.get(observed)) {
                        c.soft++;
                    }
                    continue;
                }
                if (expected < 0 || ignored(expected)) {
                    continue;
                }
                if (expected == observed) {
                    c.matches++;
                } else {
                    c.mismatches++;
                    if (c.mismatches > MISMATCH_FLOOR + MISMATCH_RATE * (c.matches + c.soft + c.mismatches)) {
                        c.dead = true;
                        break;
                    }
                }
            }
            work += LEGACY_WORK ? end - c.cursor : Math.max(1, compared + (skipped >> 4));
            c.cursor = c.dead ? obsCount : LEGACY_WORK ? end : i;
            dirty = true;
            if (work >= WORK_PER_TICK || System.nanoTime() - start > limitNanos) {
                return;
            }
        }
    }

    /**
     * Room-relative boxes {x0, y0, z0, x1, y1, z1} (inclusive; the room database's own frame) of rooms whose blocks there
     * differ from run to run for reasons that say nothing about which room it is. A block seen inside one is never a
     * mismatch; it is a match when the capture's box holds that block somewhere ({@link #volatilePalette}).
     *
     * <p>Water Board: the front glass is see-through to a ray, so most of what a look meets is the board behind it, which
     * differs per run (four layouts, and twenty-seven sticky pistons move its ore gates). Boxes: the maze plane, ore wall,
     * pistons and redstone behind the glass (relative z 26..30 from y 59 up) and the color columns (z 15..19, x 12..18,
     * y 54..57). The shell, floors, stairs, walkway and lever plinths are compared as for any room and name it.
     *
     * <p>Relative, not capture, coordinates, since a disk capture may be turned from the bundled one and wins
     * ({@code RoomLibrary}); each loaded capture's boxes are worked out from its own turn ({@link #volatileBoxes}).
     */
    private static final Map<String, int[][]> VOLATILE = Map.of(
            "Water Board", new int[][]{
                    {-1, 59, 26, 31, 100, 31},
                    {12, 54, 15, 18, 57, 19}});

    /** {@link #VOLATILE} turned into each loaded capture's own coordinates, by capture (a library reload replaces them). */
    private static final Map<RoomLibrary.Room, int[][]> VOLATILE_CAPTURE = new java.util.concurrent.ConcurrentHashMap<>();
    /** Every block id (not air, not {@link #changesDuringARun}) a capture has inside its {@link #VOLATILE} boxes. */
    private static final Map<RoomLibrary.Room, java.util.BitSet> VOLATILE_PALETTE = new java.util.concurrent.ConcurrentHashMap<>();
    /** What {@link #expectedAt} returns inside a {@link #VOLATILE} box. */
    private static final int VOLATILE_EXPECTED = -2;

    /** The blocks {@code room}'s moving parts are made of, from its capture: a seen block inside a {@link #VOLATILE} box that is one of these counts as a match, any other there says nothing. Never a mismatch, so another layout cannot rule the room out. Null when the room has no boxes. */
    static java.util.BitSet volatilePalette(RoomLibrary.Room room) {
        int[][] boxes = volatileBoxes(room);
        if (boxes == null) {
            return null;
        }
        return VOLATILE_PALETTE.computeIfAbsent(room, r -> {
            int[] norm = NORM_CACHE.computeIfAbsent(r, RoomPredictor::normalise);
            java.util.BitSet out = new java.util.BitSet();
            for (int[] b : boxes) {
                for (int y = b[1]; y <= b[4]; y++) {
                    for (int z = b[2]; z <= b[5]; z++) {
                        for (int x = b[0]; x <= b[3]; x++) {
                            short idx = r.at(x, y, z);
                            if (idx >= 0 && !"minecraft:air".equals(BLOCK_NAMES.get(norm[idx])) && !ignored(norm[idx])) {
                                out.set(norm[idx]);
                            }
                        }
                    }
                }
            }
            return out;
        });
    }

    /** {@code room}'s {@link #VOLATILE} boxes in its capture's coordinates (each box's corners go through {@code RoomDatabase.toRealCoord}), or null when it has none. Needs the room database: callers skip the room until it is ready. */
    static int[][] volatileBoxes(RoomLibrary.Room room) {
        int[][] rel = VOLATILE.get(room.name);
        if (rel == null) {
            return null;
        }
        return VOLATILE_CAPTURE.computeIfAbsent(room, r -> {
            int turn = com.killer560.hub.roomsim.RoomCaptureRotation.of(r);
            int[] clay = com.killer560.hub.roomsim.RoomCaptureRotation.clayCorner(r, 0, 0, 0, turn);
            int x0 = ORIGIN - r.margin;
            int z0 = ORIGIN - r.margin;
            int[][] out = new int[rel.length][];
            for (int i = 0; i < rel.length; i++) {
                int[] b = rel[i];
                BlockPos a = RoomDatabase.toRealCoord(relPos(b[0], b[1], b[2]), clay[0], clay[1], turn);
                BlockPos c = RoomDatabase.toRealCoord(relPos(b[3], b[4], b[5]), clay[0], clay[1], turn);
                out[i] = new int[]{Math.min(a.getX(), c.getX()) - x0, b[1], Math.min(a.getZ(), c.getZ()) - z0,
                        Math.max(a.getX(), c.getX()) - x0, b[4], Math.max(a.getZ(), c.getZ()) - z0};
            }
            LOGGER.info("[Predict] {}: capture turned {}, volatile capture box(es) {}", r.name, turn,
                    java.util.Arrays.deepToString(out));
            return out;
        });
    }

    private static RoomEntry.Pos relPos(int x, int y, int z) {
        RoomEntry.Pos p = new RoomEntry.Pos();
        p.x = x;
        p.y = y;
        p.z = z;
        return p;
    }

    /** Whether capture position x, cy, z lies in one of {@code boxes} (a room's {@link #VOLATILE} entry, or null). */
    static boolean volatileAt(int[][] boxes, int x, int cy, int z) {
        if (boxes == null) {
            return false;
        }
        for (int[] b : boxes) {
            if (x >= b[0] && x <= b[3] && cy >= b[1] && cy <= b[4] && z >= b[2] && z <= b[5]) {
                return true;
            }
        }
        return false;
    }

    /** Capture x of the block {@code lx, lz} from candidate {@code c}'s paste corner, turned with it. */
    private static int captureX(Candidate c, int lx, int lz) {
        return switch (c.rot) {
            case 90 -> lz;
            case 180 -> c.room.sizeX - 1 - lx;
            case 270 -> c.room.sizeX - 1 - lz;
            default -> lx;
        };
    }

    /** Capture z of the block {@code lx, lz} from candidate {@code c}'s paste corner, turned with it. */
    private static int captureZ(Candidate c, int lx, int lz) {
        return switch (c.rot) {
            case 90 -> c.room.sizeZ - 1 - lx;
            case 180 -> c.room.sizeZ - 1 - lz;
            case 270 -> lx;
            default -> lz;
        };
    }

    /** The block id candidate {@code c} has at world x/z and CAPTURE y, or -1 where its capture has nothing. */
    private static int expectedAt(Candidate c, int wx, int cy, int wz) {
        RoomLibrary.Room r = c.room;
        int x = captureX(c, wx - c.worldX0, wz - c.worldZ0);
        int z = captureZ(c, wx - c.worldX0, wz - c.worldZ0);
        if (volatileAt(c.volatileBoxes, x, cy, z)) {
            return VOLATILE_EXPECTED; // differs between runs of this room: judged by its palette alone (evaluate)
        }
        short idx = r.at(x, cy, z);
        return idx < 0 ? -1 : c.norm[idx];
    }

    private static void decide() {
        Map<Integer, Prediction> next = new HashMap<>();
        for (int t = 0; t < TILES * TILES; t++) {
            List<Candidate> list = BY_TILE[t];
            if (list == null || EVIDENCE[t] < MIN_EVIDENCE) {
                continue;
            }
            List<Candidate> standing = new ArrayList<>();
            for (Candidate c : list) {
                if (!c.dead && c.cursor >= obsCount && !coversTaken(c)) {
                    standing.add(c);
                }
            }
            boolean pending = false;
            for (Candidate c : list) {
                if (!c.dead && c.cursor < obsCount) {
                    pending = true;
                    break;
                }
            }
            if (!pending && standing.isEmpty() && !LOGGED_RULED_OUT[t]) {
                LOGGED_RULED_OUT[t] = true;
                LOGGER.info("[Predict] tile {},{}: every one of {} placement(s) ruled out or touching an opened room ({} block(s) seen)",
                        t % TILES, t / TILES, list.size(), EVIDENCE[t]);
                logRuledOutRooms(t);
            }
            if (pending || standing.isEmpty()) {
                continue;
            }
            Set<String> names = new LinkedHashSet<>();
            int fewestMatches = Integer.MAX_VALUE;
            for (Candidate c : standing) {
                names.add(c.room.name);
                fewestMatches = Math.min(fewestMatches, c.matches + (SOFT_COUNTS ? c.soft : 0));
            }
            if (names.size() != 1 || fewestMatches < MIN_MATCHES) {
                continue;
            }
            long all = -1L;
            long any = 0L;
            // One placement (turn and anchor) left among them.
            boolean oneTurn = true;
            Candidate first = standing.get(0);
            for (Candidate c : standing) {
                all &= c.tiles;
                any |= c.tiles;
                oneTurn &= c.rot == first.rot && c.ax == first.ax && c.az == first.az;
            }
            String name = names.iterator().next();
            RoomEntry entry = RoomDatabase.lookupByName(name);
            String type = entry != null && entry.type != null ? entry.type.toUpperCase(Locale.ROOT) : "NORMAL";
            int gridIdx = (t / TILES) * 2 * DungeonLayout.GRID + (t % TILES) * 2;
            next.put(gridIdx, new Prediction(gridIdx, name, type, tilesOf(all), tilesOf(any & ~all),
                    oneTurn, standing.size(), EVIDENCE[t]));
        }
        for (Map.Entry<Integer, Prediction> e : next.entrySet()) {
            Prediction old = PREDICTIONS.get(e.getKey());
            Prediction p = e.getValue();
            if (old == null || !old.name().equals(p.name()) || old.certainTiles().length != p.certainTiles().length) {
                LOGGER.info("[Predict] tile {}: {} ({} certain tile(s), {} unsure, {} placement(s) left, {} block(s) seen)",
                        e.getKey(), p.name(), p.certainTiles().length, p.uncertainTiles().length, p.candidates(),
                        p.evidence());
            }
        }
        for (Map.Entry<Integer, Prediction> e : PREDICTIONS.entrySet()) {
            if (!next.containsKey(e.getKey())) {
                LOGGER.info("[Predict] tile {}: prediction {} withdrawn (no longer a single room with enough matches)",
                        e.getKey(), e.getValue().name());
            }
        }
        if (!sameDrawn(PREDICTIONS, next)) {
            predictionsVersion++;   // only when the map would draw something else: it repaints on every bump
        }
        PREDICTIONS.clear();
        PREDICTIONS.putAll(next);
        setStatus(obsCount + " block(s) seen, " + PREDICTIONS.size() + " prediction(s)");
    }

    /** Whether two prediction sets draw the same: per tile, the same name, type, certain and unsure tiles. */
    private static boolean sameDrawn(Map<Integer, Prediction> a, Map<Integer, Prediction> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (Map.Entry<Integer, Prediction> e : a.entrySet()) {
            Prediction x = e.getValue();
            Prediction y = b.get(e.getKey());
            if (y == null || !x.name().equals(y.name()) || !x.type().equals(y.type())
                    || !Arrays.equals(x.certainTiles(), y.certainTiles())
                    || !Arrays.equals(x.uncertainTiles(), y.uncertainTiles())) {
                return false;
            }
        }
        return true;
    }

    /** Whether a placement covers an opened tile, or the Blood Room's with another room. */
    private static boolean coversTaken(Candidate c) {
        for (int t = 0; t < TILES * TILES; t++) {
            int idx = (t / TILES) * 2 * DungeonLayout.GRID + (t % TILES) * 2;
            if ((c.tiles & (1L << t)) != 0 && (opened(idx) || idx == bloodTile && !c.room.name.equals("Blood"))) {
                return true;
            }
        }
        return false;
    }

    private static int[] tilesOf(long mask) {
        int[] out = new int[Long.bitCount(mask & ((1L << (TILES * TILES)) - 1))];
        int n = 0;
        for (int t = 0; t < TILES * TILES; t++) {
            if ((mask & (1L << t)) != 0) {
                out[n++] = (t / TILES) * 2 * DungeonLayout.GRID + (t % TILES) * 2;
            }
        }
        return out;
    }

    private static synchronized int blockId(String state) {
        String id = state;
        int bracket = id.indexOf('[');
        if (bracket >= 0) {
            id = id.substring(0, bracket);
        }
        if (id.equals("minecraft:cave_air") || id.equals("minecraft:void_air")) {
            id = "minecraft:air";
        }
        Integer known = BLOCK_IDS.get(id);
        if (known != null) {
            return known;
        }
        int n = BLOCK_NAMES.size();
        BLOCK_IDS.put(id, n);
        BLOCK_NAMES.add(id);
        if (n >= ignored.length) {
            ignored = Arrays.copyOf(ignored, ignored.length * 2);
        }
        ignored[n] = changesDuringARun(id);
        return n;
    }

    private static boolean ignored(int block) {
        return block >= 0 && block < ignored.length && ignored[block];
    }

    /**
     * Blocks that differ between this run and the capture for reasons that say nothing about which room it is:
     * secrets (chests, heads, the redstone key's block), doors and gates, crypts' and Superboom walls' stand-ins,
     * fluids and fire, planks (the room database's own core hash ignores them too), and barriers.
     */
    private static boolean changesDuringARun(String id) {
        return id.endsWith("chest") || id.endsWith("_head") || id.endsWith("_skull") || id.endsWith("_planks")
                || id.equals("minecraft:coal_block") || id.equals("minecraft:red_terracotta")
                || id.startsWith("minecraft:infested_") || id.equals("minecraft:barrier")
                || id.equals("minecraft:redstone_block") || id.equals("minecraft:water") || id.equals("minecraft:lava")
                || id.endsWith("fire") || id.equals("minecraft:light") || id.equals("minecraft:structure_void")
                || id.equals("minecraft:piston_head") || id.equals("minecraft:moving_piston");
    }

    /** Every current prediction, by the tile it was made for. */
    public static List<Prediction> predictions() {
        return new ArrayList<>(PREDICTIONS.values());
    }

    /** The live predictions, not a copy: for the per-frame hover/click hit-test. Read on the client thread only. */
    public static java.util.Collection<Prediction> predictionsView() {
        return PREDICTIONS.values();
    }

    public static int predictionsVersion() {
        return predictionsVersion;
    }

    public static Prediction predictionFor(int gridIdx) {
        return PREDICTIONS.get(gridIdx);
    }

    public static String status() {
        return status;
    }

    private static void setStatus(String s) {
        if (!s.equals(status)) {
            status = s;
        }
    }

    /** Test hook: how many blocks he has seen. */
    public static int observationCount() {
        return obsCount;
    }

    /** Test hook: the block id seen at a position, or null when that block was never seen. */
    public static String observedAt(BlockPos pos) {
        long key = pos.asLong();
        return OBS_INDEX.containsKey(key) ? BLOCK_NAMES.get(obsBlock[OBS_INDEX.get(key)]) : null;
    }

    /** Test hook: every seen block with the eye it was seen from and where the ray met it,
     *  {bx, by, bz, ex, ey, ez, hx, hy, hz}. */
    public static List<double[]> observations() {
        List<double[]> out = new ArrayList<>(obsCount);
        for (int i = 0; i < obsCount; i++) {
            BlockPos p = BlockPos.of(obsPos[i]);
            out.add(new double[]{p.getX(), p.getY(), p.getZ(), obsEye[i * 3], obsEye[i * 3 + 1], obsEye[i * 3 + 2],
                    obsHit[i * 3], obsHit[i * 3 + 1], obsHit[i * 3 + 2]});
        }
        return out;
    }

    /** Test hook: seen blocks counted toward a tile (grid index). */
    public static int evidence(int gridIdx) {
        int t = (gridIdx / DungeonLayout.GRID / 2) * TILES + (gridIdx % DungeonLayout.GRID) / 2;
        return t >= 0 && t < EVIDENCE.length ? EVIDENCE[t] : 0;
    }

    /** Test hook: the placements still standing for a tile, "name@rotation@ax,az". */
    public static List<String> standing(int gridIdx) {
        int t = (gridIdx / DungeonLayout.GRID / 2) * TILES + (gridIdx % DungeonLayout.GRID) / 2;
        List<String> out = new ArrayList<>();
        if (t < 0 || t >= BY_TILE.length || BY_TILE[t] == null) {
            return out;
        }
        for (Candidate c : BY_TILE[t]) {
            if (!c.dead) {
                out.add(c.key() + " " + (c.matches + c.soft) + "/" + c.mismatches);
            }
        }
        return out;
    }

    /**
     * Test hook: every seen block placement {@code key} ("name@rotation@ax,az", as {@link #standing} prints it, dead or not)
     * disagrees with, "x,y,z seen=<id> expected=<id>", up to {@code max}. Empty when the placement was never built.
     */
    public static List<String> disagreements(String key, int max) {
        List<String> out = new ArrayList<>();
        Candidate c = ALL.get(key);
        if (c == null) {
            return out;
        }
        int off = DungeonLayout.simYOffset();
        for (int i = 0; i < obsCount && out.size() < max; i++) {
            if ((c.tiles & (1L << obsTile[i])) == 0 || ignored(obsBlock[i])) {
                continue;
            }
            long packed = obsPos[i];
            int expected = expectedAt(c, BlockPos.getX(packed), BlockPos.getY(packed) - off, BlockPos.getZ(packed));
            if (expected < 0 || ignored(expected) || expected == obsBlock[i]) {
                continue;
            }
            int lx = BlockPos.getX(packed) - c.worldX0;
            int lz = BlockPos.getZ(packed) - c.worldZ0;
            out.add(BlockPos.getX(packed) + "," + BlockPos.getY(packed) + "," + BlockPos.getZ(packed) + " (capture "
                    + captureX(c, lx, lz) + "," + (BlockPos.getY(packed) - off) + "," + captureZ(c, lx, lz) + ") seen="
                    + BLOCK_NAMES.get(obsBlock[i]) + " expected=" + BLOCK_NAMES.get(expected));
        }
        return out;
    }

    /** Test hook: runs the comparisons and the decision now, as many ticks' worth as it takes. */
    public static void settle() {
        for (int i = 0; i < 400; i++) {
            boolean pending = false;
            for (Candidate c : ALL.values()) {
                if (!c.dead && c.cursor < obsCount) {
                    pending = true;
                    break;
                }
            }
            if (!pending) {
                break;
            }
            evaluate(Long.MAX_VALUE);
        }
        decide();
    }
}
