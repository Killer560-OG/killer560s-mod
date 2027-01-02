package com.killer560.hub.livemap.autoclear;

import com.killer560.hub.util.DigAim;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The ways out of a part of a room warps lead into and none out of (Gravel's upper chamber: open to the room by a shaft, so no
 * closed pocket, yet every landing in it only sees the others): a warp through blocks taken out of its line, or a cell a few
 * steps away with a warp out of its own. Planner thread, only once every warp chain has been searched and none leads out.
 */
public final class DigOut {

    static final int MAX_WALLS = CrackedWall.MAX_WALLS;
    private static final int MAX_STANDS = 64;
    private static final int MAX_WALK_CELLS = 160;
    private static final int MAX_WALKS = 6;
    private static final int MAX_DROP = 6;
    /** Degrees between two looks: under half a block apart where a dig still reaches. */
    private static final float STEP = 6f;
    private static final double NEAR = 5.0;
    /** How far to the side of a landing, and how far over it, {@link #into} looks for a stand. */
    private static final int ABOVE = 6;
    private static final int DEPTH = 16;

    /** A warp from {@code stand} (the block under him) through {@code walls}, in order, onto {@code land}. */
    public record Way(Vec3 from, BlockPos stand, List<BlockPos> walls, BlockPos land, float yaw, float pitch) {
    }

    /** What is left where nothing can be dug: Superboom ways, and the feet cells to walk to, the nearest first. */
    public record Shut(List<Way> booms, List<BlockPos> walks) {
    }

    private DigOut() {
    }

    /**
     * For each landing outside {@code inside} (packed blocks) that opens with up to {@link #MAX_WALLS} blocks {@code opens}
     * accepts gone: the way with the fewest of them, from the stand nearest to {@code start}. Fewest blocks first.
     */
    static List<Way> ways(EtherSearch.Grid grid, EtherSearch.Hop start, Set<Long> inside, Predicate<BlockPos> opens,
                          EtherSearch.CellTest landOk, double range, long deadline) {
        List<Way> out = new ArrayList<>();
        Map<Long, Integer> fewest = new HashMap<>();
        Map<BlockPos, Boolean> may = new HashMap<>();
        double[] v = new double[3];
        for (EtherSearch.Hop s : stands(start, inside)) {
            Vec3 feet = new Vec3(s.x, s.y, s.z);
            BlockPos under = new BlockPos(s.bx, s.by, s.bz);
            double ey = s.y + EtherSearch.SNEAK_EYE;
            EtherSearch real = new EtherSearch(grid);
            Map<Set<Long>, EtherSearch> without = new HashMap<>();
            for (float pitch = -84f; pitch <= 84f; pitch += STEP) {
                if (System.nanoTime() > deadline) {
                    return sorted(out);
                }
                float turn = STEP / (float) Math.cos(Math.toRadians(pitch));
                for (float y = 0f; y < 360f; y += turn) {
                    float yaw = EtherSearch.wrapDegrees(y);
                    EtherSearch.look(yaw, pitch, v);
                    if (real.cast(s.x, ey, s.z, s.x + v[0] * NEAR, ey + v[1] * NEAR, s.z + v[2] * NEAR) == EtherSearch.MISS) {
                        continue;
                    }
                    EtherSearch es = real;
                    List<BlockPos> walls = new ArrayList<>(MAX_WALLS);
                    while (walls.size() < MAX_WALLS) {
                        BlockPos hit = new BlockPos(es.hitX, es.hitY, es.hitZ);
                        if (hit.equals(under) || !may.computeIfAbsent(hit, opens::test)
                                || !DigAim.strikes(feet, EtherSearch.SNEAK_EYE, yaw, pitch, hit)) {
                            break;
                        }
                        walls.add(hit);
                        Set<Long> gone = new java.util.HashSet<>();
                        walls.forEach(w -> gone.add(EtherSearch.pack(w.getX(), w.getY(), w.getZ())));
                        es = without.computeIfAbsent(gone, g -> new EtherSearch(AirOverride.wrap(grid, g)));
                        int r = es.cast(s.x, ey, s.z, s.x + v[0] * range, ey + v[1] * range, s.z + v[2] * range);
                        int lx = es.hitX;
                        int ly = es.hitY;
                        int lz = es.hitZ;
                        long key = EtherSearch.pack(lx, ly, lz);
                        if (r == EtherSearch.MISS) {
                            break;
                        }
                        if (r == EtherSearch.LANDS && !inside.contains(key) && landOk.test(lx, ly, lz)) {
                            if (fewest.getOrDefault(key, 99) > walls.size()
                                    && es.holds(s.x, ey, s.z, yaw, pitch, lx, ly, lz, range)) {
                                fewest.put(key, walls.size());
                                out.add(new Way(feet, under, List.copyOf(walls), new BlockPos(lx, ly, lz), yaw, pitch));
                            }
                            break;
                        }
                        es.hitX = lx;   // holds() above moved it
                        es.hitY = ly;
                        es.hitZ = lz;
                    }
                }
            }
        }
        return sorted(out);
    }

