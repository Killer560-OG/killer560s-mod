package com.killer560.hub.supporters;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/**
 * Cosmetics tab settings. The show and share switches ship ON (a deliberate exception to "new features default OFF").
 * The model width/height/thickness have no relay equivalent and stay purely local
 * ({@code CosmeticsModelShapeMixin}). Who is a supporter comes from the relay ({@link SupportersCache}), not here.
 */
public final class SupportersConfig {

    public static final float MIN_MODEL_DIMENSION = 0.5f;
    public static final float MAX_MODEL_DIMENSION = 2.0f;
    public static final float MIN_PLAYER_SIZE = 0.05f;
    public static final float MAX_PLAYER_SIZE = 2.0f;

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-supporters.json");

    private static SupportersConfig instance;
    private static volatile int version = 0;

    /** Whether other supporters' shared names and sizes are shown; the old single {@code customCosmeticsEnabled} loads into both. */
    private boolean showSupporterNames = true;
    private boolean showSupporterSizes = true;
    private boolean shareIfSupporter = true;
    private float modelWidth = 1.0f;
    private float modelHeight = 1.0f;
    private float modelThickness = 1.0f;
    /** Your own size: applied locally, and shared while Share if Supporter is on and the account is linked. */
    private float ownScale = 1.0f;
    /** A local size multiplier for every OTHER real player's model; never shared. */
    private float othersScale = 1.0f;
    /** Your own nametag in both third-person views (never first person). */
    private boolean ownNameInF5 = false;
    /** Your Trail goes out with your shared cosmetics (linked supporters, while Share if Supporter is on). */
    private boolean shareTrail = true;
    private boolean showOthersTrails = true;
    /** A {@code MobSkins} id, or "" for your normal player; shared like the name. */
    private String ownMob = "";
    /** Off draws and shares your normal player but keeps the chosen mob. */
    private boolean playAsMob = true;
    /** Draw other supporters as their shared mob (never inside a dungeon). */
    private boolean showOthersMobs = true;

    private SupportersConfig() {
    }

    public static SupportersConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static int version() { return version; }

