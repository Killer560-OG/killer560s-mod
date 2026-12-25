package com.killer560.hub.storagesearch;

import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.world.item.ItemStack;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Cached contents of searchable menus that are not Ender Chest pages or backpacks (wardrobe, equipment, pets). Kept out
 *  of {@code StorageOverlayCache} because every key there becomes a grid panel. Same prefixed keys and Base64 NBT blob
 *  ({@link StorageSearchNbtCodec}). */
public final class StorageSearchExtraCache {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CACHE_PATH =
            ModPaths.config("killer560smod-storagesearch-extras.json");

    private static StorageSearchExtraCache instance;

    private record Page(String blob, long updatedMs) {
    }

    private final Map<String, Page> pages = new LinkedHashMap<>();

    private StorageSearchExtraCache() {
    }

    public static StorageSearchExtraCache getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        StorageSearchExtraCache cache = new StorageSearchExtraCache();
        if (Files.exists(CACHE_PATH)) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(CACHE_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
                for (String key : root.keySet()) {
                    JsonObject obj = ConfigJson.getObject(root, key);
                    String blob = ConfigJson.getString(obj, "b", null);
                    if (blob != null) {
                        cache.pages.put(key, new Page(blob, ConfigJson.getLong(obj, "t", -1L)));
                    }
                }
            } catch (Exception ignored) {
                // not JSON: start empty
            }
        }
        instance = cache;
    }

    /** Snapshots the pages here and writes the file on {@link StorageSearchDiskWriter}'s thread. */
    public void save() {
        Map<String, Page> snapshot = new LinkedHashMap<>(pages);
        StorageSearchDiskWriter.write(CACHE_PATH, () -> {
            JsonObject root = new JsonObject();
            for (Map.Entry<String, Page> entry : snapshot.entrySet()) {
                JsonObject obj = new JsonObject();
                obj.addProperty("b", entry.getValue().blob());
                obj.addProperty("t", entry.getValue().updatedMs());
                root.add(entry.getKey(), obj);
            }
            return GSON.toJson(root);
        });
    }

    /** Only writes when the contents actually changed - this is called every tick while the menu is open. */
    public void put(String key, List<ItemStack> contents) {
        Page existing = pages.get(key);
        if (existing != null && StorageSearchNbtCodec.sameContents(StorageSearchNbtCodec.decode(existing.blob()), contents)) {
            return;
        }
        String blob = StorageSearchNbtCodec.encode(contents);
        if (blob == null) return;
        pages.put(key, new Page(blob, System.currentTimeMillis()));
        save();
    }

    public List<ItemStack> get(String key) {
        Page page = pages.get(key);
        return page == null ? null : StorageSearchNbtCodec.decode(page.blob());
    }

    public long updatedMs(String key) {
        Page page = pages.get(key);
        return page == null ? -1L : page.updatedMs();
    }

    public List<String> keysFor(String accountProfilePrefix) {
        List<String> out = new ArrayList<>();
        for (String key : pages.keySet()) {
            if (key.startsWith(accountProfilePrefix)) {
                out.add(key);
            }
        }
        out.sort(String::compareTo);
        return out;
    }

    public void clear() {
        if (!pages.isEmpty()) {
            pages.clear();
            save();
        }
    }

    public int size() { return pages.size(); }
}
