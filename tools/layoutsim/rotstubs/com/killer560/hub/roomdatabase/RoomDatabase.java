package com.killer560.hub.roomdatabase;

import java.util.HashMap;
import java.util.Map;

/** Offline stand-in for RotationAudit: just the by-name lookup, filled from a rooms-modern.json. */
public final class RoomDatabase {
    public static final Map<String, RoomEntry> BY_NAME = new HashMap<>();

    private static final Map<Integer, RoomEntry> BY_CORE = new HashMap<>();
    private static final java.util.Set<String> IGNORED_CORE_BLOCKS = java.util.Set.of(
            "minecraft:chest", "minecraft:trapped_chest",
            "minecraft:piston_head", "minecraft:moving_piston",
            "minecraft:water", "minecraft:lava",
            "minecraft:fire", "minecraft:soul_fire");

    public static RoomEntry lookup(int core) {
        return BY_CORE.get(core);
    }

    /** The real class's core hash. */
    public static int coreOfColumn(java.util.function.IntFunction<String> blockIdAt) {
        int hash = 1;
        for (int y = 140; y >= 12; y--) {
            String id = blockIdAt.apply(y);
            String name = id == null ? "minecraft:air" : id.replaceAll("\\[.*", "");
            if (IGNORED_CORE_BLOCKS.contains(name) || name.endsWith("_planks") || name.equals("minecraft:void_air")) {
                name = "minecraft:air";
            }
            hash = hash * 31 + name.hashCode();
        }
        return hash;
    }

    /** Offline the table is filled before anything asks, so it is always ready. */
    public static boolean isReady() {
        return true;
    }

    public static void ensureLoading() {
    }

    public static RoomEntry lookupByName(String name) {
        return name == null ? null : BY_NAME.get(name);
    }

    public static void load(String json) {
        for (RoomEntry e : new com.google.gson.Gson().fromJson(json, RoomEntry[].class)) {
            if (e.name != null) {
                BY_NAME.put(e.name, e);
                for (int core : e.cores == null ? new int[0] : e.cores) {
                    BY_CORE.put(core, e);
                }
            }
        }
    }
}
