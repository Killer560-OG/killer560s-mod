package com.killer560.hub.slotbinds;

import com.killer560.hub.invsort.InventoryLayout;
import com.killer560.hub.invsort.InventoryLayoutStore;
import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Persisted Slot Binds settings; default off. See {@link SlotBindsFeature}. */
public final class SlotBindsConfig {

    /** How bound-slot borders and link lines are drawn in the inventory screen. */
    public enum OverlayMode {
        ALWAYS("Always"),
        ON_HOVER("On Hover");

        public final String label;

        OverlayMode(String label) {
            this.label = label;
        }

        public OverlayMode next() { return values()[(ordinal() + 1) % values().length]; }

        public OverlayMode previous() { return values()[(values().length + ordinal() - 1) % values().length]; }
    }

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-slotbinds.json");

    private static SlotBindsConfig instance;

    private boolean enabled = false;
    private int bindKey = -1;
    /** The binds with no Inventory Sorter layout active (and a pre-layout file's binds until the first layout takes them),
     *  as {slotA, slotB} (container slots 5-44, one end in the hotbar 36-44), in the order made. A slot may be in
     *  several binds, a pair of slots in only one. With a layout active its own binds are used ({@link #pairs}). */
    private final List<int[]> pairs = new ArrayList<>();
    private final List<int[]> pairsView = Collections.unmodifiableList(pairs);
    /** Container slot -&gt; the slot it last swapped with through a bind (0 = none yet). Not saved. */
    private final int[] lastPartner = new int[45];
    /** The Inventory Sorter layout whose binds are in force (selected, saved or applied last), or null. */
    private String activeLayout;
    /** The global binds were moved into a layout once. */
    private boolean migrated;
    private OverlayMode overlayMode = OverlayMode.ALWAYS;
    // Amber, SectionHeaders.LEGIT_COLOR.
    private int overlayColor = 0xFFFFAA00;

    private SlotBindsConfig() {
    }

    public static SlotBindsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        SlotBindsConfig cfg = new SlotBindsConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.bindKey = ConfigJson.getInt(obj, "bindKey", -1);
            cfg.migrated = ConfigJson.getBool(obj, "migrated", false);
            cfg.overlayMode = ConfigJson.getEnum(obj, "overlayMode", OverlayMode.class, OverlayMode.ALWAYS);
            cfg.overlayColor = ConfigJson.getInt(obj, "overlayColor", 0xFFFFAA00);
            JsonArray saved = ConfigJson.getArray(obj, "pairs");
            JsonObject old = ConfigJson.getObject(obj, "binds");
            // Per-element: one malformed entry is skipped instead of dropping every bind.
            if (saved != null) {
                for (JsonElement e : saved) {
                    try {
                        cfg.addBind(e.getAsJsonArray().get(0).getAsInt(), e.getAsJsonArray().get(1).getAsInt());
                    } catch (Exception ignored) {
                    }
                }
            } else if (old != null) {
                // Old format: "binds" held both directions of every pair.
                for (String key : old.keySet()) {
                    try {
                        cfg.addBind(Integer.parseInt(key.trim()), old.get(key).getAsInt());
                    } catch (Exception ignored) {
                    }
                }
            }
            // After the global binds above: addBind goes to the active layout once it is set.
            cfg.activeLayout = ConfigJson.getString(obj, "activeLayout", null);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("bindKey", bindKey);
        if (activeLayout != null) obj.addProperty("activeLayout", activeLayout);
        obj.addProperty("migrated", migrated);
        obj.addProperty("overlayMode", overlayMode.name());
        obj.addProperty("overlayColor", overlayColor);
        JsonArray saved = new JsonArray();
        for (int[] pair : pairs) {
            JsonArray one = new JsonArray();
            one.add(pair[0]);
            one.add(pair[1]);
            saved.add(one);
        }
        obj.add("pairs", saved);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getBindKey() { return bindKey; }

    public void setBindKey(int bindKey) { this.bindKey = bindKey; }

    /** Every bind in force as {slotA, slotB}, read-only: the active layout's, else the global ones. */
    public List<int[]> pairs() {
        InventoryLayout l = layout();
        return l == null ? pairsView : l.binds();
    }

    /** The active layout, or null when none is set or it no longer exists. */
    private InventoryLayout layout() {
        return activeLayout == null || !com.killer560.hub.modules.Modules.installed("invsort") ? null : InventoryLayoutStore.getInstance().get(activeLayout);
    }

    public String getActiveLayout() { return layout() == null ? null : layout().name(); }

