package com.killer560.hub.f7spots;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.file.Path;

/** Standing Spots' settings and the player's own spots; the built-in one is {@link WalkWaypoint#BUILT_IN}. */
public final class StandingSpotsConfig {

    static final Path CONFIG_PATH = ModPaths.config("killer560smod-standingspots.json");
    public static final int DEFAULT_COLOR = 0xFFFFA040;

    private static StandingSpotsConfig instance;

    private boolean enabled = false;
    private boolean showNames = true;
    private boolean showDistance = true;
    private boolean currentPhaseOnly = true;
    private boolean fitShape = false;
    private int color = DEFAULT_COLOR;
    private final SpotList<WalkWaypoint> spots = WalkWaypoint.list();

    private static final BoolFields<StandingSpotsConfig> BOOLS = new BoolFields<StandingSpotsConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("showNames", true, c -> c.showNames, (c, v) -> c.showNames = v)
            .add("showDistance", true, c -> c.showDistance, (c, v) -> c.showDistance = v)
            .add("currentPhaseOnly", true, c -> c.currentPhaseOnly, (c, v) -> c.currentPhaseOnly = v)
            .add("fitShape", false, c -> c.fitShape, (c, v) -> c.fitShape = v);

    private StandingSpotsConfig() {
    }

    public static StandingSpotsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        F7SpotsSplit.run();
        StandingSpotsConfig cfg = new StandingSpotsConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            BOOLS.load(cfg, obj);
            cfg.color = ConfigJson.getInt(obj, "color", DEFAULT_COLOR);
            cfg.spots.load(obj);
        }
        instance = cfg;
        FeatureBits.changed();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        BOOLS.save(this, obj);
        obj.addProperty("color", color);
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

    public boolean isCurrentPhaseOnly() { return currentPhaseOnly; }
    public void setCurrentPhaseOnly(boolean v) { currentPhaseOnly = v; }

    /** The box takes the outline of the block it sits in (a slab half high); air keeps the full box. */
    public boolean isFitShape() { return fitShape; }
    public void setFitShape(boolean v) { fitShape = v; }

    public int getColor() { return color; }
    public void setColor(int v) { color = v; }

    public SpotList<WalkWaypoint> spots() { return spots; }
}
