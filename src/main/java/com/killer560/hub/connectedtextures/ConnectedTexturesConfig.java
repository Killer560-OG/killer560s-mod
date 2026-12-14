package com.killer560.hub.connectedtextures;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ClientChunks;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import net.minecraft.client.Minecraft;

import java.nio.file.Path;

/** Connected Textures settings, {@code killer560smod-connected-textures.json}: one switch. */
public final class ConnectedTexturesConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-connected-textures.json");
    /** Read by the chunk mesher threads. */
    static volatile boolean on;
    private static ConnectedTexturesConfig instance;

    private boolean enabled = false;

    private static final BoolFields<ConnectedTexturesConfig> BOOLS = new BoolFields<ConnectedTexturesConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v);

    private ConnectedTexturesConfig() {
    }

    public static ConnectedTexturesConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        ConnectedTexturesConfig cfg = new ConnectedTexturesConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            BOOLS.load(cfg, obj);
        }
        instance = cfg;
        apply(cfg.enabled);
    }

    public void save() {
        JsonObject obj = new JsonObject();
        BOOLS.save(this, obj);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled; }

    public void setEnabled(boolean v) {
        enabled = v;
        apply(v);
    }

    /** A change re-meshes what is in view, so the blocks redraw at once (a profile apply too). */
    private static void apply(boolean v) {
        if (on == v) {
            return;
        }
        on = v;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.level != null) {
            mc.execute(() -> ClientChunks.remeshView(mc));
        }
    }
}