    /** Makes {@code name}'s binds the ones in force (null: the global ones). The first layout activated takes the
     *  global binds a pre-layout file held, after a backup copy of that file. */
    public void setActiveLayout(String name) {
        if (migrated && name != null && name.equals(activeLayout)) return;
        activeLayout = name;
        InventoryLayout l = layout();
        if (l != null) {
            activeLayout = l.name();
            if (!migrated && !pairs.isEmpty()) {
                try {
                    java.nio.file.Files.copy(CONFIG_PATH, CONFIG_PATH.resolveSibling(CONFIG_PATH.getFileName() + ".bak"),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (Exception ignored) {
                    // no old file to back up
                }
                List<int[]> all = new ArrayList<>(l.binds());
                for (int[] p : pairs) {
                    if (all.stream().noneMatch(o -> o[0] == p[0] && o[1] == p[1] || o[0] == p[1] && o[1] == p[0])) all.add(p);
                }
                InventoryLayoutStore.getInstance().save(l.withBinds(all));
                pairs.clear();
            }
            migrated = true;
        }
        save();
    }

    /** A layout was renamed: its binds go with it (they are in its file), and it stays the active one. */
    public void layoutRenamed(String from, String to) {
        if (activeLayout != null && activeLayout.equalsIgnoreCase(from)) {
            activeLayout = to;
            save();
        }
    }

    /** A layout was deleted along with its binds. */
    public void layoutDeleted(String name) {
        if (activeLayout != null && activeLayout.equalsIgnoreCase(name)) {
            activeLayout = null;
            save();
        }
    }

    /** Runs {@code change} on a copy of the binds in force and stores the result (the active layout's file, else the
     *  global list); true when it changed them. */
    private boolean edit(java.util.function.Predicate<List<int[]>> change) {
        InventoryLayout l = layout();
        if (l == null) return change.test(pairs);
        List<int[]> copy = new ArrayList<>(l.binds());
        if (!change.test(copy)) return false;
        InventoryLayoutStore.getInstance().save(l.withBinds(copy));
        return true;
    }

    public OverlayMode getOverlayMode() { return overlayMode; }

    public void setOverlayMode(OverlayMode mode) { this.overlayMode = mode == null ? OverlayMode.ALWAYS : mode; }

    public int getOverlayColor() { return overlayColor; }

    /** As drawn: the untouched default follows the menu theme, a picked color stays. */
    public int drawnOverlayColor() { return com.killer560.hub.gui.ThemeAccent.orDefault(overlayColor, 0xFFFFAA00); }

    public void setOverlayColor(int argb) { this.overlayColor = argb; }

    public static boolean isHotbar(int slot) { return slot >= 36 && slot < 45; }

    /** A pair a bind can hold: two different inventory slots (5-44), one of them in the hotbar - the vanilla SWAP
     *  click the bind sends takes a hotbar index. */
    public static boolean legal(int slotA, int slotB) {
        return slotA != slotB && slotA >= 5 && slotA < 45 && slotB >= 5 && slotB < 45
                && (isHotbar(slotA) || isHotbar(slotB));
    }

    public boolean hasBind(int slotA, int slotB) {
        for (int[] pair : pairs()) {
            if ((pair[0] == slotA && pair[1] == slotB) || (pair[0] == slotB && pair[1] == slotA)) return true;
        }
        return false;
    }

    public boolean isBound(int slot) {
        for (int[] pair : pairs()) {
            if (pair[0] == slot || pair[1] == slot) return true;
        }
        return false;
    }

    /** Links the two slots, keeping every other bind either of them has. False when the pair is not
     *  {@link #legal} or is bound already. */
    public boolean addBind(int slotA, int slotB) {
        if (!legal(slotA, slotB) || hasBind(slotA, slotB)) return false;
        return edit(l -> l.add(new int[]{slotA, slotB}));
    }

    /** Removes the one bind between the two slots. */
    public boolean removeBind(int slotA, int slotB) {
        return edit(l -> l.removeIf(pair -> (pair[0] == slotA && pair[1] == slotB) || (pair[0] == slotB && pair[1] == slotA)));
    }

    /** Removes every bind this slot is in. */
    public boolean removeBind(int slot) {
        return edit(l -> l.removeIf(pair -> pair[0] == slot || pair[1] == slot));
    }

    public void clearBinds() { edit(l -> { boolean had = !l.isEmpty(); l.clear(); return had; }); }

    /** The slot a shift-click on {@code slot} swaps with, or -1 when it has no bind. A slot with several binds goes
     *  back to the one it swapped with last (so a second click undoes the first), else to its first bind. */
    public int partnerOf(int slot) {
        int first = -1;
        int last = slot >= 0 && slot < lastPartner.length ? lastPartner[slot] : 0;
        for (int[] pair : pairs()) {
            if (pair[0] != slot && pair[1] != slot) continue;
            int other = pair[0] == slot ? pair[1] : pair[0];
            if (other == last) return other;
            if (first == -1) first = other;
        }
        return first;
    }

    /** Remembers a bind swap for {@link #partnerOf}. */
    public void noteSwap(int slotA, int slotB) {
        lastPartner[slotA] = slotB;
        lastPartner[slotB] = slotA;
    }

    /**
     * One setup click on {@code clicked} with {@code selected} (-1 = none) picked before it; returns the slot
     * selected afterwards. The first click selects. A click on another slot links it with the selected one, or
     * unlinks it when they are linked already, saves, and leaves the hotbar end selected so more slots can be
     * linked to it. A click on the selected slot lets go of it; a slot that cannot pair with the selected one
     * (neither is in the hotbar) becomes the selected one instead. The inventory screen and the Inventory Sorter's
     * Slot Binds editor both go through here.
     */
    public int setupClick(int selected, int clicked) {
        if (clicked < 5 || clicked >= 45) return selected;
        if (selected == -1) return clicked;
        if (clicked == selected) return -1;
        if (!legal(selected, clicked)) return clicked;
        if (!removeBind(selected, clicked)) addBind(selected, clicked);
        save();
        return isHotbar(clicked) && !isHotbar(selected) ? clicked : selected;
    }
}
