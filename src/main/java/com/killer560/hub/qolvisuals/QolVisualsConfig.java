package com.killer560.hub.qolvisuals;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.NoLimit;

import java.nio.file.Path;

/** Persisted QoL Visuals settings, all off by default. Every change goes through {@link #apply} into {@link QolVisuals}' cached values. */
public final class QolVisualsConfig {

    public static final int MAX_NAME_TAG = 64;
    public static final int MAX_ARMOR_STAND = 128;
    private static final int MIN_RANGE = 4;

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-qolvisuals.json");
    private static QolVisualsConfig instance;

    private boolean enabled = false;
    private int nameTagRange = NoLimit.NONE;
    private int armorStandRange = NoLimit.NONE;
    private boolean hideExplosions = false;
    private boolean hidePotionSwirls = false;
    private boolean hideFireworks = false;
    private boolean hideGlyphs = false;
    private boolean hideSplashes = false;
    private boolean noDamageTilt = false;
    private boolean noUnderwaterTint = false;
    private boolean seeOutOfBlocks = false;

    private QolVisualsConfig() {
    }

    public static QolVisualsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        QolVisualsConfig c = new QolVisualsConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            c.enabled = ConfigJson.getBool(o, "enabled", false);
            c.nameTagRange = range(ConfigJson.getInt(o, "nameTagRange", 0), MAX_NAME_TAG);
            c.armorStandRange = range(ConfigJson.getInt(o, "armorStandRange", 0), MAX_ARMOR_STAND);
            c.hideExplosions = ConfigJson.getBool(o, "hideExplosions", false);
            c.hidePotionSwirls = ConfigJson.getBool(o, "hidePotionSwirls", false);
            c.hideFireworks = ConfigJson.getBool(o, "hideFireworks", false);
            c.hideGlyphs = ConfigJson.getBool(o, "hideGlyphs", false);
            c.hideSplashes = ConfigJson.getBool(o, "hideSplashes", false);
            c.noDamageTilt = ConfigJson.getBool(o, "noDamageTilt", false);
            c.noUnderwaterTint = ConfigJson.getBool(o, "noUnderwaterTint", false);
            c.seeOutOfBlocks = ConfigJson.getBool(o, "seeOutOfBlocks", false);
        }
        instance = c;
        c.apply();
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("nameTagRange", nameTagRange == NoLimit.NONE ? 0 : nameTagRange);
        o.addProperty("armorStandRange", armorStandRange == NoLimit.NONE ? 0 : armorStandRange);
        o.addProperty("hideExplosions", hideExplosions);
        o.addProperty("hidePotionSwirls", hidePotionSwirls);
        o.addProperty("hideFireworks", hideFireworks);
        o.addProperty("hideGlyphs", hideGlyphs);
        o.addProperty("hideSplashes", hideSplashes);
        o.addProperty("noDamageTilt", noDamageTilt);
        o.addProperty("noUnderwaterTint", noUnderwaterTint);
        o.addProperty("seeOutOfBlocks", seeOutOfBlocks);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** A saved or set range: 0 or the right end is no limit, else {@code MIN_RANGE}..cap. */
    private static int range(int v, int cap) {
        int r = NoLimit.of(v, cap);
        return r == NoLimit.NONE ? r : Math.max(MIN_RANGE, r);
    }

    private void apply() {
        QolVisuals.update(enabled, nameTagRange, armorStandRange, hideExplosions, hidePotionSwirls, hideFireworks,
                hideGlyphs, hideSplashes, noDamageTilt, noUnderwaterTint, seeOutOfBlocks);
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; apply(); }
    public int getNameTagRange() { return nameTagRange; }
    public void setNameTagRange(int v) { nameTagRange = range(v, MAX_NAME_TAG); apply(); }
    public int getArmorStandRange() { return armorStandRange; }
    public void setArmorStandRange(int v) { armorStandRange = range(v, MAX_ARMOR_STAND); apply(); }
    public boolean isHideExplosions() { return hideExplosions; }
    public void setHideExplosions(boolean v) { hideExplosions = v; apply(); }
    public boolean isHidePotionSwirls() { return hidePotionSwirls; }
    public void setHidePotionSwirls(boolean v) { hidePotionSwirls = v; apply(); }
    public boolean isHideFireworks() { return hideFireworks; }
    public void setHideFireworks(boolean v) { hideFireworks = v; apply(); }
    public boolean isHideGlyphs() { return hideGlyphs; }
    public void setHideGlyphs(boolean v) { hideGlyphs = v; apply(); }
    public boolean isHideSplashes() { return hideSplashes; }
    public void setHideSplashes(boolean v) { hideSplashes = v; apply(); }
    public boolean isNoDamageTilt() { return noDamageTilt; }
    public void setNoDamageTilt(boolean v) { noDamageTilt = v; apply(); }
    public boolean isNoUnderwaterTint() { return noUnderwaterTint; }
    public void setNoUnderwaterTint(boolean v) { noUnderwaterTint = v; apply(); }
    public boolean isSeeOutOfBlocks() { return seeOutOfBlocks; }
    public void setSeeOutOfBlocks(boolean v) { seeOutOfBlocks = v; apply(); }
}
