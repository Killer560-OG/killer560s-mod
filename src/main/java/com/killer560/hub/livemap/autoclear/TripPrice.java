package com.killer560.hub.livemap.autoclear;

import java.util.Locale;

/**
 * What an etherwarp trip takes from its start to its landing, in ticks: the one price behind every choice between a trip
 * and something else (Auto Clear's hop, walk, bat and room plan, the room order and the puzzle waits of Auto Secret and
 * the Autopilot). The figures are fitted to recorded runs, so the first trip of a run is priced right; what a run's own
 * trips take beyond them (ping, lag) moves every price inside a room by the same few ticks at most.
 */
public final class TripPrice {

    /** A trip inside a room: its start and landing, a warp a tick, and what a searched route leaves later than one look. */
    private static final double START = 2.1;
    private static final double PER_WARP = 1.05;
    private static final double SEARCH = 0.9;
    /** A trip into another room: refused warps, doors and chunks still loading make both parts longer. */
    public static final double AWAY_START = 4;
    public static final double AWAY_PER_WARP = 1.6;
    /** At least this many warps for each room a route crosses: walls send it round by the doors. */
    private static final double WARPS_PER_ROOM = 2;

    /** This run's last clean trips, each as its ticks past the recorded figures. One counts at most CLIP in SAMPLES + PRIOR. */
    private static final int SAMPLES = 9;
    private static final int PRIOR = 4;
    private static final double CLIP = 3;
    private static final double[] past = new double[SAMPLES];
    private static int seen;
    private static volatile double shift;
    private static volatile int testTicks;

    private TripPrice() {
    }

    /** By the warps the route really has; {@code direct}: one look from where he stands, nothing searched. */
    public static int route(int warps, boolean direct) {
        return whole(recorded(warps, direct));
    }

    /**
     * Before its route is known: {@code warps} is 1 when a look from where he stands lands on the block, else the fewest
     * the distance needs - walls and corners take more, and the farther the more.
     */
    public static int guess(int warps, double blocks) {
        return warps <= 1 ? route(1, true) : whole(recorded(warps + 0.2 + 0.027 * Math.min(60, blocks), false));
    }

    /** Into another room: {@code warps} as searched or guessed ({@link #awayWarps}), {@code rooms} crossed when guessed. */
    public static double away(double warps, int rooms) {
        return AWAY_START + chain(Math.max(Math.max(1, warps), WARPS_PER_ROOM * rooms), AWAY_PER_WARP);
    }

    /** The warps a route into another room takes for {@code blocks} straight. */
    public static double awayWarps(double blocks) {
        return 1.1 + 0.066 * blocks;
    }

    private static double recorded(double warps, boolean direct) {
        return START + (direct ? 0 : SEARCH) + chain(warps, PER_WARP);
    }

    /** {@link WarpPace#ticks} for a mean warp count between two whole ones. */
    private static double chain(double warps, double perWarp) {
        int low = (int) warps;
        double ticks = WarpPace.ticks(low, perWarp);
        return low == warps ? ticks : ticks + (warps - low) * (WarpPace.ticks(low + 1, perWarp) - ticks);
    }

    private static int whole(double ticks) {
        return testTicks > 0 ? testTicks : Math.max(1, (int) Math.round(ticks + shift));
    }

    /** A trip of this run inside a room that flew one route with nothing in its way took {@code ticks}. */
    public static void learn(int warps, boolean direct, int ticks) {
        past[seen++ % SAMPLES] = Math.max(-CLIP, Math.min(CLIP, ticks - recorded(warps, direct)));
        int n = Math.min(seen, SAMPLES);
        double sum = 0;
        for (int i = 0; i < n; i++) {
            sum += past[i];
        }
        shift = sum / (n + PRIOR);
    }

    /** A new run: the last one's lag must not price it. */
    public static void newRun() {
        seen = 0;
        shift = 0;
    }

    /** Clean trips this run learned from. */
    public static int seen() {
        return seen;
    }

    public static String describe() {
        return String.format(Locale.US, "%d clean trip(s) this run, %+.1f on the recorded price", seen, shift);
    }

    /** Test hook (docs/TESTING-HOOKS.md): every trip inside a room is priced at {@code ticks} (0: off). */
    public static void testTicks(int ticks) {
        testTicks = ticks;
    }
}
