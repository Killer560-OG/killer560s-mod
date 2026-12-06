package com.killer560.hub.modules;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * "Is that feature busy, and stop it" by id, so a class never names another module's executor. An absent module is
 * simply not running. Reads are one map lookup with no allocation; the map is replaced on a change, never edited.
 */
public final class Activities {

    private record Activity(String id, BooleanSupplier busy, BooleanSupplier driving, Supplier<String> label,
                            Consumer<String> stop) {
    }

    private static volatile Map<String, Activity> all = Map.of();

    private Activities() {
    }

    /** {@code stop} takes the reason and is run whenever asked, running or not: the feature decides what it means. */
    public static void register(String id, BooleanSupplier busy, Consumer<String> stop) {
        register(id, busy, busy, () -> id, stop);
    }

    /** {@code driving}: it holds his movement keys this tick. {@code label}: its name for chat and log lines. */
    public static synchronized void register(String id, BooleanSupplier busy, BooleanSupplier driving,
                                             Supplier<String> label, Consumer<String> stop) {
        Map<String, Activity> m = new LinkedHashMap<>(all);
        m.remove(id);
        m.put(id, new Activity(id, busy, driving, label, stop));
        all = m;
    }

    static void register(String id, BooleanSupplier busy, Runnable stop) {
        register(id, busy, why -> stop.run());
    }

    static synchronized void remove(String id) {
        Map<String, Activity> m = new LinkedHashMap<>(all);
        m.remove(id);
        all = m;
    }

    public static boolean isRunning(String id) {
        Activity a = all.get(id);
        return a != null && a.busy.getAsBoolean();
    }

    public static boolean isDriving(String id) {
        Activity a = all.get(id);
        return a != null && a.driving.getAsBoolean();
    }

    /** The activity's own name for itself right now, or "" when it is absent. */
    public static String label(String id) {
        Activity a = all.get(id);
        return a == null ? "" : a.label.get();
    }

    /** Whether any registered activity is running. */
    public static boolean anyDriving() {
        for (Activity a : all.values()) {
            if (a.busy.getAsBoolean()) {
                return true;
            }
        }
        return false;
    }

    /** Stops {@code id} if it is running; returns whether it was. */
    public static boolean stop(String id) {
        Activity a = all.get(id);
        if (a == null || !a.busy.getAsBoolean()) {
            return false;
        }
        a.stop.accept("");
        return true;
    }

    /** Hands {@code reason} to {@code id}'s stop, running or not (what a direct call to its stop did). */
    public static void stop(String id, String reason) {
        Activity a = all.get(id);
        if (a != null) {
            a.stop.accept(reason);
        }
    }

    /** Stops every running activity; returns how many were running. */
    public static int stopAll() {
        int n = 0;
        for (Activity a : all.values()) {
            if (a.busy.getAsBoolean()) {
                a.stop.accept("");
                n++;
            }
        }
        return n;
    }
}