    /**
     * The way onto {@code land}, a block no warp reaches: a stand above it from which the aim at its top crosses only blocks
     * {@code opens} accepts, each within a dig of that stand. Fewest blocks first, then the stand nearest {@code from}.
     */
    static List<Way> into(EtherSearch.Grid grid, BlockPos land, Vec3 from, Predicate<BlockPos> opens, double range,
                          long deadline) {
        List<Way> out = new ArrayList<>();
        EtherSearch real = new EtherSearch(grid);
        double[] v = new double[3];
        for (BlockPos under : BlockPos.betweenClosed(land.offset(-ABOVE, 1, -ABOVE), land.offset(ABOVE, DEPTH, ABOVE))) {
            if (System.nanoTime() > deadline) {
                break;
            }
            if (!real.etherwarpable(under.getX(), under.getY(), under.getZ())) {
                continue;
            }
            Vec3 feet = new Vec3(under.getX() + 0.5, under.getY() + EtherwarpPathfinder.STAND_OFFSET, under.getZ() + 0.5);
            double ey = feet.y + EtherSearch.SNEAK_EYE;
            double dx = land.getX() + 0.5 - feet.x;
            double dy = land.getY() + 0.99 - ey;
            double dz = land.getZ() + 0.5 - feet.z;
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
            EtherSearch.look(yaw, pitch, v);
            EtherSearch es = real;
            List<BlockPos> walls = new ArrayList<>(MAX_WALLS);
            Set<Long> gone = new java.util.HashSet<>();
            while (true) {
                int r = es.cast(feet.x, ey, feet.z, feet.x + v[0] * range, ey + v[1] * range, feet.z + v[2] * range);
                if (r == EtherSearch.MISS) {
                    break;
                }
                BlockPos hit = new BlockPos(es.hitX, es.hitY, es.hitZ);
                if (hit.equals(land)) {
                    if (r == EtherSearch.LANDS && !walls.isEmpty()
                            && es.holds(feet.x, ey, feet.z, yaw, pitch, land.getX(), land.getY(), land.getZ(), range)) {
                        out.add(new Way(feet, under.immutable(), List.copyOf(walls), land, yaw, pitch));
                    }
                    break;
                }
                if (walls.size() == MAX_WALLS || hit.equals(under) || !opens.test(hit)
                        || !DigAim.strikes(feet, EtherSearch.SNEAK_EYE, yaw, pitch, hit)) {
                    break;
                }
                walls.add(hit);
                gone.add(EtherSearch.pack(hit.getX(), hit.getY(), hit.getZ()));
                es = new EtherSearch(AirOverride.wrap(grid, new java.util.HashSet<>(gone)));
            }
        }
        out.sort(Comparator.<Way>comparingInt(w -> w.walls().size()).thenComparingDouble(w -> w.from().distanceToSqr(from)));
        return out;
    }

