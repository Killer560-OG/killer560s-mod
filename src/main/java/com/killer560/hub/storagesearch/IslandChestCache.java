package com.killer560.hub.storagesearch;

import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Contents of every island chest the player has opened. The server sends contents only while the screen is open, so a
 * chest block entity client-side is empty; {@link IslandChestScanner} knows where chests are, this knows what is in them.
 * <p>
 * Keys embed the account+profile prefix and the world, so one account, profile or island never shows another's chests.
 */
public final class IslandChestCache {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CACHE_PATH =
            ModPaths.config("killer560smod-storagesearch-chests.json");

    /** Hard cap so a long session of opening chests can never grow the file without bound. Oldest goes first. */
    private static final int MAX_CHESTS = 400;
    private static final int NO_COORD = Integer.MIN_VALUE;

    /** One remembered chest: where it is, what was in it, and when that snapshot was taken. */
    public record ChestEntry(String key, String world, BlockPos pos, String label, long updatedMs, String blob) {
    }

    private static IslandChestCache instance;

    /** Insertion-ordered so the oldest entry is the one trimmed when {@link #MAX_CHESTS} is hit. */
    private final Map<String, ChestEntry> chests = new LinkedHashMap<>();

    private IslandChestCache() {
    }

    public static IslandChestCache getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        IslandChestCache cache = new IslandChestCache();
        if (Files.exists(CACHE_PATH)) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(CACHE_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
                for (String key : root.keySet()) {
                    JsonObject obj = ConfigJson.getObject(root, key);
                    String blob = ConfigJson.getString(obj, "b", null);
                    int x = ConfigJson.getInt(obj, "x", NO_COORD);
                    int y = ConfigJson.getInt(obj, "y", NO_COORD);
                    int z = ConfigJson.getInt(obj, "z", NO_COORD);
                    if (blob == null || x == NO_COORD || y == NO_COORD || z == NO_COORD) continue;
                    cache.chests.put(key, new ChestEntry(key, ConfigJson.getString(obj, "w", ""), new BlockPos(x, y, z),
                            ConfigJson.getString(obj, "l", "Chest"), ConfigJson.getLong(obj, "t", -1L), blob));
                }
            } catch (Exception ignored) {
                // not JSON: start empty
            }
        }
        instance = cache;
    }

    /** Snapshots the entries here and writes the file on {@link StorageSearchDiskWriter}'s thread. */
    public void save() {
        List<ChestEntry> snapshot = new ArrayList<>(chests.values());
        StorageSearchDiskWriter.write(CACHE_PATH, () -> {
            JsonObject root = new JsonObject();
            for (ChestEntry entry : snapshot) {
                JsonObject obj = new JsonObject();
                obj.addProperty("w", entry.world());
                obj.addProperty("x", entry.pos().getX());
                obj.addProperty("y", entry.pos().getY());
                obj.addProperty("z", entry.pos().getZ());
                obj.addProperty("l", entry.label());
                obj.addProperty("t", entry.updatedMs());
                obj.addProperty("b", entry.blob());
                root.add(entry.key(), obj);
            }
            return GSON.toJson(root);
        });
    }

    public static String keyFor(String accountProfilePrefix, String world, BlockPos pos) {
        return accountProfilePrefix + "|" + world + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    /** Stores the contents only when they differ; the capture re-runs every tick while the screen is open. */
    public void put(String key, String world, BlockPos pos, String label, List<ItemStack> contents) {
        ChestEntry existing = chests.get(key);
        if (existing != null && StorageSearchNbtCodec.sameContents(StorageSearchNbtCodec.decode(existing.blob()), contents)) {
            return;
        }
        String blob = StorageSearchNbtCodec.encode(contents);
        if (blob == null) return;
        chests.remove(key);
        chests.put(key, new ChestEntry(key, world, pos, label, System.currentTimeMillis(), blob));
        while (chests.size() > MAX_CHESTS) {
            String oldest = chests.keySet().iterator().next();
            chests.remove(oldest);
        }
        save();
    }

    /** Every remembered chest for this account/profile in this world. */
    public List<ChestEntry> entriesFor(String accountProfilePrefix, String world) {
        String prefix = accountProfilePrefix + "|" + world + "|";
        List<ChestEntry> out = new ArrayList<>();
        for (ChestEntry entry : chests.values()) {
            if (entry.key().startsWith(prefix)) {
                out.add(entry);
            }
        }
        return out;
    }

    public List<ItemStack> contentsOf(ChestEntry entry) { return StorageSearchNbtCodec.decode(entry.blob()); }

    /** Drops remembered chests whose block is provably gone - see {@link IslandChestScanner#scanForMissing}. */
    public void forget(List<String> keys) {
        boolean changed = false;
        for (String key : keys) {
            changed |= chests.remove(key) != null;
        }
        if (changed) {
            save();
        }
    }

    public void clear() {
        if (!chests.isEmpty()) {
            chests.clear();
            save();
        }
    }

    public int size() { return chests.size(); }
}
