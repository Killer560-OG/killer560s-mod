package com.killer560.hub.f7spots;

import com.google.gson.JsonObject;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.file.Path;

/** Wither Aim Spots' settings, the player's own wither aim spots and Storm Bow's settings; the built-in shots are {@link BossShot}. */
public final class WitherAimSpotsConfig {

    static final Path CONFIG_PATH = ModPaths.config("killer560smod-witheraimspots.json");
    public static final int DEFAULT_STAND_COLOR = 0xFFFFA040;
    public static final int DEFAULT_AIM_COLOR = 0xFF55FFFF;
    public static final float MIN_RELEASE_TICKS = 20f;
    public static final float MAX_RELEASE_TICKS = 40f;
    public static final float DEFAULT_RELEASE_TICKS = 34.25f;
    public static final int MAX_WALK_TICKS = 40;
    private static final int DEFAULT_WALK_TICKS = 10;

    private static WitherAimSpotsConfig instance;

    private boolean enabled = false;
    private boolean showNames = true;
    private boolean showDistance = false;
    private boolean allClasses = false;
    private boolean currentPhaseOnly = true;
    private boolean m7Only = false;
    private boolean i4InF7 = false;
    private boolean fitShape = false;
    private float markerSize = AimSpot.DEFAULT_SIZE;
    private int standColor = DEFAULT_STAND_COLOR;
    private int aimColor = DEFAULT_AIM_COLOR;
    private final SpotList<AimSpot> spots = AimSpot.list();

    private boolean stormBow = false;
    private boolean stormBowTerminator = false;
    private boolean stormBowWalk = false;
    private float stormBowReleaseTicks = DEFAULT_RELEASE_TICKS;
    private int stormBowWalkTicks = DEFAULT_WALK_TICKS;

    private static final BoolFields<WitherAimSpotsConfig> BOOLS = new BoolFields<WitherAimSpotsConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("showNames", true, c -> c.showNames, (c, v) -> c.showNames = v)
            .add("showDistance", false, c -> c.showDistance, (c, v) -> c.showDistance = v)
            .add("allClasses", false, c -> c.allClasses, (c, v) -> c.allClasses = v)
            .add("currentPhaseOnly", true, c -> c.currentPhaseOnly, (c, v) -> c.currentPhaseOnly = v)
            .add("m7Only", false, c -> c.m7Only, (c, v) -> c.m7Only = v)
            .add("i4InF7", false, c -> c.i4InF7, (c, v) -> c.i4InF7 = v)
            .add("fitShape", false, c -> c.fitShape, (c, v) -> c.fitShape = v)
            .add("stormBow", false, c -> c.stormBow, (c, v) -> c.stormBow = v)
            .add("stormBowTerminator", false, c -> c.stormBowTerminator, (c, v) -> c.stormBowTerminator = v)
            .add("stormBowWalk", false, c -> c.stormBowWalk, (c, v) -> c.stormBowWalk = v);

    private WitherAimSpotsConfig() {
    }

    public static WitherAimSpotsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        F7SpotsSplit.run();
        WitherAimSpotsConfig cfg = new WitherAimSpotsConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            BOOLS.load(cfg, obj);
            cfg.setMarkerSize(ConfigJson.getFloat(obj, "markerSize", AimSpot.DEFAULT_SIZE));
            cfg.standColor = ConfigJson.getInt(obj, "standColor", DEFAULT_STAND_COLOR);
            cfg.aimColor = ConfigJson.getInt(obj, "aimColor", DEFAULT_AIM_COLOR);
            cfg.setStormBowReleaseTicks(ConfigJson.getFloat(obj, "stormBowReleaseTicks", DEFAULT_RELEASE_TICKS));
            cfg.setStormBowWalkTicks(ConfigJson.getInt(obj, "stormBowWalkTicks", DEFAULT_WALK_TICKS));
            cfg.spots.load(obj);
        }
        instance = cfg;
        FeatureBits.changed();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        BOOLS.save(this, obj);
        obj.addProperty("markerSize", markerSize);
        obj.addProperty("standColor", standColor);
        obj.addProperty("aimColor", aimColor);
        obj.addProperty("stormBowReleaseTicks", stormBowReleaseTicks);
        obj.addProperty("stormBowWalkTicks", stormBowWalkTicks);
        spots.save(obj);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled && SkyblockGate.allows(); }
    public boolean isEnabledRaw() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; FeatureBits.changed(); }

    public boolean isShowNames() { return showNames; }
    public void setShowNames(boolean v) { showNames = v; }

    public boolean isShowDistance() { return showDistance; }
    public void setShowDistance(boolean v) { showDistance = v; }

    public boolean isAllClasses() { return allClasses; }
    public void setAllClasses(boolean v) { allClasses = v; }

    public boolean isCurrentPhaseOnly() { return currentPhaseOnly; }
    public void setCurrentPhaseOnly(boolean v) { currentPhaseOnly = v; }

    /** Spots only in M7 (the i4 one also in F7 while {@link #isI4InF7()}). */
    public boolean isM7Only() { return m7Only; }
    public void setM7Only(boolean v) { m7Only = v; }

    public boolean isI4InF7() { return i4InF7; }
    public void setI4InF7(boolean v) { i4InF7 = v; }

    /** A stand box takes the outline of the block it sits in (a slab half high); air keeps the full box. */
    public boolean isFitShape() { return fitShape; }
    public void setFitShape(boolean v) { fitShape = v; }

    public float getMarkerSize() { return markerSize; }
    public void setMarkerSize(float v) { markerSize = AimSpot.size(v); }

    public int getStandColor() { return standColor; }
    public void setStandColor(int v) { standColor = v; }

    public int getAimColor() { return aimColor; }
    public void setAimColor(int v) { aimColor = v; }

    public SpotList<AimSpot> spots() { return spots; }

    // ---- Storm Bow (cheat build) ----
    public boolean isStormBow() { return stormBow && BuildVariant.CHEAT_FEATURES_ENABLED && SkyblockGate.allows(); }
    public boolean getStormBowRaw() { return stormBow; }
    public void setStormBow(boolean v) { stormBow = v; FeatureBits.changed(); }

    public boolean isStormBowTerminator() { return stormBowTerminator; }
    public void setStormBowTerminator(boolean v) { stormBowTerminator = v; }

    public boolean isStormBowWalk() { return stormBowWalk; }
    public void setStormBowWalk(boolean v) { stormBowWalk = v; }

    public float getStormBowReleaseTicks() { return stormBowReleaseTicks; }
    /** Kept on a quarter-tick grid inside {@link #MIN_RELEASE_TICKS}..{@link #MAX_RELEASE_TICKS}. */
    public void setStormBowReleaseTicks(float v) {
        stormBowReleaseTicks = Math.max(MIN_RELEASE_TICKS, Math.min(MAX_RELEASE_TICKS, Math.round(v * 4f) / 4f));
    }

    public int getStormBowWalkTicks() { return stormBowWalkTicks; }
    public void setStormBowWalkTicks(int v) { stormBowWalkTicks = Math.max(1, Math.min(MAX_WALK_TICKS, v)); }
}