    /** Stable, so among equals the nearer stand stays first. */
    private static List<Way> sorted(List<Way> ways) {
        ways.sort(Comparator.comparingInt(w -> w.walls().size()));
        return ways;
    }

    private static List<EtherSearch.Hop> stands(EtherSearch.Hop start, Set<Long> inside) {
        List<EtherSearch.Hop> out = new ArrayList<>();
        for (long p : inside) {
            int x = WarpGraph.unpackX(p);
            int y = WarpGraph.unpackY(p);
            int z = WarpGraph.unpackZ(p);
            if (x != start.bx || y != start.by || z != start.bz) {
                out.add(new EtherSearch.Hop(x + 0.5, y + EtherwarpPathfinder.STAND_OFFSET, z + 0.5, x, y, z, 0f, 0f));
            }
        }
        out.sort(Comparator.comparingDouble(h -> (h.x - start.x) * (h.x - start.x) + (h.y - start.y) * (h.y - start.y)
                + (h.z - start.z) * (h.z - start.z)));
        out.add(0, start);
        return out.subList(0, Math.min(out.size(), MAX_STANDS));
    }

    /**
     * Feet cells on foot from {@code start}, drops included, from which warps lead on, nearest first. {@code shutFrom}: null when
     * they do from there, else the landings they reach, which join {@code inside}.
     */
    static List<BlockPos> walks(Level level, EtherSearch.Grid grid, EtherSearch.Hop start, Set<Long> inside,
                                EtherSearch.CellTest landOk, double range, java.util.function.Function<BlockPos, Set<Long>> shutFrom,
                                long deadline) {
        EtherSearch es = new EtherSearch(grid);
        List<BlockPos> out = new ArrayList<>();
        Set<BlockPos> seen = new java.util.HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        BlockPos first = BlockPos.containing(start.x, start.y, start.z);
        seen.add(first);
        queue.add(first);
        double[] v = new double[3];
        while (!queue.isEmpty() && out.size() < MAX_WALKS && System.nanoTime() < deadline) {
            BlockPos c = queue.poll();
            if (!c.equals(first) && !inside.contains(EtherSearch.pack(c.getX(), c.getY() - 1, c.getZ()))
                    && leadsOut(es, c, inside, landOk, range, v)) {
                Set<Long> shut = shutFrom.apply(c.below());
                if (shut == null) {
                    out.add(c);
                } else {
                    inside.addAll(shut);
                }
            }
            for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                BlockPos n = c.relative(d);
                if (!fits(level, n)) {
                    n = n.above();
                    if (!fits(level, n) || !CrackedWall.open(level, c.above(2))) {
                        continue;
                    }
                }
                for (int fall = 0; fall < MAX_DROP && CrackedWall.open(level, n.below()); fall++) {
                    n = n.below();
                }
                if (!CrackedWall.open(level, n.below()) && seen.size() < MAX_WALK_CELLS && seen.add(n)) {
                    queue.add(n);
                }
            }
        }
        return out;
    }

    private static boolean fits(Level level, BlockPos feet) {
        return CrackedWall.open(level, feet) && CrackedWall.open(level, feet.above());
    }

    private static boolean leadsOut(EtherSearch es, BlockPos feet, Set<Long> inside, EtherSearch.CellTest landOk, double range,
                                    double[] v) {
        double x = feet.getX() + 0.5;
        double y = feet.getY() + EtherSearch.SNEAK_EYE;
        double z = feet.getZ() + 0.5;
        for (float pitch = -84f; pitch <= 84f; pitch += STEP) {
            float turn = STEP / (float) Math.cos(Math.toRadians(pitch));
            for (float yaw = 0f; yaw < 360f; yaw += turn) {
                EtherSearch.look(yaw, pitch, v);
                if (es.cast(x, y, z, x + v[0] * range, y + v[1] * range, z + v[2] * range) == EtherSearch.LANDS
                        && !inside.contains(EtherSearch.pack(es.hitX, es.hitY, es.hitZ)) && landOk.test(es.hitX, es.hitY, es.hitZ)) {
                    return true;
                }
            }
        }
        return false;
    }
}
