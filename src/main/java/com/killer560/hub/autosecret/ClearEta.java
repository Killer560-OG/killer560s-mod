package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.CostSamples;
import com.killer560.hub.shared.RecordCatalog;

import java.util.ArrayList;
import java.util.List;

/**
 * The status HUD's time to full clear, from how long whole runs really took. Per floor and number of actions left, two
 * medians: the whole run's length (leads early, when the plan says little) and the time still to go (leads at the end).
 * Each finished run of this player adds to them; F7 starts from recorded runs, a floor with neither, and the sim, shows the
 * plan's price. Never read by a decision.
 */
public final class ClearEta {

    private static final CostSamples STORE = new CostSamples(RecordCatalog.CLEAR_TIMES, 40, 200);
    /** Actions left that share one figure, and the samples a learned figure needs before it replaces the built-in one. */
    private static final int STEP = 3;
    private static final int ENOUGH = 8;
    /** At this many actions left and under, the time still to go; {@link #SPAN} more and over, the run's length. */
    private static final int END = 2;
    private static final double SPAN = 14;
    private static final double[] F7_LEFT = {7, 14, 22, 30, 39, 40.5, 49, 57, 61, 66, 66, 57};
    private static final double[] F7_RUN = {79, 79, 74, 79, 79, 83, 79, 77, 74, 73, 73, 64};

    /** This run's readings so far: {seconds into it, actions left}. */
    private static final List<double[]> RUN = new ArrayList<>();
    private static long startedMs;

    private ClearEta() {
    }

    static void newRun() {
        RUN.clear();
    }

    /** The seconds to show at a decision of the run now going. {@code plan}: the planner's own price. */
    static double now(String floor, int left, double plan) {
        long ms = System.currentTimeMillis();
        if (RUN.isEmpty()) {
            startedMs = ms;
        }
        double elapsed = (ms - startedMs) / 1000.0;
        RUN.add(new double[]{elapsed, left});
        return com.killer560.hub.secrets.DungeonState.simActive() ? plan : estimate(floor, elapsed, left, plan);
    }

    public static double estimate(String floor, double elapsed, int left, double plan) {
        int bucket = left / STEP;
        double whole = figure(floor, "run", bucket, F7_RUN);
        double rest = figure(floor, "left", bucket, F7_LEFT);
        if (Double.isNaN(whole) || Double.isNaN(rest)) {
            return plan;
        }
        double early = Math.clamp((left - END) / SPAN, 0, 1);
        return Math.max(1, early * (whole - elapsed) + (1 - early) * rest);
    }

    private static double figure(String floor, String what, int bucket, double[] f7) {
        double[] seen = STORE.median(floor + "|" + what + "|" + bucket);
        if (seen != null && seen[1] >= ENOUGH) {
            return seen[0];
        }
        return "F7".equals(floor) ? f7[Math.min(bucket, f7.length - 1)] : seen == null ? Double.NaN : seen[0];
    }

    /** The run cleared all it could: its readings become the record. The sim's runs are not his. */
    static void finished(String floor) {
        if (!com.killer560.hub.secrets.DungeonState.simActive() && !RUN.isEmpty()) {
            record(floor, (System.currentTimeMillis() - startedMs) / 1000.0, RUN);
        }
        RUN.clear();
    }

    public static void record(String floor, double total, List<double[]> readings) {
        for (double[] r : readings) {
            int bucket = (int) r[1] / STEP;
            STORE.add(floor + "|run|" + bucket, total);
            STORE.add(floor + "|left|" + bucket, total - r[0]);
        }
    }

    /** Testkit: forgets every learned run. */
    public static void clearForTest() {
        STORE.clearForTest();
    }
}
