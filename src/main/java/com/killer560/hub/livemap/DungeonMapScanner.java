package com.killer560.hub.livemap;

import com.killer560.hub.secrets.DungeonState;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

/**
 * Reads the vanilla Hypixel dungeon map item (hotbar slot 9) into the same 11x11 room/door grid
 * {@link LiveMapFeature} scans from the world - a straight port of the
 * {@code MapUtils.calibrateMap} + {@code HotbarMapScanner} (26.1.2 branch), with the
 * {@code MapRenderer.update} as a cross-check (same calibration constants, same color ids).
 * <p>
 * Used for two things only: (1) room connectivity for cells whose chunks the world scan hasn't loaded
 * yet (a room "separator" pixel run on the map = the two tiles are one multi-tile room), and (2) each
 * tile's cleared/green/failed/unopened state for the map's checkmarks. The world scan stays
 * authoritative wherever it has data; with no map (p3sim.net, boss, before the run starts) every
 * accessor here just reports "nothing known" and the live map behaves exactly as it did before.
 * <p>
 * Caching: only the 242 sample pixels (one center + one side pixel per grid cell) are read per update,
 * and cells are only re-classified when one of those bytes actually changed - never a per-frame scan.
 */
final class DungeonMapScanner {

    static final int KIND_NONE = 0;
    static final int KIND_ROOM = 1;
    static final int KIND_SEPARATOR = 2;
    static final int KIND_DOOR = 3;

    // Same order/ordinals RoomState - lower ordinal = further progressed.
    static final int STATE_GREEN = 0;
    static final int STATE_CLEARED = 1;
    static final int STATE_DISCOVERED = 2;
    static final int STATE_FAILED = 3;
    static final int STATE_UNOPENED = 4;
    static final int STATE_UNDISCOVERED = 5;

    private static final int GRID = 11;
    private static final int CELLS = GRID * GRID;
    private static final int MAP_SIZE = 128;
    private static final int COLOR_ENTRANCE = 30;
    private static final int COLOR_PUZZLE = 66;
    private static final Logger LOGGER = ModLog.get("killer560smod-livemap");

    private static final byte[] centerColors = new byte[CELLS];
    private static final byte[] sideColors = new byte[CELLS];
    private static final int[] kinds = new int[CELLS];
    private static final int[] states = new int[CELLS];
    private static final LiveMapFeature.Tile[] doorTiles = new LiveMapFeature.Tile[CELLS];
    private static boolean sampled = false;

    private static boolean calibrated = false;
    /** Whether the last {@link #update} found a dungeon map in slot 9 (see {@link #hasMapItem}). */
    private static boolean mapItemPresent = false;
    /** The map's pixels as of the last change ({@link #update}), for Hypixel's own checkmarks ({@link HypixelMarks}). */
    private static byte[] pixels = null;
    /** First pixel and side of the entrance room's square on the calibrated map, or -1. */
    private static int entranceStart = -1;
    private static int entranceSize;
    private static boolean refusing;
    /** Bumped whenever {@link #pixels} changes, so a cache built from them knows to rebuild. */
    private static int pixelsVersion = 0;
    /** Bumped whenever any answer this class gives can have changed (a reset, a read that changed pixels or cells,
     *  calibrating, the map item appearing or going). The Dungeon Map's draw cache keys on it. */
    private static int version = 0;
    private static int mapRoomSize = 16;
    private static int startCornerX = 5;
    private static int startCornerZ = 5;
    private static long nextCalibrationAttemptMs = 0;
    /** The world the map was calibrated in: a run held for a rejoin keeps it past the world change (runstart-stale-1122). */
    private static Object calibratedLevel;
    /** The floor and wall time when the map was first read this run. */
    private static String calibratedFloor;
    private static long calibratedAtMs;
    /** That map was a Dungeon Sim floor (a co-op guest is handed one as a map item). */
    private static boolean calibratedSim;

