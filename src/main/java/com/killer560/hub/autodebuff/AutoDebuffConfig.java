package com.killer560.hub.autodebuff;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Settings for {@link AutoDebuffFeature}. Everything persists, per the project rule that no setting may be
 *  lost on restart. Off by default, like every automation feature. */
public final class AutoDebuffConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-autodebuff.json");

    private static AutoDebuffConfig instance;

    private boolean enabled = false;

    /** Per class, so it runs only on the classes he is playing. Archer and Berserker have no toggle and are never
     *  touched: they have no part in the debuff. */
    private boolean onMage = true;
    private boolean onHealer = true;
    private boolean onTank = true;

    /** Runs to the dragon the split gives him; off, it takes the one he goes to himself. */
    private boolean walk = true;

    /** Smooth looks, varied timing and never the same spot, a few ticks slower. */
    private boolean human = false;

    /** Mage only: whether to keep hitting the dragon after the Ice Spray. */
    private boolean meleeAfter = true;

    private AutoDebuffConfig() {
    }

    public static AutoDebuffConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new AutoDebuffConfig();
            return;
        }
        try {
            JsonObject o = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            AutoDebuffConfig c = new AutoDebuffConfig();
            c.enabled = ConfigJson.getBool(o, "enabled", false);
            c.onMage = ConfigJson.getBool(o, "onMage", true);
            c.onHealer = ConfigJson.getBool(o, "onHealer", true);
            c.onTank = ConfigJson.getBool(o, "onTank", true);
            c.walk = ConfigJson.getBool(o, "walk", true);
            c.human = ConfigJson.getBool(o, "human", false);
            c.meleeAfter = ConfigJson.getBool(o, "meleeAfter", true);
            instance = c;
        } catch (Exception e) {
            instance = new AutoDebuffConfig();
        }
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("onMage", onMage);
        o.addProperty("onHealer", onHealer);
        o.addProperty("onTank", onTank);
        o.addProperty("walk", walk);
        o.addProperty("human", human);
        o.addProperty("meleeAfter", meleeAfter);
        ConfigJson.write(CONFIG_PATH, o);
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }
    public boolean isOnMage() { return onMage; }
    public void setOnMage(boolean v) { onMage = v; }
    public boolean isOnHealer() { return onHealer; }
    public void setOnHealer(boolean v) { onHealer = v; }
    public boolean isOnTank() { return onTank; }
    public void setOnTank(boolean v) { onTank = v; }
    public boolean isWalk() { return walk; }
    public void setWalk(boolean v) { walk = v; }
    public boolean isHuman() { return human; }
    public void setHuman(boolean v) { human = v; }
    public boolean isMeleeAfter() { return meleeAfter; }
    public void setMeleeAfter(boolean v) { meleeAfter = v; }
}
