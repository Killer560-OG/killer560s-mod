package com.killer560.hub.invsort;

import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.KeyUtil;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Persisted Auto Inventory Sorter settings. Ships disabled by default, same as every other new feature in this
 *  mod - it automates real container clicks, so it is also hard-gated on
 *  {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} (see {@link #isEnabled()}).
 *  <p>
 *  Pacing is in client TICKS since 2026-10-08 (killer560: "it should have a slider for ticks between sorting ...
 *  Have a random slider essentially to it as an option as well"): every click waits {@link #ticksBetweenMoves} plus
 *  0..{@link #randomExtraTicks} more. A file from before then has {@code minDelayMs}/{@code maxDelayMs}; they are
 *  converted once, from the old keys, at 50 ms a tick. Per-layout keybinds live here too (layout name -> key code). */
public final class InventorySorterConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-invsort.json");

    public static final int MIN_TICKS = 1;
    public static final int MAX_TICKS = 20;
    public static final int MAX_RANDOM_TICKS = 20;

    private static InventorySorterConfig instance;

    private boolean enabled = false;
    /** Client ticks between two clicks the sorter sends (ActionGate's one-per-tick floor is 1). */
    private int ticksBetweenMoves = 3;
    /** Up to this many extra ticks, picked at random for each click. */
    private int randomExtraTicks = 2;
    /** Layout name -> key (or mouse-button, {@link KeyUtil#MOUSE_CODE_BASE}) code that applies it. Insertion ordered. */
    private final Map<String, Integer> layoutKeys = new LinkedHashMap<>();
    private final Map<String, Integer> layoutKeysReadOnly = java.util.Collections.unmodifiableMap(layoutKeys);
    /** Key (or mouse-button) code that opens the layouts menu (killer560, 2026-11-01), {@link KeyUtil#NONE} for none. */
    private int openMenuKey = KeyUtil.NONE;
    /** Layout names in the order the menu shows them, dragged there (killer560, 2026-11-01). A name missing from it
     *  sorts after these, alphabetically. */
    private final java.util.List<String> layoutOrder = new java.util.ArrayList<>();
    /** Instant (0-tick): every click of the sort in ONE client tick, without opening the inventory screen. Off by
     *  default; see docs/FEATURES.md for what it does to the packet pattern. */
    private boolean instant = false;
    /** Dump Into Chest (killer560, 2026-11-04): show the button on chest screens. */
    private boolean dumpButton = true;
    /** Dump Into Chest also moves the hotbar (never slot 8). Off by default. */
    private boolean dumpHotbar = true;
    /** Fetch Missing From Sacks (invsortsacks-1113): what no storage page holds is asked of the sacks with /gfs. */
    private boolean fetchSacks = true;
    /** Sell/Drop Listed Items Before Sorting (invsort-selldrop-1204): Auto Sell's sell list is sold and its drop list thrown out first. */
    private boolean sellDropFirst = false;
    /** Key (or mouse button) code that dumps into the open chest, KeyUtil.NONE for none. */
    private int dumpKey = KeyUtil.NONE;

    private InventorySorterConfig() {
    }

    public static InventorySorterConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new InventorySorterConfig();
            return;
        }
        InventorySorterConfig cfg = new InventorySorterConfig();
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            if (obj.has("ticksBetweenMoves")) {
                cfg.setTicksBetweenMoves(ConfigJson.getInt(obj, "ticksBetweenMoves", cfg.ticksBetweenMoves));
                cfg.setRandomExtraTicks(ConfigJson.getInt(obj, "randomExtraTicks", cfg.randomExtraTicks));
            } else if (obj.has("minDelayMs") || obj.has("maxDelayMs")) {
                // The old millisecond pair, converted once from the old file's own keys.
                int min = ConfigJson.getInt(obj, "minDelayMs", 120);
                int max = Math.max(min, ConfigJson.getInt(obj, "maxDelayMs", 280));
                cfg.setTicksBetweenMoves(Math.round(min / 50f));
                cfg.setRandomExtraTicks(Math.round((max - min) / 50f));
            }
            cfg.openMenuKey = KeyUtil.sanitizeBind(ConfigJson.getInt(obj, "openMenuKey", KeyUtil.NONE));
            cfg.instant = ConfigJson.getBool(obj, "instant", cfg.instant);
            cfg.dumpButton = ConfigJson.getBool(obj, "dumpButton", cfg.dumpButton);
            // Dump Hotbar became ON by default (dumpbtn-1105): a file without the version key gets it ON once.
            cfg.dumpHotbar = !obj.has("dumpHotbarV2") || ConfigJson.getBool(obj, "dumpHotbar", cfg.dumpHotbar);
            cfg.fetchSacks = ConfigJson.getBool(obj, "fetchSacks", cfg.fetchSacks);
            cfg.sellDropFirst = ConfigJson.getBool(obj, "sellDropFirst", cfg.sellDropFirst);
            cfg.dumpKey = KeyUtil.sanitizeBind(ConfigJson.getInt(obj, "dumpKey", KeyUtil.NONE));
            if (obj.has("layoutOrder") && obj.get("layoutOrder").isJsonArray()) {
                for (com.google.gson.JsonElement el : obj.getAsJsonArray("layoutOrder")) {
                    if (el.isJsonPrimitive() && InventoryLayoutStore.validateName(el.getAsString()) == null
                            && cfg.layoutOrder.size() < 500) {
                        cfg.layoutOrder.add(el.getAsString());
                    }
                }
            }
            JsonObject keys = ConfigJson.getObject(obj, "layoutKeys");
            if (keys != null) {
                for (String name : keys.keySet()) {
                    int code = KeyUtil.sanitizeBind(ConfigJson.getInt(keys, name, KeyUtil.NONE));
                    if (code != KeyUtil.NONE && InventoryLayoutStore.validateName(name) == null) {
                        cfg.layoutKeys.put(name, code);
                    }
                }
            }
        } catch (Exception e) {
            // Unreadable file: defaults (whatever was read before the failure is kept).
        }
        instance = cfg;
    }

    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            JsonObject obj = new JsonObject();
            obj.addProperty("enabled", enabled);
            obj.addProperty("ticksBetweenMoves", ticksBetweenMoves);
            obj.addProperty("randomExtraTicks", randomExtraTicks);
            JsonObject keys = new JsonObject();
            for (Map.Entry<String, Integer> e : layoutKeys.entrySet()) {
                keys.addProperty(e.getKey(), e.getValue());
            }
            obj.add("layoutKeys", keys);
            obj.addProperty("openMenuKey", openMenuKey);
            obj.addProperty("instant", instant);
            obj.addProperty("dumpButton", dumpButton);
            obj.addProperty("dumpHotbar", dumpHotbar);
            obj.addProperty("dumpHotbarV2", true);
            obj.addProperty("fetchSacks", fetchSacks);
            obj.addProperty("sellDropFirst", sellDropFirst);
            obj.addProperty("dumpKey", dumpKey);
            com.google.gson.JsonArray order = new com.google.gson.JsonArray();
            for (String name : layoutOrder) {
                order.add(name);
            }
            obj.add("layoutOrder", order);
            Files.writeString(CONFIG_PATH, GSON.toJson(obj), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED}: it clicks container slots for
     *  you, same category as Auto Croesus. */
    public boolean isEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isEnabledRaw() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getTicksBetweenMoves() {
        return ticksBetweenMoves;
    }

    public void setTicksBetweenMoves(int ticks) {
        this.ticksBetweenMoves = Math.max(MIN_TICKS, Math.min(MAX_TICKS, ticks));
    }

    public int getRandomExtraTicks() {
        return randomExtraTicks;
    }

    public void setRandomExtraTicks(int ticks) {
        this.randomExtraTicks = Math.max(0, Math.min(MAX_RANDOM_TICKS, ticks));
    }

    /** The key bound to {@code layoutName} (case-insensitive), or {@link KeyUtil#NONE}. */
    public int getLayoutKey(String layoutName) {
        if (layoutName == null) {
            return KeyUtil.NONE;
        }
        for (Map.Entry<String, Integer> e : layoutKeys.entrySet()) {
            if (e.getKey().equalsIgnoreCase(layoutName)) {
                return e.getValue();
            }
        }
        return KeyUtil.NONE;
    }

    /** Binds {@code code} to the layout; {@link KeyUtil#NONE} (or an invalid code) unbinds it. */
    public void setLayoutKey(String layoutName, int code) {
        if (layoutName == null) {
            return;
        }
        layoutKeys.keySet().removeIf(k -> k.equalsIgnoreCase(layoutName));
        int clean = KeyUtil.sanitizeBind(code);
        if (clean != KeyUtil.NONE) {
            layoutKeys.put(layoutName, clean);
        }
    }

    /** Moves a binding along with a layout rename. */
    public void renameLayoutKey(String from, String to) {
        int code = getLayoutKey(from);
        setLayoutKey(from, KeyUtil.NONE);
        if (code != KeyUtil.NONE) {
            setLayoutKey(to, code);
        }
    }

    /** A read-only view (no copy, for the per-tick key poll): layout name -> key code. */
    public Map<String, Integer> layoutKeysView() {
        return layoutKeysReadOnly;
    }

    /** A copy: layout name -> key code. */
    public Map<String, Integer> getLayoutKeys() {
        return new LinkedHashMap<>(layoutKeys);
    }

    public int getOpenMenuKey() {
        return openMenuKey;
    }

    public void setOpenMenuKey(int code) {
        this.openMenuKey = KeyUtil.sanitizeBind(code);
    }

    /** Cheat build only (javac drops it from legit): Instant clicks with no inventory open, which Hypixel may limbo. */
    public boolean isInstant() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && instant;
    }

    public boolean isInstantRaw() {
        return instant;
    }

    public void setInstant(boolean instant) {
        this.instant = instant;
    }

    public boolean isDumpButton() {
        return dumpButton;
    }

    public void setDumpButton(boolean v) {
        this.dumpButton = v;
    }

    public boolean isDumpHotbar() {
        return dumpHotbar;
    }

    public void setDumpHotbar(boolean v) {
        this.dumpHotbar = v;
    }

    public boolean isFetchSacks() {
        return fetchSacks;
    }

    public void setFetchSacks(boolean v) {
        this.fetchSacks = v;
    }

    public boolean isSellDropFirst() {
        return sellDropFirst;
    }

    public void setSellDropFirst(boolean v) {
        this.sellDropFirst = v;
    }

    public int getDumpKey() {
        return dumpKey;
    }

    public void setDumpKey(int code) {
        this.dumpKey = KeyUtil.sanitizeBind(code);
    }

    /** A copy of the saved menu order (names). */
    public java.util.List<String> getLayoutOrder() {
        return new java.util.ArrayList<>(layoutOrder);
    }

    public void setLayoutOrder(java.util.List<String> names) {
        layoutOrder.clear();
        for (String name : names) {
            if (name != null && layoutOrder.stream().noneMatch(name::equalsIgnoreCase)) {
                layoutOrder.add(name);
            }
        }
    }

    /** Keeps the order entry with a renamed layout. */
    public void renameInOrder(String from, String to) {
        for (int i = 0; i < layoutOrder.size(); i++) {
            if (layoutOrder.get(i).equalsIgnoreCase(from)) {
                layoutOrder.set(i, to);
            }
        }
    }

    public void removeFromOrder(String name) {
        layoutOrder.removeIf(n -> n.equalsIgnoreCase(name));
    }
}
