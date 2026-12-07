package com.killer560.hub.dungeonclass;

import java.util.Map;

/**
 * MOD-WIDE manual class picks: player -&gt; {@link DungeonClass}. There is no settings tab or file of its own: the picks live
 * in the Leap Order's data (its {@link PartyStore}), set in {@code /leaporder}; an old {@code killer560smod-classoverrides.json}
 * is moved in on first load. {@link #classOf} is the pick when one exists, else what the caller detected, case-insensitive on
 * the IGN, keyed on UUID once one resolves. A pick is about the ROLE a person plays. Not cheat-gated; {@link #set} and
 * {@link #clear} save at once.
 */
public final class ClassOverrides {

    /** The Leap Order's MAX_PICKS. */
    public static final int MAX_ENTRIES = 64;
    public static final int MAX_IGN = 16;

    private static PartyStore store = PartyStore.NONE;

    private ClassOverrides() {
    }

    public static void install(PartyStore partyStore) {
        store = partyStore == null ? PartyStore.NONE : partyStore;
    }

    /** Where picks, his last class and the last leap order are kept. */
    public static PartyStore store() {
        return store;
    }

    /** The class to treat {@code ign} as: the pick when one exists, else {@code detected}. Null-safe on both. */
    public static DungeonClass classOf(String ign, DungeonClass detected) {
        if (ign == null) {
            return detected;
        }
        DungeonClass picked = store.pickOf(ign);
        return picked == null ? detected : picked;
    }

    /** True when {@code ign} has a pick. */
    public static boolean has(String ign) {
        return store.hasPick(ign);
    }

    /** Sets (or replaces) the pick for {@code ign} and saves. A null class clears it. @return true when stored. */
    public static boolean set(String ign, DungeonClass cls) {
        return store.setPick(ign, cls);
    }

    /** Removes the pick for {@code ign} and saves. @return true when one existed. */
    public static boolean clear(String ign) {
        return store.clearPick(ign);
    }

    /** Removes every pick and saves. */
    public static void clearAll() {
        store.clearAllPicks();
    }

    /** Every pick, current display name -&gt; class, in insertion order. A copy: mutate through {@link #set}/{@link #clear}. */
    public static Map<String, DungeonClass> all() {
        return store.allPicks();
    }
}
