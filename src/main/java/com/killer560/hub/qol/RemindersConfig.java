package com.killer560.hub.qol;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Reminders settings (see {@link RemindersFeature}), and the reminders themselves, which live in their own file
 * ({@link #LIST_PATH}, in {@code ProfileManager.EXCLUDED_FILES}: it is the player's own data, not a setting, so a profile
 * never saves, replaces or deletes it). Off by default; not Skyblock-gated.
 */
public final class RemindersConfig {

    static final Path CONFIG_PATH = ModPaths.config("killer560smod-qol-reminders.json");
    static final Path LIST_PATH = ModPaths.config("killer560smod-qol-reminder-list.json");

    /** Past reminders kept (the oldest go first), so the file stays bounded. */
    public static final int MAX_PAST = 300;

    /**
     * One reminder: when it is due (epoch ms; for a past one, when it went off), what it says, whether the HUD lists it,
     * and the time as it was typed ("10m", or a clock time with {@code at}), which Restart uses again.
     */
    public record Reminder(long dueMs, String text, boolean hud, String when, boolean at) {
    }

    private static RemindersConfig instance;
    /** Bumped on every change to the list or a load, so the menu and HUD rebuild their text only then. */
    private static int rev;

    private boolean enabled = false;
    private boolean title = false;
    private boolean sound = false;
    private boolean hudOn = false;
    private final List<Reminder> reminders = new ArrayList<>();
    private final List<Reminder> past = new ArrayList<>();

    private RemindersConfig() {
    }

    public static RemindersConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        RemindersConfig c = new RemindersConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            c.enabled = ConfigJson.getBool(o, "enabled", false);
            c.title = ConfigJson.getBool(o, "title", false);
            c.sound = ConfigJson.getBool(o, "sound", false);
            c.hudOn = ConfigJson.getBool(o, "hud", false);
        }
        JsonObject l = ConfigJson.read(LIST_PATH);
        read(l, "reminders", c.reminders);
        read(l, "past", c.past);
        c.reminders.sort(java.util.Comparator.comparingLong(Reminder::dueMs));
        instance = c;
        rev++;
        FeatureBits.changed();
    }

    private static void read(JsonObject file, String key, List<Reminder> into) {
        JsonArray arr = file == null ? null : ConfigJson.getArray(file, key);
        if (arr == null) {
            return;
        }
        for (JsonElement e : arr) {
            try {
                JsonObject r = e.getAsJsonObject();
                String text = ConfigJson.getString(r, "text", "");
                long due = ConfigJson.getLong(r, "dueMs", 0);
                if (due > 0) {
                    into.add(new Reminder(due, text.length() > 200 ? text.substring(0, 200) : text,
                            ConfigJson.getBool(r, "hud", false), ConfigJson.getString(r, "when", ""),
                            ConfigJson.getBool(r, "at", false)));
                }
            } catch (RuntimeException ignored) {
                // one bad entry is dropped, the rest kept
            }
        }
    }

    private static JsonArray write(List<Reminder> list) {
        JsonArray arr = new JsonArray();
        for (Reminder r : list) {
            JsonObject j = new JsonObject();
            j.addProperty("dueMs", r.dueMs());
            j.addProperty("text", r.text());
            j.addProperty("when", r.when());
            if (r.at()) {
                j.addProperty("at", true);
            }
            if (r.hud()) {
                j.addProperty("hud", true);
            }
            arr.add(j);
        }
        return arr;
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("title", title);
        o.addProperty("sound", sound);
        o.addProperty("hud", hudOn);
        ConfigJson.write(CONFIG_PATH, o);
        rev++;
    }

    /** Writes the reminder list (its own file). */
    void saveList() {
        rev++;
        JsonObject o = new JsonObject();
        o.add("reminders", write(reminders));
        o.add("past", write(past));
        ConfigJson.write(LIST_PATH, o);
    }

    static int rev() {
        return rev;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
        FeatureBits.changed();
    }

    public boolean isTitle() {
        return title;
    }

    public void setTitle(boolean v) {
        title = v;
    }

    public boolean isSound() {
        return sound;
    }

    public void setSound(boolean v) {
        sound = v;
    }

    public boolean isHud() {
        return hudOn;
    }

    public void setHud(boolean v) {
        hudOn = v;
    }

    /** The reminders, soonest first. The list is the config's own; change it through {@link RemindersFeature}. */
    public List<Reminder> reminders() {
        return reminders;
    }

    /** Reminders that went off, newest first; change it through {@link RemindersFeature}. */
    public List<Reminder> past() {
        return past;
    }
}
