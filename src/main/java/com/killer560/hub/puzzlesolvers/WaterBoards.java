package com.killer560.hub.puzzlesolvers;

import com.google.gson.reflect.TypeToken;
import net.minecraft.world.level.block.Blocks;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** The Water Board as Hypixel builds it: wool colors, levers, board markers and the bundled lever timings (water-solutions.json). The solver and the sim read the same data. */
public final class WaterBoards {

    /** The five wool colors, in the order their indices are written into the solution key. {@code z} is the room-relative z of the color's column. */
    public enum WoolColor {
        PURPLE(19, 24), ORANGE(18, 20), BLUE(17, 15), GREEN(16, 10), RED(15, 6);

        final int z;
        /** Room-relative x of the color's outlet on the board's bottom row (y 58, z 26): water there moves its wool. */
        public final int outletX;

        WoolColor(int z, int outletX) {
            this.z = z;
            this.outletX = outletX;
        }

        /** Room-relative z of this color's column, for the sim's practice copy of the board. */
        public int relZ() { return z; }
    }

    public enum LeverBlock {
        COAL(20, 61, 10, "coal_block"),
        GOLD(20, 61, 15, "gold_block"),
        QUARTZ(20, 61, 20, "quartz_block"),
        DIAMOND(10, 61, 20, "diamond_block"),
        EMERALD(10, 61, 15, "emerald_block"),
        CLAY(10, 61, 10, "hardened_clay"),
        WATER(15, 60, 5, "water");

        final int x;
        final int y;
        final int z;
        /** The key this lever is stored under in {@code water-solutions.json} - the file's own spelling. */
        final String solutionKey;
        int clicked = 0;

        LeverBlock(int x, int y, int z, String solutionKey) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.solutionKey = solutionKey;
        }

        /** Room-relative position, for the sim's practice copy of the board. */
        public int relX() { return x; }

        public int relY() { return y; }

        public int relZ() { return z; }

