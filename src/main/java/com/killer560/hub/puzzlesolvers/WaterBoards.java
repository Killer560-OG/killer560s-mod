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

    /** One of the four blocks that say which board layout is active; tested in the solver's scan order. Published so the sim's practice copy reads the same markers. */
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

    public record IdentifierMarker(int x, int y, int z, net.minecraft.world.level.block.Block block,
                                   int identifier) {
    }

    public static final List<IdentifierMarker> IDENTIFIER_MARKERS = List.of(
            new IdentifierMarker(14, 77, 27, Blocks.TERRACOTTA, 0),
            new IdentifierMarker(16, 78, 27, Blocks.EMERALD_BLOCK, 1),
            new IdentifierMarker(14, 78, 27, Blocks.DIAMOND_BLOCK, 2),
            new IdentifierMarker(14, 78, 27, Blocks.QUARTZ_BLOCK, 3));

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

    /**
     * One board's bundled lever timings, published so the sim's practice copy runs on the same numbers (including {@code optimizedPath}).
     *
     * @param extendedSlots indices into {@link WoolColor#values()} of the colors pushed out, as the file's own key, e.g. {@code "012"}
     * @return the times per {@link LeverBlock#solutionKey()}, or null when that board is not in the file
     */
    public static Map<String, List<Double>> bundledSolution(boolean optimizedPath, int identifier,
                                                            String extendedSlots) {
        return SOLUTIONS
                .getOrDefault(String.valueOf(optimizedPath), Map.of())
                .getOrDefault(String.valueOf(identifier), Map.of())
                .get(extendedSlots);
    }

    /**
     * The fastest bundled timings whose every timed click may be {@code tolerance} ticks early or late; null at the widest
     * tolerance and for a board whose layout they were not worked out for. A step no faster than the next wider one is not
     * in the file.
     */
    public static Map<String, List<Double>> fastSolution(int tolerance, int identifier, String extendedSlots) {
        Map<String, List<Double>> times = null;
        for (int t = tolerance; times == null && SOLUTIONS.containsKey("t" + t); t++) {
            times = SOLUTIONS.get("t" + t).getOrDefault(String.valueOf(identifier), Map.of()).get(extendedSlots);
        }
        return times;
    }

    /** What is shown on a board whose water cannot be read: the fastest set for the tolerance, else the one of the switch. */
    static Map<String, List<Double>> solution(boolean optimizedPath, int tolerance, int identifier, String extendedSlots) {
        Map<String, List<Double>> fast = fastSolution(tolerance, identifier, extendedSlots);
        return fast != null ? fast : bundledSolution(optimizedPath, identifier, extendedSlots);
    }

    /** A set keyed by the lever enum rather than the file's strings; null for none. */
    static Map<LeverBlock, List<Double>> byLever(Map<String, List<Double>> raw) {
        if (raw == null) return null;
        Map<LeverBlock, List<Double>> out = new EnumMap<>(LeverBlock.class);
        for (Map.Entry<String, List<Double>> entry : raw.entrySet()) {
            LeverBlock lever = fromKey(entry.getKey());
            if (lever != null) {
                out.put(lever, entry.getValue());
            }
        }
        return out;
    }

    /** The solver's own click ORDER for one board: every remaining click, soonest first (the solver's own sort). */
    public static List<Map.Entry<LeverBlock, Double>> bundledClickOrder(boolean optimizedPath, int tolerance, int identifier,
                                                                       String extendedSlots) {
        Map<LeverBlock, List<Double>> byLever = byLever(solution(optimizedPath, tolerance, identifier, extendedSlots));
        if (byLever == null) return null;
        List<Map.Entry<LeverBlock, Double>> flat = new ArrayList<>();
        for (Map.Entry<LeverBlock, List<Double>> entry : byLever.entrySet()) {
            for (double time : entry.getValue()) {
                flat.add(Map.entry(entry.getKey(), time));
            }
        }
        flat.sort(CLICK_ORDER);
        return flat;
    }

    private WaterBoards() {
    }
}
