package com.killer560.hub.qol;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.file.Path;

/** Item Pickup Log settings (see {@link PickupLogFeature}). Off by default. */
public final class PickupLogConfig {

    static final Path CONFIG_PATH = ModPaths.config("killer560smod-qol-pickuplog.json");
    public static final int DEFAULT_TEXT_COLOR = 0xFFFFFFFF;
    public static final int MIN_SHOW = 3;
    public static final int MAX_SHOW = 30;
    public static final int MIN_LINES = 3;
    public static final int MAX_LINES = 15;

    private static PickupLogConfig instance;

    private boolean enabled = false;
    private boolean showRemoved = false;
    private boolean countMenuMoves = false;
    private boolean showIcon = false;
    private boolean hideName = false;
    private int showForSec = 8;
    private int maxLines = 8;
    private int textColor = DEFAULT_TEXT_COLOR;

    private PickupLogConfig() {
    }

    public static PickupLogConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        PickupLogConfig c = new PickupLogConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            c.enabled = ConfigJson.getBool(o, "enabled", false);
            c.showRemoved = ConfigJson.getBool(o, "showRemoved", false);
            c.countMenuMoves = ConfigJson.getBool(o, "countMenuMoves", false);
            c.showIcon = ConfigJson.getBool(o, "showIcon", false);
            c.hideName = ConfigJson.getBool(o, "hideName", false);
            c.showForSec = clamp(ConfigJson.getInt(o, "showForSec", 8), MIN_SHOW, MAX_SHOW);
            c.maxLines = clamp(ConfigJson.getInt(o, "maxLines", 8), MIN_LINES, MAX_LINES);
            c.textColor = ConfigJson.getInt(o, "textColor", DEFAULT_TEXT_COLOR);
        }
        instance = c;
        FeatureBits.changed();
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("showRemoved", showRemoved);
        o.addProperty("countMenuMoves", countMenuMoves);
        o.addProperty("showIcon", showIcon);
        o.addProperty("hideName", hideName);
        o.addProperty("showForSec", showForSec);
        o.addProperty("maxLines", maxLines);
        o.addProperty("textColor", textColor);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** The switch alone (the menu shows this). */
    public boolean isEnabledRaw() {
        return enabled;
    }

    public boolean isEnabled() {
        return enabled && SkyblockGate.allows();
    }

    public void setEnabled(boolean v) {
        enabled = v;
        FeatureBits.changed();
    }

    public boolean isShowRemoved() {
        return showRemoved;
    }

    public void setShowRemoved(boolean v) {
        showRemoved = v;
    }

    public boolean isCountMenuMoves() {
        return countMenuMoves;
    }

    public void setCountMenuMoves(boolean v) {
        countMenuMoves = v;
    }

    public boolean isShowIcon() {
        return showIcon;
    }

    public void setShowIcon(boolean v) {
        showIcon = v;
    }

    /** The sub-switch as saved; it only acts while Show Item Icon is on. */
    public boolean isHideName() {
        return hideName;
    }

    public void setHideName(boolean v) {
        hideName = v;
    }

    public int getShowForSec() {
        return showForSec;
    }

    public void setShowForSec(int v) {
        showForSec = clamp(v, MIN_SHOW, MAX_SHOW);
    }

    public int getMaxLines() {
        return maxLines;
    }

    public void setMaxLines(int v) {
        maxLines = clamp(v, MIN_LINES, MAX_LINES);
    }

    public int getTextColor() {
        return textColor;
    }

    public void setTextColor(int v) {
        textColor = v;
    }
}
