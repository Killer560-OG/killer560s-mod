package com.killer560.hub.terminals;

import java.util.Random;

/** How F7's terminals are dealt, shared by Termism and the boss sim so both hand out the boards Hypixel does. */
public final class TerminalDeals {

    /** The letters "What starts with" opens on. */
    public static final String[] LETTERS = {"S", "B", "C", "P", "A", "D", "E", "F", "M", "R", "T", "W", "O", "G", "L"};
    /** Items of each of the five colors on a "Select all" board (28 slots); the target color's family gets one of them. */
    public static final int[] SELECT_COUNTS = {6, 6, 6, 5, 5};

    private static final int[] LIME_WEIGHTS = {8, 24, 36, 44, 40, 16, 5, 4, 3, 1};
    private static final int[] MATCH_WEIGHTS = {1, 5, 14, 21, 32, 43, 27, 20, 16, 3, 4};

    private TerminalDeals() {
    }

    /** Green panes on a fresh "Correct all the panes!" board (0-9 of 15). */
    public static int limePanes(Random random) {
        return weighted(random, 0, LIME_WEIGHTS);
    }

    /** Items that start with the letter on a fresh "What starts with" board (2-12 of 21). */
    public static int startsWithMatches(Random random) {
        return weighted(random, 2, MATCH_WEIGHTS);
    }

    private static int weighted(Random random, int first, int[] weights) {
        int sum = 0;
        for (int w : weights) {
            sum += w;
        }
        int r = random.nextInt(sum);
        for (int i = 0; i < weights.length; i++) {
            r -= weights[i];
            if (r < 0) {
                return first + i;
            }
        }
        return first + weights.length - 1;
    }
}
