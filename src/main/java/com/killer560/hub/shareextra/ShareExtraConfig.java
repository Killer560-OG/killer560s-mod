package com.killer560.hub.shareextra;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Share Extra Data's settings and its small upload state. OFF in a fresh file: only the first-launch tour (an answer, or
 * skipping it) turns it on, like Auto Crash Reports. A profile someone else made never changes any of it
 * (ProfileManager's import-locked fields).
 */
public final class ShareExtraConfig {

    static final Path CONFIG_PATH = ModPaths.config("killer560smod-shareextra.json");
    /** At most this many wishes keep their last upload day. */
    private static final int KEEP_DAYS = 32;

    private static ShareExtraConfig instance;

    private boolean enabled;
    private boolean shareIdent;
    /** Names of players seen in lobbies. On with the main switch, but only for a player who has read that they are part of it. */
    private boolean shareNames;
    /** That player has: they turned something here on or off since names are part of it, or got the one chat line about it. */
    private boolean namesKnown;
    /** Turned on by skipping the tour and the chat notice not yet shown. */
    private boolean skipNotice;
    private long lastFetchMs;
    private long lastUploadMs;
    private String lastUploadWish = "";
    /** Wish id -> epoch day of its last upload (one a day). */
    private final Map<String, Long> uploadDay = new LinkedHashMap<>();

    private ShareExtraConfig() {
    }

    public static synchronized ShareExtraConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        ShareExtraConfig cfg = new ShareExtraConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        cfg.enabled = ConfigJson.getBool(o, "enabled", false);
        cfg.shareIdent = ConfigJson.getBool(o, "shareIdent", false);
        cfg.shareNames = ConfigJson.getBool(o, "shareNames", false);
        cfg.namesKnown = ConfigJson.getBool(o, "namesKnown", false);
        cfg.skipNotice = ConfigJson.getBool(o, "skipNotice", false);
        cfg.lastFetchMs = ConfigJson.getLong(o, "lastFetchMs", 0);
        cfg.lastUploadMs = ConfigJson.getLong(o, "lastUploadMs", 0);
        cfg.lastUploadWish = ConfigJson.getString(o, "lastUploadWish", "");
        JsonObject days = ConfigJson.getObject(o, "uploadDay");
        if (days != null) {
            for (Map.Entry<String, JsonElement> e : days.entrySet()) {
                if (cfg.uploadDay.size() < KEEP_DAYS && e.getValue().isJsonPrimitive()) {
                    cfg.uploadDay.put(e.getKey(), e.getValue().getAsLong());
                }
            }
        }
        synchronized (ShareExtraConfig.class) {
            instance = cfg;
        }
        ShareExtra.configChanged();
    }

    public synchronized void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("shareIdent", shareIdent);
        o.addProperty("shareNames", shareNames);
        o.addProperty("namesKnown", namesKnown);
        o.addProperty("skipNotice", skipNotice);
        o.addProperty("lastFetchMs", lastFetchMs);
        o.addProperty("lastUploadMs", lastUploadMs);
        o.addProperty("lastUploadWish", lastUploadWish);
        JsonObject days = new JsonObject();
        uploadDay.forEach(days::addProperty);
        o.add("uploadDay", days);
        ConfigJson.write(CONFIG_PATH, o);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean on) {
        enabled = on;
        if (on && !namesKnown) {
            shareNames = true;
            namesKnown = true;
        }
        ShareExtra.configChanged();
    }

    public boolean isShareIdent() {
        return shareIdent;
    }

    public void setShareIdent(boolean on) {
        shareIdent = on;
    }

    public boolean isShareNames() {
        return shareNames;
    }

    public void setShareNames(boolean on) {
        shareNames = on;
        namesKnown = true;
        ShareExtra.configChanged();
    }

    boolean isNamesKnown() {
        return namesKnown;
    }

    public boolean isSkipNotice() {
        return skipNotice;
    }

    public void setSkipNotice(boolean on) {
        skipNotice = on;
    }

    synchronized long lastFetchMs() {
        return lastFetchMs;
    }

    synchronized void setLastFetchMs(long ms) {
        lastFetchMs = ms;
    }

    public synchronized long lastUploadMs() {
        return lastUploadMs;
    }

    public synchronized String lastUploadWish() {
        return lastUploadWish;
    }

    synchronized long uploadDay(String wish) {
        return uploadDay.getOrDefault(wish, Long.MIN_VALUE);
    }

    synchronized void noteUpload(String wish, long day, long nowMs, boolean sent) {
        uploadDay.remove(wish);
        uploadDay.put(wish, day);
        while (uploadDay.size() > KEEP_DAYS) {
            uploadDay.remove(uploadDay.keySet().iterator().next());
        }
        if (sent) {
            lastUploadMs = nowMs;
            lastUploadWish = wish;
        }
    }

    synchronized void clearUploadState() {
        uploadDay.clear();
        lastUploadMs = 0;
        lastUploadWish = "";
    }
}
