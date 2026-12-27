package com.killer560.hub.livemap;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.livemap.predict.LayoutGuesser;
import com.killer560.hub.livemap.predict.PredictiveRoomsConfig;
import com.killer560.hub.livemap.predict.RoomDoorways;
import com.killer560.hub.livemap.predict.RoomPredictor;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The dungeon floor as far as it can be told: the rooms the map shows (and, on the cheat build, the rooms the block scan
 * found) as facts, and for every other tile the guess of {@link LayoutGuesser}, each with how sure it is. This is the one
 * place a feature reads a guessed room from: a map draws {@link #current}, a cheat feature that decides asks
 * {@link #planning}, and one that must not act on a guess checks {@link #confidence} (1 for a known room). The map's
 * picture is one whole floor ({@link LayoutGuesser.Plan}); the chances stay what features read.
 *
 * <p>The guess reads no block of a tile it guesses: its inputs are the facts above, the rooms already named by sight, the
 * floor and the tab's puzzle rows. It is worked out again only when one of those changed, off the client thread.
 */
public final class PredictedLayout {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-livemap");
    private static final int G = DungeonLayout.GRID;
    private static final int W = LayoutGuesser.W;
    private static final int T = LayoutGuesser.T;
    private static final int TRIES = 20000;
    private static final int[] SHAPE_TILES = LayoutGuesser.SHAPE_TILES;
    /** The special rooms a one-tile dead end can be, in {@link SpecialRoomGuess}'s order. */
    private static final int[] SPECIALS = {LayoutGuesser.CHAMPION, LayoutGuesser.TRAP, LayoutGuesser.PUZZLE};
    private static final PredictedLayout EMPTY = new PredictedLayout(LayoutGuesser.Result.NONE, null, 0, 0);

    /** From what the map shows. */
    private static final Slot SEEN = new Slot(false);
    /** From that and the block scan. Two slots, as Stream Safe Map asks for both in one tick. */
    private static final Slot SCANNED = new Slot(true);
    private static ExecutorService worker;
    private static int published;
    private static int computes;
    private static boolean testInline;
    private static String testFloor;

    private final LayoutGuesser.Result res;
    /** The floor the maps paint, null none. */
    private final LayoutGuesser.Plan plan;
    private final int version;
    private final long key;

    private PredictedLayout(LayoutGuesser.Result res, LayoutGuesser.Plan plan, int version, long key) {
        this.res = res;
        this.plan = plan;
        this.version = version;
        this.key = key;
    }

    /**
     * The layout for the maps that draw it; never null, and empty while Predict Unseen Rooms is off. The cheat build's
     * Funny Map draws the scanned floor, so scanned rooms are facts there.
     */
    public static PredictedLayout current() {
        return !PredictiveRoomsConfig.getInstance().isLayoutGuess() ? EMPTY
                : (BuildVariant.CHEAT_FEATURES_ENABLED && LiveMapConfig.getInstance().isFunnyMap() ? SCANNED : SEEN).poll();
    }

    /** The layout for a cheat feature that decides by it, whatever the maps draw: every scanned room is a fact, also before
     *  the run starts, when there is no map to read yet. Never null. */
    public static PredictedLayout planning() {
        return (BuildVariant.CHEAT_FEATURES_ENABLED ? SCANNED : SEEN).poll();
    }

    /** Whether {@link #planning} still answers from older facts: the newer guess is being worked out. */
    public static boolean planningPending() {
        Slot slot = BuildVariant.CHEAT_FEATURES_ENABLED ? SCANNED : SEEN;
        return slot.poll().key != slot.wantedKey;
    }

    /** One set of facts and its guess. Only the worker writes {@link #finished}; the rest changes on the client thread,
     *  once a tick, so one frame never sees two guesses. */
    private static final class Slot {
        private final boolean scan;
        private PredictedLayout answer = EMPTY;
        private volatile PredictedLayout finished = EMPTY;
        private volatile long wantedKey;
        private int lastTick = Integer.MIN_VALUE;
        private int lastGeneration;
        private long lastStamp;
        /** The floor last painted, which stays while it still fits; dropped with the map it was drawn for. */
        private LayoutGuesser.Plan drawn;
        private int drawnGeneration;

        Slot(boolean scan) {
            this.scan = scan;
        }

        /** Looks at the inputs once a tick. When one changed, the new guess is worked out on its own thread and is here a
         *  moment later; until then this answers the previous one. */
        PredictedLayout poll() {
            int tick = LiveMapFeature.tickCount();
            if (tick == lastTick) {
                return answer;
            }
            lastTick = tick;
            int generation = LiveMapFeature.resetGeneration();
            if (generation != lastGeneration) {
                lastGeneration = generation;
                answer = EMPTY; // another floor
            }
            String floor = testFloor != null ? testFloor : com.killer560.hub.secrets.DungeonState.getFloor();
            int puzzles = SpecialRoomGuess.puzzleCount();
            String rows = SpecialRoomGuess.puzzleRows();
            long stamp = HeldMap.answersVersion() * 31 + LiveMapFeature.mapVersion();
            stamp = stamp * 31 + RoomPredictor.predictionsVersion();
            stamp = stamp * 31 + puzzles;
            stamp = stamp * 31 + rows.hashCode();
            stamp = stamp * 31 + generation;
            stamp = stamp * 31 + (floor == null ? 0 : floor.hashCode()) + 1;
            if (stamp != lastStamp) {
                lastStamp = stamp;
                request(buildView(floor, scan, puzzles, rows));
            }
            if (finished.key == wantedKey) {
                answer = finished;
            }
            return answer;
        }

        private void request(LayoutGuesser.View view) {
            long key = view == null ? 0 : view.key() | 1;
            if (key == wantedKey) {
                return; // the same facts as last time: nothing new to guess
            }
            wantedKey = key;
            if (view == null) {
                finished = EMPTY;
            } else if (testInline) {
                compute(view, key, lastGeneration);
            } else {
                if (worker == null) {
                    worker = Executors.newSingleThreadExecutor(r -> {
                        Thread thread = new Thread(r, "killer560smod-layout-guess");
                        thread.setDaemon(true);
                        return thread;
                    });
                }
                int generation = lastGeneration;
                boolean real = !com.killer560.hub.dungeon.SimHooks.isActive();
                worker.execute(() -> {
                    SeenFloors.load();
                    compute(view, key, generation);
                    if (real) {
                        SeenFloors.seen(view);
                    }
                });
            }
        }

        private void compute(LayoutGuesser.View view, long key, int generation) {
            if (key != wantedKey) {
                return; // the map moved on while this waited
            }
            long start = System.nanoTime();
            LayoutGuesser.Result res = LayoutGuesser.guess(view, key, LayoutGuesser.DRAWS, TRIES);
            LayoutGuesser.Plan plan = LayoutGuesser.plan(view, res, key, LayoutGuesser.PLAN_DRAWS, TRIES,
                    generation == drawnGeneration ? drawn : null);
            drawn = plan;
            drawnGeneration = generation;
            synchronized (PredictedLayout.class) {
                computes++;
                if (key != wantedKey) {
                    return;
                }
                finished = new PredictedLayout(res, plan, ++published, key);
                int blood = res.bloodTile();
                LOGGER.debug("[LayoutGuess] floor {} puzzles {}: {} draw(s) fit{} in {} ms, blood {}", view.floor,
                        view.puzzles, res.samples, res.relaxed ? " (rules loosened)" : "",
                        (System.nanoTime() - start) / 1_000_000, blood < 0 ? "unknown"
                                : blood % W + "," + blood / W + " " + Math.round(res.blood[blood] * 100) + "%");
            }
        }
    }

    private static int cell(int tile) {
        return tile % W * 2 + tile / W * 2 * G;
    }

    private static int tileOf(int idx) {
        int gx = idx % G;
        int gz = idx / G;
        return idx < 0 || idx >= G * G || (gx & 1) != 0 || (gz & 1) != 0 ? -1 : gx / 2 + gz / 2 * W;
    }

    private static int edgeOfCell(int idx) {
        int gx = idx % G;
        int gz = idx / G;
        if (idx < 0 || idx >= G * G || (gx & 1) == (gz & 1)) {
            return -1;
        }
        int tile = gx / 2 + gz / 2 * W;
        return (gx & 1) != 0 ? LayoutGuesser.east(tile) : LayoutGuesser.south(tile);
    }

    private static int side(int tile, int dir, int cols, int rows) {
        int c = tile % W;
        int r = tile / W;
        return switch (dir) {
            case 0 -> c + 1 < cols ? tile + 1 : -1;
            case 1 -> r + 1 < rows ? tile + W : -1;
            case 2 -> c > 0 ? tile - 1 : -1;
            default -> r > 0 ? tile - W : -1;
        };
    }

    private static int typeOf(String type) {
        if (type != null) {
            String upper = type.toUpperCase(Locale.ROOT);
            for (int k = 0; k < LayoutGuesser.TYPES; k++) {
                if (LayoutGuesser.TYPE_NAMES[k].equals(upper)) {
                    return k;
                }
            }
        }
        return LayoutGuesser.NORMAL;
    }

    private static int shapeOf(String shape) {
        return Arrays.asList(LayoutGuesser.SHAPE_NAMES).indexOf(shape);
    }

    /** Grid cells as view tiles, or null when one lies outside the floor or on a room the view already knows. */
    private static int[] freeTiles(LayoutGuesser.View v, int[] cells) {
        int[] out = new int[cells.length];
        for (int i = 0; i < cells.length; i++) {
            int t = tileOf(cells[i]);
            if (t < 0 || v.room[t] == LayoutGuesser.NONE || v.room[t] >= 0) {
                return null;
            }
            out[i] = t;
        }
        return out.length == 0 ? null : out;
    }

    /**
     * Everything known, as the guess's input. {@code scan} (cheat build): a scanned room and its doors are facts too and
     * replace the guess there, also before Hypixel hands the map over. Without it only the map item's rooms and the rooms
     * named by sight go in, never a block of a tile the map does not show. {@code rows}: {@link SpecialRoomGuess#puzzleRows}.
     */
    private static LayoutGuesser.View buildView(String floor, boolean scan, int puzzles, String rows) {
        if (floor == null || floor.isEmpty() || !scan && !HeldMap.available()) {
            return null;
        }
        char last = floor.charAt(floor.length() - 1);
        int number = floor.equals("E") ? 0 : Character.isDigit(last) ? last - '0' : -1;
        if (number < 0 || number > 7) {
            return null;
        }
        int[] size = com.killer560.hub.dungeon.SimHooks.isActive() ? HeldMap.floorTiles() : LiveMapFeature.floorRooms(floor);
        LayoutGuesser.View v = new LayoutGuesser.View(number, size[0], size[1]);
        // the rooms the map shows opened, joined as it joins them
        int[] queue = new int[T];
        for (int t = 0; t < T; t++) {
            if (v.room[t] != LayoutGuesser.UNKNOWN) {
                continue;
            }
            if (!HeldMap.roomOpened(cell(t))) {
                if (HeldMap.roomShown(cell(t))) {
                    v.room[t] = LayoutGuesser.STUB;
                }
                continue;
            }
            int n = 0;
            int id = v.addRoom(typeOf(HeldMap.roomType(cell(t))), -1, true, t);
            queue[n++] = t;
            for (int i = 0; i < n; i++) {
                for (int d = 0; d < 4; d++) {
                    int o = side(queue[i], d, v.cols, v.rows);
                    if (o >= 0 && v.room[o] != id && HeldMap.roomOpened(cell(o))
                            && HeldMap.joined((cell(queue[i]) + cell(o)) / 2)) {
                        v.room[o] = id;
                        queue[n++] = o;
                    }
                }
            }
        }
        int[] doors = new int[T];
        for (int t = 0; t < T; t++) {
            for (int d = 0; d < 2; d++) {
                int o = side(t, d, v.cols, v.rows);
                if (o < 0) {
                    continue;
                }
                int e = d == 0 ? LayoutGuesser.east(t) : LayoutGuesser.south(t);
                int a = v.room[t];
                int b = v.room[o];
                int door = HeldMap.doorType((cell(t) + cell(o)) / 2);
                if (a >= 0 && a == b) {
                    v.edge[e] = LayoutGuesser.E_JOIN;
                } else if (door != DungeonLayout.DOOR_NONE) {
                    boolean entrance = door == DungeonLayout.DOOR_ENTRANCE
                            || (a >= 0 && v.roomType[a] == LayoutGuesser.ENTRANCE)
                            || (b >= 0 && v.roomType[b] == LayoutGuesser.ENTRANCE);
                    v.edge[e] = entrance ? LayoutGuesser.E_ENTRANCE : door == DungeonLayout.DOOR_WITHER
                            ? LayoutGuesser.E_WITHER : door == DungeonLayout.DOOR_BLOOD ? LayoutGuesser.E_BLOOD
                            : LayoutGuesser.E_DOOR;
                    // a door leads to a room, shown yet or not
                    if (a == LayoutGuesser.UNKNOWN) {
                        v.room[t] = LayoutGuesser.STUB;
                    }
                    if (b == LayoutGuesser.UNKNOWN) {
                        v.room[o] = LayoutGuesser.STUB;
                    }
                    if (a >= 0) {
                        doors[a]++;
                    }
                    if (b >= 0) {
                        doors[b]++;
                    }
                } else if (a >= 0 || b >= 0) {
                    v.edge[e] = LayoutGuesser.E_WALL; // an opened room shows all its doors
                }
            }
        }
        if (rows.isEmpty()) {
            v.puzzles = puzzles;
        } else {
            v.tab(rows); // it names the opened rooms, so before any other room is added
        }
        // the map colors a rare room as a normal one: a normal one-tile dead end is one
        int[] tiles = new int[T];
        for (int t = 0; t < T; t++) {
            if (v.room[t] >= 0) {
                tiles[v.room[t]]++;
            }
        }
        for (int id = 0; id < v.rooms; id++) {
            if (tiles[id] == 1 && doors[id] == 1 && v.roomType[id] == LayoutGuesser.NORMAL) {
                v.roomType[id] = LayoutGuesser.RARE;
            }
        }
        if (BuildVariant.CHEAT_FEATURES_ENABLED && scan) {
            for (LiveMapFeature.RoomGroup g : LiveMapFeature.groupsView()) {
                int[] free = g.entry == null ? null : freeTiles(v, g.tiles);
                if (free != null) {
                    int shape = shapeOf(g.entry.shape);
                    int id = v.addRoom(typeOf(g.entry.type), shape, shape < 0 || free.length >= SHAPE_TILES[shape], free);
                    v.roomDoors[id] = RoomDoorways.of(g.entry.name);
                }
            }
            // The Blood Room its door proves is a fact too, even while its chunk reads empty.
            int blood = MapInference.bloodTile(false);
            int[] proven = blood < 0 ? null : freeTiles(v, new int[]{blood});
            if (proven != null) {
                v.addRoom(typeOf("BLOOD"), shapeOf("1x1"), true, proven);
            }
            for (int t = 0; t < T; t++) {
                if (v.room[t] == LayoutGuesser.UNKNOWN) {
                    v.room[t] = LiveMapFeature.effectiveTile(cell(t)) == LiveMapFeature.Tile.ROOM ? LayoutGuesser.STUB
                            : LiveMapFeature.seenEmpty(cell(t)) ? LayoutGuesser.NONE : LayoutGuesser.UNKNOWN;
                }
                for (int d = 0; d < 2; d++) {
                    int o = side(t, d, v.cols, v.rows);
                    int e = d == 0 ? LayoutGuesser.east(t) : LayoutGuesser.south(t);
                    if (o < 0 || v.edge[e] != LayoutGuesser.E_UNKNOWN) {
                        continue;
                    }
                    int idx = (cell(t) + cell(o)) / 2;
                    LiveMapFeature.Tile door = LiveMapFeature.effectiveTile(idx);
                    if (door != LiveMapFeature.Tile.UNKNOWN && door != LiveMapFeature.Tile.ROOM) {
                        // a scanned door leads to a room on both sides
                        v.room[t] = v.room[t] == LayoutGuesser.UNKNOWN ? LayoutGuesser.STUB : v.room[t];
                        v.room[o] = v.room[o] == LayoutGuesser.UNKNOWN ? LayoutGuesser.STUB : v.room[o];
                    }
                    v.edge[e] = switch (door) {
                        case DOOR_NORMAL -> LayoutGuesser.E_DOOR;
                        case DOOR_WITHER -> LayoutGuesser.E_WITHER;
                        case DOOR_BLOOD -> LayoutGuesser.E_BLOOD;
                        case DOOR_ENTRANCE -> LayoutGuesser.E_ENTRANCE;
                        case ROOM -> v.room[t] >= 0 && v.room[t] == v.room[o] ? LayoutGuesser.E_JOIN
                                : LayoutGuesser.E_UNKNOWN;
                        case UNKNOWN -> LiveMapFeature.seenEmpty(idx) ? LayoutGuesser.E_WALL : LayoutGuesser.E_UNKNOWN;
                    };
                }
            }
        }
        // rooms named by sight: the name gives the shape and type, the tiles it must cover are facts
        Set<String> named = new HashSet<>();
        for (RoomPredictor.Prediction p : RoomPredictor.predictionsView()) {
            RoomEntry entry = RoomDatabase.lookupByName(p.name());
            int shape = entry == null ? -1 : shapeOf(entry.shape);
            int[] free = shape < 0 || !named.add(p.name()) ? null : freeTiles(v, p.certainTiles());
            if (free != null && free.length <= SHAPE_TILES[shape]) {
                int id = v.addRoom(typeOf(p.type()), shape, free.length == SHAPE_TILES[shape], free);
                v.roomDoors[id] = RoomDoorways.of(p.name());
            }
        }
        return v.rooms == 0 ? null : v;
    }

    public int version() {
        return version;
    }

    /** Whether there is a guess at all (the switch is on, a map is read and some whole floor fits it). */
    public boolean any() {
        return res.samples > 0;
    }

    /** Whether the room over grid cell {@code idx} is a guess: false for a known room and where nothing can be said. */
    public boolean guessed(int idx) {
        int t = tileOf(idx);
        return t >= 0 && !res.known[t] && res.guess[t] >= 0;
    }

    /** Whether {@link #draw} paints its guess over a room cell of the map item's map. */
    static boolean drawsAt(int idx) {
        PredictedLayout now = current();
        int t = tileOf(idx);
        return t >= 0 && now.plan != null && !now.res.known[t] && now.plan.mask[t] != 0
                && MapInference.current().cell()[idx] == MapInference.NOTHING && !HeldMap.roomOpened(idx);
    }

    /** The room type at a room cell, known or guessed ("NORMAL", "PUZZLE", "TRAP", "CHAMPION", "BLOOD", "FAIRY", "RARE",
     *  "ENTRANCE"), or null. */
    public String type(int idx) {
        int t = tileOf(idx);
        return t < 0 || res.guess[t] < 0 ? null : LayoutGuesser.TYPE_NAMES[res.guess[t]];
    }

    /** How sure {@link #type} is, 0 to 1; 1 for a known room. */
    public float confidence(int idx) {
        int t = tileOf(idx);
        return t < 0 ? 0 : res.known[t] ? 1 : res.typeChance(t);
    }

    /** The chance the room at a room cell is of the given type. */
    public float chance(int idx, String type) {
        int t = tileOf(idx);
        return t < 0 ? 0 : res.type[t][typeOf(type)];
    }

    /** The room cells of the likeliest room over a room cell (empty: none). */
    public int[] roomTiles(int idx) {
        int t = tileOf(idx);
        long mask = t < 0 ? 0 : res.roomMask[t];
        int[] out = new int[Long.bitCount(mask)];
        for (int i = 0; mask != 0; mask &= mask - 1) {
            out[i++] = cell(Long.numberOfTrailingZeros(mask));
        }
        return out;
    }

    /** How sure {@link #roomTiles} is. */
    public float roomConfidence(int idx) {
        int t = tileOf(idx);
        return t < 0 ? 0 : res.roomChance[t];
    }

    /** The likeliest Blood Room cell while the map has not shown it, -1 none. */
    public int bloodTile() {
        int t = res.bloodTile();
        return t < 0 ? -1 : cell(t);
    }

    public float bloodConfidence() {
        int t = res.bloodTile();
        return t < 0 ? 0 : res.blood[t];
    }

    /** The chance a connector cell holds a door. */
    public float doorChance(int connectorIdx) {
        int e = edgeOfCell(connectorIdx);
        return e < 0 ? 0 : res.door[e];
    }

    /** The chance a connector cell is on the walk from the entrance to the Blood Room (a wither or blood door). */
    public float witherChance(int connectorIdx) {
        int e = edgeOfCell(connectorIdx);
        return e < 0 ? 0 : res.wither[e];
    }

    /** The chance in percent (0 to 99: only a proof is 100) that at most {@code limit} rooms lie between the Entrance and
     *  the Blood Room, the Fairy Room not counted, given that it is {@code least} to {@code most}; -1 without a guess. */
    public int roomsBeforeBlood(int least, int most, int limit) {
        double in = 0;
        double ok = 0;
        for (int n = Math.max(0, least); n < T && n <= most; n++) {
            in += res.between[n];
            ok += n <= limit ? res.between[n] : 0;
        }
        return in < 0.001 ? -1 : (int) Math.min(99, 100 * ok / in);
    }

    private static int outlineColor() {
        return ThemeAccent.accent(0xFFCC6600) & 0x00FFFFFF | 0xC0000000;
    }

    /** Everything the map's picture of the guess is painted from that the map's own key does not hold. */
    static void drawInputs(MapDrawCache.Key k) {
        boolean on = PredictiveRoomsConfig.getInstance().isLayoutGuess();
        k.add(on ? current().version : -1).add(on ? outlineColor() : 0);
    }

    /**
     * Draws the guessed floor where the map draws none: rooms as joined shapes in their type's color, dimmer than a known
     * room and darker the less sure, inside a thin outline in the menu theme's color; fainter doors between them where the
     * map shows none; a "?" one-tile special room split into the kinds it can be. Inside the map's draw cache.
     */
    static void draw(GuiGraphicsExtractor graphics, LiveMapConfig cfg, float ox, float oy, float ppu) {
        if (!PredictiveRoomsConfig.getInstance().isLayoutGuess()) {
            return;
        }
        PredictedLayout now = current();
        LayoutGuesser.Result res = now.res;
        LayoutGuesser.Plan plan = now.plan;
        boolean scanned = !MapPainter.hideUnrevealed();
        if (plan == null || scanned && com.killer560.hub.dungeon.SimHooks.isActive()) {
            return; // no guess, or the sim's own map: it shows the whole floor
        }
        int[] settled = MapInference.current().cell();
        List<LiveMapFeature.RoomGroup> groups = LiveMapFeature.groupsView();
        int[] extent = MapPainter.gridExtent(groups);
        int outline = outlineColor();
        GuiRects rects = GuiRects.begin(graphics);
        for (int t = 0; t < T; t++) {
            long mask = plan.mask[t];
            int idx = cell(t);
            if (res.known[t] || mask == 0 || settled[idx] != MapInference.NOTHING
                    || HeldMap.roomOpened(idx) || !MapPainter.insideExtent(extent, idx)) {
                continue;
            }
            int gid = LiveMapFeature.groupIdAt(idx);
            if (scanned && gid >= 0 && gid < groups.size()) {
                continue; // the map draws the scanned room itself
            }
            int kind = plan.shown(res, t);
            int color = shade(kind, res.type[t][kind], cfg);
            int gx = idx % G;
            int gz = idx / G;
            boolean east = t % W + 1 < W && (mask >> (t + 1) & 1) != 0;
            boolean south = t + W < T && (mask >> (t + W) & 1) != 0;
            boolean west = t % W > 0 && (mask >> (t - 1) & 1) != 0;
            boolean north = t >= W && (mask >> (t - W) & 1) != 0;
            int x0 = MapPainter.px(ox, MapPainter.cellPos(gx), ppu);
            int y0 = MapPainter.px(oy, MapPainter.cellPos(gz), ppu);
            int x1 = MapPainter.px(ox, MapPainter.cellPos(gx) + MapPainter.cellSize(gx), ppu);
            int y1 = MapPainter.px(oy, MapPainter.cellPos(gz) + MapPainter.cellSize(gz), ppu);
            if (Long.bitCount(mask) == 1 && isSpecial(res.guess[t]) && HeldMap.roomShown(idx)) {
                fillSpecial(rects, res, t, cfg, x0, y0, x1, y1);
            } else {
                rects.fill(x0, y0, x1, y1, color);
            }
            if (east) {
                fill(rects, ox, oy, ppu, gx + 1, gz, color);
            }
            if (south) {
                fill(rects, ox, oy, ppu, gx, gz + 1, color);
            }
            if (east && south && (mask >> (t + W + 1) & 1) != 0) {
                fill(rects, ox, oy, ppu, gx + 1, gz + 1, color);
            }
            // an edge runs on across the join to the room's next tile
            int xe = east ? MapPainter.px(ox, MapPainter.cellPos(gx + 2), ppu) : x1;
            int ys = south ? MapPainter.px(oy, MapPainter.cellPos(gz + 2), ppu) : y1;
            if (!west) {
                rects.fill(x0, y0, x0 + 1, ys, outline);
            }
            if (!north) {
                rects.fill(x0, y0, xe, y0 + 1, outline);
            }
            if (!east) {
                rects.fill(x1 - 1, y0, x1, ys, outline);
            }
            if (!south) {
                rects.fill(x0, y1 - 1, xe, y1, outline);
            }
        }
        for (int e = 0; e < 2 * T; e++) {
            if (plan.door[e] && doorGuessed(now, e, settled, extent, scanned)) {
                int gx = e / 2 % W * 2 + ((e & 1) == 0 ? 1 : 0);
                int gz = e / 2 / W * 2 + (e & 1);
                fillDoor(rects, ox, oy, ppu, gx, gz, shade(plan.wither[e] ? LayoutGuesser.BLOOD : LayoutGuesser.NORMAL, 0.2f, cfg));
            }
        }
        rects.submit();
    }

    /** A guessed door is painted only where the map shows none: not between two cells the map already draws. */
    private static boolean doorGuessed(PredictedLayout now, int e, int[] settled, int[] extent, boolean scanned) {
        int a = e / 2;
        int b = (e & 1) == 0 ? a + 1 : a + W;
        if (b >= T || now.res.known[a] && now.res.known[b]) {
            return false;
        }
        int ia = cell(a);
        int ib = cell(b);
        int between = (ia + ib) / 2;
        return HeldMap.doorType(between) == DungeonLayout.DOOR_NONE && settled[between] == MapInference.NOTHING
                && MapPainter.insideExtent(extent, ia) && MapPainter.insideExtent(extent, ib)
                && !(scanned && LiveMapFeature.effectiveTile(between) != LiveMapFeature.Tile.UNKNOWN);
    }

    /** The middle half of the gap between two rooms, as a real door is drawn. */
    private static void fillDoor(GuiRects rects, float ox, float oy, float ppu, int gx, int gz, int color) {
        int x = MapPainter.cellPos(gx);
        int y = MapPainter.cellPos(gz);
        int w = MapPainter.cellSize(gx);
        int h = MapPainter.cellSize(gz);
        boolean across = (gx & 1) != 0;
        rects.fill(MapPainter.px(ox, across ? x : x + w / 4, ppu), MapPainter.px(oy, across ? y + h / 4 : y, ppu),
                MapPainter.px(ox, across ? x + w : x + w - w / 4, ppu), MapPainter.px(oy, across ? y + h - h / 4 : y + h, ppu),
                color);
    }

    private static boolean isSpecial(int kind) {
        return kind == LayoutGuesser.PUZZLE || kind == LayoutGuesser.TRAP || kind == LayoutGuesser.CHAMPION;
    }

    /** The kinds a one-tile special room can be, side by side: each at least half as likely as the likeliest, and as wide as
     *  it is likely. */
    private static void fillSpecial(GuiRects rects, LayoutGuesser.Result res, int t, LiveMapConfig cfg, int x0, int y0, int x1,
                                    int y1) {
        float[] chance = res.type[t];
        float least = res.typeChance(t) / 2;
        float sum = 0;
        for (int kind : SPECIALS) {
            sum += chance[kind] >= least ? chance[kind] : 0;
        }
        int spare = x1 - x0; // the pixels rounding leaves over go to the likeliest
        for (int kind : SPECIALS) {
            spare -= chance[kind] >= least ? (int) ((x1 - x0) * chance[kind] / sum) : 0;
        }
        int from = x0;
        for (int kind : SPECIALS) {
            if (chance[kind] >= least) {
                int to = from + (int) ((x1 - x0) * chance[kind] / sum) + (kind == res.guess[t] ? spare : 0);
                rects.fill(from, y0, to, y1, shade(kind, sum, cfg));
                from = to;
            }
        }
    }

    private static int shade(int kind, float sure, LiveMapConfig cfg) {
        return MapPainter.multiply(MapPainter.typeColor(LayoutGuesser.TYPE_NAMES[kind], cfg),
                0.3f + 0.45f * Math.max(0, Math.min(1, sure)));
    }

    private static void fill(GuiRects rects, float ox, float oy, float ppu, int gx, int gz, int color) {
        rects.fill(MapPainter.px(ox, MapPainter.cellPos(gx), ppu), MapPainter.px(oy, MapPainter.cellPos(gz), ppu),
                MapPainter.px(ox, MapPainter.cellPos(gx) + MapPainter.cellSize(gx), ppu),
                MapPainter.px(oy, MapPainter.cellPos(gz) + MapPainter.cellSize(gz), ppu), color);
    }

    private static String describe(LayoutGuesser.Result res) {
        int blood = res.bloodTile();
        return res.describe() + " | blood " + (blood < 0 ? "none" : blood % W + "," + blood / W + " "
                + Math.round(res.blood[blood] * 100) + "%") + " | draws " + res.samples + (res.relaxed ? " loosened" : "");
    }

    /** Test hook: the guess for a floor written as text ({@link LayoutGuesser.View#parse}'s format). Answers
     *  "c,r TYPE type% shape room%" per guessed tile, then the blood tile and the draw count. */
    public static String testGuess(int floor, String[] rows, int puzzles) {
        LayoutGuesser.View v = LayoutGuesser.View.parse(floor, rows, puzzles);
        return describe(LayoutGuesser.guess(v, v.key() | 1, LayoutGuesser.DRAWS, TRIES));
    }

    /** Test hook: the live map's guess worked out at once, on {@code floor}, with or without the scanned rooms as facts
     *  and with this puzzle count and these tab rows ({@link SpecialRoomGuess#puzzleRows}'s format). Answers as
     *  {@link #testGuess}, then " | known c,r TYPE" for each fact that is no opened room of the map item. Leaves the
     *  switch as it was. */
    public static String testLive(String floor, boolean scan, int puzzles, String rows) {
        LayoutGuesser.View v = buildView(floor, scan, puzzles, rows);
        if (v == null) {
            return "no map";
        }
        LayoutGuesser.Result res = LayoutGuesser.guess(v, v.key() | 1, LayoutGuesser.DRAWS, TRIES);
        StringBuilder sb = new StringBuilder(describe(res));
        for (int t = 0; t < T; t++) {
            if (res.known[t] && !HeldMap.roomOpened(cell(t))) {
                sb.append(" | known ").append(t % W).append(',').append(t / W).append(' ')
                        .append(res.guess[t] < 0 ? "?" : LayoutGuesser.TYPE_NAMES[res.guess[t]]);
            }
        }
        return sb.toString();
    }

    /** Test hook: guesses are worked out on the calling thread, for {@code floor}; null puts the worker and the real
     *  floor back. */
    public static void testInline(String floor) {
        testInline = floor != null;
        testFloor = floor;
        for (Slot slot : new Slot[]{SEEN, SCANNED}) {
            slot.lastTick = Integer.MIN_VALUE;
            slot.lastStamp = 0;
        }
    }

    /** Test hook: the floor {@link #current} paints, "c,r TYPE tiles" per guessed room (TYPE as painted, tiles the room's
     *  in grid numbers joined by +), then "door c,r-c,r" per door it would paint; "" without one. */
    public static String testPlan() {
        PredictedLayout now = current();
        LayoutGuesser.Plan plan = now.plan;
        if (plan == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int t = 0; t < T; t++) {
            long mask = plan.mask[t];
            if (mask == 0 || now.res.known[t] || Long.numberOfTrailingZeros(mask) != t) {
                continue;
            }
            sb.append(t % W).append(',').append(t / W).append(' ').append(LayoutGuesser.TYPE_NAMES[plan.shown(now.res, t)]);
            for (long x = mask; x != 0; x &= x - 1) {
                sb.append(x == mask ? ' ' : '+').append(Long.numberOfTrailingZeros(x));
            }
            sb.append(';');
        }
        int[] settled = MapInference.current().cell();
        int[] extent = MapPainter.gridExtent(LiveMapFeature.groupsView());
        boolean scanned = !MapPainter.hideUnrevealed();
        for (int e = 0; e < 2 * T; e++) {
            if (plan.door[e] && doorGuessed(now, e, settled, extent, scanned)) {
                int a = e / 2;
                int b = (e & 1) == 0 ? a + 1 : a + W;
                sb.append("door ").append(a % W).append(',').append(a / W).append('-').append(b % W).append(',')
                        .append(b / W).append(';');
            }
        }
        return sb.toString();
    }

    /** Test hook: {@link #current()}, or {@link #planning()}, as the next client tick asks it. */
    public static PredictedLayout testPoll(boolean planning) {
        SEEN.lastTick = SCANNED.lastTick = Integer.MIN_VALUE;
        return planning ? planning() : current();
    }

    /** Test hook: how many guesses have been worked out since the game started. */
    public static int testComputes() {
        synchronized (PredictedLayout.class) {
            return computes;
        }
    }
}
