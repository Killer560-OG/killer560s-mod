package com.killer560.hub.phonelink;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** The Phone App card's switches. What a phone may do is off by default. The pairings live apart, in {@link PhoneStore}. */
public final class PhoneConfig {

    private static final Path FILE = ModPaths.config("killer560smod-phonelink.json");
    private static final BoolFields<PhoneConfig> FIELDS = new BoolFields<PhoneConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("control", false, c -> c.control, (c, v) -> c.control = v)
            .add("chat", false, c -> c.chat, (c, v) -> c.chat = v)
            .add("play", false, c -> c.play, (c, v) -> c.play = v)
            .add("port", false, c -> c.port, (c, v) -> c.port = v)
            .add("closeAway", true, c -> c.closeAway, (c, v) -> c.closeAway = v);

    private static volatile PhoneConfig instance;

    private volatile boolean enabled, control, chat, play, port, closeAway = true;

    private PhoneConfig() {
    }

    public static PhoneConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        PhoneConfig cfg = new PhoneConfig();
        JsonObject o = ConfigJson.read(FILE);
        if (o != null) {
            FIELDS.load(cfg, o);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject o = new JsonObject();
        FIELDS.save(this, o);
        ConfigJson.write(FILE, o);
    }

    /** What a phone may do is switched on at the PC: one that plays can only switch it off, by a key too. */
    private static boolean may(boolean on, boolean was) { return on && (was || !PhoneInput.playing()); }

    public boolean isEnabled() { return enabled; }

    public void setEnabled(boolean on) { enabled = may(on, enabled); }

    public boolean isControl() { return control; }

    public void setControl(boolean on) { control = may(on, control); }

    public boolean isChat() { return chat; }

    public void setChat(boolean on) { chat = may(on, chat); }

    public boolean isPlay() { return play; }

    public void setPlay(boolean on) { play = may(on, play); }

    public boolean isPort() { return port; }

    public void setPort(boolean on) { port = may(on, port); }

    public boolean isCloseAway() { return closeAway; }

    public void setCloseAway(boolean on) { closeAway = may(on, closeAway); }
}
