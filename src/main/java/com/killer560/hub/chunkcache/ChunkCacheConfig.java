package com.killer560.hub.chunkcache;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/** Persisted Chunk Cache settings - see {@link ChunkCacheManager}. */
public final class ChunkCacheConfig {

    public static final int MIN_CHUNKS = 500;
    public static final int MAX_CHUNKS = 20000;
    public static final int DEFAULT_CHUNKS = 4000;

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-chunkcache.json");

    private static ChunkCacheConfig instance;

    /** Default ON. */
    private boolean enabled = true;
    private int maxChunks = DEFAULT_CHUNKS;

    private ChunkCacheConfig() {
    }

    public static ChunkCacheConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        ChunkCacheConfig cfg = new ChunkCacheConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            // One-time switch-on for files written before the default changed (marked by defaultOnV1).
            cfg.enabled = obj.has("defaultOnV1") ? ConfigJson.getBool(obj, "enabled", true) : true;
            cfg.setMaxChunks(ConfigJson.getInt(obj, "maxChunks", DEFAULT_CHUNKS));
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("maxChunks", maxChunks);
        obj.addProperty("defaultOnV1", true);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Gated by "Skyblock Only" like every other feature getter - the settings screen still sees the raw value. */
    public boolean isEnabled() {
        return enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isEnabledRaw() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxChunks() {
        return maxChunks;
    }

    public void setMaxChunks(int maxChunks) {
        this.maxChunks = Math.max(MIN_CHUNKS, Math.min(MAX_CHUNKS, maxChunks));
    }
}
