package com.killer560.hub.autopuzzles;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

/**
 * Picks Auto Teleport Maze's next pad from what this visit has learned (each teleport shows which pad goes where). No
 * Minecraft in it, so it can be checked offline ({@code tools/mazecheck/RouteCheck.java}).
 * <p>In order: the exit pad when the solver has narrowed it to one in this chamber; else a way there over taken links;
 * else the solver's best or an unvisited pad here (diagonal first, then farthest); else a way over known links to the
 * nearest chamber with an unvisited pad. The start and end pads are never a step in a known way.
 */
public final class MazeRoute {

    private MazeRoute() {
    }

    /** The pad to walk to and why, for the log. */
    public record Choice(int pad, String reason) {
    }

    /**
     * @param current    the pad he stands on (index into {@code xz}), or -1
     * @param xz         every pad's {x, z}
     * @param cellOf     each pad's chamber, -1 for the start and end pads
     * @param links      pad stepped on -> pad landed on, learned
     * @param visited    pads already stepped on or landed on
     * @param candidates the solver's unvisited exit candidates
     * @param best       the solver's best pad, or -1
     * @return the next pad, or null when there is none (he is not in a chamber, or nothing is left)
     */
    public static Choice choose(int current, int[][] xz, int[] cellOf, Map<Integer, Integer> links,
                                Set<Integer> visited, Set<Integer> candidates, int best) {
        if (current < 0 || cellOf[current] < 0) {
            return null;
        }
        int cell = cellOf[current];
        if (candidates.size() == 1) {
            int exit = candidates.iterator().next();
            if (cellOf[exit] == cell && exit != current) {
                return new Choice(exit, "the exit pad");
            }
            if (cellOf[exit] >= 0) {
                int first = firstStep(current, xz, cellOf, links, c -> c == cellOf[exit]);
                if (first >= 0) {
                    return new Choice(first, "a known way to the exit's chamber");
                }
            }
        }
        if (best >= 0 && cellOf[best] == cell && best != current && !visited.contains(best)) {
            return new Choice(best, "the solver's best pad");
        }
        int far = -1;
        double farDist = -1;
        for (int p = 0; p < xz.length; p++) {
            if (cellOf[p] != cell || p == current || visited.contains(p)) {
                continue;
            }
            if (xz[p][0] != xz[current][0] && xz[p][1] != xz[current][1]) {
                return new Choice(p, "the unvisited diagonal");
            }
            double d = Math.hypot(xz[p][0] - xz[current][0], xz[p][1] - xz[current][1]);
            if (d > farDist) {
                farDist = d;
                far = p;
            }
        }
        if (far >= 0) {
            return new Choice(far, "an unvisited pad");
        }
        int first = firstStep(current, xz, cellOf, links, c -> {
            for (int p = 0; p < xz.length; p++) {
                if (cellOf[p] == c && !visited.contains(p)) {
                    return true;
                }
            }
            return false;
        });
        return first < 0 ? null : new Choice(first, "a known way to a chamber with an unvisited pad");
    }

    /**
     * Breadth first over chambers along learned links from where he stands, to the nearest chamber {@code goal} accepts.
     * The pad he stands (or will land) on is not a step: it is inert until he steps off it, and it only leads back.
     *
     * @return the pad to step on first, or -1 when no known way exists
     */
    static int firstStep(int current, int[][] xz, int[] cellOf, Map<Integer, Integer> links,
                         java.util.function.IntPredicate goal) {
        int chambers = 0;
        for (int c : cellOf) {
            chambers = Math.max(chambers, c + 1);
        }
        int[] firstPad = new int[chambers];
        int[] landedOn = new int[chambers];
        Arrays.fill(firstPad, -2);
        int start = cellOf[current];
        firstPad[start] = -1;
        landedOn[start] = current;
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        queue.add(start);
        while (!queue.isEmpty()) {
            int c = queue.poll();
            for (int p = 0; p < xz.length; p++) {
                if (cellOf[p] != c || p == landedOn[c]) {
                    continue;
                }
                Integer to = links.get(p);
                if (to == null || to < 0 || to >= cellOf.length || cellOf[to] < 0) {
                    continue; // not learned, or the start/end pad
                }
                int next = cellOf[to];
                if (firstPad[next] != -2) {
                    continue;
                }
                firstPad[next] = c == start ? p : firstPad[c];
                landedOn[next] = to;
                if (goal.test(next)) {
                    return firstPad[next];
                }
                queue.add(next);
            }
        }
        return -1;
    }
}
