package com.killer560.hub.invsort;

import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.AfterStartup;
import com.killer560.hub.util.ConfigJson;
import net.minecraft.util.Util;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Every saved inventory layout, ONE FILE PER LAYOUT so a single one can be shared on its own; every layout in the folder
 * is loaded and available by name at once. Folder: {@code config/killer560/skyblock/invsort/killer560smod-invsort/<name>.json}.
 * <pre>
 * { "version": 1, "name": "Dungeon Kit",
 *   "slots": { "9": "ASPECT_OF_THE_END", "10": "SPIRIT_BOOTS", ... } }
 * </pre>
 * Keys of {@code slots} are {@link net.minecraft.world.entity.player.Inventory} item indices (0-35) as strings; values are
 * the {@code autoroutes/ItemIdentity} produced at save. A file that fails to parse is skipped (logged, not deleted), and a
 * malformed slot entry is skipped while the rest of that layout still loads.
 */
public final class InventoryLayoutStore {

    private static final Logger LOGGER = ModLog.get("killer560smod-invsort");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FOLDER_NAME = "killer560smod-invsort";
    private static final String JSON = ".json";
    private static final int FORMAT_VERSION = 1;

    /** Letters, digits, space, dash, underscore, dot - the rule {@code Ap3Store} uses. */
    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9 _\\-.]+");
    public static final int MAX_NAME = 40;
    /** Proportionate cap for a friend's file, not a network input - one entry per managed inventory slot. */
    public static final int MAX_SLOTS = 36;

    private static volatile InventoryLayoutStore instance;

    private final Map<String, InventoryLayout> layouts = new LinkedHashMap<>();

    private InventoryLayoutStore() {
    }

    public static InventoryLayoutStore getInstance() {
        if (instance == null) {
            synchronized (InventoryLayoutStore.class) {
                if (instance == null) {
                    load();
                }
            }
        }
        return instance;
    }

    /** Reads the folder off the render thread once the game has started: the first menu search asks for every layout name. */
    static void preload() {
        AfterStartup.run(() -> Util.ioPool().execute(InventoryLayoutStore::getInstance));
    }

    /** The folder every layout file lives in; created if missing. */
    public static Path directory() {
        Path dir = ModPaths.config(FOLDER_NAME);
        try {
            Files.createDirectories(dir);
        } catch (Exception ignored) {
        }
        return dir;
    }

    /** Re-reads every file in the folder, replacing what is in memory. Reading alone never makes the folder. */
    public static synchronized void load() {
        InventoryLayoutStore store = new InventoryLayoutStore();
        Path dir = ModPaths.config(FOLDER_NAME);
        try (var stream = Files.isDirectory(dir) ? Files.list(dir) : Stream.<Path>empty()) {
            for (Path file : stream.filter(Files::isRegularFile).toList()) {
                String fileName = file.getFileName().toString();
                if (!fileName.toLowerCase(Locale.ROOT).endsWith(JSON)) {
                    continue;
                }
                String stem = fileName.substring(0, fileName.length() - JSON.length());
                if (validateName(stem) != null) {
                    continue; // not a name this store would ever have written - skip quietly
                }
                try {
                    JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                    InventoryLayout layout = readLayout(stem, root);
                    if (layout != null) {
                        store.layouts.put(stem, layout);
                    }
                    JsonObject slots = ConfigJson.getObject(root, "slots");
                    if (layout == null || slots != null && layout.entries().size() < slots.size()) {
                        ConfigJson.backupBroken(file);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[InvSort] Skipping unreadable layout file {}: {}", fileName, e.toString());
                ConfigJson.backupBroken(file);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[InvSort] Could not list {}", dir, e);
        }
        if (!store.layouts.isEmpty()) {
            LOGGER.info("[InvSort] Loaded {} layout(s) from {}", store.layouts.size(), dir);
        }
        instance = store;
    }

    public static void reload() {
        load();
    }

    /** Every layout name in the menu's order ({@link InventorySorterConfig}), then any not placed yet, alphabetically;
     *  also the {@code /invsort list} order. */
    public List<String> listNames() {
        List<String> rest = new ArrayList<>(layouts.keySet());
        rest.sort(String.CASE_INSENSITIVE_ORDER);
        List<String> out = new ArrayList<>();
        for (String name : InventorySorterConfig.getInstance().getLayoutOrder()) {
            for (java.util.Iterator<String> it = rest.iterator(); it.hasNext(); ) {
                String have = it.next();
                if (have.equalsIgnoreCase(name)) {
                    out.add(have);
                    it.remove();
                    break;
                }
            }
        }
        out.addAll(rest);
        return out;
    }

    /** @return the layout by name (case-insensitive), or null. */
    public InventoryLayout get(String name) {
        if (name == null) {
            return null;
        }
        InventoryLayout exact = layouts.get(name);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, InventoryLayout> e : layouts.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    public boolean exists(String name) {
        return get(name) != null;
    }

    /** Writes {@code layout} to its own file and keeps it in memory. @return the error, or null on success. */
    public String save(InventoryLayout layout) {
        String error = validateName(layout.name());
        if (error != null) {
            return error;
        }
        Path file = directory().resolve(layout.name() + JSON);
        try {
            Files.createDirectories(file.getParent());
            com.killer560.hub.shared.SharedFile.writeAtomically(file, GSON.toJson(writeLayout(layout)));
        } catch (Exception e) {
            LOGGER.warn("[InvSort] Failed to save {}", file, e);
            return "Could not write the file (see the log).";
        }
        // Re-key case-insensitively: overwriting "My Kit" must replace "my kit" too, not add a second entry.
        layouts.keySet().removeIf(k -> k.equalsIgnoreCase(layout.name()));
        layouts.put(layout.name(), layout);
        return null;
    }

    /** Deletes the layout's file and its in-memory entry. @return whether anything was actually removed. */
    public boolean delete(String name) {
        InventoryLayout layout = get(name);
        if (layout == null) {
            return false;
        }
        layouts.remove(layout.name());
        try {
            Files.deleteIfExists(directory().resolve(layout.name() + JSON));
        } catch (Exception e) {
            LOGGER.warn("[InvSort] Could not delete layout file for {}", layout.name(), e);
        }
        return true;
    }

    /** Renames a layout (file and memory). @return the error, or null on success. */
    public String rename(String from, String to) {
        InventoryLayout layout = get(from);
        if (layout == null) {
            return "No layout called " + from + ".";
        }
        String error = validateName(to);
        if (error != null) {
            return error;
        }
        InventoryLayout clash = get(to);
        if (clash != null && clash != layout) {
            return "A layout called " + clash.name() + " already exists.";
        }
        String saveError = save(layout.renamed(to));
        if (saveError != null) {
            return saveError;
        }
        if (!layout.name().equals(to)) {
            layouts.remove(layout.name());
            if (!layout.name().equalsIgnoreCase(to)) {
                try {
                    Files.deleteIfExists(directory().resolve(layout.name() + JSON));
                } catch (Exception e) {
                    LOGGER.warn("[InvSort] Could not delete the old file for {}", layout.name(), e);
                }
            }
            layouts.put(to, get(to) == null ? layout.renamed(to) : get(to));
        }
        return null;
    }

    /** Why {@code name} cannot be a layout name, or null when it can - same shape as {@code Ap3Store}'s. */
    public static String validateName(String name) {
        if (name == null || name.isBlank()) {
            return "Type a name first.";
        }
        if (name.length() > MAX_NAME) {
            return "Keep it under " + MAX_NAME + " characters.";
        }
        if (name.contains("/") || name.contains("\\") || name.contains("..") || name.startsWith(".")
                || !SAFE_NAME.matcher(name).matches()) {
            return "Letters, digits, spaces, - _ and . only.";
        }
        return null;
    }

    /** {@code name} is the file's: a copy renamed to fit beside another layout still has that one's name inside. */
    private static InventoryLayout readLayout(String name, JsonObject root) {
        JsonObject slotsObj = ConfigJson.getObject(root, "slots");
        JsonObject iconsObj = ConfigJson.getObject(root, "icons");
        JsonObject exactObj = ConfigJson.getObject(root, "exact");
        Map<Integer, String> slots = new LinkedHashMap<>();
        Map<Integer, String> icons = new LinkedHashMap<>();
        Map<Integer, String> exact = new LinkedHashMap<>();
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        JsonObject countsObj = ConfigJson.getObject(root, "counts");
        JsonObject looksObj = ConfigJson.getObject(root, "looks");
        Map<Integer, String> looks = new LinkedHashMap<>();
        if (slotsObj != null) {
            for (String key : slotsObj.keySet()) {
                if (slots.size() >= MAX_SLOTS) {
                    LOGGER.warn("[InvSort] Layout {} has more than {} slots - the rest were ignored", name, MAX_SLOTS);
                    break;
                }
                int slot;
                try {
                    slot = Integer.parseInt(key.trim());
                } catch (NumberFormatException e) {
                    continue;
                }
                if (slot < 0 || slot > 35) {
                    continue;
                }
                String identity = ConfigJson.getString(slotsObj, key, null);
                if (identity == null || identity.isBlank()) {
                    continue;
                }
                slots.put(slot, identity.trim().toUpperCase(Locale.ROOT));
                String icon = iconsObj == null ? null : ConfigJson.getString(iconsObj, key, null);
                if (icon != null && !icon.isBlank()) {
                    icons.put(slot, icon.trim());
                }
                String look = looksObj == null ? null : ConfigJson.getString(looksObj, key, null);
                if (look != null && !look.isBlank() && look.length() <= 20000) {
                    looks.put(slot, look);
                }
                int n = countsObj == null ? 0 : ConfigJson.getInt(countsObj, key, 0);
                if (n > 0) {
                    counts.put(slot, n);
                }
                String ex = exactObj == null ? null : ConfigJson.getString(exactObj, key, null);
                if (ex != null && !ex.isBlank() && ex.length() <= 200) {
                    exact.put(slot, ex.trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        java.util.Set<Integer> free = new java.util.TreeSet<>();
        if (root.has("free") && root.get("free").isJsonArray()) {
            for (com.google.gson.JsonElement el : root.getAsJsonArray("free")) {
                try {
                    int f = el.getAsInt();
                    if (f >= 0 && f <= 35) {
                        free.add(f);
                    }
                } catch (RuntimeException ignored) {
                    // not a slot number
                }
            }
        }
        // On unless the file says otherwise: only a hand-written file without the key picks the default.
        boolean fetch = ConfigJson.getBool(root, "fetchFromStorage", true);
        String dump = ConfigJson.getString(root, "dumpPage", null);
        if (dump != null && !DUMP_PAGE.matcher(dump).matches()) {
            dump = null;
        }
        int loadout = ConfigJson.getInt(root, "loadout", 0);
        List<int[]> binds = new ArrayList<>();
        com.google.gson.JsonArray bindsArr = ConfigJson.getArray(root, "binds");
        if (bindsArr != null) {
            for (com.google.gson.JsonElement el : bindsArr) {
                try {
                    binds.add(new int[]{el.getAsJsonArray().get(0).getAsInt(), el.getAsJsonArray().get(1).getAsInt()});
                } catch (RuntimeException ignored) {
                    // one malformed bind is skipped
                }
            }
        }
        return new InventoryLayout(name, slots, icons, exact, free, fetch, dump, loadout, counts, looks, binds);
    }

    /** {@code enderchest_1}-{@code enderchest_9} or {@code backpack_1}-{@code backpack_18}. */
    static final Pattern DUMP_PAGE = Pattern.compile("^(?:enderchest_[1-9]|backpack_(?:[1-9]|1[0-8]))$");

    private static JsonObject writeLayout(InventoryLayout layout) {
        JsonObject root = new JsonObject();
        root.addProperty("version", FORMAT_VERSION);
        root.addProperty("name", layout.name());
        root.addProperty("note", "Auto Inventory Sorter layout - slot is the inventory index (0-8 hotbar, 9-35 "
                + "main storage), value is the item's Skyblock id; icons only draw the layout in the /invsort menu.");
        JsonObject slotsObj = new JsonObject();
        for (Map.Entry<Integer, String> e : layout.entries().entrySet()) {
            slotsObj.addProperty(String.valueOf(e.getKey()), e.getValue());
        }
        root.add("slots", slotsObj);
        JsonObject iconsObj = new JsonObject();
        for (Map.Entry<Integer, String> e : layout.icons().entrySet()) {
            iconsObj.addProperty(String.valueOf(e.getKey()), e.getValue());
        }
        root.add("icons", iconsObj);
        if (!layout.counts().isEmpty()) {
            JsonObject countsObj = new JsonObject();
            layout.counts().forEach((k, v) -> countsObj.addProperty(String.valueOf(k), v));
            root.add("counts", countsObj);
        }
        if (!layout.looks().isEmpty()) {
            JsonObject looksObj = new JsonObject();
            layout.looks().forEach((k, v) -> looksObj.addProperty(String.valueOf(k), v));
            root.add("looks", looksObj);
        }
        if (!layout.exactKeys().isEmpty()) {
            // The very item per slot (InvSortMatch); "slots" keeps the plain id so an older mod still reads the file.
            JsonObject exactObj = new JsonObject();
            for (Map.Entry<Integer, String> e : layout.exactKeys().entrySet()) {
                exactObj.addProperty(String.valueOf(e.getKey()), e.getValue());
            }
            root.add("exact", exactObj);
        }
        if (!layout.freeSlots().isEmpty()) {
            com.google.gson.JsonArray free = new com.google.gson.JsonArray();
            for (int f : layout.freeSlots()) {
                free.add(f);
            }
            root.add("free", free);
        }
        root.addProperty("fetchFromStorage", layout.fetchFromStorage());
        if (layout.dumpPage() != null) {
            root.addProperty("dumpPage", layout.dumpPage());
        }
        if (layout.loadout() > 0) {
            root.addProperty("loadout", layout.loadout());
        }
        if (!layout.binds().isEmpty()) {
            com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
            for (int[] b : layout.binds()) {
                com.google.gson.JsonArray one = new com.google.gson.JsonArray();
                one.add(b[0]);
                one.add(b[1]);
                arr.add(one);
            }
            root.add("binds", arr);
        }
        return root;
    }
}
