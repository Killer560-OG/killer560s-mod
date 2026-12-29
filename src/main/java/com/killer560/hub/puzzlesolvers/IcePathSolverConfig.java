package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/** Persisted Ice Path (silverfish) Solver settings - see {@link IcePathSolverFeature}. Ships disabled. */
public final class IcePathSolverConfig extends SolverConfigBase {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-icepathsolver.json");

    private static IcePathSolverConfig instance;

    private boolean showNextBox = true;
    private boolean showHitbox = false;
    private boolean hideSilverfish = false;
    private HitboxStyle hitboxStyle = HitboxStyle.OUTLINE;

    /** How the silverfish hitbox box is drawn; OUTLINE is what it always drew. */
    public enum HitboxStyle {
        FILL("Fill"), OUTLINE("Outline"), FILL_OUTLINE("Fill + Outline");

        public final String label;

        HitboxStyle(String label) {
            this.label = label;
        }

        public boolean fills() { return this != OUTLINE; }

        public boolean outlines() { return this != FILL; }
    }

    @Override String room() { return "Ice Path"; }

    private IcePathSolverConfig() {
    }

    public static IcePathSolverConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        IcePathSolverConfig cfg = new IcePathSolverConfig();
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.showNextBox = ConfigJson.getBool(obj, "showNextBox", true);
            cfg.showHitbox = ConfigJson.getBool(obj, "showHitbox", false);
            cfg.hideSilverfish = ConfigJson.getBool(obj, "hideSilverfish", false);
            cfg.hitboxStyle = ConfigJson.getEnum(obj, "hitboxStyle", HitboxStyle.class, HitboxStyle.OUTLINE);
        }
        instance = cfg;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("showNextBox", showNextBox);
        obj.addProperty("showHitbox", showHitbox);
        obj.addProperty("hideSilverfish", hideSilverfish);
        obj.addProperty("hitboxStyle", hitboxStyle.name());
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isShowNextBox() { return showNextBox; }

    public void setShowNextBox(boolean showNextBox) { this.showNextBox = showNextBox; }

    public boolean isShowHitbox() { return showHitbox; }

    public void setShowHitbox(boolean showHitbox) { this.showHitbox = showHitbox; }

    public boolean isHideSilverfish() { return hideSilverfish; }

    public void setHideSilverfish(boolean hideSilverfish) { this.hideSilverfish = hideSilverfish; }

    public HitboxStyle getHitboxStyle() { return hitboxStyle; }

    public void setHitboxStyle(HitboxStyle hitboxStyle) { this.hitboxStyle = hitboxStyle; }
}
