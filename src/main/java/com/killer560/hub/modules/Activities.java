package com.killer560.hub.modules;

import java.util.function.BooleanSupplier;

/**
 * "Is that feature busy, and stop it" by id, so a class never names another module's executor. An absent module is
 * simply not running. Reads are a small array scan with no allocation.
 */
public final class Activities {

    private record Activity(String id, BooleanSupplier busy, Runnable stop) {
    }

    private static volatile Activity[] all = new Activity[0];

    private Activities() {
    }

    static synchronized void register(String id, BooleanSupplier busy, Runnable stop) {
        remove(id);
        Activity[] a = java.util.Arrays.copyOf(all, all.length + 1);
        a[a.length - 1] = new Activity(id, busy, stop);
        all = a;
    }

    static synchronized void remove(String id) {
        all = java.util.Arrays.stream(all).filter(x -> !x.id.equals(id)).toArray(Activity[]::new);
    }

    public static boolean isRunning(String id) {
        for (Activity a : all) {
            if (a.id.equals(id)) {
                return a.busy.getAsBoolean();
            }
        }
        return false;
    }

    /** Whether any registered activity is running. */
    public static boolean anyDriving() {
        for (Activity a : all) {
            if (a.busy.getAsBoolean()) {
                return true;
            }
        }
        return false;
    }

    /** Stops {@code id} if it is running; returns whether it was. */
    public static boolean stop(String id) {
        for (Activity a : all) {
            if (a.id.equals(id) && a.busy.getAsBoolean()) {
                a.stop.run();
                return true;
            }
        }
        return false;
    }

    /** Stops every running activity; returns how many were running. */
    public static int stopAll() {
        int n = 0;
        for (Activity a : all) {
            if (a.busy.getAsBoolean()) {
                a.stop.run();
                n++;
            }
        }
        return n;
    }
}
