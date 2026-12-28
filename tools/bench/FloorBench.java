import com.killer560.hub.livemap.autoclear.EtherSearch;
import com.killer560.hub.livemap.autoclear.FloorGraphs;
import com.killer560.hub.livemap.autoclear.WarpGraph;
import com.killer560.hub.roomsim.RoomDoors;
import com.killer560.hub.roomsim.RoomLibrary;
import com.killer560.hub.roomsim.SimFloorGen;
import com.killer560.hub.roomsim.SimFloorLayout;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * The Interactive Map's etherwarp planner on WHOLE FLOORS laid out the way the sim lays them out, without a game.
 *
 * <p>See tools/bench/floor.sh. Each floor is {@code SimFloorLayout.generate} (the sim's real layout code, as in
 * tools/layoutsim) over the shipped captures, with the room database's types and shapes ({@code -Droomdata}, default
 * tools/bench/roomtypes.json) and one champion a floor as {@code SimFloorGen.plan} has them, pasted with
 * {@code RoomPlacer}'s transform at the real grid coordinates (Hypixel heights). Exactly the doors the game writes
 * are carved ({@code SimFloorLayout.doorLinks}, as {@code SimDoors.carveDoorway}) and every other measured doorway
 * is sealed as {@code SimDoors.sealDoorway} does. Block flags come from palette NAMES
 * ({@code EtherSearchBench.flagsForName}). Landings obey the sim's roof rule ("under cover") and the dungeon's
 * bounds, as {@code EtherwarpPathfinder} gives them in the sim.
 *
 * <p>A click is a start on a spot he can walk to and either an EXACT block (a door, an override spot, a puzzle)
 * or a TILE (a plain map click: any landing in the clicked tile at floor height). Three planners:
 * <ul>
 *   <li><b>old</b>: the room-by-room legs of EtherwarpPathfinder before 2026-10-04 (room route, one bounded
 *       weighted-A* leg per door, widened retry, near fallback, smoothing). A tile click is planned to the block
 *       {@code TeleportUtils.etherwarpableInTile} picked (nearest standable to him), as the game did.</li>
 *   <li><b>new</b>: {@link WarpGraph}, bucket 2 (the game's setting), timed cold (a fresh graph per click),
 *       lazily warm (one graph, clicks in sequence) and warm (the whole floor expanded first).</li>
 *   <li><b>ref</b>: {@link WarpGraph} with bucket 1 - breadth first over EVERY landing block, every fan hit an
 *       edge, every node in range tried against an exact goal. The fewest warps the fan allows; "new" is
 *       compared against it click by click.</li>
 * </ul>
 * Every returned path is replayed ray by ray from the start; a hop that does not land where the next one starts,
 * or a path that does not end on its goal, is counted as INVALID.
 *
 * <p>-Dfloors=N (5) -Dclicks=N per floor (300) -Drefclicks=N (100) -Dseed=N (560) -Dbucket=N (2, the game's; 3 before 2026-10-05) -Dpartial=F (0.3)
 * -Dyaw=6 -Dpitch=7 -Drange=60 -Dold=false (skip the old planner) -Dcheck=FILE (regression: fail on worse).
 * -Droomdata=FILE (a rooms-modern.json or the trimmed copy) -Ddiag=true (per floor: every carved door checked for a
 * measured doorway in both rooms and a walk across both ways, and how many clicks' goals a walk reaches)
 * -Ddiagonly=true (the floor and the diagnosis only, no planning) -Ddiagprint=N (failed walks printed, 6).
 */
public final class FloorBench {

    static final int START = -185;
    static final int OFF = 201;            // bench x/z = world x/z + OFF
    static final int SIZE = 198;
    static final int MAX_Y = 200;
    static final int FLOOR_Y = 69;
    static final int AIRF = EtherSearch.PASSABLE | EtherSearch.AIR;
    static final int SOLID = 1 << EtherSearch.TOP_SHIFT;

    // ------------------------------------------------------------------------------------------- the floor

    static final class Floor {
        final byte[] g = new byte[SIZE * SIZE * MAX_Y];
        final Set<Long> chests = new HashSet<>();
        final int[] owner = new int[36];
        final List<SimFloorLayout.Placement> rooms;
        final List<int[]> doorSeams = new ArrayList<>();   // {wx, wz, alongX, roomA, roomB}
        final List<List<Integer>> adj = new ArrayList<>();
        final List<List<int[]>> spots = new ArrayList<>();  // per room, walkable standable blocks (bench coords)
        int carved;
        int sealed;

        Floor(SimFloorLayout.Floor f) {
            Arrays.fill(g, (byte) AIRF);
            Arrays.fill(owner, -1);
            rooms = f.rooms();
            for (int i = 0; i < rooms.size(); i++) {
                SimFloorLayout.Placement p = rooms.get(i);
                adj.add(new ArrayList<>());
                spots.add(new ArrayList<>());
                for (int a = 0; a < p.cellsX(); a++) {
                    for (int b = 0; b < p.cellsZ(); b++) {
                        owner[(p.originZ() + b) * 6 + p.originX() + a] = i;
                    }
                }
                paste(p);
            }
            // As the game builds it: SimFloorGen.plan writes a door for each SimFloorLayout.doorLinks link and
            // nothing else (a loop-free tree), SimBuilder carves those, and seals EVERY other measured doorway -
            // including the ones a loop link in f.links() joins. Until 2026-10-04 this carved every link, so it
            // measured floors with 3-8 loops the game never builds.
            Set<Long> linked = new HashSet<>();
            for (SimFloorLayout.Link l : SimFloorLayout.doorLinks(f)) {
                int ra = owner[l.aZ() * 6 + l.aX()];
                int rb = owner[l.bZ() * 6 + l.bX()];
                int dgx = l.aX() + l.bX();
                int dgz = l.aZ() + l.bZ();
                if (!linked.add((long) dgx * 100 + dgz)) {
                    continue;   // SimFloorGen.plan: this doorway cell already has its door
                }
                int wx = START + dgx * 16;
                int wz = START + dgz * 16;
                boolean alongX = l.aX() != l.bX();
                // Carved even inside one multi-tile room, as SimBuilder does with every door cell plan writes.
                carve(wx, wz, alongX);
                carved++;
                if (ra < 0 || rb < 0 || ra == rb) {
                    continue;
                }
                doorSeams.add(new int[]{wx, wz, alongX ? 1 : 0, ra, rb});
                if (!adj.get(ra).contains(rb)) {
                    adj.get(ra).add(rb);
                    adj.get(rb).add(ra);
                }
            }
            for (SimFloorLayout.Placement p : rooms) {
                RoomDoors.Mask mask = RoomDoors.of(p.name());
                if (mask == null) {
                    continue;
                }
                mask = RoomDoors.rotate(mask, p.rotation());
                for (int[] dc : RoomDoors.doorCells(mask, p.originX(), p.originZ())) {
                    int dgx = dc[0] * 2 + RoomDoors.DX[dc[2]];
                    int dgz = dc[1] * 2 + RoomDoors.DZ[dc[2]];
                    if (linked.contains((long) dgx * 100 + dgz)) {
                        continue;
                    }
                    seal(START + dgx * 16, START + dgz * 16, RoomDoors.DX[dc[2]] != 0);
                    sealed++;
                }
            }
            findSpots();
        }

        /** Rooms the door graph does not join to {@code from} - clicks into them fail for every planner. */
        int unreachableFrom(int from) {
            if (rooms.isEmpty()) {
                return 0;
            }
            boolean[] seen = new boolean[rooms.size()];
            ArrayDeque<Integer> q = new ArrayDeque<>();
            seen[from] = true;
            q.add(from);
            int n = 1;
            while (!q.isEmpty()) {
                for (int nb : adj.get(q.poll())) {
                    if (!seen[nb]) {
                        seen[nb] = true;
                        n++;
                        q.add(nb);
                    }
                }
            }
            return rooms.size() - n;
        }

        int idx(int x, int y, int z) {
            return (y * SIZE + z) * SIZE + x;
        }

        int flags(int x, int y, int z) {
            if (x < 0 || z < 0 || x >= SIZE || z >= SIZE || y < 0 || y >= MAX_Y) {
                return AIRF;
            }
            return g[idx(x, y, z)] & 0xFF;
        }

        /** Non-null: every block a set() changes is recorded here (bench coordinates, packed). */
        Set<Long> recording;

        void set(int wx, int y, int wz, int f) {
            int x = wx + OFF;
            int z = wz + OFF;
            if (x < 0 || z < 0 || x >= SIZE || z >= SIZE || y < 0 || y >= MAX_Y) {
                return;
            }
            int i = idx(x, y, z);
            if (recording != null && (g[i] & 0xFF) != (f & 0xFF)) {
                recording.add(EtherSearch.pack(x, y, z));
            }
            g[i] = (byte) f;
        }

        int wflags(int wx, int y, int wz) {
            return flags(wx + OFF, y, wz + OFF);
        }

        void paste(SimFloorLayout.Placement p) {
            RoomLibrary.Room room = RoomLibrary.ROOMS.get(p.name());
            int[] pal = new int[room.palette.size()];
            boolean[] chest = new boolean[pal.length];
            for (int i = 0; i < pal.length; i++) {
                pal[i] = EtherSearchBench.flagsForName(room.palette.get(i));
                chest[i] = room.palette.get(i).contains("chest");
            }
            int cx = START + p.originX() * 32;
            int cz = START + p.originZ() * 32;
            int x0 = cx - RoomLibrary.TILE / 2 - room.margin;
            int z0 = cz - RoomLibrary.TILE / 2 - room.margin;
            for (int y = room.minY; y <= room.maxY; y++) {
                for (int x = 0; x < room.sizeX; x++) {
                    for (int z = 0; z < room.sizeZ; z++) {
                        short pi = room.at(x, y, z);
                        if (pi < 0 || pi >= pal.length) {
                            continue;
                        }
                        int[] l = rotateLocal(x, z, room.sizeX, room.sizeZ, p.rotation());
                        int wx = x0 + l[0];
                        int wz = z0 + l[1];
                        set(wx, y, wz, pal[pi]);
                        long key = EtherSearch.pack(wx, y, wz);
                        if (chest[pi]) {
                            chests.add(key);
                        } else {
                            chests.remove(key);
                        }
                    }
                }
            }
        }

        static int[] rotateLocal(int x, int z, int sizeX, int sizeZ, int degrees) {
            return switch (degrees) {
                case 0 -> new int[]{x, z};
                case 90 -> new int[]{sizeZ - 1 - z, x};
                case 180 -> new int[]{sizeX - 1 - x, sizeZ - 1 - z};
                case 270 -> new int[]{z, sizeX - 1 - x};
                default -> throw new IllegalArgumentException("rotation " + degrees);
            };
        }

        /** SimDoors.findFloor: the doorway floor, RoomDoors.DOOR_FLOOR_Y (not searched since 2026-10-15). */
        int findFloor(int wx, int wz) {
            return RoomDoors.DOOR_FLOOR_Y;
        }

        /** SimDoors.carveDoorway for a normal door: 3 wide, 4 high, 7 deep of air, floored where it is open. */
        void carve(int wx, int wz, boolean alongX) {
            int floorY = findFloor(wx, wz);
            for (int d = -3; d <= 3; d++) {
                for (int w = -1; w <= 1; w++) {
                    int x = alongX ? wx + d : wx + w;
                    int z = alongX ? wz + w : wz + d;
                    for (int y = floorY; y < floorY + 4; y++) {
                        set(x, y, z, AIRF);
                        chests.remove(EtherSearch.pack(x, y, z));
                    }
                }
            }
            for (int d = -3; d <= 3; d++) {
                for (int w = -1; w <= 1; w++) {
                    int x = alongX ? wx + d : wx + w;
                    int z = alongX ? wz + w : wz + d;
                    if ((wflags(x, floorY - 1, z) & EtherSearch.PASSABLE) != 0) {
                        set(x, floorY - 1, z, SOLID);
                    }
                }
            }
        }

        /** SimDoors.sealDoorway: a 3x3 plug, floor - 1 to floor + 4, only where it is air. */
        void seal(int wx, int wz, boolean alongX) {
            int floorY = findFloor(wx, wz);
            for (int d = -1; d <= 1; d++) {
                for (int w = -1; w <= 1; w++) {
                    for (int y = floorY - 1; y < floorY + 5; y++) {
                        int x = alongX ? wx + d : wx + w;
                        int z = alongX ? wz + w : wz + d;
                        if ((wflags(x, y, z) & EtherSearch.AIR) != 0) {
                            set(x, y, z, SOLID);
                        }
                    }
                }
            }
        }

        /** DungeonLayout.roomAtWorld, in bench coordinates. */
        int roomAt(int bx, int bz) {
            int wx = bx - OFF;
            int wz = bz - OFF;
            int gx = Math.max(0, Math.min(5, (int) Math.round((wx - START) / 32.0)));
            int gz = Math.max(0, Math.min(5, (int) Math.round((wz - START) / 32.0)));
            return owner[gz * 6 + gx];
        }

        int cellAt(int bx, int bz) {
            int gx = Math.max(0, Math.min(5, (int) Math.round((bx - OFF - START) / 32.0)));
            int gz = Math.max(0, Math.min(5, (int) Math.round((bz - OFF - START) / 32.0)));
            return gz * 6 + gx;
        }

        boolean etherwarpable(int x, int y, int z) {
            int f = flags(x, y, z);
            if ((f & EtherSearch.PASSABLE) != 0) {
                return false;
            }
            int base = y + Math.max(1, (f >> EtherSearch.TOP_SHIFT) & 3);
            int feet = flags(x, base, z);
            int head = flags(x, base + 1, z);
            return (feet & EtherSearch.PASSABLE) != 0 && (feet & EtherSearch.BLOCKS_FEET) == 0
                    && (head & EtherSearch.PASSABLE) != 0 && (head & EtherSearch.BLOCKS_FEET) == 0;
        }

        /** EtherwarpPathfinder.coverTest + the dungeon's bounds: what the game passes as "may land here". */
        boolean landingOk(int x, int y, int z) {
            if (x < 1 || z < 1 || x >= SIZE - 1 || z >= SIZE - 1) {
                return false;
            }
            if (y <= FLOOR_Y + 6) {
                return true;
            }
            int top = Math.min(MAX_Y - 1, y + 64);
            for (int yy = y + 3; yy <= top; yy++) {
                if ((flags(x, yy, z) & EtherSearch.AIR) == 0) {
                    return true;
                }
            }
            return false;
        }

        /** Every standable block he can WALK to from a carved doorway (one block of step up or down). */
        void findSpots() {
            Set<Long> seen = new HashSet<>();
            ArrayDeque<int[]> q = new ArrayDeque<>();
            for (int[] d : doorSeams) {
                int x = d[0] + OFF;
                int z = d[1] + OFF;
                for (int y = 72; y >= 60; y--) {
                    if (etherwarpable(x, y, z) && landingOk(x, y, z) && seen.add(EtherSearch.pack(x, y, z))) {
                        q.add(new int[]{x, y, z});
                        break;
                    }
                }
            }
            while (!q.isEmpty()) {
                int[] c = q.poll();
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int x = c[0] + d[0];
                    int z = c[2] + d[1];
                    for (int y = c[1] + 1; y >= c[1] - 1; y--) {
                        if (etherwarpable(x, y, z)) {
                            if (landingOk(x, y, z) && seen.add(EtherSearch.pack(x, y, z))) {
                                q.add(new int[]{x, y, z});
                            }
                            break;
                        }
                    }
                }
            }
            for (long k : seen) {
                int x = WarpGraph.unpackX(k);
                int y = WarpGraph.unpackY(k);
                int z = WarpGraph.unpackZ(k);
                int r = roomAt(x, z);
                if (r >= 0 && (flags(x, y, z) & EtherSearch.BLACKLIST) == 0) {
                    spots.get(r).add(new int[]{x, y, z});
                }
            }
            for (List<int[]> l : spots) {
                l.sort((a, b) -> a[0] != b[0] ? a[0] - b[0] : a[1] != b[1] ? a[1] - b[1] : a[2] - b[2]);
            }
        }
    }

    // ------------------------------------------------------------------------------------------- diagnosis

    /** Every standable block reachable by WALKING from s: one block up, any drop down (to 30), no tunnelling. */
    static Set<Long> walkFrom(Floor f, int[] s) {
        Set<Long> seen = new HashSet<>();
        ArrayDeque<Long> q = new ArrayDeque<>();
        long k0 = EtherSearch.pack(s[0], s[1], s[2]);
        seen.add(k0);
        q.add(k0);
        while (!q.isEmpty()) {
            long k = q.poll();
            int x0 = WarpGraph.unpackX(k);
            int y0 = WarpGraph.unpackY(k);
            int z0 = WarpGraph.unpackZ(k);
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int x = x0 + d[0];
                int z = z0 + d[1];
                for (int y = y0 + 1; y >= y0 - 30 && y > 0; y--) {
                    if (f.etherwarpable(x, y, z)) {
                        long n = EtherSearch.pack(x, y, z);
                        if (f.landingOk(x, y, z) && seen.add(n)) {
                            q.add(n);
                        }
                        break;
                    }
                    if ((f.flags(x, y, z) & EtherSearch.PASSABLE) == 0) {
                        break;
                    }
                }
            }
        }
        return seen;
    }

    static boolean backed(SimFloorLayout.Placement p, int dgx, int dgz) {
        RoomDoors.Mask mask = RoomDoors.of(p.name());
        if (mask == null) {
            return false;
        }
        mask = RoomDoors.rotate(mask, p.rotation());
        for (int[] dc : RoomDoors.doorCells(mask, p.originX(), p.originZ())) {
            if (dc[0] * 2 + RoomDoors.DX[dc[2]] == dgx && dc[1] * 2 + RoomDoors.DZ[dc[2]] == dgz) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every door the game carves: is it a measured doorway in both rooms, and can he WALK across it both ways
     * (from a spot 2-6 blocks either side of the seam)? A door that fails either is printed with its cross-section.
     */
    static void diagnose(SimFloorLayout.Floor lf, Floor f) {
        int doors = 0;
        int unbacked = 0;
        int oneWay = 0;
        Set<Long> all = new HashSet<>();
        for (List<int[]> sl : f.spots) {
            for (int[] sp : sl) {
                all.add(EtherSearch.pack(sp[0], sp[1], sp[2]));
            }
        }
        for (SimFloorLayout.Link l : SimFloorLayout.doorLinks(lf)) {
            int ra = f.owner[l.aZ() * 6 + l.aX()];
            int rb = f.owner[l.bZ() * 6 + l.bX()];
            if (ra < 0 || rb < 0 || ra == rb) {
                continue;
            }
            doors++;
            int dgx = l.aX() + l.bX();
            int dgz = l.aZ() + l.bZ();
            boolean ba = backed(lf.rooms().get(ra), dgx, dgz);
            boolean bb = backed(lf.rooms().get(rb), dgx, dgz);
            int wx = START + dgx * 16 + OFF;
            int wz = START + dgz * 16 + OFF;
            boolean alongX = l.aX() != l.bX();
            int sign = alongX ? Integer.signum(l.bX() - l.aX()) : Integer.signum(l.bZ() - l.aZ());
            int[] spotA = null;
            int[] spotB = null;
            for (int d = 6; d >= 2; d--) {
                for (int y = 75; y >= 55; y--) {
                    if (spotA == null && all.contains(EtherSearch.pack(alongX ? wx - sign * d : wx, y,
                            alongX ? wz : wz - sign * d))) {
                        spotA = new int[]{alongX ? wx - sign * d : wx, y, alongX ? wz : wz - sign * d};
                    }
                    if (spotB == null && all.contains(EtherSearch.pack(alongX ? wx + sign * d : wx, y,
                            alongX ? wz : wz + sign * d))) {
                        spotB = new int[]{alongX ? wx + sign * d : wx, y, alongX ? wz : wz + sign * d};
                    }
                }
            }
            boolean ab = spotA != null && spotB != null
                    && walkFrom(f, spotA).contains(EtherSearch.pack(spotB[0], spotB[1], spotB[2]));
            boolean bToA = spotA != null && spotB != null
                    && walkFrom(f, spotB).contains(EtherSearch.pack(spotA[0], spotA[1], spotA[2]));
            unbacked += ba && bb ? 0 : 1;
            oneWay += ab && bToA ? 0 : 1;
            if (!(ab && bToA) || !(ba && bb)) {
                System.out.printf(Locale.ROOT, "  DIAG door r%d %s -> r%d %s: measured %b/%b, walk A->B %b, B->A %b%n",
                        ra, lf.rooms().get(ra).name(), rb, lf.rooms().get(rb).name(), ba, bb, ab, bToA);
                for (int y = 80; y >= 55; y--) {
                    StringBuilder row = new StringBuilder(String.format(Locale.ROOT, "    y%d ", y));
                    for (int d = -16; d <= 16; d++) {
                        int fl = f.flags(alongX ? wx + sign * d : wx, y, alongX ? wz : wz + sign * d);
                        row.append(d == 0 ? '|' : (fl & EtherSearch.PASSABLE) != 0 ? '.' : '#');
                    }
                    System.out.println(row);
                }
            }
        }
        System.out.printf(Locale.ROOT, "  DIAG %d doors: %d not a measured doorway in both rooms, %d not walkable both"
                + " ways%n", doors, unbacked, oneWay);
    }

    // ------------------------------------------------------------------------------------------- clicks

    /**
     * Everything warps can reach from a standing block, over EVERY landing with the full aim (bucket 1, no graph kept):
     * a landing once reached is no longer aimed at. What this does not hold no planner can reach by warps alone. Null when
     * {@code expand} landings were not enough to walk it all (a whole floor takes minutes).
     */
    static Set<Long> warpReach(Floor f, EtherSearch.Grid grid, int[] s, int expand) {
        Map<Long, List<int[]>> left = new HashMap<>();
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                for (int y = FLOOR_Y - 20; y <= FLOOR_Y + 45; y++) {
                    if (f.etherwarpable(x, y, z) && f.landingOk(x, y, z)
                            && (f.flags(x, y, z) & EtherSearch.BLACKLIST) == 0) {
                        left.computeIfAbsent((long) (x >> 4) * 64 + (z >> 4), k -> new ArrayList<>()).add(new int[]{x, y, z});
                    }
                }
            }
        }
        EtherSearch es = new EtherSearch(grid);
        Set<Long> seen = new HashSet<>();
        ArrayDeque<double[]> q = new ArrayDeque<>();
        q.add(new double[]{s[0] + 0.5, s[1] + 1.0, s[2] + 0.5});
        double reach2 = (RANGE + 1) * (RANGE + 1);
        while (!q.isEmpty()) {
            if (expand-- == 0) {
                return null;
            }
            double[] at = q.poll();
            double ey = at[1] + EtherSearch.SNEAK_EYE;
            for (List<int[]> l : left.values()) {
                for (int i = l.size() - 1; i >= 0; i--) {
                    int[] b = l.get(i);
                    double dx = b[0] + 0.5 - at[0];
                    double dy = b[1] + 0.5 - ey;
                    double dz = b[2] + 0.5 - at[2];
                    if (dx * dx + dy * dy + dz * dz <= reach2 && es.aim(at[0], ey, at[2], b[0], b[1], b[2], RANGE)) {
                        l.set(i, l.get(l.size() - 1));
                        l.remove(l.size() - 1);
                        seen.add(EtherSearch.pack(b[0], b[1], b[2]));
                        q.add(new double[]{b[0] + 0.5, b[1] + 1.05, b[2] + 0.5});
                    }
                }
            }
        }
        return seen;
    }

    static final class Click {
        int[] start;
        int goalRoom;
        int[] exact;        // exact goal (bench coords), or for a tile click the block the OLD planner was given
        int tileCell = -1;  // tile click: the 6x6 cell
        boolean tile;
    }

    static EtherSearch.CellTest tileRegion(Floor f, int cell) {
        int cx = START + (cell % 6) * 32 + OFF;
        int cz = START + (cell / 6) * 32 + OFF;
        return (x, y, z) -> Math.abs(x - cx) <= 14 && Math.abs(z - cz) <= 14 && y >= 68 && y <= 72;
    }

    /** TeleportUtils.etherwarpableInTile: band 2 then 8 around y70, nearest to him. */
    static int[] inTile(Floor f, int cell, int[] from) {
        int cx = START + (cell % 6) * 32 + OFF;
        int cz = START + (cell / 6) * 32 + OFF;
        for (int band : new int[]{2, 8}) {
            int[] best = null;
            double bd = Double.MAX_VALUE;
            for (int dy = band; dy >= -band; dy--) {
                for (int dx = -14; dx <= 14; dx++) {
                    for (int dz = -14; dz <= 14; dz++) {
                        int x = cx + dx;
                        int y = 70 + dy;
                        int z = cz + dz;
                        if (!f.etherwarpable(x, y, z) || !f.landingOk(x, y, z)) {
                            continue;
                        }
                        double ddx = from[0] + 0.5 - (x + 0.5);
                        double ddy = from[1] + 1.0 - (y + 1.0);
                        double ddz = from[2] + 0.5 - (z + 0.5);
                        double d = ddx * ddx + ddy * ddy + ddz * ddz;
                        if (d < bd) {
                            bd = d;
                            best = new int[]{x, y, z};
                        }
                    }
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    static final int SMALL_W = Integer.getInteger("smallw", 0);
    static final int SMALL_H = Integer.getInteger("smallh", 0);

    /** Only the rooms wholly inside a random SMALL_W x SMALL_H window of cells, and the links between them. */
    static SimFloorLayout.Floor window(SimFloorLayout.Floor f, Random rng) {
        SimFloorLayout.Floor best = null;
        for (int attempt = 0; attempt < 40; attempt++) {
            SimFloorLayout.Floor w = window(f, rng.nextInt(6 - SMALL_W + 1), rng.nextInt(6 - SMALL_H + 1));
            if (best == null || w.links().size() > best.links().size()) {
                best = w;
            }
        }
        return best;
    }

    static SimFloorLayout.Floor window(SimFloorLayout.Floor f, int wx, int wz) {
        List<SimFloorLayout.Placement> keep = new ArrayList<>();
        for (SimFloorLayout.Placement p : f.rooms()) {
            if (p.originX() >= wx && p.originZ() >= wz && p.originX() + p.cellsX() <= wx + SMALL_W
                    && p.originZ() + p.cellsZ() <= wz + SMALL_H) {
                keep.add(p);
            }
        }
        List<SimFloorLayout.Link> links = new ArrayList<>();
        for (SimFloorLayout.Link l : f.links()) {
            boolean a = l.aX() >= wx && l.aX() < wx + SMALL_W && l.aZ() >= wz && l.aZ() < wz + SMALL_H;
            boolean b = l.bX() >= wx && l.bX() < wx + SMALL_W && l.bZ() >= wz && l.bZ() < wz + SMALL_H;
            if (a && b && inKept(keep, l.aX(), l.aZ()) && inKept(keep, l.bX(), l.bZ())) {
                links.add(l);
            }
        }
        // No path to blood in a cut-out window: the bench only needs the rooms and their links.
        return new SimFloorLayout.Floor(keep, links, List.of(), 0, List.of());
    }

    static boolean inKept(List<SimFloorLayout.Placement> keep, int cx, int cz) {
        for (SimFloorLayout.Placement p : keep) {
            if (cx >= p.originX() && cx < p.originX() + p.cellsX() && cz >= p.originZ() && cz < p.originZ() + p.cellsZ()) {
                return true;
            }
        }
        return false;
    }

    /**
     * How often the cheap aim the graph's edges use ("refuse when the line to the top centre is blocked more
     * than two blocks short") says no where the full eighteen-point aim says yes: random standable pairs within
     * reach.
     */
    static void aimCheck(Floor f, EtherSearch.Grid grid, Random rng, int n) {
        List<int[]> all = new ArrayList<>();
        for (List<int[]> l : f.spots) {
            all.addAll(l);
        }
        EtherSearch full = new EtherSearch(grid);
        WarpGraph probeGraph = graph(f, 1);
        int pairs = 0;
        int fullYes = 0;
        int fastYes = 0;
        int missed = 0;
        while (pairs < n) {
            int[] a = all.get(rng.nextInt(all.size()));
            int[] b = all.get(rng.nextInt(all.size()));
            double ex = a[0] + 0.5;
            double ey = a[1] + 1.05 + EtherSearch.SNEAK_EYE;
            double ez = a[2] + 0.5;
            double dx = b[0] + 0.5 - ex;
            double dy = b[1] + 0.5 - ey;
            double dz = b[2] + 0.5 - ez;
            if (dx * dx + dy * dy + dz * dz > 61 * 61 || (a[0] == b[0] && a[2] == b[2])) {
                continue;
            }
            pairs++;
            boolean yes = full.aim(ex, ey, ez, b[0], b[1], b[2], RANGE);
            boolean fast = false /* WarpGraph.fastAimForBench was removed */;
            fullYes += yes ? 1 : 0;
            fastYes += fast ? 1 : 0;
            if (yes && !fast) {
                missed++;
            }
        }
        System.out.printf(Locale.ROOT, "  aim check: %d pairs within reach, full aim lands on %d, fast aim on %d,"
                + " full-yes/fast-no %d (%.2f%% of full-yes)%n", pairs, fullYes, fastYes, missed,
                100.0 * missed / Math.max(1, fullYes));
    }

    static List<Click> clicks(Floor f, Random rng, int n) {
        return clicks(f, rng, n, -1);
    }

    /** As above; {@code fromRoom >= 0} starts every click in that room (the entrance, for -Dearly). */
    static List<Click> clicks(Floor f, Random rng, int n, int fromRoom) {
        List<Integer> withSpots = new ArrayList<>();
        for (int r = 0; r < f.rooms.size(); r++) {
            if (!f.spots.get(r).isEmpty()) {
                withSpots.add(r);
            }
        }
        List<Click> out = new ArrayList<>();
        while (out.size() < n && !withSpots.isEmpty()) {
            int sr = fromRoom >= 0 ? fromRoom : withSpots.get(rng.nextInt(withSpots.size()));
            int gr = withSpots.get(rng.nextInt(withSpots.size()));
            Click c = new Click();
            c.start = f.spots.get(sr).get(rng.nextInt(f.spots.get(sr).size()));
            c.goalRoom = gr;
            c.tile = rng.nextBoolean();
            if (c.tile) {
                List<Integer> cells = new ArrayList<>();
                for (int i = 0; i < 36; i++) {
                    if (f.owner[i] == gr) {
                        cells.add(i);
                    }
                }
                c.tileCell = cells.get(rng.nextInt(cells.size()));
                c.exact = inTile(f, c.tileCell, c.start);
                if (c.exact == null) {
                    continue;
                }
            } else {
                c.exact = f.spots.get(gr).get(rng.nextInt(f.spots.get(gr).size()));
            }
            if (c.exact[0] == c.start[0] && c.exact[2] == c.start[2]) {
                continue;
            }
            out.add(c);
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------- planners

    static double RANGE = 60.0;
    static final double PARTIAL = Double.parseDouble(System.getProperty("partial", "0.3"));
    static final int THREADS = Integer.getInteger("threads", 3);
    static final java.util.concurrent.ExecutorService WORKERS = java.util.concurrent.Executors.newFixedThreadPool(
            Math.max(1, THREADS), r -> {
                Thread t = new Thread(r, "warm");
                t.setDaemon(true);
                return t;
            });
    static EtherSearch.Fan FAN;

    /** FloorGraphs.warm without a yield (the bench has nothing to yield to). */
    static boolean warmFg(FloorGraphs fg, EtherSearch.Grid grid, java.util.function.Supplier<EtherSearch.Grid> grids,
                          java.util.concurrent.ExecutorService workers, int threads, double x, double y, double z,
                          long budget) {
        return fg.warm(grid, grids, workers, threads, x, y, z, budget, () -> false);
    }

    static EtherSearch.Hop startHop(int[] s) {
        return new EtherSearch.Hop(s[0] + 0.5, s[1] + 1.0, s[2] + 0.5, s[0], s[1] + 1, s[2], 0, 0);
    }

    static EtherSearch.Leg leg(long deadline) {
        EtherSearch.Leg leg = new EtherSearch.Leg();
        leg.fan = FAN;
        leg.hWeight = 6.7;
        leg.standOffset = 1.05;
        leg.deadlineNanos = deadline;
        return leg;
    }

    /** The planner as it was: EtherwarpPathfinder.findDungeonPath before 2026-10-04's rewrite. */
    static List<EtherSearch.Hop> oldPlan(Floor f, EtherSearch search, int[] s, int[] to) {
        long deadline = System.nanoTime() + 670_000_000L;
        EtherSearch.CellTest cover = f::landingOk;
        int startRoom = f.roomAt(s[0], s[2]);
        int goalRoom = f.roomAt(to[0], to[2]);
        int tx = to[0];
        int ty = to[1];
        int tz = to[2];
        if (startRoom >= 0 && startRoom == goalRoom) {
            int room = startRoom;
            for (int pass = 0; pass < 2; pass++) {
                EtherSearch.Leg leg = leg(deadline);
                leg.goalX = tx;
                leg.goalY = ty;
                leg.goalZ = tz;
                leg.landingOk = (x, y, z) -> f.roomAt(x, z) == room && cover.test(x, y, z);
                if (pass == 0) {
                    leg.directRadiusSq = 0;
                    leg.isGoal = (x, y, z) -> x == tx && y == ty && z == tz;
                } else {
                    leg.directRadiusSq = 25;
                    leg.isGoal = (x, y, z) -> Math.abs(x - tx) <= 5 && Math.abs(z - tz) <= 5 && Math.abs(y - ty) <= 5
                            && f.roomAt(x, z) == room;
                }
                List<EtherSearch.Hop> path = search.searchLeg(startHop(s), leg);
                if (path != null && path.size() >= 2) {
                    return search.smooth(path, RANGE, false);
                }
            }
            EtherSearch.Leg leg = leg(deadline);
            leg.goalX = tx;
            leg.goalY = ty;
            leg.goalZ = tz;
            leg.isGoal = (x, y, z) -> x == tx && y == ty && z == tz;
            leg.landingOk = cover;
            List<EtherSearch.Hop> path = search.searchLeg(startHop(s), leg);
            return path == null || path.size() < 2 ? null : search.smooth(path, RANGE, false);
        }
        // Room route: fewest rooms (DungeonMapPathfinder is A* with unit steps).
        int[] prev = new int[f.rooms.size()];
        Arrays.fill(prev, -2);
        prev[startRoom] = -1;
        ArrayDeque<Integer> q = new ArrayDeque<>(List.of(startRoom));
        while (!q.isEmpty()) {
            int r = q.poll();
            for (int nb : f.adj.get(r)) {
                if (prev[nb] == -2) {
                    prev[nb] = r;
                    q.add(nb);
                }
            }
        }
        if (prev[goalRoom] == -2) {
            return null;
        }
        List<Integer> route = new ArrayList<>();
        for (int r = goalRoom; r >= 0; r = prev[r]) {
            route.add(0, r);
        }
        List<EtherSearch.Hop> path = new ArrayList<>();
        EtherSearch.Hop cur = startHop(s);
        path.add(cur);
        for (int i = 0; i < route.size(); i++) {
            int room = route.get(i);
            int nextRoom = i + 1 < route.size() ? route.get(i + 1) : -1;
            EtherSearch.Leg leg = leg(deadline);
            if (nextRoom >= 0) {
                int[] seam = null;
                for (int[] d : f.doorSeams) {
                    if ((d[3] == room && d[4] == nextRoom) || (d[4] == room && d[3] == nextRoom)) {
                        seam = d;
                        break;
                    }
                }
                int gx = seam[0] + OFF;
                int gy = 68;
                int gz = seam[1] + OFF;
                int next = nextRoom;
                leg.goalX = gx;
                leg.goalY = gy;
                leg.goalZ = gz;
                leg.directRadiusSq = 9;
                leg.isGoal = (x, y, z) -> {
                    int dx = x - gx;
                    int dy = y - gy;
                    int dz = z - gz;
                    return dx * dx + dy * dy + dz * dz <= 9 || (f.roomAt(x, z) == next && Math.abs(y - gy) <= 3);
                };
            } else {
                leg.goalX = tx;
                leg.goalY = ty;
                leg.goalZ = tz;
                leg.directRadiusSq = 0;
                leg.isGoal = (x, y, z) -> x == tx && y == ty && z == tz;
            }
            int a = room;
            int b = nextRoom;
            leg.landingOk = (x, y, z) -> {
                int r = f.roomAt(x, z);
                return (r == a || r == b) && cover.test(x, y, z);
            };
            List<EtherSearch.Hop> seg = search.searchLeg(cur, leg);
            if (seg == null && System.nanoTime() < deadline) {
                leg.landingOk = cover;
                seg = search.searchLeg(cur, leg);
            }
            if (seg == null && nextRoom < 0 && System.nanoTime() < deadline) {
                int gr = room;
                leg.directRadiusSq = 25;
                leg.isGoal = (x, y, z) -> Math.abs(x - tx) <= 5 && Math.abs(z - tz) <= 5 && Math.abs(y - ty) <= 5
                        && f.roomAt(x, z) == gr;
                seg = search.searchLeg(cur, leg);
            }
            if (seg == null) {
                return null;
            }
            for (int j = 1; j < seg.size(); j++) {
                path.add(seg.get(j));
            }
            cur = path.get(path.size() - 1);
        }
        return path.size() < 2 ? null : search.smooth(path, RANGE, false);
    }

    static WarpGraph graph(Floor f, int bucket) {
        return graphWith(f, bucket, System.getProperty("fine", "all"));
    }

    /** {@code fine}: "all" (the game's full graph: door boxes and tile centre lines), "door", "doorline", "none"/"false". */
    static WarpGraph graphWith(Floor f, int bucket, String fine) {
        WarpGraph g = new WarpGraph(RANGE, 1.05, bucket, (grid, x, y, z) -> f.landingOk(x, y, z), FLOOR_Y - 20,
                FLOOR_Y + 45);
        g.partialFrom = PARTIAL;
        g.deepFirst = !"false".equals(System.getProperty("deep"));
        g.labelBudget = Integer.getInteger("labelbudget", g.labelBudget);
        if (!"false".equals(fine) && !"none".equals(fine)) {
            // EtherwarpPathfinder.doorwayColumn, in bench coordinates.
            g.setFine((x, z) -> {
                int wx = x - OFF - START;
                int wz = z - OFF - START;
                int offX = Math.floorMod(wx + 16, 32) - 16;
                int offZ = Math.floorMod(wz + 16, 32) - 16;
                int seamX = Math.floorMod(wx, 32) - 16;
                int seamZ = Math.floorMod(wz, 32) - 16;
                int w = "doorline".equals(fine) ? 0 : 1;
                boolean door = (Math.abs(seamX) <= 3 && Math.abs(offZ) <= w) || (Math.abs(seamZ) <= 3 && Math.abs(offX) <= w);
                if ("doorline".equals(fine)) {
                    return door;   // EtherwarpPathfinder.doorLineColumn
                }
                return door || (!"door".equals(fine) && (offX == 0 || offZ == 0));
            });
        }
        g.setTiles(new WarpGraph.Tiles() {
            @Override
            public int tileOf(int x, int y, int z) {
                int cell = f.cellAt(x, z);
                return tileRegion(f, cell).test(x, y, z) ? cell : -1;
            }

            @Override
            public int cellOf(int x, int z) {
                return f.cellAt(x, z);
            }

            @Override
            public int count() {
                return 36;
            }
        });
        return g;
    }

    static WarpGraph.Goal goal(Floor f, Click c) {
        WarpGraph.Goal g = new WarpGraph.Goal();
        g.x = c.exact[0];
        g.y = c.exact[1];
        g.z = c.exact[2];
        if (c.tile) {
            g.region = tileRegion(f, c.tileCell);
            g.tile = c.tileCell;
        } else {
            g.tile = -1;
            int room = c.goalRoom;
            int tx = g.x;
            int ty = g.y;
            int tz = g.z;
            g.near = (x, y, z) -> Math.abs(x - tx) <= 5 && Math.abs(z - tz) <= 5 && Math.abs(y - ty) <= 5
                    && f.roomAt(x, z) == room;
        }
        return g;
    }

    static int priceSame;
    static int priceLow;
    static int priceHigh;
    static int priceNone;
    /** More than one warp off the plan (its exact-aim shortcut and its firm aims are the one). */
    static int priceFar;
    static long priceNanos;

    /** The room order's price (WarpGraph.labelsTo / landingsFrom / warps) beside the plan's warps for the same trip. */
    static void priceCheck(WarpGraph g, EtherSearch.Grid grid, Floor f, Click c, List<EtherSearch.Hop> plan) {
        if (plan == null || g.endedNear || !g.priceReady(grid)) {
            return;
        }
        long t0 = System.nanoTime();
        WarpGraph.Goal goal = goal(f, c);
        EtherSearch.Hop start = startHop(c.start);
        int w = g.warps(start, g.landingsFrom(start), goal, g.labelsTo(goal, g.deadNodes(null)));
        priceNanos += System.nanoTime() - t0;
        priceFar += w >= 0 && Math.abs(w - plan.size()) > 1 ? 1 : 0;
        if (w < 0) {
            priceNone++;
        } else if (w == plan.size()) {
            priceSame++;
        } else if (w < plan.size()) {
            priceLow++;
        } else {
            priceHigh++;
        }
    }

    /** EtherwarpPathfinder.planFloor: a tile click that reaches no landing of the tile's band tries its block. */
    static List<EtherSearch.Hop> planGame(WarpGraph g, EtherSearch.Grid grid, Floor f, Click c, long deadline) {
        return planGame(g, grid, f, c, startHop(c.start), deadline);
    }

    static List<EtherSearch.Hop> planGame(WarpGraph g, EtherSearch.Grid grid, Floor f, Click c, EtherSearch.Hop from,
                                          long deadline) {
        if (g.warmedOnce() && !g.warmDone() && !"false".equals(System.getProperty("finishwarm"))) {
            // EtherwarpPathfinder.planFloor: a floor that was warm finishes re-warming before the search.
            g.finishWarm(grid, c.start[0] + 0.5, c.start[1] + 1.0, c.start[2] + 0.5, 60_000_000L);
        }
        List<EtherSearch.Hop> p = g.plan(grid, from, goal(f, c), deadline, 64);
        if (p == null && c.tile && !g.timedOut) {
            WarpGraph.Goal exact = new WarpGraph.Goal();
            exact.x = c.exact[0];
            exact.y = c.exact[1];
            exact.z = c.exact[2];
            p = g.plan(grid, from, exact, deadline, 64);
        }
        return p;
    }

    static int escapes;
    static int sealedIn;
    /** Landings {@link #sealedStart} walks before it calls the start part of the floor. */
    static final int NOOK = 300;

    /**
     * Whether the start is in a nook that no chain of warps leaves for the goal under the landing rule (the New Trap's pit,
     * whose way out is stairs): not a click any planner can be asked for. A goal closed off from the floor is not this.
     */
    static boolean sealedStart(Floor f, EtherSearch.Grid grid, Click c) {
        Set<Long> r = warpReach(f, grid, c.start, NOOK);
        if (r == null || r.contains(EtherSearch.pack(c.exact[0], c.exact[1], c.exact[2]))) {
            return false;
        }
        EtherSearch.CellTest region = c.tile ? tileRegion(f, c.tileCell) : null;
        for (long k : r) {
            if (region != null && region.test(WarpGraph.unpackX(k), WarpGraph.unpackY(k), WarpGraph.unpackZ(k))) {
                return false;
            }
        }
        return true;
    }

    /**
     * EtherwarpPathfinder.escapePlan: the graph's buckets cut off the nook he stands in, so every landing of his room is
     * asked for a way onto the nearest landing the graph knows outside it, then the graph goes on from there.
     */
    static List<EtherSearch.Hop> escape(WarpGraph g, EtherSearch.Grid grid, Floor f, Click c, long deadline) {
        int room = f.roomAt(c.start[0], c.start[2]);
        java.util.BitSet reach = g.lastStartReach();
        EtherSearch.CellTest inRoom = (x, y, z) -> f.roomAt(x, z) == room;
        if (room < 0 || !g.warmDone() || !g.anyEdgedOutside(reach, inRoom)) {
            return null;
        }
        WarpGraph fine = new WarpGraph(RANGE, 1.05, 1, (gr, x, y, z) -> f.roomAt(x, z) == room && f.landingOk(x, y, z),
                FLOOR_Y - 20, FLOOR_Y + 45);
        fine.partialFrom = 0.0;
        fine.startPartialFrom = 0.0;
        fine.setExtraAimPoints(true);
        WarpGraph.Goal out = new WarpGraph.Goal();
        out.x = c.exact[0];
        out.y = c.exact[1];
        out.z = c.exact[2];
        out.region = (x, y, z) -> {
            int u = g.edgedNode(x, y, z);
            return u >= 0 && !reach.get(u) && inRoom.test(x, y, z);
        };
        List<EtherSearch.Hop> first = fine.plan(grid, startHop(c.start), out, deadline, 8);
        if (first == null || first.isEmpty()) {
            return null;
        }
        int lx = fine.lastLandX;
        int ly = fine.lastLandY;
        int lz = fine.lastLandZ;
        List<EtherSearch.Hop> rest = planGame(g, grid, f, c, new EtherSearch.Hop(lx + 0.5, ly + 1.05, lz + 0.5, lx, ly, lz,
                0f, 0f), deadline);
        if (rest == null) {
            return null;
        }
        escapes++;
        List<EtherSearch.Hop> all = new ArrayList<>(first);
        all.addAll(rest);
        return all;
    }

    // ------------------------------------------------------------------------------------------- checking

    /** 0 = valid and on the goal, 1 = valid and on a near landing, -1 = invalid. */
    static int replay(Floor f, EtherSearch probe, int[] s, Click c, List<EtherSearch.Hop> path) {
        double x = s[0] + 0.5;
        double y = s[1] + 1.0;
        double z = s[2] + 0.5;
        double[] look = new double[3];
        int lx = 0;
        int ly = 0;
        int lz = 0;
        for (EtherSearch.Hop h : path) {
            if (Math.abs(h.x - x) > 1e-6 || Math.abs(h.y - y) > 1e-6 || Math.abs(h.z - z) > 1e-6) {
                return -1;
            }
            EtherSearch.look(h.yaw, h.pitch, look);
            double ey = y + EtherSearch.SNEAK_EYE;
            if (probe.cast(x, ey, z, x + look[0] * RANGE, ey + look[1] * RANGE, z + look[2] * RANGE) != EtherSearch.LANDS) {
                return -1;
            }
            lx = probe.hitX;
            ly = probe.hitY;
            lz = probe.hitZ;
            if (!f.landingOk(lx, ly, lz)) {
                return -1;
            }
            x = lx + 0.5;
            y = ly + 1.05;
            z = lz + 0.5;
        }
        if (c.tile) {
            if (tileRegion(f, c.tileCell).test(lx, ly, lz)) {
                return 0;
            }
            // The old planner was handed one block in the tile; landing on it is landing in the tile.
            return lx == c.exact[0] && ly == c.exact[1] && lz == c.exact[2] ? 0 : -1;
        }
        if (lx == c.exact[0] && ly == c.exact[1] && lz == c.exact[2]) {
            return 0;
        }
        boolean near = Math.abs(lx - c.exact[0]) <= 5 && Math.abs(ly - c.exact[1]) <= 5
                && Math.abs(lz - c.exact[2]) <= 5 && f.roomAt(lx, lz) == c.goalRoom;
        return near ? 1 : -1;
    }

    static void printPath(Floor f, EtherSearch probe, String what, List<EtherSearch.Hop> path) {
        StringBuilder sb = new StringBuilder(what + ":");
        double[] lk = new double[3];
        for (EtherSearch.Hop h : path) {
            EtherSearch.look(h.yaw, h.pitch, lk);
            double ey = h.y + EtherSearch.SNEAK_EYE;
            probe.cast(h.x, ey, h.z, h.x + lk[0] * RANGE, ey + lk[1] * RANGE, h.z + lk[2] * RANGE);
            double d = Math.sqrt(Math.pow(probe.hitX + 0.5 - h.x, 2) + Math.pow(probe.hitZ + 0.5 - h.z, 2));
            sb.append(String.format(Locale.ROOT, " -> %d,%d,%d (r%d, %.0fb)", probe.hitX, probe.hitY, probe.hitZ,
                    f.roomAt(probe.hitX, probe.hitZ), d));
        }
        System.out.println(sb);
    }

    static final class Stats {
        final String name;
        final List<Long> nanos = new ArrayList<>();
        final List<Integer> warps = new ArrayList<>();
        int ok;
        int near;
        int failed;
        int invalid;
        int n;

        Stats(String name) {
            this.name = name;
        }

        void add(long t, int verdict, List<EtherSearch.Hop> path) {
            n++;
            nanos.add(t);
            if (path == null) {
                failed++;
                warps.add(-1);
                return;
            }
            if (verdict < 0) {
                invalid++;
                warps.add(-1);
                return;
            }
            ok++;
            if (verdict == 1) {
                near++;
            }
            warps.add(path.size());
        }

        double meanWarps() {
            return warps.stream().filter(w -> w >= 0).mapToInt(Integer::intValue).average().orElse(0);
        }

        String timing() {
            long[] s = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
            if (s.length == 0) {
                return "-";
            }
            double mean = Arrays.stream(s).average().orElse(0) / 1e6;
            return String.format(Locale.ROOT, "mean %.2f, median %.2f, p90 %.2f, p95 %.2f, p99 %.2f, max %.2f ms", mean,
                    s[s.length / 2] / 1e6, s[s.length * 9 / 10] / 1e6, s[Math.min(s.length - 1, s.length * 95 / 100)] / 1e6,
                    s[Math.min(s.length - 1, s.length * 99 / 100)] / 1e6, s[s.length - 1] / 1e6);
        }

        double p99() {
            long[] s = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
            return s.length == 0 ? 0 : s[Math.min(s.length - 1, s.length * 99 / 100)] / 1e6;
        }

        double median() {
            long[] s = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
            return s.length == 0 ? 0 : s[s.length / 2] / 1e6;
        }

        void print() {
            int[] w = warps.stream().filter(v -> v >= 0).mapToInt(Integer::intValue).sorted().toArray();
            System.out.printf(Locale.ROOT, "  %-26s %5d clicks: found %6.2f%% (%d near), failed %d, INVALID %d;"
                            + " warps mean %.2f median %d max %d; %s%n", name, n, 100.0 * ok / Math.max(1, n), near,
                    failed, invalid, meanWarps(), w.length == 0 ? 0 : w[w.length / 2], w.length == 0 ? 0 : w[w.length - 1],
                    timing());
        }
    }

    // ------------------------------------------------------------------------------------------- changes

    /**
     * -Dchanges=N: what a click sees right after the floor CHANGES under a warm graph - the in-game failure in his
     * Map Logger log (2026-10-04 18:07:53 and 18:08:14): a block change dropped some nodes, warm-up was running
     * again, the click got 40 ms on a graph without its exact heuristic, ran out, and fell back to the room-by-room
     * planner (39-40 warps where the warm graph gave 17-22). Each round toggles one carved door (sealed, then opened
     * again next round), reports the changed sections as LevelEtherGrid does, and runs -Dchangeclicks clicks the
     * way EtherwarpPathfinder.planFloor does - 40 ms when the graph is not warm, then the old planner - with
     * -Dchangewarm ms of background warm-up between change and click (0: the click comes first). Every path is
     * replayed on the changed floor, and the warps are compared with a graph warmed from scratch on it.
     */
    static final class ChangeStats {
        final Stats game = new Stats("after a change (game)");
        final Stats truth = new Stats("same clicks, fresh graph");
        int legacy;
        int edgeMismatch;
        int worse;
        int better;
        final List<Long> rewarmNanos = new ArrayList<>();

        void print() {
            game.print();
            truth.print();
            long[] r = rewarmNanos.stream().mapToLong(Long::longValue).sorted().toArray();
            System.out.printf(Locale.ROOT, "  after a change: %d click(s) fell back to the old planner, %d took more warps"
                            + " than a fresh graph, %d fewer; re-warm to done median %.1f ms, max %.1f ms; edge check"
                            + " mismatches %d%n", legacy, worse, better, r.length == 0 ? 0 : r[r.length / 2] / 1e6, r.length == 0 ? 0 : r[r.length - 1] / 1e6, edgeMismatch);
        }
    }

    /**
     * Tells the graph what LevelEtherGrid would: per section, the box of the blocks whose flags changed
     * (-Dchangemode=section: the whole section, as before 2026-10-05).
     */
    static void report(WarpGraph g, Set<Long> blocks) {
        Map<Long, int[]> perSection = new HashMap<>();
        for (long k : blocks) {
            int x = WarpGraph.unpackX(k);
            int y = WarpGraph.unpackY(k);
            int z = WarpGraph.unpackZ(k);
            int[] b = perSection.computeIfAbsent(EtherSearch.pack(x >> 4, y >> 4, z >> 4),
                    q -> new int[]{x, y, z, x, y, z});
            b[0] = Math.min(b[0], x);
            b[1] = Math.min(b[1], y);
            b[2] = Math.min(b[2], z);
            b[3] = Math.max(b[3], x);
            b[4] = Math.max(b[4], y);
            b[5] = Math.max(b[5], z);
        }
        boolean whole = "section".equals(System.getProperty("changemode"));
        for (int[] b : perSection.values()) {
            if (whole) {
                g.sectionChanged(b[0] >> 4, b[1] >> 4, b[2] >> 4);
            } else {
                g.blocksChanged(b[0], b[1], b[2], b[3], b[4], b[5]);
            }
        }
    }

    static void changeRounds(Floor f, EtherSearch.Grid grid, EtherSearch probe, WarpGraph warmG, List<Click> cs,
                             Random rng, int bucket, ChangeStats st) {
        int rounds = Integer.getInteger("changes", 0);
        int perRound = Integer.getInteger("changeclicks", 10);
        long between = Long.getLong("changewarm", 0L) * 1_000_000L;
        int[] s0 = cs.get(0).start;
        // The game's pair: the warm full graph and (unless -Dquick=false) a warm quick graph that follows it.
        FloorGraphs changeGraphs = new FloorGraphs(warmG, "false".equals(System.getProperty("quick")) ? null
                : quickGraph(f));
        while (warmFg(changeGraphs, grid, () -> grid, WORKERS, THREADS, s0[0] + 0.5, s0[1] + 1.0, s0[2] + 0.5,
                50_000_000L)) {
            // the quick graph, as the game has it by the time the floor is warm
        }
        List<int[]> sealedNow = new ArrayList<>();
        for (int round = 0; round < rounds && !f.doorSeams.isEmpty(); round++) {
            Set<Long> touched = new HashSet<>();
            f.recording = touched;
            if (!sealedNow.isEmpty()) {
                int[] d = sealedNow.remove(0);
                f.carve(d[0], d[1], d[2] == 1);
            } else {
                int[] d = f.doorSeams.get(rng.nextInt(f.doorSeams.size()));
                f.seal(d[0], d[1], d[2] == 1);
                sealedNow.add(d);
            }
            f.recording = null;
            report(warmG, touched);
            if (Boolean.getBoolean("changeverbose")) {
                long a0 = System.nanoTime();
                int lost = warmG.applyChanges();
                System.out.printf(Locale.ROOT, "  change round %d: %d block(s), %d node(s) lose their edges, %d re-checked"
                                + " (%d rays, +%d -%d edges) in %.1f ms; fields took %.1f ms%n", round, touched.size(), lost,
                        warmG.revalidated, warmG.revalidateRays, warmG.edgesAdded, warmG.edgesRemoved,
                        (System.nanoTime() - a0) / 1e6, warmG.nanosFields / 1e6);
                if (Boolean.getBoolean("changecheck")) {
                    int bad = -1 /* WarpGraph.verifyEdges was removed */;
                    System.out.printf(Locale.ROOT, "  change round %d: EDGE CHECK %d node(s) differ from a fresh expansion%n",
                            round, bad);
                    st.edgeMismatch += bad;
                }
            }
            if (between > 0) {
                long end = System.nanoTime() + between;
                while (System.nanoTime() < end && warmFg(changeGraphs, grid, () -> grid, WORKERS, THREADS, s0[0] + 0.5,
                        s0[1] + 1.0, s0[2] + 0.5, Math.max(1, end - System.nanoTime()))) {
                    // background warm-up between the change and the click
                }
            }
            WarpGraph fresh = graph(f, bucket);
            while (fresh.warm(grid, () -> grid, WORKERS, THREADS, s0[0] + 0.5, s0[1] + 1.0, s0[2] + 0.5,
                    50_000_000L)) {
                // the truth for this floor state
            }
            for (int i = 0; i < perRound; i++) {
                Click c = cs.get(rng.nextInt(cs.size()));
                long t0 = System.nanoTime();
                // EtherwarpPathfinder.planFloor's budget: the full timeout once the floor has been warm.
                List<EtherSearch.Hop> p = gamePlan(changeGraphs, grid, f, c, t0);
                boolean fellBack = lastFellBack;
                long t = System.nanoTime() - t0;
                int v = p == null ? 0 : replay(f, probe, c.start, c, p);
                st.game.add(t, v, p);
                if (Boolean.getBoolean("changeverbose") && p == null) {
                    System.out.println("  NOWAY round " + round + " #" + i + " proved " + warmG.provedNoWay + ": "
                            + warmG.noWayWhy);
                }
                if (Boolean.getBoolean("changeverbose") && t > 20_000_000L) {
                    System.out.printf(Locale.ROOT, "  SLOW change click round %d #%d %s: %.1f ms, %s, timedOut %b, fields %b,"
                                    + " expanded cold %d, revalidate %.1f ms, fields %.1f ms%n", round, i,
                            c.tile ? "tile" : "exact", t / 1e6, p == null ? "none" : p.size() + " warps",
                            warmG.timedOut, warmG.usedFields, warmG.expandedCold, warmG.nanosRevalidate / 1e6,
                            warmG.nanosFields / 1e6);
                }
                st.legacy += fellBack ? 1 : 0;
                long t1 = System.nanoTime();
                List<EtherSearch.Hop> pt = planGame(fresh, grid, f, c, Long.MAX_VALUE);
                int vt = pt == null ? 0 : replay(f, probe, c.start, c, pt);
                st.truth.add(System.nanoTime() - t1, vt, pt);
                if (p != null && v >= 0 && pt != null && vt >= 0) {
                    st.worse += p.size() > pt.size() ? 1 : 0;
                    st.better += p.size() < pt.size() ? 1 : 0;
                }
            }
            long r0 = System.nanoTime();
            while (warmFg(changeGraphs, grid, () -> grid, WORKERS, THREADS, s0[0] + 0.5, s0[1] + 1.0, s0[2] + 0.5,
                    50_000_000L)) {
                // let it settle before the next change
            }
            st.rewarmNanos.add(System.nanoTime() - r0);
        }
        // Leave the floor as it was.
        for (int[] d : sealedNow) {
            Set<Long> touched = new HashSet<>();
            f.recording = touched;
            f.carve(d[0], d[1], d[2] == 1);
            f.recording = null;
            report(warmG, touched);
        }
    }

    // ------------------------------------------------------------------------------------------- first warm-up

    /**
     * EtherwarpPathfinder.planFloor as the game runs it, for the -Dchanges and -Dearly modes: the graph's plan with the
     * game's budget, then (when the graph neither found a way nor proved there is none) the old room-by-room planner.
     * Sets {@link #lastFellBack}.
     */
    static List<EtherSearch.Hop> gamePlan(FloorGraphs fg, EtherSearch.Grid grid, Floor f, Click c, long t0) {
        WarpGraph.Goal exact = null;
        if (c.tile) {
            exact = new WarpGraph.Goal();
            exact.x = c.exact[0];
            exact.y = c.exact[1];
            exact.z = c.exact[2];
        }
        List<EtherSearch.Hop> p = fg.plan(grid, () -> grid, WORKERS, THREADS, startHop(c.start), goal(f, c), exact, t0,
                670_000_000L, 64);
        lastFellBack = false;
        if (fg.cutShort) {
            long spent = System.nanoTime() - t0;
            p = oldPlan(f, new EtherSearch(grid), c.start, c.exact);
            lastFellBack = p != null;
            if (p == null) {
                fg.firstLook = false;
                p = fg.plan(grid, () -> grid, WORKERS, THREADS, startHop(c.start), goal(f, c), exact,
                        System.nanoTime() - spent, 670_000_000L, 64);
            }
            return p;
        }
        if (p == null && !fg.provedNoWay) {
            p = oldPlan(f, new EtherSearch(grid), c.start, c.exact);
            lastFellBack = p != null;
        }
        return p;
    }

    /** The game's quick graph (FloorGraphs): coarser buckets, the doorways' own centre lines whole, cheap aims. */
    static WarpGraph quickGraph(Floor f) {
        WarpGraph g = graphWith(f, Integer.getInteger("qbucket", FloorGraphs.QUICK_BUCKET),
                System.getProperty("qfine", "doorline"));
        g.partialFrom = Double.parseDouble(System.getProperty("qpartial", String.valueOf(FloorGraphs.QUICK_PARTIAL_FROM)));
        return g;
    }

    static boolean lastFellBack;

    static final class EarlyStats {
        final double at;
        final Stats game;
        final Stats truth = new Stats("  same clicks, warm graph");
        int fellBack;
        int timedOut;
        int worse;
        int better;
        int same;
        int extraWarps;
        int quickWarm;
        int onQuick;
        int skipped;
        long expandedAtClick;
        long nodesAtEnd;

        EarlyStats(double at) {
            this.at = at;
            game = new Stats(String.format(Locale.ROOT, "click at %.1f s of warm-up", at));
        }

        void print() {
            game.print();
            truth.print();
            System.out.printf(Locale.ROOT, "    at %.1f s: %.1f%% of the floor's nodes had edges; %d fell back to room by"
                            + " room, %d ran out of graph time; quick graph warm at %d, used for %d; %d skipped (start inside the sealed gate); vs warm graph: %d same, %d worse (+%d warps), %d better%n",
                    at, 100.0 * expandedAtClick / Math.max(1, nodesAtEnd), fellBack, timedOut, quickWarm, onQuick, skipped, same, worse, extraWarps, better);
        }
    }

    /**
     * -Dearly=0.5,1,2,3 -Dearlyclicks=N: a click N times per floor at each of those seconds into the floor's FIRST
     * warm-up (warm-up time on -Dthreads workers; the bench's flat grid on 6 threads warms a floor in about the 4.6-4.9 s
     * the game logs on its 6), from a spot in the entrance (where he is when a floor starts) to a random room or block.
     * Each click gets a fresh graph warmed for exactly that long, then EtherwarpPathfinder.planFloor's protocol
     * ({@link #gamePlan}); the same click on the fully warm graph is the yardstick.
     */
    static void earlyClicks(Floor f, EtherSearch.Grid grid, EtherSearch probe, WarpGraph warmG, int bucket, Random rng,
                            List<EarlyStats> out) {
        int entrance = -1;
        for (int r = 0; r < f.rooms.size(); r++) {
            if ("ENTRANCE".equalsIgnoreCase(f.rooms.get(r).type()) && !f.spots.get(r).isEmpty()) {
                entrance = r;
            }
        }
        int n = Integer.getInteger("earlyclicks", 8);
        String[] ats = System.getProperty("early").split(",");
        List<Click> cs = clicks(f, rng, n * ats.length, entrance);
        for (int ti = 0; ti < ats.length; ti++) {
            double at = Double.parseDouble(ats[ti]);
            EarlyStats st = null;
            for (EarlyStats e : out) {
                if (e.at == at) {
                    st = e;
                }
            }
            if (st == null) {
                st = new EarlyStats(at);
                out.add(st);
            }
            for (int i = 0; i < n && ti * n + i < cs.size(); i++) {
                Click c = cs.get(ti * n + i);
                WarpGraph g = graph(f, bucket);
                FloorGraphs fg = new FloorGraphs(g, "false".equals(System.getProperty("quick")) ? null : quickGraph(f));
                double sx = c.start[0] + 0.5;
                double sy = c.start[1] + 1.0;
                double sz = c.start[2] + 0.5;
                if (Boolean.getBoolean("earlygate")) {
                    // The sim's run start (and Hypixel's floor before its chunks arrive): the graphs are warm on the
                    // sealed entrance alone, then its doors open onto the whole floor - a block change.
                    List<int[]> doors = new ArrayList<>();
                    for (int[] d : f.doorSeams) {
                        if (d[3] == entrance || d[4] == entrance) {
                            doors.add(d);
                        }
                    }
                    Set<Long> sealedBlocks = new HashSet<>();
                    f.recording = sealedBlocks;
                    for (int[] d : doors) {
                        f.seal(d[0], d[1], d[2] == 1);
                    }
                    f.recording = null;
                    boolean inSeal = false;
                    for (int dy = 0; dy <= 2; dy++) {
                        inSeal |= sealedBlocks.contains(EtherSearch.pack(c.start[0], c.start[1] + dy, c.start[2]));
                    }
                    if (inSeal) {
                        // He cannot stand where the sealed gate is; this start only exists with the gate open.
                        for (int[] d : doors) {
                            f.carve(d[0], d[1], d[2] == 1);
                        }
                        st.skipped++;
                        continue;
                    }
                    while (warmFg(fg, grid, () -> grid, WORKERS, THREADS, sx, sy, sz, 50_000_000L)) {
                        // warm on the entrance
                    }
                    Set<Long> touched = new HashSet<>();
                    f.recording = touched;
                    for (int[] d : doors) {
                        f.carve(d[0], d[1], d[2] == 1);
                    }
                    f.recording = null;
                    report(g, touched);
                }
                long end = System.nanoTime() + (long) (at * 1e9);
                long now;
                while ((now = System.nanoTime()) < end
                        && warmFg(fg, grid, () -> grid, WORKERS, THREADS, sx, sy, sz, Math.min(10_000_000L, end - now))) {
                    // the floor's first warm-up, in the game's 10 ms slices
                }
                st.expandedAtClick += (g.expandedCold + g.expandedWarm);
                st.nodesAtEnd += (warmG.expandedCold + warmG.expandedWarm);
                long t0 = System.nanoTime();
                boolean quickWarm = fg.quick != null && fg.quick.warmDone();
                List<EtherSearch.Hop> p = gamePlan(fg, grid, f, c, t0);
                long t = System.nanoTime() - t0;
                boolean timed = fg.timedOut;
                st.quickWarm += quickWarm ? 1 : 0;
                st.onQuick += fg.used == fg.quick && p != null && !lastFellBack ? 1 : 0;
                int v = p == null ? 0 : replay(f, probe, c.start, c, p);
                st.game.add(t, v, p);
                st.fellBack += lastFellBack ? 1 : 0;
                st.timedOut += timed ? 1 : 0;
                long r0 = System.nanoTime();
                List<EtherSearch.Hop> pt = planGame(warmG, grid, f, c, Long.MAX_VALUE);
                int vt = pt == null ? 0 : replay(f, probe, c.start, c, pt);
                st.truth.add(System.nanoTime() - r0, vt, pt);
                if (p != null && v >= 0 && pt != null && vt >= 0) {
                    st.worse += p.size() > pt.size() ? 1 : 0;
                    st.better += p.size() < pt.size() ? 1 : 0;
                    st.same += p.size() == pt.size() ? 1 : 0;
                    st.extraWarps += Math.max(0, p.size() - pt.size());
                }
                if (Boolean.getBoolean("earlyverbose") && p == null && fg.quick != null) {
                    System.out.printf(Locale.ROOT, "  early NONE: quick warm %b, %d nodes (%d with edges), timedOut %b, why %s;"
                                    + " start %s goal %s tile %b cell %d room %d -> %d%n", fg.quick.warmDone(),
                            fg.quick.nodeCount(), (fg.quick.expandedCold + fg.quick.expandedWarm), fg.quick.timedOut, fg.quick.noWayWhy,
                            Arrays.toString(c.start), Arrays.toString(c.exact), c.tile, c.tileCell,
                            f.roomAt(c.start[0], c.start[2]), c.goalRoom);
                    WarpGraph fresh = quickGraph(f);
                    while (fresh.warm(grid, () -> grid, WORKERS, THREADS, sx, sy, sz, 50_000_000L)) {
                        // all
                    }
                    System.out.println("  early NONE: a fresh quick graph from the same start has " + fresh.nodeCount()
                            + " nodes; the full graph " + g.nodeCount());
                }
                if (Boolean.getBoolean("earlyverbose")) {
                    System.out.printf(Locale.ROOT, "  early %.1fs #%d %s: %s in %.1f ms (%s, floor known %b), warm graph %s; %d"
                                    + " of %d nodes had edges%n", at, i, c.tile ? "tile " : "exact", p == null ? "none"
                                    : p.size() + " warps" + (v < 0 ? " INVALID" : ""), t / 1e6,
                            lastFellBack ? "room by room" : fg.usedName + (timed ? ", out of time" : ""), fg.floorKnown,
                            pt == null ? "none" : pt.size() + " warps", (g.expandedCold + g.expandedWarm), (warmG.expandedCold + warmG.expandedWarm));
                }
            }
        }
    }

    /**
     * -Dwarming=N: N clicks a floor on a graph that has been warm (-Dwarming' twin: the same click on the warm graph) and on
     * one re-warming from nothing with no distance fields, without and with the game's short first look.
     */
    static void warmingClicks(Floor f, EtherSearch.Grid grid, EtherSearch probe, int bucket, Random rng, Stats[] st,
                              int[] paired) {
        List<Click> cs = clicks(f, rng, Integer.getInteger("warming"));
        FloorGraphs fg = new FloorGraphs(graph(f, bucket), quickGraph(f));
        Click first = cs.get(0);
        while (warmFg(fg, grid, () -> grid, WORKERS, THREADS, first.start[0] + 0.5, first.start[1] + 1.0,
                first.start[2] + 0.5, 50_000_000L)) {
            // all
        }
        List<List<EtherSearch.Hop>> paths = new ArrayList<>();
        for (int mode = 0; mode < 4; mode++) {   // warm before, warm after, warming before, warming after
            paths.clear();
            for (Click c : cs) {
                if (mode >= 2) {
                    fg.full.follower = null;
                    fg.full.clear();
                    fg.full.applyChanges();
                    fg.full.follower = fg.quick;
                }
                fg.firstLook = mode % 2 == 1;
                long t0 = System.nanoTime();
                List<EtherSearch.Hop> p = gamePlan(fg, grid, f, c, t0);
                long t = System.nanoTime() - t0;
                st[mode].add(t, p == null ? 0 : replay(f, probe, c.start, c, p), p);
                paths.add(p);
                if (mode >= 2) {
                    paired[5 + mode] += lastFellBack ? 1 : 0;
                }
            }
            if (mode == 2) {
                warmingBefore = new ArrayList<>(paths);
            }
            // The warm passes run before any clear, so the graph stays warm for them.
        }
        for (int i = 0; i < cs.size(); i++) {
            List<EtherSearch.Hop> a = warmingBefore.get(i);
            List<EtherSearch.Hop> b = paths.get(i);
            if (a == null || b == null) {
                paired[a == null && b == null ? 0 : a == null ? 1 : 2]++;
            } else {
                paired[b.size() > a.size() ? 3 : b.size() < a.size() ? 4 : 5]++;
                paired[9] += b.size() - a.size();
            }
        }
    }

    static List<List<EtherSearch.Hop>> warmingBefore;

    // ------------------------------------------------------------------------------------------- main

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args.length > 0 ? args[0] : "src/main/resources/assets/killer560smod/rooms");
        int floors = Integer.getInteger("floors", 5);
        int perFloor = Integer.getInteger("clicks", 300);
        int refPerFloor = Integer.getInteger("refclicks", 100);
        int bucket = Integer.getInteger("bucket", 2);
        int coldClicks = Integer.getInteger("coldclicks", 20);
        int lazyClicks = Integer.getInteger("lazyclicks", 40);
        int selfPerFloor = Integer.getInteger("selfclicks", 40);
        long seed = Long.getLong("seed", 560L);
        boolean runOld = !"false".equals(System.getProperty("old"));
        RANGE = Double.parseDouble(System.getProperty("range", "60"));
        FAN = EtherSearch.fan(RANGE, Float.parseFloat(System.getProperty("yaw", "6")),
                Float.parseFloat(System.getProperty("pitch", "7")));

        Map<String, RoomLibrary.Room> rooms = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try (var files = Files.list(dir)) {
            for (Path p : files.filter(q -> q.toString().endsWith(".json")).sorted().toList()) {
                RoomLibrary.Room r = LayoutSim.read(p);
                if (r != null && r.usable()) {
                    rooms.put(r.name, r);
                }
            }
        }
        RoomLibrary.ROOMS.putAll(rooms);
        // The room database's type and shape for every room, as the game's SimFloorGen.typeOf/shapeOf answer them.
        // Without it every room is NORMAL and no shape is L, so the layout places no puzzles, treats traps and
        // puzzles as ordinary rooms, and places the L rooms a generated floor never gets (their 2x2 capture box
        // has a quarter of void or of a neighbour in it - SimFloorLayout.candidates). It was missing until
        // 2026-10-04. tools/bench/roomtypes.json is name/type/shape cut from the game's rooms-modern.json.
        Path types = Path.of(System.getProperty("roomdata", "tools/bench/roomtypes.json"));
        int typed = 0;
        for (var e : com.google.gson.JsonParser.parseString(Files.readString(types)).getAsJsonArray()) {
            var o = e.getAsJsonObject();
            if (!o.has("name") || o.get("name").isJsonNull()) {
                continue;
            }
            String n = o.get("name").getAsString();
            if (o.has("type") && !o.get("type").isJsonNull()) {
                SimFloorGen.TYPE.put(n, o.get("type").getAsString());
                typed += rooms.containsKey(n) ? 1 : 0;
            }
            if (o.has("shape") && !o.get("shape").isJsonNull()) {
                SimFloorGen.SHAPE.put(n, o.get("shape").getAsString());
            }
        }
        if (typed < rooms.size()) {
            System.out.printf(Locale.ROOT, "  [WARN] %d of %d captures have no type in %s%n", rooms.size() - typed,
                    rooms.size(), types);
        }
        System.out.printf(Locale.ROOT, "%d usable captures; %d floor(s) x %d clicks (ref on %d), bucket %d, fan %d rays,"
                + " range %.0f, seed %d%n", rooms.size(), floors, perFloor, refPerFloor, bucket, FAN.size(), RANGE, seed);

        ChangeStats changeStats = new ChangeStats();
        List<EarlyStats> earlyStats = new ArrayList<>();
        Stats[] warming = {new Stats("warm graph, before"), new Stats("warm graph, after"),
                new Stats("warming graph, before"), new Stats("warming graph, after")};
        int[] warmingPaired = new int[10];
        Stats old = new Stats("old (room by room)");
        Stats cold = new Stats("new, cold graph");
        Stats lazy = new Stats("new, lazily warm");
        Stats warm = new Stats("new, warm");
        Stats newOnRef = new Stats("new on ref clicks");
        Stats ref = new Stats("ref (bucket 1, all)");
        Stats oldOnRef = new Stats("old on ref clicks");
        int[] diffHist = new int[11];   // new - ref, offset 5
        int[] oldDiffHist = new int[41];   // old - ref, offset 5
        long warmNanos = 0;
        int warmNodes = 0;
        int expandedNodes = 0;
        long warmEdges = 0;
        List<String> worse = new ArrayList<>();
        int selfChecked = 0;
        int oldOnly = 0;
        int failPrinted = 0;
        int selfMismatch = 0;

        Random rng = new Random(seed);
        for (int fi = 0; fi < floors; fi++) {
            // SimFloorGen.plan: one champion room per floor, then the layout.
            SimFloorLayout.Floor lf = SimFloorLayout.generate(LayoutSim.capChampions(rooms, rng), 21, 36, 3, 9, rng);
            if (SMALL_W > 0) {
                lf = window(lf, rng);
            }
            Floor f = new Floor(lf);
            EtherSearch.Grid grid = f::flags;
            EtherSearch probe = new EtherSearch(grid);
            List<Click> cs = clicks(f, rng, perFloor);
            int spots = f.spots.stream().mapToInt(List::size).sum();
            System.out.printf(Locale.ROOT, "floor %d: %d rooms, %d doors carved, %d sealed, %d walkable spots,"
                            + " %d room(s) not reachable from room 0 through the carved doors%n", fi,
                    f.rooms.size(), f.carved, f.sealed, spots, f.unreachableFrom(0));
            if (Boolean.getBoolean("diag")) {
                // -Ddiag: is each click's goal even WALKABLE from its start (one block up, any drop), and is every
                // carved door a measured doorway that can be walked both ways? A click no walk reaches is not
                // necessarily impossible (etherwarp climbs), but a floor where many are is a floor to look at.
                diagnose(lf, f);
                int walkable = 0;
                int printed = 0;
                for (Click c : cs) {
                    Set<Long> w = walkFrom(f, c.start);
                    boolean ok = w.contains(EtherSearch.pack(c.exact[0], c.exact[1], c.exact[2]));
                    walkable += ok ? 1 : 0;
                    if (!ok && printed++ < Integer.getInteger("diagprint", 6)) {
                        int sr = f.roomAt(c.start[0], c.start[2]);
                        Set<Integer> reached = new java.util.TreeSet<>();
                        for (long k : w) {
                            reached.add(f.roomAt(WarpGraph.unpackX(k), WarpGraph.unpackZ(k)));
                        }
                        System.out.printf(Locale.ROOT, "  DIAG no walk: start %s r%d %s -> goal %s r%d %s; walk reaches"
                                        + " rooms %s%n", Arrays.toString(c.start), sr, f.rooms.get(sr).name(),
                                Arrays.toString(c.exact), c.goalRoom, f.rooms.get(c.goalRoom).name(), reached);
                    }
                }
                System.out.printf(Locale.ROOT, "  DIAG %d of %d clicks: goal reachable by walking (drops allowed)%n",
                        walkable, cs.size());
                for (int r = 0; r < f.rooms.size(); r++) {
                    SimFloorLayout.Placement p = f.rooms.get(r);
                    System.out.printf(Locale.ROOT, "   r%d %s %s %s at %d,%d %dx%d rot %d, doors to %s, spots %d%n", r,
                            p.name(), p.type(), SimFloorGen.shapeOf(p.name()), p.originX(), p.originZ(), p.cellsX(),
                            p.cellsZ(), p.rotation(), f.adj.get(r), f.spots.get(r).size());
                }
                if (Boolean.getBoolean("diagonly")) {
                    continue;
                }
            }

            if (fi != Integer.getInteger("onlyfloor", fi)) {
                continue;
            }
            // Warm-up for the JIT on this floor's first few clicks, untimed.
            if (fi == 0) {
                WarpGraph jit = graph(f, bucket);
                for (int i = 0; i < Math.min(60, cs.size()); i++) {
                    Click c = cs.get(i);
                    planGame(jit, grid, f, c, Long.MAX_VALUE);
                    if (runOld) {
                        oldPlan(f, new EtherSearch(grid), c.start, c.exact);
                    }
                }
            }

            WarpGraph lazyG = graph(f, bucket);
            WarpGraph warmG = graph(f, bucket);
            warmG.fullAim = Boolean.getBoolean("newfull");
            long w0 = System.nanoTime();
            int[] s0 = cs.get(0).start;
            while (warmG.warm(grid, () -> grid, WORKERS, THREADS, s0[0] + 0.5, s0[1] + 1.0, s0[2] + 0.5,
                    50_000_000L)) {
                // keep going
            }
            warmNanos += System.nanoTime() - w0;
            System.out.printf(Locale.ROOT, "  warm: %d rays for %d nodes = %.0f rays a node, %.0f ms on %d thread(s),"
                            + " %d edges (%.0f a node)%n",
                    warmG.totalRays, warmG.nodeCount(), (double) warmG.totalRays / warmG.nodeCount(),
                    (System.nanoTime() - w0) / 1e6, THREADS, -1,
                    (double) -1 / warmG.nodeCount());
            if (Boolean.getBoolean("memcheck")) {
                // Heap held by a warm graph: the full one (warmG, just built) and the game's quick graph.
                Runtime rt = Runtime.getRuntime();
                System.gc();
                long m0 = rt.totalMemory() - rt.freeMemory();
                WarpGraph q = quickGraph(f);
                long q0 = System.nanoTime();
                while (q.warm(grid, () -> grid, WORKERS, THREADS, s0[0] + 0.5, s0[1] + 1.0, s0[2] + 0.5, 50_000_000L)) {
                    // whole floor
                }
                long qt = System.nanoTime() - q0;
                System.gc();
                long m1 = rt.totalMemory() - rt.freeMemory();
                System.out.printf(Locale.ROOT, "  MEM quick graph: %d nodes, %d edges, warm in %.0f ms, %.1f MB held;"
                                + " full graph %d nodes, %d edges%n", q.nodeCount(), -1, qt / 1e6,
                        (m1 - m0) / 1e6, warmG.nodeCount(), -1);
                q.clear();
                q = null;
                System.gc();
                long m2 = rt.totalMemory() - rt.freeMemory();
                WarpGraph full2 = graph(f, bucket);
                while (full2.warm(grid, () -> grid, WORKERS, THREADS, s0[0] + 0.5, s0[1] + 1.0, s0[2] + 0.5, 50_000_000L)) {
                    // whole floor
                }
                System.gc();
                System.out.printf(Locale.ROOT, "  MEM full graph: %.1f MB held%n",
                        (rt.totalMemory() - rt.freeMemory() - m2) / 1e6);
                full2 = null;
            }
            warmNodes += warmG.nodeCount();
            expandedNodes += (warmG.expandedCold + warmG.expandedWarm);
            WarpGraph refG = graph(f, Integer.getInteger("refbucket", 1));
            refG.fullAim = Boolean.getBoolean("reffull");
            if (refPerFloor > 0) {
                long r0 = System.nanoTime();
                while (refG.warm(grid, () -> grid, WORKERS, THREADS, s0[0] + 0.5, s0[1] + 1.0, s0[2] + 0.5,
                        50_000_000L)) {
                    // keep going
                }
                System.out.printf(Locale.ROOT, "  reference graph (bucket 1): %d nodes, warmed in %.0f ms%n",
                        refG.nodeCount(), (System.nanoTime() - r0) / 1e6);
            }
            if (Integer.getInteger("aimcheck", 0) > 0) {
                aimCheck(f, grid, rng, Integer.getInteger("aimcheck", 0));
            }
            int floorFails = 0;
            Map<String, Integer> floorFailRooms = new TreeMap<>();
            for (int i = 0; i < cs.size(); i++) {
                Click c = cs.get(i);
                if (runOld) {
                    EtherSearch os = new EtherSearch(grid);
                    long t0 = System.nanoTime();
                    List<EtherSearch.Hop> p = oldPlan(f, os, c.start, c.exact);
                    long t = System.nanoTime() - t0;
                    old.add(t, p == null ? 0 : replay(f, probe, c.start, c, p), p);
                }
                if (i < coldClicks) {
                    WarpGraph g = graph(f, bucket);
                    long t0 = System.nanoTime();
                    List<EtherSearch.Hop> p = planGame(g, grid, f, c, System.nanoTime() + 670_000_000L);
                    cold.add(System.nanoTime() - t0, p == null ? 0 : replay(f, probe, c.start, c, p), p);
                }
                if (i < lazyClicks) {
                    long t0 = System.nanoTime();
                    List<EtherSearch.Hop> p = planGame(lazyG, grid, f, c, System.nanoTime() + 670_000_000L);
                    lazy.add(System.nanoTime() - t0, p == null ? 0 : replay(f, probe, c.start, c, p), p);
                }
                long t0 = System.nanoTime();
                List<EtherSearch.Hop> pw = planGame(warmG, grid, f, c, System.nanoTime() + 670_000_000L);
                if (pw == null && !warmG.timedOut) {
                    pw = escape(warmG, grid, f, c, System.nanoTime() + 670_000_000L);
                }
                long tw = System.nanoTime() - t0;
                if (pw == null && !warmG.timedOut && sealedStart(f, grid, c)) {
                    sealedIn++;
                    continue;
                }
                int vw = pw == null ? 0 : replay(f, probe, c.start, c, pw);
                warm.add(tw, vw, pw);
                priceCheck(warmG, grid, f, c, pw);
                if (fi == Integer.getInteger("debugfloor", -1) && i == Integer.getInteger("debugclick", -1)) {
                    warmG.exactHeuristics = false;
                    List<EtherSearch.Hop> pg = planGame(warmG, grid, f, c, Long.MAX_VALUE);
                    warmG.exactHeuristics = true;
                    List<EtherSearch.Hop> po = oldPlan(f, new EtherSearch(grid), c.start, c.exact);
                    WarpGraph fresh = graph(f, bucket);
                    List<EtherSearch.Hop> pf = planGame(fresh, grid, f, c, Long.MAX_VALUE);
                    System.out.println("DEBUG warm " + (pw == null ? "null" : pw.size()) + ", geometric only "
                            + (pg == null ? "null" : pg.size()) + ", old " + (po == null ? "null" : po.size() + " v"
                            + replay(f, probe, c.start, c, po)) + ", fresh lazy graph " + (pf == null ? "null" : pf.size())
                            + "; start etherwarpable " + f.etherwarpable(c.start[0], c.start[1], c.start[2])
                            + ", goal block etherwarpable " + f.etherwarpable(c.exact[0], c.exact[1], c.exact[2]));
                    if (po != null) {
                        printPath(f, probe, "  old", po);
                    }
                }
                if (runOld && old.warps.get(old.warps.size() - 1) >= 0 && (pw == null || vw < 0)) {
                    oldOnly++;
                }
                if (pw == null || vw < 0) {
                    floorFails++;
                    floorFailRooms.merge(f.rooms.get(f.roomAt(c.start[0], c.start[2])).name() + ">"
                            + f.rooms.get(c.goalRoom).name(), 1, Integer::sum);
                }
                if ((pw == null || vw < 0) && failPrinted++ < Integer.getInteger("failprint", 5)) {
                    System.out.printf("WARM %s floor %d click %d %s: start %s room %d, goal %s room %d (cell %d)%n",
                            pw == null ? "FAILED" : "INVALID", fi, i, c.tile ? "tile" : "exact", Arrays.toString(c.start),
                            f.roomAt(c.start[0], c.start[2]), Arrays.toString(c.exact), c.goalRoom, c.tileCell);
                }
                if (Integer.getInteger("debug", -1) == i && pw != null) {
                    System.out.printf("click %d: start %s room %d -> %s room %d (%s)%n", i, Arrays.toString(c.start),
                            f.roomAt(c.start[0], c.start[2]), Arrays.toString(c.exact), c.goalRoom, c.tile ? "tile" : "exact");
                    for (int k = 0; k < pw.size(); k++) {
                        EtherSearch.Hop h = pw.get(k);
                        double[] lk = new double[3];
                        EtherSearch.look(h.yaw, h.pitch, lk);
                        double ey = h.y + EtherSearch.SNEAK_EYE;
                        probe.cast(h.x, ey, h.z, h.x + lk[0] * RANGE, ey + lk[1] * RANGE, h.z + lk[2] * RANGE);
                        double d = Math.sqrt(Math.pow(probe.hitX + 0.5 - h.x, 2) + Math.pow(probe.hitY + 1.05 - h.y, 2)
                                + Math.pow(probe.hitZ + 0.5 - h.z, 2));
                        System.out.printf(Locale.ROOT, "   hop %d from %.1f,%.2f,%.1f (room %d) -> %d,%d,%d (room %d) %.1f blocks%n", k,
                                h.x, h.y, h.z, f.roomAt((int) Math.floor(h.x), (int) Math.floor(h.z)), probe.hitX, probe.hitY,
                                probe.hitZ, f.roomAt(probe.hitX, probe.hitZ), d);
                    }
                }
                warmEdges += warmG.edgesScanned;
                if (Boolean.getBoolean("verbose")) {
                    System.out.printf(Locale.ROOT, "  click %d %s: %d warps, %.2f ms (start %.2f, aim set %.2f [%d], labels %.2f [%d]), %d expanded, %d edges, fields %b, searches %s ms%n", i,
                            c.tile ? "tile " : "exact", pw == null ? -1 : pw.size(), tw / 1e6, warmG.nanosStart / 1e6,
                            warmG.nanosAimSet / 1e6, warmG.goalSetSize, warmG.nanosLabels / 1e6, warmG.labelled,
                            warmG.expandedWarm, warmG.edgesScanned, warmG.usedFields, warmG.firmMs);
                }
                if (i < selfPerFloor && pw != null && vw >= 0) {
                    // The searches alone: of several equally short paths each heuristic may take another, and the exact-aim
                    // shortcut and the firm aims save a warp on one and not on the other.
                    warmG.shortcut = false;
                    List<EtherSearch.Hop> pe = planGame(warmG, grid, f, c, Long.MAX_VALUE);
                    warmG.exactHeuristics = false;
                    List<EtherSearch.Hop> pg = planGame(warmG, grid, f, c, Long.MAX_VALUE);
                    warmG.exactHeuristics = true;
                    warmG.shortcut = true;
                    selfChecked++;
                    if ((pe == null ? -1 : pe.size()) != (pg == null ? -1 : pg.size())) {
                        selfMismatch++;
                        System.out.println("SELF-CHECK MISMATCH floor " + fi + " click " + i + ": exact heuristics "
                                + (pe == null ? "none" : pe.size()) + ", geometric only " + (pg == null ? "none" : pg.size()));
                    }
                }
                if (i < refPerFloor) {
                    long r0 = System.nanoTime();
                    List<EtherSearch.Hop> pr = planGame(refG, grid, f, c, Long.MAX_VALUE);
                    long tr = System.nanoTime() - r0;
                    int vr = pr == null ? 0 : replay(f, probe, c.start, c, pr);
                    ref.add(tr, vr, pr);
                    newOnRef.add(tw, vw, pw);
                    if (runOld) {
                        int ow = old.warps.get(old.warps.size() - 1);
                        oldOnRef.warps.add(ow);
                        oldOnRef.n++;
                        if (ow >= 0 && pr != null && vr == 0) {
                            oldDiffHist[Math.max(0, Math.min(40, ow - pr.size() + 5))]++;
                        }
                    }
                    if (pw != null && pr != null && vw == 0 && vr == 0) {
                        int d = pw.size() - pr.size();
                        diffHist[Math.max(0, Math.min(10, d + 5))]++;
                        if (d > 0 && Integer.getInteger("debugworse", 0) > worse.size()) {
                            System.out.println("WORSE click " + i + (c.tile ? " tile" : " exact") + " start "
                                    + Arrays.toString(c.start) + " goal " + Arrays.toString(c.exact));
                            printPath(f, probe, "  new", pw);
                            printPath(f, probe, "  ref", pr);
                        }
                        if (d > 0 && worse.size() < 8) {
                            worse.add(String.format(Locale.ROOT, "floor %d click %d %s: new %d, ref %d", fi, i,
                                    c.tile ? "tile" : "exact", pw.size(), pr.size()));
                        }
                    } else if ((pw == null || vw != 0) && pr != null && vr == 0 && worse.size() < 8) {
                        worse.add(String.format(Locale.ROOT, "floor %d click %d: new FAILED (%s), ref %d", fi, i,
                                pw == null ? "no path" : vw < 0 ? "invalid" : "near", pr.size()));
                    }
                }
            }
            if (floorFails > 0) {
                System.out.printf(Locale.ROOT, "  floor %d: new planner failed %d of %d clicks (start>goal room: %s)%n", fi,
                        floorFails, cs.size(), floorFailRooms);
            }
            System.out.printf(Locale.ROOT, "  warm-up of the whole floor: %d nodes, %d expanded, %.0f ms; ref graph %d nodes%n",
                    warmG.nodeCount(), (warmG.expandedCold + warmG.expandedWarm), (System.nanoTime() - w0) / 1e6 - 0, refG.nodeCount());
            if (System.getProperty("probe") != null) {
                String[] pp = System.getProperty("probe").split(",");
                int px = Integer.parseInt(pp[0]);
                int py = Integer.parseInt(pp[1]);
                int pz = Integer.parseInt(pp[2]);
                for (String cfg : new String[]{"2,all,0.3", "5,doorline,1.0", "5,doorline,0.3", "4,doorline,1.0", "5,all,1.0", "3,none,1.0"}) {
                    String[] q = cfg.split(",");
                    WarpGraph pg = graphWith(f, Integer.parseInt(q[0]), q[1]);
                    pg.partialFrom = Double.parseDouble(q[2]);
                    while (pg.warm(grid, () -> grid, WORKERS, THREADS, px + 0.5, py + 1.0, pz + 0.5, 50_000_000L)) {
                        // all
                    }
                    System.out.println("  PROBE " + cfg + ": " + pg.nodeCount() + " nodes; landing under start "
                            + f.etherwarpable(px, py, pz) + " ok " + f.landingOk(px, py, pz));
                }
            }
            if (System.getProperty("early") != null) {
                earlyClicks(f, grid, probe, warmG, bucket, new Random(seed * 17 + fi), earlyStats);
            }
            if (Integer.getInteger("warming", 0) > 0) {
                warmingClicks(f, grid, probe, bucket, new Random(seed * 13 + fi), warming, warmingPaired);
            }
            if (Integer.getInteger("changes", 0) > 0) {
                changeRounds(f, grid, probe, warmG, cs, new Random(seed * 31 + fi), bucket, changeStats);
            }
        }
        System.out.println();
        System.out.println("RESULTS");
        if (warming[0].n > 0) {
            for (Stats s : warming) {
                s.print();
            }
            System.out.printf("    warming, after vs before: %d fewer warps, %d same, %d more (%+d warps in all), %d only after"
                    + " found, %d only before; fell back to room by room %d before, %d after%n", warmingPaired[4],
                    warmingPaired[5], warmingPaired[3], warmingPaired[9], warmingPaired[1], warmingPaired[2],
                    warmingPaired[7], warmingPaired[8]);
        }
        if (changeStats.game.n > 0) {
            changeStats.print();
        }
        for (EarlyStats e : earlyStats) {
            e.print();
        }
        if (runOld) {
            old.print();
        }
        cold.print();
        lazy.print();
        warm.print();
        System.out.printf(Locale.ROOT, "  warm-up per floor: %.0f ms for %d nodes (%d expanded); warm click scans %.0f edges%n",
                warmNanos / 1e6 / floors, warmNodes / floors, expandedNodes / floors, (double) warmEdges / Math.max(1, warm.n));
        System.out.println();
        if (runOld) {
            System.out.println("clicks the old planner found and the new one did not: " + oldOnly);
        }
        System.out.println("clicks the graph had no way for and the room's own landings did (a nook its buckets cut off): " + escapes);
        System.out.println("clicks left out, from a nook no chain of warps leaves under the landing rule: " + sealedIn);
        System.out.printf("SELF-CHECK: %d click(s) planned again on the same warm graph with only the geometric bound:"
                + " %d gave a different number of warps%n", selfChecked, selfMismatch);
        System.out.printf(Locale.ROOT, "ROOM ORDER PRICE beside the warm plan: %d same, %d lower, %d higher (%d by more than a warp),"
                + " %d not priced;"
                + " %.2f ms a trip with nothing kept%n", priceSame, priceLow, priceHigh, priceFar, priceNone,
                priceNanos / 1e6 / Math.max(1, priceSame + priceLow + priceHigh + priceNone));
        System.out.println("MINIMALITY on the first " + refPerFloor + " clicks of each floor");
        ref.print();
        newOnRef.print();
        StringBuilder sb = new StringBuilder("  new - ref warps:");
        for (int d = 0; d < diffHist.length; d++) {
            if (diffHist[d] > 0) {
                sb.append(String.format(Locale.ROOT, "  %+d: %d", d - 5, diffHist[d]));
            }
        }
        System.out.println(sb);
        if (runOld) {
            StringBuilder ob = new StringBuilder("  old - ref warps:");
            for (int d = 0; d < oldDiffHist.length; d++) {
                if (oldDiffHist[d] > 0) {
                    ob.append(String.format(Locale.ROOT, "  %+d: %d", d - 5, oldDiffHist[d]));
                }
            }
            System.out.println(ob);
        }
        for (String w : worse) {
            System.out.println("  " + w);
        }

        String check = System.getProperty("check");
        if (check != null) {
            // Keys are "full.x" or "small.x" (-Dsmallw), so one file holds both runs' floors.
            String prefix = System.getProperty("early") != null ? "early." : SMALL_W > 0 ? "small." : "full.";
            Map<String, Double> want = new HashMap<>();
            for (String line : Files.readAllLines(Path.of(check))) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || !line.startsWith(prefix)) {
                    continue;
                }
                String[] kv = line.substring(prefix.length()).split("=");
                want.put(kv[0].trim(), Double.parseDouble(kv[1].trim()));
            }
            List<String> fails = new ArrayList<>();
            double found = 100.0 * warm.ok / Math.max(1, warm.n);
            int compared = 0;
            int worseCount = 0;
            for (int d = 0; d < diffHist.length; d++) {
                compared += diffHist[d];
                if (d > 5) {
                    worseCount += diffHist[d];
                }
            }
            double worseShare = 100.0 * worseCount / Math.max(1, compared);
            int invalid = warm.invalid + cold.invalid + lazy.invalid + ref.invalid;
            if (oldOnly > 0) {
                fails.add(oldOnly + " click(s) the old planner found and the new one did not");
            }
            if (selfMismatch > 0) {
                fails.add("exact heuristics changed the warp count on " + selfMismatch + " click(s)");
            }
            if (invalid > 0) {
                fails.add("invalid paths: " + invalid);
            }
            if (want.containsKey("minFoundPercent") && found < want.get("minFoundPercent")) {
                fails.add(String.format(Locale.ROOT, "found %.2f%% < %.2f%%", found, want.get("minFoundPercent")));
            }
            if (want.containsKey("maxMeanWarps") && warm.meanWarps() > want.get("maxMeanWarps")) {
                fails.add(String.format(Locale.ROOT, "mean warps %.3f > %.3f", warm.meanWarps(), want.get("maxMeanWarps")));
            }
            if (want.containsKey("maxMeanWarpsOverOld") && runOld
                    && warm.meanWarps() > old.meanWarps() * want.get("maxMeanWarpsOverOld")) {
                fails.add(String.format(Locale.ROOT, "mean warps %.3f > old %.3f x %.2f", warm.meanWarps(),
                        old.meanWarps(), want.get("maxMeanWarpsOverOld")));
            }
            if (want.containsKey("maxWorseThanRefPercent") && worseShare > want.get("maxWorseThanRefPercent")) {
                fails.add(String.format(Locale.ROOT, "%.2f%% of clicks worse than ref > %.2f%%", worseShare,
                        want.get("maxWorseThanRefPercent")));
            }
            if (want.containsKey("maxMeanOverRef") && ref.n > 0
                    && newOnRef.meanWarps() > ref.meanWarps() * want.get("maxMeanOverRef")) {
                fails.add(String.format(Locale.ROOT, "mean warps %.3f > ref %.3f x %.3f", newOnRef.meanWarps(),
                        ref.meanWarps(), want.get("maxMeanOverRef")));
            }
            if (want.containsKey("maxWarmMedianMs") && warm.median() > want.get("maxWarmMedianMs")) {
                fails.add(String.format(Locale.ROOT, "warm median %.2f ms > %.2f ms", warm.median(),
                        want.get("maxWarmMedianMs")));
            }
            if (want.containsKey("maxWarmP99Ms") && warm.p99() > want.get("maxWarmP99Ms")) {
                fails.add(String.format(Locale.ROOT, "warm p99 %.2f ms > %.2f ms", warm.p99(), want.get("maxWarmP99Ms")));
            }
            // -Dearly: clicks during the floor's first warm-up (FloorGraphs' quick graph).
            int earlyN = 0;
            int earlyFellBack = 0;
            int earlyInvalid = 0;
            int earlyFailed = 0;
            double earlyWarps = 0;
            double earlyTruth = 0;
            for (EarlyStats e : earlyStats) {
                earlyN += e.game.n;
                earlyFellBack += e.fellBack;
                earlyInvalid += e.game.invalid;
                earlyFailed += e.game.failed;
                for (int k = 0; k < e.game.warps.size(); k++) {
                    int a = e.game.warps.get(k);
                    int b = e.truth.warps.get(k);
                    if (a >= 0 && b >= 0) {
                        earlyWarps += a;
                        earlyTruth += b;
                    }
                }
            }
            if (earlyN > 0) {
                System.out.printf(Locale.ROOT, "  first warm-up, all t: %d clicks, %d fell back, %d failed, %d invalid,"
                        + " warps %.3f x the warm graph's%n", earlyN, earlyFellBack, earlyFailed, earlyInvalid,
                        earlyWarps / Math.max(1, earlyTruth));
                if (earlyInvalid > 0) {
                    fails.add("first warm-up: invalid paths: " + earlyInvalid);
                }
                if (want.containsKey("maxFellBackPercent") && 100.0 * earlyFellBack / earlyN > want.get("maxFellBackPercent")) {
                    fails.add(String.format(Locale.ROOT, "first warm-up: %d of %d clicks fell back to room by room",
                            earlyFellBack, earlyN));
                }
                if (want.containsKey("maxFailedPercent") && 100.0 * earlyFailed / earlyN > want.get("maxFailedPercent")) {
                    fails.add(String.format(Locale.ROOT, "first warm-up: %d of %d clicks found nothing", earlyFailed, earlyN));
                }
                if (want.containsKey("maxWarpsOverWarm") && earlyWarps > earlyTruth * want.get("maxWarpsOverWarm")) {
                    fails.add(String.format(Locale.ROOT, "first warm-up: warps %.3f x the warm graph's > %.3f",
                            earlyWarps / Math.max(1, earlyTruth), want.get("maxWarpsOverWarm")));
                }
            }
            if (fails.isEmpty()) {
                System.out.println("REGRESSION CHECK PASSED (" + prefix + "* in " + check + ")");
            } else {
                System.out.println("REGRESSION CHECK FAILED (" + prefix + "* in " + check + "): " + String.join("; ", fails));
                System.exit(1);
            }
        }
    }
}
