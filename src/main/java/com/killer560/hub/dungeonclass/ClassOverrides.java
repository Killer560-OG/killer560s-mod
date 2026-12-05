package com.killer560.hub.dungeonclass;

import com.killer560.hub.leapmenu.LeapMenuConfig;

import java.util.Map;

/**
 * MOD-WIDE manual class picks: player -&gt; {@link DungeonClass}. There is no settings tab or file of its own: the picks live
 * in the Leap Order's data ({@link LeapMenuConfig}), set in {@code /leaporder}; an old {@code killer560smod-classoverrides.json}
 * is moved in on first load. {@link #classOf} is the pick when one exists, else what the caller detected, case-insensitive on
 * the IGN, keyed on UUID once one resolves. A pick is about the ROLE a person plays. Not cheat-gated; {@link #set} and
 * {@link #clear} save at once.
 */
public final class ClassOverrides {

    public static final int MAX_ENTRIES = LeapMenuConfig.MAX_PICKS;
    public static final int MAX_IGN = 16;

    private ClassOverrides() {
    }

    /** The class to treat {@code ign} as: the pick when one exists, else {@code detected}. Null-safe on both. */
    public static DungeonClass classOf(String ign, DungeonClass detected) {
        if (ign == null) {
            return detected;
        }
        DungeonClass picked = LeapMenuConfig.getInstance().pickOf(ign);
        return picked == null ? detected : picked;
    }

    /** True when {@code ign} has a pick. */
    public static boolean has(String ign) {
        return LeapMenuConfig.getInstance().hasPick(ign);
    }

    /** Sets (or replaces) the pick for {@code ign} and saves. A null class clears it. @return true when stored. */
    public static boolean set(String ign, DungeonClass cls) {
        return LeapMenuConfig.getInstance().setPick(ign, cls);
    }

    /** Removes the pick for {@code ign} and saves. @return true when one existed. */
    public static boolean clear(String ign) {
        return LeapMenuConfig.getInstance().clearPick(ign);
    }

    /** Removes every pick and saves. */
    public static void clearAll() {
        LeapMenuConfig.getInstance().clearAllPicks();
    }

    /** Every pick, current display name -&gt; class, in insertion order. A copy: mutate through {@link #set}/{@link #clear}. */
    public static Map<String, DungeonClass> all() {
        return LeapMenuConfig.getInstance().allPicks();
    }
}
