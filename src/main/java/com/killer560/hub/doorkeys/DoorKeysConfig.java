package com.killer560.hub.doorkeys;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Door Keys settings (see {@link DoorKeysFeature}). Disabled by default. */
public final class DoorKeysConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-doorkeys.json");

    private static DoorKeysConfig instance;

    public static final float MIN_TRACER_THICKNESS = 1f;
    public static final float MAX_TRACER_THICKNESS = 10f;

    private boolean enabled = false;
    private boolean highlightWither = true;
    private boolean highlightBlood = true;
    private boolean showTracer = true;
    /** Tracer thickness setting. Visual only, both builds. */
    private float tracerThickness = 2f;
    /** Cheat build only: draw the key box + tracer through walls. Ships OFF. */
    private boolean throughWalls = false;
    /** How the pickup range is shown: {@link #RANGE_RADIUS} a flat circle drawn at its height, {@link #RANGE_SPHERE} a shaded
     *  sphere of the same radius around the key (inside it you get the key). */
    private int rangeStyle = RANGE_RADIUS;
    public static final int RANGE_RADIUS = 0;
    public static final int RANGE_SPHERE = 1;
    /** Old saved value "Radius" is now "Circle" (the Radius is its own setting, applied to both styles). */
    public static final String[] RANGE_STYLE_NAMES = {"Circle", "Sphere"};
    /** The circle's / sphere's radius in blocks; {@link #RADIUS_PICKUP} (0) follows the key pickup range. */
    public static final float RADIUS_PICKUP = 0f;
    public static final float MIN_RADIUS = 1f;
    public static final float MAX_RADIUS = 10f;
    private float radius = RADIUS_PICKUP;

    public static final float MIN_CIRCLE_THICKNESS = 1f;
    public static final float MAX_CIRCLE_THICKNESS = 10f;
    /** How far the Radius circle is moved from its default height (the middle of the key stand's box), in blocks. */
    public static final float MIN_CIRCLE_LIFT = -2f;
    public static final float MAX_CIRCLE_LIFT = 3f;
    /** Each key's normal color (ARGB, 50% alpha): black for a Wither Key, red for a Blood Key. */
    public static final int WITHER_DEFAULT = 0x80000000;
    public static final int BLOOD_DEFAULT = 0x80CC0D0D;
    private float circleThickness = 7f;
    private float circleLift = 0.0f;
    private int witherCircle = WITHER_DEFAULT;
    private int witherTracer = WITHER_DEFAULT;
    private int bloodCircle = BLOOD_DEFAULT;
    private int bloodTracer = BLOOD_DEFAULT;

    private DoorKeysConfig() {
    }

    public static DoorKeysConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** Loads, then tells FeatureBits a gated setting may have changed (profile apply reloads every config). */
    public static void load() {
        load0();
        com.killer560.hub.util.FeatureBits.changed();
    }

    /** The stored switch alone (no Skyblock Only gate): a FeatureBits gate. */
    public boolean isEnabledRaw() {
        return enabled;
    }

    private static void load0() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new DoorKeysConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            DoorKeysConfig cfg = new DoorKeysConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.highlightWither = ConfigJson.getBool(obj, "highlightWither", cfg.highlightWither);
            cfg.highlightBlood = ConfigJson.getBool(obj, "highlightBlood", cfg.highlightBlood);
            cfg.showTracer = ConfigJson.getBool(obj, "showTracer", cfg.showTracer);
            cfg.tracerThickness = Math.max(MIN_TRACER_THICKNESS, Math.min(MAX_TRACER_THICKNESS,
                    ConfigJson.getFloat(obj, "tracerThickness", cfg.tracerThickness)));
            cfg.throughWalls = ConfigJson.getBool(obj, "throughWalls", cfg.throughWalls);
            cfg.setRangeStyle(ConfigJson.getInt(obj, "rangeStyle", RANGE_RADIUS));
            cfg.setCircleThickness(ConfigJson.getFloat(obj, "circleThickness", cfg.circleThickness));
            cfg.setCircleLift(ConfigJson.getFloat(obj, "circleLift", cfg.circleLift));
            cfg.setRadius(ConfigJson.getFloat(obj, "radius", RADIUS_PICKUP));
            // Old files held one circle and one tracer color for both keys, 0 meaning Auto (the key's own color).
            int oldCircle = ConfigJson.getInt(obj, "circleColor", 0);
            int oldTracer = ConfigJson.getInt(obj, "tracerColor", 0);
            int wc = oldCircle != 0 ? oldCircle : WITHER_DEFAULT;
            int bc = oldCircle != 0 ? oldCircle : BLOOD_DEFAULT;
            cfg.witherCircle = ConfigJson.getInt(obj, "witherCircleColor", wc);
            cfg.bloodCircle = ConfigJson.getInt(obj, "bloodCircleColor", bc);
            cfg.witherTracer = ConfigJson.getInt(obj, "witherTracerColor", oldTracer != 0 ? oldTracer : wc);
            cfg.bloodTracer = ConfigJson.getInt(obj, "bloodTracerColor", oldTracer != 0 ? oldTracer : bc);
            instance = cfg;
        } catch (Exception e) {
            instance = new DoorKeysConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("highlightWither", highlightWither);
        obj.addProperty("highlightBlood", highlightBlood);
        obj.addProperty("showTracer", showTracer);
        obj.addProperty("tracerThickness", tracerThickness);
        obj.addProperty("throughWalls", throughWalls);
        obj.addProperty("rangeStyle", rangeStyle);
        obj.addProperty("circleThickness", circleThickness);
        obj.addProperty("circleLift", circleLift);
        obj.addProperty("radius", radius);
        obj.addProperty("witherCircleColor", witherCircle);
        obj.addProperty("witherTracerColor", witherTracer);
        obj.addProperty("bloodCircleColor", bloodCircle);
        obj.addProperty("bloodTracerColor", bloodTracer);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled; com.killer560.hub.util.FeatureBits.changed();
    }

    public boolean isHighlightWither() {
        return highlightWither;
    }

    public void setHighlightWither(boolean highlightWither) {
        this.highlightWither = highlightWither;
    }

    public boolean isHighlightBlood() {
        return highlightBlood;
    }

    public void setHighlightBlood(boolean highlightBlood) {
        this.highlightBlood = highlightBlood;
    }

    public boolean isShowTracer() {
        return showTracer;
    }

    public void setShowTracer(boolean showTracer) {
        this.showTracer = showTracer;
    }

    public float getTracerThickness() {
        return tracerThickness;
    }

    public void setTracerThickness(float thickness) {
        this.tracerThickness = Math.max(MIN_TRACER_THICKNESS, Math.min(MAX_TRACER_THICKNESS, thickness));
    }

    /** Cheat-gated: the legit jar can never draw the key through walls, whatever the saved value says. */
    public boolean isThroughWalls() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && throughWalls;
    }

    public boolean isThroughWallsRaw() {
        return throughWalls;
    }

    public void setThroughWalls(boolean throughWalls) {
        this.throughWalls = throughWalls;
    }

    public int getRangeStyle() {
        return rangeStyle;
    }

    public void setRangeStyle(int v) {
        this.rangeStyle = v < 0 || v >= RANGE_STYLE_NAMES.length ? RANGE_RADIUS : v;
    }

    public float getCircleThickness() {
        return circleThickness;
    }

    public void setCircleThickness(float v) {
        circleThickness = Float.isNaN(v) ? 7f : Math.max(MIN_CIRCLE_THICKNESS, Math.min(MAX_CIRCLE_THICKNESS, v));
    }

    public float getCircleLift() {
        return circleLift;
    }

    public void setCircleLift(float v) {
        circleLift = Float.isNaN(v) ? 0.0f : Math.max(MIN_CIRCLE_LIFT, Math.min(MAX_CIRCLE_LIFT, v));
    }

    /** The stored radius: {@link #RADIUS_PICKUP} or {@link #MIN_RADIUS}..{@link #MAX_RADIUS}. */
    public float getRadius() {
        return radius;
    }

    public void setRadius(float v) {
        if (Float.isNaN(v) || v < MIN_RADIUS * 0.5f) {
            radius = RADIUS_PICKUP;
        } else {
            radius = Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, v));
        }
    }

    /** The radius both styles draw: the setting, or the key pickup range while it is on Pickup Range. */
    public double drawnRadius() {
        return radius == RADIUS_PICKUP ? com.killer560.hub.autosecret.AutoSecretConfig.getInstance().keyPickupRange() : radius;
    }

    /** ARGB of the circle / sphere for a Blood or Wither Key. */
    public int getCircleColor(boolean blood) {
        return blood ? bloodCircle : witherCircle;
    }

    public void setCircleColor(boolean blood, int argb) {
        if (blood) {
            bloodCircle = argb;
        } else {
            witherCircle = argb;
        }
    }

    public int getTracerColor(boolean blood) {
        return blood ? bloodTracer : witherTracer;
    }

    public void setTracerColor(boolean blood, int argb) {
        if (blood) {
            bloodTracer = argb;
        } else {
            witherTracer = argb;
        }
    }

    /** Puts all four colors back to each key's normal color. */
    public void resetColors() {
        witherCircle = witherTracer = WITHER_DEFAULT;
        bloodCircle = bloodTracer = BLOOD_DEFAULT;
    }
}
