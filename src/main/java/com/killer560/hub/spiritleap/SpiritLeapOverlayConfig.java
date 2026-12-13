package com.killer560.hub.spiritleap;

import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Custom Leap Menu settings; default off. See {@link SpiritLeapOverlayFeature}. */
public final class SpiritLeapOverlayConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-spiritleapoverlay.json");

    /** Scale range of the custom leap menu; the renderer still shrinks the boxes to fit the window. */
    public static final float MIN_SCALE = 0.5f;
    public static final float MAX_SCALE = 4.0f;

    private static SpiritLeapOverlayConfig instance;

    private boolean enabled = false;
    private boolean useClassColors = true;
    private float scale = 1.0f;
    /** Each box shows the teammate's face. */
    private boolean showHeads = true;
    /** Boxes everywhere, or the dungeon map with clickable heads during the clear (boxes again in boss). */
    private LeapStyle style = LeapStyle.BOXES;
    /** Queue Leap (cheat build): a right click with the leap opens the leap menu at once, client-side. */
    private boolean queueLeap = false;
    /** Show Who Is In Core (leapcore-1202): S4 only; the menu lists only teammates already in Core, and/or a faint outline marks their quarter. */
    private boolean showCore = false;
    private boolean coreOnly = false;
    private boolean coreHighlight = false;
    private CoreColorMode coreColorMode = CoreColorMode.CLASS;
    /** How see-through the highlight's fill is, in percent. */
    private int coreFillTransparency = 75;
    /** Index 0 is the one custom color, 1..4 the four leap spots; 0 = not picked (the menu theme's color). */
    private final int[] coreFill = new int[5];
    private final int[] coreLine = new int[5];

    /** Where Highlight Core Quadrant takes its colors from. */
    public enum CoreColorMode {
        CLASS("Class"),
        CUSTOM("Custom"),
        PER_SPOT("Per Spot");

        private final String label;

        CoreColorMode(String label) {
            this.label = label;
        }

        public String label() { return label; }
    }

    /** How the custom leap menu lays out its targets. */
    public enum LeapStyle {
        BOXES("Boxes"),
        MAP_IN_CLEAR("Map in Clear");

        private final String label;

        LeapStyle(String label) {
            this.label = label;
        }

        public String label() { return label; }
    }

    private SpiritLeapOverlayConfig() {
    }

    public static SpiritLeapOverlayConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new SpiritLeapOverlayConfig();
            return;
        }
        JsonObject obj;
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            obj = JsonParser.parseString(json).getAsJsonObject();
        } catch (Exception e) {
            // A file that does not parse at all: keep a copy before a save writes defaults over it.
            ConfigJson.backupBroken(CONFIG_PATH);
            instance = new SpiritLeapOverlayConfig();
            return;
        }
        // One malformed value falls back to its own default; the rest still load.
        SpiritLeapOverlayConfig cfg = new SpiritLeapOverlayConfig();
        cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
        cfg.useClassColors = ConfigJson.getBool(obj, "useClassColors", true);
        cfg.setScale(ConfigJson.getFloat(obj, "scale", 1.0f));
        cfg.showHeads = ConfigJson.getBool(obj, "showHeads", true);
        cfg.style = ConfigJson.getEnum(obj, "style", LeapStyle.class, cfg.style);
        cfg.queueLeap = ConfigJson.getBool(obj, "queueLeap", false);
        cfg.showCore = ConfigJson.getBool(obj, "showCore", false);
        cfg.coreOnly = ConfigJson.getBool(obj, "coreOnly", false);
        cfg.coreHighlight = ConfigJson.getBool(obj, "coreHighlight", false);
        cfg.coreColorMode = ConfigJson.getEnum(obj, "coreColorMode", CoreColorMode.class, cfg.coreColorMode);
        cfg.setCoreFillTransparency(Math.round(ConfigJson.getFloat(obj, "coreFillTransparency", 75)));
        for (int i = 0; i < 5; i++) {
            cfg.coreFill[i] = Math.round(ConfigJson.getFloat(obj, "coreFill" + i, 0));
            cfg.coreLine[i] = Math.round(ConfigJson.getFloat(obj, "coreLine" + i, 0));
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("useClassColors", useClassColors);
        obj.addProperty("scale", scale);
        obj.addProperty("showHeads", showHeads);
        obj.addProperty("style", style.name());
        obj.addProperty("queueLeap", queueLeap);
        obj.addProperty("showCore", showCore);
        obj.addProperty("coreOnly", coreOnly);
        obj.addProperty("coreHighlight", coreHighlight);
        obj.addProperty("coreColorMode", coreColorMode.name());
        obj.addProperty("coreFillTransparency", coreFillTransparency);
        for (int i = 0; i < 5; i++) {
            obj.addProperty("coreFill" + i, coreFill[i]);
            obj.addProperty("coreLine" + i, coreLine[i]);
        }
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isUseClassColors() { return useClassColors; }

    public void setUseClassColors(boolean useClassColors) { this.useClassColors = useClassColors; }

    public boolean isShowHeads() { return showHeads; }

    public void setShowHeads(boolean showHeads) { this.showHeads = showHeads; }

    public LeapStyle getStyle() { return style; }

    /** Queue Leap's saved switch (shown and used only in a cheat build). */
    public boolean isQueueLeapSetting() { return queueLeap; }

    public boolean isQueueLeap() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && queueLeap && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setQueueLeap(boolean queueLeap) { this.queueLeap = queueLeap; }

    public boolean isShowCore() { return showCore; }

    public void setShowCore(boolean v) { showCore = v; }

    public boolean isCoreOnly() { return coreOnly; }

    public void setCoreOnly(boolean v) { coreOnly = v; }

    public boolean isCoreHighlight() { return coreHighlight; }

    public void setCoreHighlight(boolean v) { coreHighlight = v; }

    public CoreColorMode getCoreColorMode() { return coreColorMode; }

    public void setCoreColorMode(CoreColorMode v) { coreColorMode = v == null ? CoreColorMode.CLASS : v; }

    public int getCoreFillTransparency() { return coreFillTransparency; }

    public void setCoreFillTransparency(int percent) { coreFillTransparency = Math.max(0, Math.min(100, percent)); }

    /** The picked color of the custom fill (or outline), 0 = none: slot 0 for Custom, 1..4 for the leap spots. */
    public int getCoreColor(boolean fill, int slot) { return (fill ? coreFill : coreLine)[slot]; }

    public void setCoreColor(boolean fill, int slot, int argb) { (fill ? coreFill : coreLine)[slot] = argb; }

    public void setStyle(LeapStyle style) { this.style = style == null ? LeapStyle.BOXES : style; }

    public float getScale() { return scale; }

    public void setScale(float scale) {
        this.scale = Float.isFinite(scale) ? Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale)) : 1.0f;
    }
}
