package com.killer560.hub.kitcheck;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/**
 * Kit Check settings: the switch and the least you want of each item (0 = not checked), never more than the kit maximum.
 * Warn On Duplicate Class has its own switch and runs with Kit Check off too.
 */
public final class KitCheckConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-kitcheck.json");
    private static final Path ALERTS_PATH = ModPaths.config("killer560smod-dungeonalerts.json");
    public static final int MAX_LEAPS = 16, MAX_BOOM = 64, MAX_DECOYS = 64, MAX_ARROWS = 300, MAX_POISON = 256;
    public static final int[] LEAP_STEPS = {0, 1, 2, 4, 8, 16}, BOOM_STEPS = {0, 1, 2, 4, 8, 16, 32, 64},
            ARROW_STEPS = {0, 25, 50, 100, 200, 300}, POISON_STEPS = {0, 16, 32, 64, 128, 256};
    private static final BoolFields<KitCheckConfig> BOOLS = new BoolFields<KitCheckConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("godPotion", true, c -> c.godPotion, (c, v) -> c.godPotion = v)
            .add("cookie", false, c -> c.cookie, (c, v) -> c.cookie = v)
            .add("classChange", false, c -> c.classChange, (c, v) -> c.classChange = v)
            .add("dupeClass", false, c -> c.dupeClass, (c, v) -> c.dupeClass = v)
            .add("dupeSound", true, c -> c.dupeSound, (c, v) -> c.dupeSound = v)
            .add("dupeParty", false, c -> c.dupeParty, (c, v) -> c.dupeParty = v);

    private static KitCheckConfig instance;

    private boolean enabled, godPotion = true, cookie, classChange, dupeClass, dupeSound = true, dupeParty;
    private int leaps = MAX_LEAPS, boom = MAX_BOOM, decoys = MAX_DECOYS, arrows = MAX_ARROWS, poison;

    public static KitCheckConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        KitCheckConfig c = new KitCheckConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            BOOLS.load(c, o);
            c.setLeaps(ConfigJson.getInt(o, "leaps", MAX_LEAPS));
            c.setBoom(ConfigJson.getInt(o, "boom", MAX_BOOM));
            c.setDecoys(ConfigJson.getInt(o, "decoys", MAX_DECOYS));
            c.setArrows(ConfigJson.getInt(o, "arrows", MAX_ARROWS));
            c.setPoison(ConfigJson.getInt(o, "poison", 0));
        }
        instance = c;
        if (o == null || !o.has("dupeSound")) {
            c.adoptDuplicateClassAlert(ConfigJson.read(ALERTS_PATH));
        }
    }

    /** Dungeon Alerts used to have its own duplicate class alert: one saved ON turns this one on, with its sound and party line. */
    private void adoptDuplicateClassAlert(JsonObject old) {
        if (old != null && ConfigJson.getBool(old, "duplicateClassAlert", false)) {
            dupeClass = true;
            dupeSound = ConfigJson.getBool(old, "duplicateClassSound", true);
            dupeParty = ConfigJson.getBool(old, "duplicateClassParty", false);
            save();
        }
    }

    public void save() {
        JsonObject o = new JsonObject();
        BOOLS.save(this, o);
        o.addProperty("leaps", leaps);
        o.addProperty("boom", boom);
        o.addProperty("decoys", decoys);
        o.addProperty("arrows", arrows);
        o.addProperty("poison", poison);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** The next value of a count row after {@code cur} in {@code steps}, one step in direction {@code dir}, wrapping. */
    public static int step(int[] steps, int cur, int dir) {
        int i = 0;
        for (int k = 0; k < steps.length; k++) {
            if (steps[k] <= cur) {
                i = k;
            }
        }
        return steps[Math.floorMod(i + dir, steps.length)];
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }
    public boolean isGodPotion() { return godPotion; }
    public void setGodPotion(boolean v) { godPotion = v; }
    public boolean isCookie() { return cookie; }
    public void setCookie(boolean v) { cookie = v; }
    public boolean isClassChange() { return classChange; }
    public void setClassChange(boolean v) { classChange = v; }
    public boolean isDupeClass() { return dupeClass; }
    public void setDupeClass(boolean v) { dupeClass = v; }
    public boolean isDupeSound() { return dupeSound; }
    public void setDupeSound(boolean v) { dupeSound = v; }
    public boolean isDupeParty() { return dupeParty; }
    public void setDupeParty(boolean v) { dupeParty = v; }
    public int getLeaps() { return leaps; }
    public void setLeaps(int v) { leaps = Math.max(0, Math.min(MAX_LEAPS, v)); }
    public int getBoom() { return boom; }
    public void setBoom(int v) { boom = Math.max(0, Math.min(MAX_BOOM, v)); }
    public int getDecoys() { return decoys; }
    public void setDecoys(int v) { decoys = Math.max(0, Math.min(MAX_DECOYS, v)); }
    public int getArrows() { return arrows; }
    public void setArrows(int v) { arrows = Math.max(0, Math.min(MAX_ARROWS, v)); }
    public int getPoison() { return poison; }
    public void setPoison(int v) { poison = Math.max(0, Math.min(MAX_POISON, v)); }
}