    static {
        reset();
    }

    private DungeonMapScanner() {
    }

    static void reset() {
        if (calibrated || mapItemPresent) {
            LOGGER.info("[MapScan] map scanner reset (was calibrated={} mapItem={} roomSize={} corner={},{})",
                    calibrated, mapItemPresent, mapRoomSize, startCornerX, startCornerZ);
        }
        java.util.Arrays.fill(centerColors, (byte) 0);
        java.util.Arrays.fill(sideColors, (byte) 0);
        java.util.Arrays.fill(kinds, KIND_NONE);
        java.util.Arrays.fill(states, STATE_UNDISCOVERED);
        java.util.Arrays.fill(doorTiles, LiveMapFeature.Tile.UNKNOWN);
        sampled = false;
        calibrated = false;
        mapItemPresent = false;
        pixels = null;
        entranceStart = -1;
        refusing = false;
        pixelsVersion++;
        mapRoomSize = 16;
        startCornerX = 5;
        startCornerZ = 5;
        nextCalibrationAttemptMs = 0;
        version++;
    }

    static int version() {
        return version;
    }

    static boolean isCalibrated() {
        return calibrated;
    }

    /** Whether the map was calibrated in the world he is in now (false for a held run's map in the next world). */
    static boolean isCalibratedInThisWorld() {
        return calibrated && calibratedLevel == Minecraft.getInstance().level;
    }

    /** Whether he holds a dungeon map in hotbar slot 9 (as of the last read, at most a quarter second old). */
    static boolean hasMapItem() {
        return mapItemPresent;
    }

    /** The map's 128x128 color bytes as last read, or null before a calibrated read. Never written by callers. */
    static byte[] pixels() {
        return calibrated ? pixels : null;
    }

    static String calibratedFloor() {
        return calibratedFloor;
    }

    static long calibratedAtMs() {
        return calibratedAtMs;
    }

    static boolean calibratedInSim() {
        return calibratedSim;
    }

    /** Testkit: the map held now counts as a sim floor's. */
    public static void markSimForTest() {
        calibratedSim = true;
    }

    static int startCorner(boolean xAxis) {
        return xAxis ? startCornerX : startCornerZ;
    }

    static int pixelsVersion() {
        return pixelsVersion;
    }

    /** Map pixels per room side: 16, or 18 on the small early floors. */
    static int mapRoomSize() {
        return mapRoomSize;
    }

    /** Map pixel of grid cell {@code g}'s top-left along one axis ({@code corner} = the start corner on that axis). */
    static int mapPixelOf(int g, boolean xAxis) {
        int corner = xAxis ? startCornerX : startCornerZ;
        return corner + (g / 2) * (mapRoomSize + 4) + (g % 2 == 1 ? mapRoomSize : 0);
    }

    static int kindAt(int idx) {
        return calibrated ? kinds[idx] : KIND_NONE;
    }
    static void touch() {
        version++;
    }

    static int stateAt(int idx) {
        int state = calibrated ? states[idx] : STATE_UNDISCOVERED;
        // A puzzle room seen done reads cleared before the map item says so, or green where there is no secret left to get.
        if (state == STATE_GREEN || state == STATE_FAILED || !com.killer560.hub.dungeon.PuzzleDone.marked(idx)) {
            return state;
        }
        return com.killer560.hub.dungeon.PuzzleDone.green(idx) ? STATE_GREEN : STATE_CLEARED;
    }

    static LiveMapFeature.Tile doorTileAt(int idx) {
        return calibrated && kinds[idx] == KIND_DOOR ? doorTiles[idx] : LiveMapFeature.Tile.UNKNOWN;
    }

    /** The map's own color id for a door cell (85 = a door to a room nobody has opened, 119 = wither, 18 = blood, 30 =
     *  entrance, a room color for an ordinary or opened door), or 0 when the cell is not a door on the map. */
    static int doorColorAt(int idx) {
        return calibrated && kinds[idx] == KIND_DOOR ? centerColors[idx] & 0xFF : 0;
    }

