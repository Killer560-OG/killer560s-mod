package com.killer560.hub.bazaar;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/**
 * The unified Bazaar screen's own settings (older ones stay in {@code auction.AuctionConfig}). {@link #followUpClick}: after HIS click on a product the screen sends {@code /bz <name>} and clicks the one matching result for him (ON by default).
 * {@link #hideHuds}: no HUD layer draws while the Bazaar screen is open (ON by default).
 */
public final class BazaarConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-bazaar.json");

    private static BazaarConfig instance;

    private boolean followUpClick = true;
    private boolean hideHuds = true;

    private BazaarConfig() {
    }

    public static synchronized BazaarConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static synchronized void load() {
        BazaarConfig cfg = new BazaarConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.followUpClick = ConfigJson.getBool(obj, "followUpClick", true);
            cfg.hideHuds = ConfigJson.getBool(obj, "hideHuds", true);
        }
        instance = cfg;
    }

    public synchronized void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("followUpClick", followUpClick);
        obj.addProperty("hideHuds", hideHuds);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public synchronized boolean isFollowUpClick() {
        return followUpClick;
    }

    public synchronized void setFollowUpClick(boolean v) {
        followUpClick = v;
    }

    public synchronized boolean isHideHuds() {
        return hideHuds;
    }

    public synchronized void setHideHuds(boolean v) {
        hideHuds = v;
    }
}
