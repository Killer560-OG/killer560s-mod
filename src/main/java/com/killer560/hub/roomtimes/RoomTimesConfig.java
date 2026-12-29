package com.killer560.hub.roomtimes;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Room Times settings: the switch, the timer on the HUD and the chat lines. The times themselves are {@link RoomRecords}. */
public final class RoomTimesConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-roomtimes.json");
    private static final BoolFields<RoomTimesConfig> BOOLS = new BoolFields<RoomTimesConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("hud", false, c -> c.hud, (c, v) -> c.hud = v)
            .add("newBest", true, c -> c.newBest, (c, v) -> c.newBest = v)
            .add("everyRoom", false, c -> c.everyRoom, (c, v) -> c.everyRoom = v);

    private static RoomTimesConfig instance;

    private boolean enabled, hud, newBest = true, everyRoom;

    public static RoomTimesConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        RoomTimesConfig c = new RoomTimesConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            BOOLS.load(c, o);
        }
        instance = c;
    }

    public void save() {
        JsonObject o = new JsonObject();
        BOOLS.save(this, o);
        ConfigJson.write(CONFIG_PATH, o);
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }

    public boolean isHud() { return hud; }
    public void setHud(boolean v) { hud = v; }

    public boolean isNewBest() { return newBest; }
    public void setNewBest(boolean v) { newBest = v; }

    public boolean isEveryRoom() { return everyRoom; }
    public void setEveryRoom(boolean v) { everyRoom = v; }
}