    /** Interactive map: the map's room color id for a room cell (18 blood,
     *  82 fairy, 34 rare, 74 champion, 66 puzzle, 62 trap, 63/85 normal, 30 entrance), or 0 when unknown. */
    static int roomColorAt(int idx) {
        return calibrated && kinds[idx] == KIND_ROOM ? sideColors[idx] & 0xFF : 0;
    }

    /** Interactive map: player markers from the dungeon map item's decorations, in the order Hypixel sends them -
     *  the reference {@code MapUpdater.updatePlayers} / the reference {@code MapRenderer.update}. Each entry is
     *  {@code {worldX, worldZ, yawDegrees, isSelf(1/0)}} using the {@code DungeonPlayer.getRealPos}
     *  transform. Empty without a calibrated map (p3sim, boss). */
    static java.util.List<double[]> playerMarkers(Minecraft client) {
        java.util.List<double[]> out = new java.util.ArrayList<>();
        if (!calibrated) {
            return out;
        }
        MapItemSavedData data = findDungeonMap(client);
        if (data == null) {
            return out;
        }
        double multiplier = (mapRoomSize + 4.0) / 32.0;
        for (net.minecraft.world.level.saveddata.maps.MapDecoration decoration : data.getDecorations()) {
            boolean self = decoration.type().value() == net.minecraft.world.level.saveddata.maps.MapDecorationTypes.FRAME.value();
            int mapX = (decoration.x() + 128) >> 1;
            int mapZ = (decoration.y() + 128) >> 1;
            double worldX = (mapX - startCornerX) / multiplier - 185 - 15;
            double worldZ = (mapZ - startCornerZ) / multiplier - 185 - 15;
            out.add(new double[]{worldX, worldZ, decoration.rot() * 22.5, self ? 1 : 0});
        }
        return out;
    }

