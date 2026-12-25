package com.killer560.hub.autoupdate;

import com.killer560.hub.util.ConfigJson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Auto Update's settings: the master switch (on by default) and the channel it follows, Full Release (default) or Beta. Off is the switch, not a channel. */
public final class AutoUpdateConfig {

    /** Which GitHub release the updater follows. */
    public enum Channel {
        OFF("Off"),
        /** The newest non-prerelease release ({@code /releases/latest}). */
        FULL_RELEASE("Full Release"),
        /** The rolling "Latest Dev Build" pre-release (tag {@code dev-latest}) that dev-build.yml republishes. */
        BETA("Beta");

        public final String label;

        Channel(String label) {
            this.label = label;
        }

        public Channel next() {
            Channel[] all = values();
            return all[(ordinal() + 1) % all.length];
        }

        /** Parses a stored or typed name; {@code null} when it is not one. */
        public static Channel parse(String s) {
            if (s == null) {
                return null;
            }
            String k = s.trim().toUpperCase(Locale.ROOT).replace(' ', '_');
            for (Channel c : values()) {
                if (c.name().equals(k)) {
                    return c;
                }
            }
            return null;
        }
    }

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-autoupdate.json");

    private static AutoUpdateConfig instance;

    private Channel channel = Channel.FULL_RELEASE;
    /** The player stepped the channel himself; until then a picked jar may take Beta (every save writes the channel). */
    private boolean channelChosen;
    private boolean enabled = true;
    /** A jar built from a pick of modules: offer features newer than its build (FeaturePicks). */
    private boolean newFeatures = true;

    private AutoUpdateConfig() {
    }

    public static AutoUpdateConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        AutoUpdateConfig cfg = new AutoUpdateConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                if (obj.has("channel")) {
                    Channel c = Channel.parse(obj.get("channel").getAsString());
                    if (c != null) {
                        cfg.channel = c;
                    }
                }
                cfg.channelChosen = com.killer560.hub.util.ConfigJson.getBool(obj, "channelChosen", false);
                cfg.enabled = com.killer560.hub.util.ConfigJson.getBool(obj, "enabled", cfg.channel != Channel.OFF);
                cfg.newFeatures = com.killer560.hub.util.ConfigJson.getBool(obj, "newFeatures", true);
                if (cfg.channel == Channel.OFF) {
                    cfg.channel = Channel.FULL_RELEASE;
                }
            } catch (Exception ignored) {
                // A broken file reads as the defaults, like every other config.
            }
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("channel", channel.name());
        obj.addProperty("channelChosen", channelChosen);
        obj.addProperty("enabled", enabled);
        obj.addProperty("newFeatures", newFeatures);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public Channel getChannel() {
        return channel;
    }

    public boolean isChannelChosen() {
        return channelChosen;
    }

    /** Never Off: Off is {@link #setEnabled(boolean) the switch} now. */
    public void setChannel(Channel channel) {
        this.channel = channel == null || channel == Channel.OFF ? Channel.FULL_RELEASE : channel;
        channelChosen = true;
    }

    /** The channel moved {@code dir} steps through Full Release and Beta (Off is the switch, not a channel). */
    public static Channel stepChannel(Channel current, int dir) {
        Channel[] ring = {Channel.FULL_RELEASE, Channel.BETA};
        int i = current == Channel.BETA ? 1 : 0;
        return ring[Math.floorMod(i + dir, ring.length)];
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isNewFeatures() {
        return newFeatures;
    }

    public void setNewFeatures(boolean on) {
        this.newFeatures = on;
    }

    /** What the updater follows: the channel, or Off while the switch is off. */
    public Channel effectiveChannel() {
        return enabled ? channel : Channel.OFF;
    }

    /** The staging folder: downloaded jars, staged.json / installed.json and the helper's log. */
    public static Path stagingDir() {
        return ModPaths.config("killer560smod-autoupdate-staging");
    }
}
