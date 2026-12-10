package com.killer560.hub.secretwaypoints;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Secret Waypoints settings, see {@link SecretWaypointsFeature}. */
public final class SecretWaypointsConfig {

    public enum Style { FILL, OUTLINE, FILL_OUTLINE }

    /** FULL_BLOCK is the 1x1x1 block the secret sits in; HITBOX is the real hitbox of the chest, item or bat. */
    public enum BoxSize { FULL_BLOCK, HITBOX }

    /** Which route Community Routes draws: his own saved Auto Routes route, the downloaded one, or his own where he has one. */
    public enum RouteSource { PREBUILT, MINE, MINE_FIRST }

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-secretwaypoints.json");

    /** Blocks: how far the renderer draws a waypoint (fixed, not a setting). */
    public static final int MAX_RENDER_DISTANCE = 256;

    private static SecretWaypointsConfig instance;

    private boolean enabled = false;
    private Style style = Style.FILL_OUTLINE;
    private float lineWidth = 2f;
    private boolean throughWalls = true;
    private BoxSize boxSize = BoxSize.HITBOX;
    // Public so the color pickers can offer "Set Default".
    public static final int DEFAULT_CHEST_COLOR = 0xFF00FF00;
    public static final int DEFAULT_ITEM_COLOR = 0xFF0086FF;
    public static final int DEFAULT_WITHER_COLOR = 0xFF000000;
    public static final int DEFAULT_BAT_COLOR = 0xFF8B4513;
    public static final int DEFAULT_REDSTONE_KEY_COLOR = 0xFFFF0000;
    private int chestColor = DEFAULT_CHEST_COLOR;
    private int itemColor = DEFAULT_ITEM_COLOR;
    private int witherColor = DEFAULT_WITHER_COLOR;
    private int batColor = DEFAULT_BAT_COLOR;
    private int redstoneKeyColor = DEFAULT_REDSTONE_KEY_COLOR;
    /** Levers are highlighted only during clear; the default collides with none of the five colors above. */
    public static final int DEFAULT_LEVER_COLOR = 0xFFFFA500;
    private int leverColor = DEFAULT_LEVER_COLOR;
    /** Draw the secret's name (Chest, Item, Bat, Wither Essence, Redstone Key, Lever) above its waypoint. */
    private boolean showNames = false;
    /** Found by {@link CryptScanner}, not the room database (which only has a crypt count). */
    private boolean showCrypts = false;
    private boolean showPrinces = false;
    /** Colors that collide with none of the six secret types: purple for a crypt, gold for the golden crypt. */
    public static final int DEFAULT_CRYPT_COLOR = 0xFFAA00FF;
    public static final int DEFAULT_PRINCE_COLOR = 0xFFFFD700;
    private int cryptColor = DEFAULT_CRYPT_COLOR;
    private int princeColor = DEFAULT_PRINCE_COLOR;
    /** Five crypts is the most the score counts, and the prince's bonus comes once a run. */
    private boolean hideCryptsAfterFive = true;
    private boolean hidePrincesAfterOne = true;
    /** Premade per-room routes (see {@link CommunityRoutes}); on by default, shown while Secret Waypoints is on. */
    private boolean communityRoutes = true;
    private RouteSource routeSource = RouteSource.MINE_FIRST;

    private SecretWaypointsConfig() {
    }