    /**
     * A read that rewrites over a fifth of the pixels is another picture, unless the entrance room is still where it was:
     * a map given nearly empty shows most of the floor in its next update, and refusing that one refused every later one.
     */
    private static boolean foreignImage(byte[] colors) {
        if (pixels == null) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < MAP_SIZE * MAP_SIZE; i++) {
            if (pixels[i] != colors[i]) {
                diff++;
            }
        }
        return diff > MAP_SIZE * MAP_SIZE / 5 && !entranceShown(colors);
    }

    /** The entrance square's top and bottom rows are still all entrance color (a checkmark only covers its middle). */
    private static boolean entranceShown(byte[] colors) {
        int bottom = entranceStart + (entranceSize - 1) * MAP_SIZE;
        if (entranceStart < 0 || bottom + entranceSize > MAP_SIZE * MAP_SIZE) {
            return false;
        }
        for (int i = 0; i < entranceSize; i++) {
            if (colors[entranceStart + i] != COLOR_ENTRANCE || colors[bottom + i] != COLOR_ENTRANCE) {
                return false;
            }
        }
        return true;
    }

    /** @return true when any sampled map pixel changed since the last call (cells were re-classified). */
    static boolean update(Minecraft client) {
        MapItemSavedData data = findDungeonMap(client);
        if (data == null || data.colors == null || data.colors.length < MAP_SIZE * MAP_SIZE) {
            if (mapItemPresent) {
                LOGGER.info("[MapScan] dungeon map item gone from slot 9 ({}) - map cells keep their last reading",
                        data == null ? "no map data" : "incomplete colors");
                version++;
            }
            mapItemPresent = false;
            return false;
        }
        // The end card and foreign pictures (a score or title image in slot 9) are not dungeon maps: keep the last good read.
        boolean ended = com.killer560.hub.secrets.DungeonRun.ended();
        boolean refuse = calibrated && mapItemPresent && (ended || foreignImage(data.colors));
        if (refuse != refusing) {
            refusing = refuse;
            LOGGER.info("[MapScan] {}", !refuse ? "slot 9 shows the dungeon map again"
                    : ended ? "the run ended - map cells keep their last reading"
                    : "slot 9 shows another picture - map cells keep their last reading");
        }
        if (refuse) {
            return false;
        }
        if (!mapItemPresent) {
            LOGGER.info("[MapScan] dungeon map item found in slot 9 (calibrated={})", calibrated);
            version++;
        }
        mapItemPresent = true;
        byte[] colors = data.colors;
        if (pixels == null || !java.util.Arrays.equals(pixels, colors)) {
            pixels = colors.clone();
            pixelsVersion++;
            version++;
        }
        if (!calibrated) {
            long now = System.currentTimeMillis();
            if (now < nextCalibrationAttemptMs) {
                return false;
            }
            nextCalibrationAttemptMs = now + 1000;
            if (!calibrate(colors)) {
                return false;
            }
            calibratedFloor = DungeonState.getFloor();
            calibratedAtMs = now;
            calibratedSim = com.killer560.hub.dungeon.SimHooks.isActive() || com.killer560.hub.dungeon.SimHooks.isGuest(client);
            version++;
        }

        int halfRoom = mapRoomSize / 2;
        int halfTile = halfRoom + 2;
        int startX = startCornerX + halfRoom;
        int startY = startCornerZ + halfRoom;
        boolean changed = !sampled;
        for (int x = 0; x < GRID; x++) {
            for (int y = 0; y < GRID; y++) {
                int idx = y * GRID + x;
                int mapX = startX + x * halfTile;
                int mapY = startY + y * halfTile;
                byte center = 0;
                byte side = 0;
                if (mapX < MAP_SIZE && mapY < MAP_SIZE) {
                    center = colors[mapY * MAP_SIZE + mapX];
                    int sideIndex;
                    if (x % 2 == 0 && y % 2 == 0) {
                        sideIndex = (mapY - halfRoom) * MAP_SIZE + (mapX - halfRoom);
                    } else if (y % 2 == 1) {
                        sideIndex = mapY * MAP_SIZE + mapX - 4;
                    } else {
                        sideIndex = (mapY - 4) * MAP_SIZE + mapX;
                    }
                    side = sideIndex >= 0 && sideIndex < colors.length ? colors[sideIndex] : 0;
                }
                if (center != centerColors[idx] || side != sideColors[idx]) {
                    centerColors[idx] = center;
                    sideColors[idx] = side;
                    changed = true;
                }
            }
        }
        sampled = true;
        if (!changed) {
            return false;
        }
        version++;
        StringBuilder changes = null;
        int changedCells = 0;
        for (int x = 0; x < GRID; x++) {
            for (int y = 0; y < GRID; y++) {
                int idx = y * GRID + x;
                int oldKind = kinds[idx];
                int oldState = states[idx];
                classify(idx, x, y);
                if (kinds[idx] != oldKind || states[idx] != oldState) {
                    changedCells++;
                    if (changes == null) {
                        changes = new StringBuilder();
                    }
                    if (changedCells <= 40) {
                        changes.append(' ').append(x).append(',').append(y).append(':')
                                .append(kindName(oldKind)).append("->").append(kindName(kinds[idx]))
                                .append('/').append(stateName(oldState)).append("->").append(stateName(states[idx]))
                                .append("(c").append(centerColors[idx] & 0xFF).append(",s").append(sideColors[idx] & 0xFF).append(')');
                    }
                }
            }
        }
        if (changes != null) {
            LOGGER.info("[MapScan] map cells changed: {} cell(s){}{}", changedCells, changes,
                    changedCells > 40 ? " ..." : "");
        }
        return true;
    }

    /** Logging: a cell kind's name. */
    private static String kindName(int kind) {
        return switch (kind) {
            case KIND_ROOM -> "room";
            case KIND_SEPARATOR -> "sep";
            case KIND_DOOR -> "door";
            default -> "none";
        };
    }

    /** Logging: a cell state's name. */
    private static String stateName(int state) {
        return switch (state) {
            case STATE_GREEN -> "green";
            case STATE_CLEARED -> "cleared";
            case STATE_DISCOVERED -> "discovered";
            case STATE_FAILED -> "failed";
            case STATE_UNOPENED -> "unopened";
            default -> "undiscovered";
        };
    }

    /** The calibration failure last logged (logging only), so a once-a-second retry logs only when it changes. */
    private static String lastCalibrationFailure;

    /** Port of the {@code HotbarMapScanner.scanTile} + the monotonic state merge in
     *  {@code MapUpdater.updateRooms} (a tile's state only moves forward, except puzzles which can fail). */
    private static void classify(int idx, int x, int y) {
        int center = centerColors[idx] & 0xFF;
        int side = sideColors[idx] & 0xFF;
        // A cell the map does not show this time is no longer a room separator or door: its kind is cleared, so a bad
        // read cannot leave an old separator behind to join two rooms the map no longer links (2026-10-18).
        if (center == 0) {
            kinds[idx] = KIND_NONE;
            return;
        }
        int kind;
        int state;
        boolean puzzle = false;
        if (x % 2 == 0 && y % 2 == 0) {
            if (!isRoomColor(side)) {
                kinds[idx] = KIND_NONE;
                return;
            }
            kind = KIND_ROOM;
            puzzle = side == COLOR_PUZZLE;
            state = switch (center) {
                case 18 -> side == 18 ? STATE_DISCOVERED : (puzzle ? STATE_FAILED : STATE_UNDISCOVERED);
                case 30 -> side == COLOR_ENTRANCE ? STATE_DISCOVERED : STATE_GREEN;
                case 34 -> STATE_CLEARED;
                case 85, 119 -> STATE_UNOPENED;
                default -> STATE_DISCOVERED;
            };
        } else if (side == 0) {
            LiveMapFeature.Tile door = doorFromColor(center);
            if (door == null) {
                kinds[idx] = KIND_NONE;
                return;
            }
            kind = KIND_DOOR;
            doorTiles[idx] = door;
            state = center == 85 ? STATE_UNOPENED : STATE_DISCOVERED;
        } else {
            if (!isRoomColor(side)) {
                kinds[idx] = KIND_NONE;
                return;
            }
            kind = KIND_SEPARATOR;
            state = STATE_DISCOVERED;
        }
        if (kinds[idx] != kind) {
            kinds[idx] = kind;
        }
        if (state < states[idx] || puzzle) {
            states[idx] = state;
        }
    }

    /** The reference {@code RoomType.fromMapColor}. */
    private static boolean isRoomColor(int color) {
        return switch (color) {
            case 18, 82, 34, 74, 66, 62, 63, 85, 30 -> true;
            default -> false;
        };
    }

    /** The reference {@code DoorType.fromMapColor}. */
    private static LiveMapFeature.Tile doorFromColor(int color) {
        return switch (color) {
            case 18 -> LiveMapFeature.Tile.DOOR_BLOOD;
            case 30 -> LiveMapFeature.Tile.DOOR_ENTRANCE;
            case 119 -> LiveMapFeature.Tile.DOOR_WITHER;
            case 74, 82, 66, 62, 85, 63 -> LiveMapFeature.Tile.DOOR_NORMAL;
            default -> null;
        };
    }

    /** Port of the {@code MapUtils.calibrateMap}/{@code findEntranceCorner}: the entrance room is
     *  the first horizontal run of color 30 at least 16 pixels long; its length (16 or 18) is the map's
     *  room size, and the per-floor start corner follows from it. */
    private static boolean calibrate(byte[] colors) {
        int currLength = 0;
        int start = 0;
        int foundStart = -1;
        int foundLength = 0;
        for (int i = 0; i < colors.length; i++) {
            if (colors[i] == COLOR_ENTRANCE) {
                if (currLength == 0) {
                    start = i;
                }
                currLength++;
            } else {
                if (currLength >= 16) {
                    foundStart = start;
                    foundLength = currLength;
                    break;
                }
                currLength = 0;
            }
        }
        if (foundStart < 0) {
            foundStart = start;
            foundLength = currLength;
        }
        if (foundLength != 16 && foundLength != 18) {
            String why = "entrance run length " + foundLength + " at pixel " + foundStart;
            if (!why.equals(lastCalibrationFailure)) {
                lastCalibrationFailure = why;
                LOGGER.info("[MapScan] calibration refused: {} (needs a run of color 30 that is 16 or 18 long), retry in 1 s",
                        why);
            }
            return false;
        }
        lastCalibrationFailure = null;
        entranceStart = foundStart;
        entranceSize = foundLength;
        mapRoomSize = foundLength;
        int measuredX = (foundStart & 127) % (mapRoomSize + 4);
        int measuredZ = (foundStart >> 7) % (mapRoomSize + 4);
        // A floor's grid is centered on the 128px map, so its corner depends on how many cells THIS run's grid has (F5/M5
        // are 5 or 6 wide per run: his 12-04 log measured (16,5) on three of four runs). The measurement is used when it is
        // a centered corner for this floor, the table only when it is not (an ad or odd entrance reading).
        int[] c = chooseCorner(floorNumber(), measuredX, measuredZ, foundLength);
        startCornerX = c[0];
        startCornerZ = c[1];
        mapRoomSize = c[2];
        if (c[0] != measuredX || c[1] != measuredZ || c[2] != foundLength) {
            LOGGER.info("[LiveMap] Dungeon map entrance run measured corner ({},{}) size {}; using the floor's ({},{}) size {}",
                    measuredX, measuredZ, foundLength, c[0], c[1], c[2]);
        }
        calibrated = true;
        calibratedLevel = Minecraft.getInstance().level;
        sampled = false;
        LOGGER.info("[LiveMap] Dungeon map calibrated: roomSize={} startCorner=({},{}) floor={}",
                mapRoomSize, startCornerX, startCornerZ, DungeonState.getFloor());
        return true;
    }

    /** The corner {x, z, size} to use: each measured axis when it is a centered corner of a 3-6 cell grid of this size
     *  (within 1 px, Hypixel rounds oddly), else the floor's table value; the table whole when the size or floor differs (18px floors: the pixel run wraps, a corner of 22 reads 0). */
    static int[] chooseCorner(int floor, int mx, int mz, int len) {
        int[] k = knownCorner(floor);
        if (k == null) {
            return new int[]{mx, mz, len};
        }
        if (k[2] != len || len != 16) {
            return k;
        }
        return new int[]{centered(mx, len) ? mx : k[0], centered(mz, len) ? mz : k[1], k[2]};
    }

    private static boolean centered(int m, int size) {
        for (int n = 3; n <= 6; n++) {
            if (Math.abs(m - (128 - (n * (size + 4) - 4)) / 2) <= 1) {
                return true;
            }
        }
        return false;
    }

    /** The map's start corner and room size {x, z, size} for a floor number (0 = Entrance), or null when the floor is
     *  unknown. E-F3 are the table (18px rooms); F4 (6x5) and F5-F7 (6x6) are the corners his own logs show
     *  those floors at (16px rooms). Each is the floor's grid centered on the 128px map, rounded down. */
    static int[] knownCorner(int floor) {
        return switch (floor) {
            case 0 -> new int[]{22, 22, 18};
            case 1 -> new int[]{22, 11, 18};
            case 2, 3 -> new int[]{11, 11, 18};
            case 4 -> new int[]{5, 16, 16};
            case 5, 6, 7 -> new int[]{5, 5, 16};
            default -> null;
        };
    }

    /** Test hook (testkit 1204-logic-map-corner): the corner calibrate would use, as "x,z,size". */
    static String testCorner(int floor, int mx, int mz, int len) {
        int[] c = chooseCorner(floor, mx, mz, len);
        return c[0] + "," + c[1] + "," + c[2];
    }

    /** Test hook (testkit 1121-logic-map-atlas-split): the map item's reading per cell as text rows, '.' nothing,
     *  'r' an opened room tile, 'c' a cleared one, 'u' an unopened (gray) one, 's' a room separator, 'd' a door; no rows = reset. */
    static void testSetCells(String[] rows) {
        reset();
        if (rows.length == 0) {
            return;
        }
        calibrated = true;
        calibratedLevel = Minecraft.getInstance().level;
        for (int gz = 0; gz < rows.length; gz++) {
            for (int gx = 0; gx < rows[gz].length(); gx++) {
                int idx = gx + gz * GRID;
                char ch = rows[gz].charAt(gx);
                kinds[idx] = switch (ch) {
                    case 'r', 'u', 'c' -> KIND_ROOM;
                    case 's' -> KIND_SEPARATOR;
                    case 'd' -> KIND_DOOR;
                    default -> KIND_NONE;
                };
                states[idx] = ch == 'u' ? STATE_UNOPENED : ch == '.' ? STATE_UNDISCOVERED : ch == 'c' ? STATE_CLEARED : STATE_DISCOVERED;
            }
        }
    }

    /** Test hook (testkit 1222-logic-layout-guess-live): the map item's colors per cell from text rows in
     *  {@link PredictedLayout#testGuess}'s format, classified as a read map is; no rows = reset. */
    static void testSetColors(String[] rows) {
        reset();
        if (rows.length == 0) {
            return;
        }
        calibrated = true;
        calibratedLevel = Minecraft.getInstance().level;
        for (int gz = 0; gz < rows.length; gz++) {
            for (int gx = 0; gx < rows[gz].length(); gx++) {
                int idx = gx + gz * GRID;
                char ch = rows[gz].charAt(gx);
                boolean room = gx % 2 == 0 && gz % 2 == 0;
                int type = room ? "ENPTCBFR".indexOf(ch) : -1;
                // a room cell: its type's color, or the gray tile with its dark mark; a gap: a join or a door's color
                int side = type >= 0 ? new int[]{30, 63, 66, 62, 74, 18, 82, 63}[type] : room && ch == '?' ? 85
                        : !room && ch == '=' ? 63 : 0;
                int center = room ? (ch == '?' ? 119 : side) : switch (ch) {
                    case '=', 'D' -> 63;
                    case 'W' -> 119;
                    case 'B' -> 18;
                    case 'E' -> 30;
                    default -> 0;
                };
                centerColors[idx] = (byte) center;
                sideColors[idx] = (byte) side;
                classify(idx, gx, gz);
            }
        }
        version++;
    }

    /** Test hook: the calibrated start corner {x, z} and room size, or null before calibration. */
    static int[] calibration() {
        return calibrated ? new int[]{startCornerX, startCornerZ, mapRoomSize} : null;
    }

    private static int floorNumber() {
        String floor = DungeonState.getFloor();
        if (floor == null || floor.isEmpty()) {
            return -1;
        }
        if (floor.equals("E")) {
            return 0;
        }
        char last = floor.charAt(floor.length() - 1);
        return Character.isDigit(last) ? last - '0' : -1;
    }

    /** Hypixel keeps the dungeon map in hotbar slot 9 (the reference reads {@code getHotbarSlot(8)}). */
    private static MapItemSavedData findDungeonMap(Minecraft client) {
        if (client.player == null || client.level == null) {
            return null;
        }
        ItemStack stack = client.player.getInventory().getItem(8);
        MapId mapId = stack.get(DataComponents.MAP_ID);
        return mapId == null ? null : client.level.getMapData(mapId);
    }
}
