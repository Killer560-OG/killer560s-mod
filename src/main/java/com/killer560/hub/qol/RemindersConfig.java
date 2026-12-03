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
    public static final int MAX_REMINDERS = 20;

    /** One reminder: when it is due (epoch ms) and what it says. */
    public record Reminder(long dueMs, String text) {
    }

    private static RemindersConfig instance;

    private boolean enabled = false;
    private boolean title = false;
    private boolean sound = false;
    private final List<Reminder> reminders = new ArrayList<>();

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
        }
        JsonObject l = ConfigJson.read(LIST_PATH);
        JsonArray arr = l == null ? null : ConfigJson.getArray(l, "reminders");
        if (arr != null) {
            for (JsonElement e : arr) {
                try {
                    JsonObject r = e.getAsJsonObject();
                    String text = ConfigJson.getString(r, "text", "");
                    long due = ConfigJson.getLong(r, "dueMs", 0);
                    if (due > 0 && c.reminders.size() < MAX_REMINDERS) {
                        c.reminders.add(new Reminder(due, text.length() > 200 ? text.substring(0, 200) : text));
                    }
                } catch (RuntimeException ignored) {
                    // one bad entry is dropped, the rest kept
                }
            }
            c.reminders.sort(java.util.Comparator.comparingLong(Reminder::dueMs));
        }
        instance = c;
        FeatureBits.changed();
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("title", title);
        o.addProperty("sound", sound);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** Writes the reminder list (its own file). */
    void saveList() {
        JsonObject o = new JsonObject();
        JsonArray arr = new JsonArray();
        for (Reminder r : reminders) {
            JsonObject j = new JsonObject();
            j.addProperty("dueMs", r.dueMs());
            j.addProperty("text", r.text());
            arr.add(j);
        }
        o.add("reminders", arr);
        ConfigJson.write(LIST_PATH, o);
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

    /** The reminders, soonest first. The list is the config's own; change it through {@link RemindersFeature}. */
    public List<Reminder> reminders() {
        return reminders;
    }
}
