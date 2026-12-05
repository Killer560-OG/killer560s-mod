package com.killer560.hub.trail;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.SkyblockGate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persisted settings for the squares movement trail: purely cosmetic, in both builds, off by default. Squares only and
 * never shared; the ribbon is its own cosmetic, {@link RibbonTrailConfig}.
 */
public final class TrailConfig {

    public static final int MIN_LENGTH = 1;
    public static final int MAX_LENGTH = 100;
    public static final float MIN_SQUARE_SIZE = 0.1f;
    public static final float MAX_SQUARE_SIZE = 1.0f;
    public static final int MIN_OPACITY_PERCENT = 5;
    public static final int MAX_OPACITY_PERCENT = 100;
    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-trail.json");

    private static TrailConfig instance;

    private boolean enabled = false;
    private int length = 40;
    private float squareSize = 0.3f;
    private int opacityPercent = 60;
    private boolean fadeOut = true;
    private boolean showInFirstPerson = true;
    private TeleportMode teleportMode = TeleportMode.CONNECT;

    private TrailConfig() {
    }

    public static TrailConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** Gated by {@link SkyblockGate}. */
    public boolean isEnabled() { return enabled && SkyblockGate.allows(); }

    /** The saved toggle ignoring {@link SkyblockGate}, so the tab does not flip off while Skyblock Only hides it. */
    public boolean isEnabledRaw() { return enabled; }

    public void setEnabled(boolean v) {
        enabled = v; com.killer560.hub.util.FeatureBits.changed();
    }

    public int getLength() { return length; }

    public void setLength(int v) { length = Math.max(MIN_LENGTH, Math.min(MAX_LENGTH, v)); }

    public float getSquareSize() { return squareSize; }

    public void setSquareSize(float v) { squareSize = Math.max(MIN_SQUARE_SIZE, Math.min(MAX_SQUARE_SIZE, v)); }

    public int getOpacityPercent() { return opacityPercent; }

    public void setOpacityPercent(int v) { opacityPercent = Math.max(MIN_OPACITY_PERCENT, Math.min(MAX_OPACITY_PERCENT, v)); }

    public boolean isFadeOut() { return fadeOut; }

    public void setFadeOut(boolean v) { fadeOut = v; }

    public boolean isShowInFirstPerson() { return showInFirstPerson; }

    public void setShowInFirstPerson(boolean v) { showInFirstPerson = v; }

    /** What the squares do across a teleport (an etherwarp, an AOTV): a gap, a line of squares or an arc of them. */
    public TeleportMode getTeleportMode() { return teleportMode; }

    public void setTeleportMode(TeleportMode v) { teleportMode = v == null ? TeleportMode.CONNECT : v; }

    /** Loads, then tells FeatureBits a gated setting may have changed (profile apply reloads every config). */
    public static void load() {
        load0();
        com.killer560.hub.util.FeatureBits.changed();
    }

    private static void load0() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new TrailConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            TrailConfig cfg = new TrailConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.length = Math.max(MIN_LENGTH, Math.min(MAX_LENGTH, ConfigJson.getInt(obj, "length", cfg.length)));
            cfg.squareSize = Math.max(MIN_SQUARE_SIZE, Math.min(MAX_SQUARE_SIZE,
                    ConfigJson.getFloat(obj, "squareSize", cfg.squareSize)));
            cfg.opacityPercent = Math.max(MIN_OPACITY_PERCENT, Math.min(MAX_OPACITY_PERCENT,
                    ConfigJson.getInt(obj, "opacityPercent", cfg.opacityPercent)));
            cfg.fadeOut = ConfigJson.getBool(obj, "fadeOut", cfg.fadeOut);
            cfg.showInFirstPerson = ConfigJson.getBool(obj, "showInFirstPerson", cfg.showInFirstPerson);
            try {
                cfg.teleportMode = TeleportMode.parse(obj.has("teleportMode") ? obj.get("teleportMode").getAsString() : null,
                        cfg.teleportMode);
            } catch (Exception ignored) {
            }
            instance = cfg;
            if (obj.has("style")) {
                // Old file where the ribbon was this tab's Style: its ribbon settings move to the Ribbon Trail
                // (Style Ribbon takes over the on/off). Saved without the style key, so this runs once.
                boolean wasRibbon = "RIBBON".equals(obj.get("style").getAsString());
                RibbonTrailConfig.migrateFrom(obj, wasRibbon, cfg.enabled);
                if (wasRibbon) {
                    cfg.enabled = false;
                }
                cfg.save();
            }
        } catch (Exception e) {
            instance = new TrailConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("length", length);
        obj.addProperty("squareSize", squareSize);
        obj.addProperty("opacityPercent", opacityPercent);
        obj.addProperty("fadeOut", fadeOut);
        obj.addProperty("showInFirstPerson", showInFirstPerson);
        obj.addProperty("teleportMode", teleportMode.name());
        ConfigJson.write(CONFIG_PATH, obj);
    }
}
