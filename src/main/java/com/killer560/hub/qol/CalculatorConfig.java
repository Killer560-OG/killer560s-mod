package com.killer560.hub.qol;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Calculator settings (see {@link CalculatorFeature}). Everything is off by default. Not Skyblock-gated: it is a calculator. */
public final class CalculatorConfig {

    static final Path CONFIG_PATH = ModPaths.config("killer560smod-qol-calculator.json");

    private static CalculatorConfig instance;

    private boolean enabled = false;
    private boolean command = false;
    private boolean signPreview = false;

    private CalculatorConfig() {
    }

    public static CalculatorConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        CalculatorConfig c = new CalculatorConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            c.enabled = ConfigJson.getBool(o, "enabled", false);
            c.command = ConfigJson.getBool(o, "command", false);
            c.signPreview = ConfigJson.getBool(o, "signPreview", false);
        }
        instance = c;
        FeatureBits.changed();
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("command", command);
        o.addProperty("signPreview", signPreview);
        ConfigJson.write(CONFIG_PATH, o);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
        FeatureBits.changed();
    }

    public boolean isCommand() {
        return command;
    }

    public void setCommand(boolean v) {
        command = v;
    }

    public boolean isSignPreview() {
        return signPreview;
    }

    public void setSignPreview(boolean v) {
        signPreview = v;
    }
}
