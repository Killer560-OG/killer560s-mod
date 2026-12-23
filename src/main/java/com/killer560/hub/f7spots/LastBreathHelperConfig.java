package com.killer560.hub.f7spots;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.file.Path;

/** Last Breath Helper's settings and the player's own dragon phase spots; the built-in ones are {@link AimSpots}. */
public final class LastBreathHelperConfig {

    static final Path CONFIG_PATH = ModPaths.config("killer560smod-lastbreathhelper.json");
    public static final int DEFAULT_SPOT_COLOR = 0xFF55FFFF;

    private static LastBreathHelperConfig instance;

    private boolean enabled = false;
    private boolean showNames = true;
    private boolean showDistance = false;
    private boolean allClasses = false;
    private boolean everyDragon = false;
    private boolean arrowStack = false;
    private float markerSize = AimSpot.DEFAULT_SIZE;
    private int spotColor = DEFAULT_SPOT_COLOR;
    private final SpotList<AimSpot> spots = AimSpot.list();

    private static final BoolFields<LastBreathHelperConfig> BOOLS = new BoolFields<LastBreathHelperConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("showNames", true, c -> c.showNames, (c, v) -> c.showNames = v)
            .add("showDistance", false, c -> c.showDistance, (c, v) -> c.showDistance = v)
            .add("allClasses", false, c -> c.allClasses, (c, v) -> c.allClasses = v)
            .add("everyDragon", false, c -> c.everyDragon, (c, v) -> c.everyDragon = v)
            .add("arrowStack", false, c -> c.arrowStack, (c, v) -> c.arrowStack = v);

    private LastBreathHelperConfig() {
    }

    public static LastBreathHelperConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        F7SpotsSplit.run();
        LastBreathHelperConfig cfg = new LastBreathHelperConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            BOOLS.load(cfg, obj);
            cfg.setMarkerSize(ConfigJson.getFloat(obj, "markerSize", AimSpot.DEFAULT_SIZE));
            cfg.spotColor = ConfigJson.getInt(obj, "spotColor", DEFAULT_SPOT_COLOR);
            cfg.spots.load(obj);
        }
        instance = cfg;
        FeatureBits.changed();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        BOOLS.save(this, obj);
        obj.addProperty("markerSize", markerSize);
        obj.addProperty("spotColor", spotColor);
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

    /** Off: only a dragon that is spawning or alive shows its spots. */
    public boolean isEveryDragon() { return everyDragon; }
    public void setEveryDragon(boolean v) { everyDragon = v; }

    public boolean isArrowStack() { return arrowStack; }
    public void setArrowStack(boolean v) { arrowStack = v; }

    public float getMarkerSize() { return markerSize; }
    public void setMarkerSize(float v) { markerSize = AimSpot.size(v); }

    /** The color of the player's own spots; a built-in one has its dragon's. */
    public int getSpotColor() { return spotColor; }
    public void setSpotColor(int v) { spotColor = v; }

    public SpotList<AimSpot> spots() { return spots; }
}