    public static void load() {
        SupportersConfig cfg = new SupportersConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            boolean legacy = ConfigJson.getBool(obj, "customCosmeticsEnabled", true);
            cfg.showSupporterNames = ConfigJson.getBool(obj, "showSupporterNames", legacy);
            cfg.showSupporterSizes = ConfigJson.getBool(obj, "showSupporterSizes", legacy);
            cfg.shareIfSupporter = ConfigJson.getBool(obj, "shareIfSupporter", true);
            cfg.modelWidth = clamp(ConfigJson.getFloat(obj, "modelWidth", 1.0f));
            cfg.modelHeight = clamp(ConfigJson.getFloat(obj, "modelHeight", 1.0f));
            cfg.modelThickness = clamp(ConfigJson.getFloat(obj, "modelThickness", 1.0f));
            cfg.ownScale = clampSize(ConfigJson.getFloat(obj, "ownScale", 1.0f));
            cfg.othersScale = clampSize(ConfigJson.getFloat(obj, "othersScale", 1.0f));
            cfg.ownNameInF5 = ConfigJson.getBool(obj, "ownNameInF5", false);
            cfg.shareTrail = ConfigJson.getBool(obj, "shareTrail", true);
            cfg.showOthersTrails = ConfigJson.getBool(obj, "showOthersTrails", true);
            cfg.ownMob = cleanMob(ConfigJson.getString(obj, "ownMob", ""));
            cfg.playAsMob = ConfigJson.getBool(obj, "playAsMob", true);
            cfg.showOthersMobs = ConfigJson.getBool(obj, "showOthersMobs", true);
        }
        instance = cfg;
        version++;
    }

    public void save() {
        version++;
        JsonObject obj = new JsonObject();
        obj.addProperty("showSupporterNames", showSupporterNames);
        obj.addProperty("showSupporterSizes", showSupporterSizes);
        // Kept so an older jar reading this file still gets a sensible on/off.
        obj.addProperty("customCosmeticsEnabled", showSupporterNames || showSupporterSizes);
        obj.addProperty("shareIfSupporter", shareIfSupporter);
        obj.addProperty("modelWidth", modelWidth);
        obj.addProperty("modelHeight", modelHeight);
        obj.addProperty("modelThickness", modelThickness);
        obj.addProperty("ownScale", ownScale);
        obj.addProperty("othersScale", othersScale);
        obj.addProperty("ownNameInF5", ownNameInF5);
        obj.addProperty("shareTrail", shareTrail);
        obj.addProperty("showOthersTrails", showOthersTrails);
        obj.addProperty("ownMob", ownMob);
        obj.addProperty("playAsMob", playAsMob);
        obj.addProperty("showOthersMobs", showOthersMobs);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public void setCustomCosmeticsEnabled(boolean value) {
        this.showSupporterNames = value;
        this.showSupporterSizes = value;
        version++;
    }

    public boolean isShowSupporterNames() { return showSupporterNames; }

    public void setShowSupporterNames(boolean value) {
        this.showSupporterNames = value;
        version++;
    }

    public boolean isShowSupporterSizes() { return showSupporterSizes; }

    public void setShowSupporterSizes(boolean value) {
        this.showSupporterSizes = value;
        version++;
    }

    public boolean isShareIfSupporter() { return shareIfSupporter; }

    public void setShareIfSupporter(boolean value) {
        this.shareIfSupporter = value;
        version++;
    }

    public float getModelWidth() { return modelWidth; }

    public void setModelWidth(float value) {
        this.modelWidth = clamp(value);
        version++;
    }

    public float getModelHeight() { return modelHeight; }

    public void setModelHeight(float value) {
        this.modelHeight = clamp(value);
        version++;
    }

    public float getModelThickness() { return modelThickness; }

    public void setModelThickness(float value) {
        this.modelThickness = clamp(value);
        version++;
    }

    public float getOwnScale() { return ownScale; }

    public void setOwnScale(float value) {
        this.ownScale = clampSize(value);
        version++;
    }

    public float getOthersScale() { return othersScale; }

    public void setOthersScale(float value) {
        this.othersScale = clampSize(value);
        version++;
    }

    public boolean isOwnNameInF5() { return ownNameInF5; }

    public void setOwnNameInF5(boolean value) {
        this.ownNameInF5 = value;
        version++;
    }

    public boolean isShareTrail() { return shareTrail; }

    public void setShareTrail(boolean value) {
        this.shareTrail = value;
        version++;
    }

    public boolean isShowOthersTrails() { return showOthersTrails; }

    public void setShowOthersTrails(boolean value) {
        this.showOthersTrails = value;
        version++;
    }

    public String getOwnMob() { return ownMob; }

    /** "" while Play as Mob is off, otherwise {@link #getOwnMob()}. */
    public String getActiveOwnMob() { return playAsMob ? ownMob : ""; }

    public boolean isPlayAsMob() { return playAsMob; }

    public void setPlayAsMob(boolean value) {
        this.playAsMob = value;
        version++;
    }

    public void setOwnMob(String value) {
        this.ownMob = cleanMob(value);
        version++;
    }

    public boolean isShowOthersMobs() { return showOthersMobs; }

    public void setShowOthersMobs(boolean value) {
        this.showOthersMobs = value;
        version++;
    }

    private static String cleanMob(String id) {
        String ok = com.killer560.hub.mobskin.MobSkins.sanitize(id);
        return ok == null ? "" : ok;
    }

    private static float clampSize(float v) {
        if (Float.isNaN(v)) return 1.0f;
        return v < MIN_PLAYER_SIZE ? MIN_PLAYER_SIZE : (v > MAX_PLAYER_SIZE ? MAX_PLAYER_SIZE : v);
    }

    /** Puts width/height/thickness and both sizes back to 1.0x; the feature toggles stay. */
    public void resetModelShape() {
        modelWidth = modelHeight = modelThickness = 1.0f;
        ownScale = othersScale = 1.0f;
        version++;
    }

    private static float clamp(float v) {
        if (Float.isNaN(v)) return 1.0f;
        return v < MIN_MODEL_DIMENSION ? MIN_MODEL_DIMENSION : (v > MAX_MODEL_DIMENSION ? MAX_MODEL_DIMENSION : v);
    }
}
