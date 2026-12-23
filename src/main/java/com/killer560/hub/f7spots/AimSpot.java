package com.killer560.hub.f7spots;

import com.google.gson.JsonObject;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.util.ConfigJson;

import java.util.Locale;

/**
 * One "aim here" marker - a point in the world (not a block), drawn as a small crosshair box.
 *
 * @param x         exact world X to aim at
 * @param y         exact world Y
 * @param z         exact world Z
 * @param label     shown next to the crosshair (may be blank)
 * @param situation which part of the fight it belongs to, see {@link AimSituation}
 * @param clazz     "ANY" or {@link DungeonClass} names, comma separated - only shown for that class unless Show All Classes is on
 * @param color     0xAARRGGBB, or 0 to use the card's color
 */
public record AimSpot(double x, double y, double z, String label, AimSituation situation, String clazz, int color) {

    public static final String ANY_CLASS = "ANY";

    /** Marker Size, in blocks. */
    public static final float MIN_SIZE = 0.1f;
    public static final float MAX_SIZE = 2.0f;
    public static final float DEFAULT_SIZE = 0.5f;

    /** Kept on a 0.05 grid inside {@link #MIN_SIZE}..{@link #MAX_SIZE}. */
    static float size(float v) {
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, Math.round(v * 20f) / 20f));
    }

    static SpotList<AimSpot> list() {
        return new SpotList<>(AimSpot::read, AimSpot::write);
    }

    private static AimSpot read(JsonObject o) {
        return new AimSpot(ConfigJson.getDouble(o, "x", 0), ConfigJson.getDouble(o, "y", 0), ConfigJson.getDouble(o, "z", 0),
                ConfigJson.getString(o, "label", ""), AimSituation.parse(ConfigJson.getString(o, "situation", "")),
                ConfigJson.getString(o, "class", ANY_CLASS).toUpperCase(Locale.ROOT), ConfigJson.getInt(o, "color", 0));
    }

    private JsonObject write() {
        JsonObject o = new JsonObject();
        o.addProperty("x", x);
        o.addProperty("y", y);
        o.addProperty("z", z);
        o.addProperty("label", label);
        o.addProperty("situation", situation.name());
        o.addProperty("class", clazz);
        o.addProperty("color", color);
        return o;
    }

    /**
     * @param self       your class from {@code P5State.selfClass()} (may be null - unknown)
     * @param allClasses whether Show All Classes is on
     */
    public boolean appliesTo(DungeonClass self, boolean allClasses) {
        if (allClasses || self == null || clazz.isBlank() || ANY_CLASS.equalsIgnoreCase(clazz)) {
            // a class-tagged spot shows while your class is unknown, so a tab-list hiccup cannot hide every marker mid-fight
            return true;
        }
        for (String c : clazz.split(",")) {
            if (DungeonClass.byName(c.trim()) == self) {
                return true;
            }
        }
        return false;
    }
}
