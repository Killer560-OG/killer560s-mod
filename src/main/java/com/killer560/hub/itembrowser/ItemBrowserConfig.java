package com.killer560.hub.itembrowser;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Item Browser settings - see {@link ItemBrowserFeature}. Ships disabled by default. */
public final class ItemBrowserConfig {

    /** Horizontal screen anchor for the panel (always full screen height, see {@link ItemBrowserFeature}). */
    public enum HorizontalAlign {
        LEFT("Left"), CENTER("Center"), RIGHT("Right");

        private final String label;

        HorizontalAlign(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public HorizontalAlign next() {
            return values()[(ordinal() + 1) % values().length];
        }

        public HorizontalAlign previous() {
            return values()[(values().length + ordinal() - 1) % values().length];
        }
    }

    /** Sort order for the panel's item grid. Value comes from {@link SkyblockItemValue}; an item with no known price
     *  sorts to the end in both directions. */
    public enum SortMode {
        AZ("A-Z"), ZA("Z-A"), VALUE_HIGH_LOW("Value: High-Low"), VALUE_LOW_HIGH("Value: Low-High");

        private final String label;

        SortMode(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public SortMode next() {
            return values()[(ordinal() + 1) % values().length];
        }

        public SortMode previous() {
            return values()[(values().length + ordinal() - 1) % values().length];
        }
    }

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-itembrowser.json");

    public static final int MIN_COLUMNS = 3;
    public static final int MAX_COLUMNS = 20;
    public static final float MIN_SCALE = 0.5f;
    public static final float MAX_SCALE = 2.0f;

    private static ItemBrowserConfig instance;

    private boolean enabled = false;
    private int columns = 5;
    private float scale = 1.0f;
    /** Fill order of the grid. True = left-to-right then the next row (scrolls a row at a time); false = top-to-bottom
     *  then the next column. The grid is always {@link #columns} wide and the full available screen height. */
    private boolean horizontal = true;
    private HorizontalAlign align = HorizontalAlign.RIGHT;
    /** Value high to low by default; a saved CATALOG (the removed "Default" sort) reads back as this default. */
    private SortMode sortMode = SortMode.VALUE_HIGH_LOW;
    /** "Item Value" tooltip line. Off by default. */
    private boolean showItemValue = false;
    /** Only draw the panel on the player's inventory screen; off = every container screen. On by default. */
    private boolean inventoryOnly = true;

    private ItemBrowserConfig() {
    }

    public static ItemBrowserConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new ItemBrowserConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            ItemBrowserConfig cfg = new ItemBrowserConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            // Through the clamping setters so a hand-edited out-of-range value can't break the panel layout.
            cfg.setColumns(ConfigJson.getInt(obj, "columns", 5));
            cfg.setScale(ConfigJson.getFloat(obj, "scale", 1.0f));
            cfg.horizontal = ConfigJson.getBool(obj, "horizontal", true);
            cfg.align = ConfigJson.getEnum(obj, "align", HorizontalAlign.class, HorizontalAlign.RIGHT);
            cfg.sortMode = ConfigJson.getEnum(obj, "sortMode", SortMode.class, SortMode.VALUE_HIGH_LOW);
            cfg.showItemValue = ConfigJson.getBool(obj, "showItemValue", false);
            cfg.inventoryOnly = ConfigJson.getBool(obj, "inventoryOnly", true);
            instance = cfg;
        } catch (Exception e) {
            instance = new ItemBrowserConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("columns", columns);
        obj.addProperty("scale", scale);
        obj.addProperty("horizontal", horizontal);
        obj.addProperty("align", align.name());
        obj.addProperty("sortMode", sortMode.name());
        obj.addProperty("showItemValue", showItemValue);
        obj.addProperty("inventoryOnly", inventoryOnly);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getColumns() {
        return columns;
    }

    public void setColumns(int columns) {
        this.columns = Math.max(MIN_COLUMNS, Math.min(MAX_COLUMNS, columns));
    }

    public float getScale() {
        return scale;
    }

    public void setScale(float scale) {
        this.scale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale));
    }

    public boolean isHorizontal() {
        return horizontal;
    }

    public void setHorizontal(boolean horizontal) {
        this.horizontal = horizontal;
    }

    public HorizontalAlign getAlign() {
        return align;
    }

    public void setAlign(HorizontalAlign align) {
        this.align = align == null ? HorizontalAlign.RIGHT : align;
    }

    public SortMode getSortMode() {
        return sortMode;
    }

    public void setSortMode(SortMode sortMode) {
        this.sortMode = sortMode == null ? SortMode.VALUE_HIGH_LOW : sortMode;
    }

    public boolean isShowItemValue() {
        return showItemValue;
    }

    public void setShowItemValue(boolean showItemValue) {
        this.showItemValue = showItemValue;
    }

    public boolean isInventoryOnly() {
        return inventoryOnly;
    }

    public void setInventoryOnly(boolean inventoryOnly) {
        this.inventoryOnly = inventoryOnly;
    }
}