    public static SecretWaypointsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new SecretWaypointsConfig();
            SecretWaypointsFeature.invalidateCache();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            SecretWaypointsConfig cfg = new SecretWaypointsConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.style = ConfigJson.getEnum(obj, "style", Style.class, Style.FILL_OUTLINE);
            cfg.setLineWidth(ConfigJson.getFloat(obj, "lineWidth", 2f));
            cfg.throughWalls = ConfigJson.getBool(obj, "throughWalls", true);
            cfg.boxSize = ConfigJson.getEnum(obj, "boxSize", BoxSize.class, BoxSize.HITBOX);
            cfg.showNames = ConfigJson.getBool(obj, "showNames", false);
            cfg.chestColor = ConfigJson.getInt(obj, "chestColor", cfg.chestColor);
            cfg.itemColor = ConfigJson.getInt(obj, "itemColor", cfg.itemColor);
            cfg.witherColor = ConfigJson.getInt(obj, "witherColor", cfg.witherColor);
            cfg.batColor = ConfigJson.getInt(obj, "batColor", cfg.batColor);
            cfg.redstoneKeyColor = ConfigJson.getInt(obj, "redstoneKeyColor", cfg.redstoneKeyColor);
            cfg.leverColor = ConfigJson.getInt(obj, "leverColor", cfg.leverColor);
            cfg.showCrypts = ConfigJson.getBool(obj, "showCrypts", false);
            cfg.showPrinces = ConfigJson.getBool(obj, "showPrinces", false);
            cfg.cryptColor = ConfigJson.getInt(obj, "cryptColor", cfg.cryptColor);
            cfg.princeColor = ConfigJson.getInt(obj, "princeColor", cfg.princeColor);
            cfg.hideCryptsAfterFive = ConfigJson.getBool(obj, "hideCryptsAfterFive", true);
            cfg.hidePrincesAfterOne = ConfigJson.getBool(obj, "hidePrincesAfterOne", true);
            cfg.communityRoutes = ConfigJson.getBool(obj, "communityRoutes", true);
            cfg.routeSource = ConfigJson.getEnum(obj, "routeSource", RouteSource.class, RouteSource.MINE_FIRST);
            if (!obj.has("noammDefaultsV1")) {
                // One-time: older files saved the old colors and Full Block size; move them onto the new defaults.
                SecretWaypointsConfig fresh = new SecretWaypointsConfig();
                cfg.chestColor = fresh.chestColor;
                cfg.itemColor = fresh.itemColor;
                cfg.witherColor = fresh.witherColor;
                cfg.batColor = fresh.batColor;
                cfg.redstoneKeyColor = fresh.redstoneKeyColor;
                cfg.boxSize = BoxSize.HITBOX;
            } else if (!obj.has("colorPassV2")) {
                // One-time: move chest (old magenta) and bat (old green) only if still the old default.
                if (cfg.chestColor == 0xFFFF00FF) {
                    cfg.chestColor = 0xFF00FF00;
                }
                if (cfg.batColor == 0xFF00FF00) {
                    cfg.batColor = 0xFF8B4513;
                }
            }
            instance = cfg;
        } catch (Exception e) {
            instance = new SecretWaypointsConfig();
        }
        SecretWaypointsFeature.invalidateCache();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("style", style.name());
        obj.addProperty("lineWidth", lineWidth);
        obj.addProperty("throughWalls", throughWalls);
        obj.addProperty("boxSize", boxSize.name());
        obj.addProperty("showNames", showNames);
        obj.addProperty("noammDefaultsV1", true);
        obj.addProperty("colorPassV2", true);
        obj.addProperty("chestColor", chestColor);
        obj.addProperty("itemColor", itemColor);
        obj.addProperty("witherColor", witherColor);
        obj.addProperty("batColor", batColor);
        obj.addProperty("redstoneKeyColor", redstoneKeyColor);
        obj.addProperty("leverColor", leverColor);
        obj.addProperty("showCrypts", showCrypts);
        obj.addProperty("showPrinces", showPrinces);
        obj.addProperty("cryptColor", cryptColor);
        obj.addProperty("princeColor", princeColor);
        obj.addProperty("hideCryptsAfterFive", hideCryptsAfterFive);
        obj.addProperty("hidePrincesAfterOne", hidePrincesAfterOne);
        obj.addProperty("communityRoutes", communityRoutes);
        obj.addProperty("routeSource", routeSource.name());
        ConfigJson.write(CONFIG_PATH, obj);
        // Every setting feeds the cached waypoint snapshot.
        SecretWaypointsFeature.invalidateCache();
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public float getLineWidth() { return lineWidth; }

    public void setLineWidth(float w) { this.lineWidth = Math.max(1f, Math.min(6f, w)); }

    public Style getStyle() { return style; }

    public void setStyle(Style style) { this.style = style; }

    public boolean isThroughWalls() { return throughWalls; }

    public void setThroughWalls(boolean throughWalls) { this.throughWalls = throughWalls; }

    public BoxSize getBoxSize() { return boxSize; }

    public void setBoxSize(BoxSize boxSize) { this.boxSize = boxSize; }

    public boolean isShowNames() { return showNames; }

    public void setShowNames(boolean v) { showNames = v; }

    public int getChestColor() { return chestColor; }

    public void setChestColor(int argb) { chestColor = argb; }

    public int getItemColor() { return itemColor; }

    public void setItemColor(int argb) { itemColor = argb; }

    public int getWitherColor() { return witherColor; }

    public void setWitherColor(int argb) { witherColor = argb; }

    public int getBatColor() { return batColor; }

    public void setBatColor(int argb) { batColor = argb; }

    public int getRedstoneKeyColor() { return redstoneKeyColor; }

    public void setRedstoneKeyColor(int argb) { redstoneKeyColor = argb; }

    public int getLeverColor() { return leverColor; }

    public void setLeverColor(int argb) { leverColor = argb; }

    public boolean isShowCrypts() { return showCrypts; }

    public void setShowCrypts(boolean v) { showCrypts = v; }

    public boolean isShowPrinces() { return showPrinces; }

    public void setShowPrinces(boolean v) { showPrinces = v; }

    public int getCryptColor() { return cryptColor; }

    public void setCryptColor(int argb) { cryptColor = argb; }

    public int getPrinceColor() { return princeColor; }

    public void setPrinceColor(int argb) { princeColor = argb; }

    /** Stop drawing crypts once the tab list's "Crypts:" reaches 5. */
    public boolean isHideCryptsAfterFive() { return hideCryptsAfterFive; }

    public void setHideCryptsAfterFive(boolean v) { hideCryptsAfterFive = v; }

    /** Stop drawing princes once "A Prince falls" has been said this run. */
    public boolean isHidePrincesAfterOne() { return hidePrincesAfterOne; }

    public void setHidePrincesAfterOne(boolean v) { hidePrincesAfterOne = v; }

    public boolean isCommunityRoutes() { return communityRoutes; }

    public void setCommunityRoutes(boolean v) { communityRoutes = v; }
    public RouteSource getRouteSource() { return routeSource; }
    public void setRouteSource(RouteSource v) { routeSource = v; }
}