        public String solutionKey() { return solutionKey; }
    }

    /** Which lever an ore block on the board belongs to. The lapis slot is in no lever's list. */
    public static LeverBlock leverForOre(net.minecraft.world.level.block.state.BlockState state) {
        if (state.is(Blocks.COAL_BLOCK)) return LeverBlock.COAL;
        if (state.is(Blocks.GOLD_BLOCK)) return LeverBlock.GOLD;
        if (state.is(Blocks.QUARTZ_BLOCK)) return LeverBlock.QUARTZ;
        if (state.is(Blocks.DIAMOND_BLOCK)) return LeverBlock.DIAMOND;
        if (state.is(Blocks.EMERALD_BLOCK)) return LeverBlock.EMERALD;
        if (state.is(Blocks.TERRACOTTA)) {
            return LeverBlock.CLAY;   // "hardened_clay" in the solution file's own spelling
        }
        return null;
    }

    /** One of the four blocks that say which board layout is active; tested in the solver's scan order. Published so the sim's practice copy reads the same markers. */
    public record IdentifierMarker(int x, int y, int z, net.minecraft.world.level.block.Block block,
                                   int identifier) {
    }

    public static final List<IdentifierMarker> IDENTIFIER_MARKERS = List.of(
            new IdentifierMarker(14, 77, 27, Blocks.TERRACOTTA, 0),
            new IdentifierMarker(16, 78, 27, Blocks.EMERALD_BLOCK, 1),
            new IdentifierMarker(14, 78, 27, Blocks.DIAMOND_BLOCK, 2),
            new IdentifierMarker(14, 78, 27, Blocks.QUARTZ_BLOCK, 3));

    /** The levers whose gates stand open on each board as Hypixel builds it, a bit per {@link LeverBlock}: the lever times count from there. */
    private static final int[] START_GATES = {28, 57, 8, 5};

    private static final Type SOLUTIONS_TYPE =
            new TypeToken<Map<String, Map<String, Map<String, Map<String, List<Double>>>>>>() {
            }.getType();
    private static final Map<String, Map<String, Map<String, Map<String, List<Double>>>>> SOLUTIONS = loadSolutions();

    /** Zero-time clicks first in lever order, then the timed ones by time; the same order as the solver's compareClick. */
    static final Comparator<Map.Entry<LeverBlock, Double>> CLICK_ORDER = Comparator
            .comparing((Map.Entry<LeverBlock, Double> e) -> e.getValue() != 0.0)
            .thenComparingInt(e -> e.getValue() == 0.0 ? e.getKey().ordinal() : Integer.MAX_VALUE)
            .thenComparingDouble(e -> e.getValue() != 0.0 ? e.getValue() : 0.0);

    private static Map<String, Map<String, Map<String, Map<String, List<Double>>>>> loadSolutions() {
        return SolverData.load("water-solutions.json", SOLUTIONS_TYPE, Map.of(), "killer560smod-puzzles", "[WaterSolver]",
                "solutions resource missing - no board will ever get timings", "solutions");
    }

    static LeverBlock fromKey(String key) {
        for (LeverBlock lever : LeverBlock.values()) {
            if (lever.solutionKey.equals(key)) return lever;
        }
        return null;
    }

    /** The solutions for Auto Water Board: made for its warps where the file has one, else those of its {@link #AUTO_TOLERANCE}. */
    public static final int AUTO = -1;
    /**
     * The ticks Auto Water Board's clicks may be off without it, and in new clicks. On Hypixel they come up to 6 ticks beside their time
     * (the ping and the server's own late ticks). Tighter sets are up to 6 ticks faster and lose one board in 11 to 500, which costs 300 ticks or more; this one, 1 in 1000.
     */
    public static final int AUTO_TOLERANCE = 5;

    /**
     * The fastest lever times that finish a board as Hypixel builds it with every timed click up to {@code tolerance} ticks early or late: seconds
     * from the water lever, 0.0 for a click before it. A tolerance no faster than the next wider one is not in the file.
     *
     * @param tolerance the ticks, or {@link #AUTO}
     * @param slots indices into {@link WoolColor#values()} of the colors pushed out, as the file's own key, e.g. {@code "012"}
     * @return null when the board is not in the file
     */
    public static Map<LeverBlock, List<Double>> solution(int tolerance, int identifier, String slots) {
        for (int t = tolerance; t <= WaterReplanner.WIDEST; t = t == AUTO ? AUTO_TOLERANCE : t + 1) {
            Map<String, List<Double>> times = SOLUTIONS.getOrDefault(t == AUTO ? "auto" : "t" + t, Map.of()).getOrDefault(String.valueOf(identifier), Map.of()).get(slots);
            if (times == null) continue;
            Map<LeverBlock, List<Double>> out = new EnumMap<>(LeverBlock.class);
            times.forEach((key, list) -> out.put(fromKey(key), new ArrayList<>(list)));
            return out;
        }
        return null;
    }

    /** The same for a board on which the levers of {@code gates} (a bit each) stand open now: only those that do not stand as wanted are clicked before the water. */
    static Map<LeverBlock, List<Double>> solution(int tolerance, int identifier, String slots, int gates) {
        Map<LeverBlock, List<Double>> times = solution(tolerance, identifier, slots);
        if (times == null) return null;
        for (LeverBlock lever : LeverBlock.values()) {
            if (lever == LeverBlock.WATER || ((gates ^ START_GATES[identifier]) & 1 << lever.ordinal()) == 0) continue;
            List<Double> list = times.computeIfAbsent(lever, k -> new ArrayList<>());
            if (!list.remove((Double) 0.0)) list.add(0, 0.0);
            if (list.isEmpty()) times.remove(lever);
        }
        return times;
    }

    /** The clicks of {@link #solution}, soonest first, in the solver's own order. */
    public static List<Map.Entry<LeverBlock, Double>> clickOrder(int tolerance, int identifier, String slots) {
        List<Map.Entry<LeverBlock, Double>> flat = new ArrayList<>();
        solution(tolerance, identifier, slots).forEach((lever, times) -> times.forEach(t -> flat.add(Map.entry(lever, t))));
        flat.sort(CLICK_ORDER);
        return flat;
    }

    private WaterBoards() {
    }
}
