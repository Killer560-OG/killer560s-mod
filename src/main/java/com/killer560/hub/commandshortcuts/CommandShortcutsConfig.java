package com.killer560.hub.commandshortcuts;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.commandkeybinds.CommandKeybindsConfig;
import com.killer560.hub.util.ConfigJson;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;

/**
 * The command-shortcut half of Chat Keybinds: the built-in /f0../f7, /m1../m7 and Kuudra toggles plus custom
 * shortcuts, all default ON (client-side aliases that re-send the real Hypixel command, see {@link CommandShortcutsFeature}).
 * <p>
 * It has no file of its own: it is the {@code "shortcuts"} section of {@code killer560smod-commandkeybinds.json},
 * owned by {@link CommandKeybindsConfig}, and its master switch is the Chat Keybinds switch. There is one toggle per
 * {@link CommandShortcutsFeature.Group}; a group with no {@code "group.<name>"} key reads the old per-shortcut keys
 * and is on only if every one was.
 */
public final class CommandShortcutsConfig {

    /** What he types, without the slash: Brigadier literal characters only. */
    public static final java.util.regex.Pattern CUSTOM_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_]{1,32}");
    public static final int MAX_CUSTOM_NAME = 32;
    /** The command a custom shortcut sends; Hypixel's chat box takes 256 characters, so nothing longer is useful. */
    public static final int MAX_CUSTOM_COMMAND = 256;
    public static final int MAX_CUSTOMS = 50;

    /**
     * One of his own shortcuts: typing {@code /name} sends {@code command}. {@code name} only ever holds a value
     * {@link CommandShortcutsFeature#nameProblem} accepted (or "" for a new row). A row can also carry a key.
     */
    public static final class CustomShortcut {
        private String name;
        private String command;
        private boolean enabled;
        private int key;

        CustomShortcut(String name, String command, boolean enabled, int key) {
            this.name = name == null ? "" : name;
            this.command = command == null ? "" : command;
            this.enabled = enabled;
            this.key = key;
        }

        public String name() {
            return name;
        }

        public String command() {
            return command;
        }

        public boolean isEnabled() {
            return enabled;
        }

        /** The bound key or mouse code ({@link CommandKeybindsConfig#MOUSE_CODE_BASE} encoding), -1 for none. */
        public int key() {
            return key;
        }
    }

    private final EnumMap<CommandShortcutsFeature.Group, Boolean> groups =
            new EnumMap<>(CommandShortcutsFeature.Group.class);
    private final List<CustomShortcut> customs = new ArrayList<>();

    private CommandShortcutsConfig() {
        for (CommandShortcutsFeature.Group g : CommandShortcutsFeature.Group.values()) {
            groups.put(g, true);
        }
    }

    /** The shortcuts section of the live Chat Keybinds config. */
    public static CommandShortcutsConfig getInstance() {
        return CommandKeybindsConfig.getInstance().shortcuts();
    }

    /** Reloads the merged Chat Keybinds config (kept so the profile reload list and the testkit still reach it). */
    public static void load() {
        CommandKeybindsConfig.load();
    }

    /** Saves the merged Chat Keybinds config. */
    public void save() {
        CommandKeybindsConfig.getInstance().save();
    }

    /** All defaults: every group on, no custom rows. */
    public static CommandShortcutsConfig defaults() {
        return new CommandShortcutsConfig();
    }

    /**
     * Reads a shortcuts section: the merged file's {@code "shortcuts"} object, or a whole old
     * {@code killer560smod-commandshortcuts.json} (same keys; its {@code "enabled"} is read by the caller).
     */
    public static CommandShortcutsConfig readFrom(JsonObject obj) {
        CommandShortcutsConfig cfg = new CommandShortcutsConfig();
        if (obj == null) {
            return cfg;
        }
        try {
            for (CommandShortcutsFeature.Group g : CommandShortcutsFeature.Group.values()) {
                String groupKey = groupKey(g);
                if (obj.has(groupKey)) {
                    cfg.groups.put(g, ConfigJson.getBool(obj, groupKey, true));
                } else {
                    // No group key yet - fall back to this group's old per-shortcut keys (see class doc).
                    boolean anyOldKey = false;
                    boolean allOn = true;
                    for (CommandShortcutsFeature.Shortcut s : g.members()) {
                        String oldKey = legacyShortcutKey(s);
                        if (obj.has(oldKey)) {
                            anyOldKey = true;
                            allOn &= ConfigJson.getBool(obj, oldKey, true);
                        }
                    }
                    cfg.groups.put(g, anyOldKey ? allOn : true);
                }
            }
            JsonArray arr = ConfigJson.getArray(obj, "custom");
            if (arr != null) {
                for (JsonElement el : arr) {
                    if (el == null || !el.isJsonObject() || cfg.customs.size() >= MAX_CUSTOMS) {
                        continue;
                    }
                    JsonObject o = el.getAsJsonObject();
                    String name = ConfigJson.getString(o, "name", "");
                    if (!name.isEmpty() && !CUSTOM_NAME.matcher(name).matches()) {
                        name = "";   // hand-edited into something no literal can be: keep the row, drop the name
                    }
                    String command = ConfigJson.getString(o, "command", "");
                    if (command.length() > MAX_CUSTOM_COMMAND) {
                        command = command.substring(0, MAX_CUSTOM_COMMAND);
                    }
                    cfg.customs.add(new CustomShortcut(name, command, ConfigJson.getBool(o, "enabled", true),
                            CommandKeybindsConfig.sanitizeBind(ConfigJson.getInt(o, "key", -1))));
                }
            }
        } catch (Exception ignored) {
            // Unreadable section: keep whatever the readers managed, everything else stays at its default.
        }
        return cfg;
    }

    /** Writes this section's keys into {@code obj}. */
    public void writeTo(JsonObject obj) {
        for (CommandShortcutsFeature.Group g : CommandShortcutsFeature.Group.values()) {
            obj.addProperty(groupKey(g), groups.getOrDefault(g, true));
        }
        JsonArray arr = new JsonArray();
        for (CustomShortcut c : customs) {
            JsonObject o = new JsonObject();
            o.addProperty("name", c.name);
            o.addProperty("command", c.command);
            o.addProperty("enabled", c.enabled);
            o.addProperty("key", c.key);
            arr.add(o);
        }
        obj.add("custom", arr);
    }

    /** Switches every built-in group and every custom row off (a migrated "Command Shortcuts: OFF"). */
    public void switchAllOff() {
        for (CommandShortcutsFeature.Group g : CommandShortcutsFeature.Group.values()) {
            groups.put(g, false);
        }
        for (CustomShortcut c : customs) {
            c.enabled = false;
        }
    }

    private static String groupKey(CommandShortcutsFeature.Group g) {
        return "group." + g.name().toLowerCase(Locale.US);
    }

    /** Pre-regroup config key for one shortcut: read during migration, never written. */
    private static String legacyShortcutKey(CommandShortcutsFeature.Shortcut s) {
        return "shortcut." + s.name().toLowerCase(Locale.US);
    }

    /** The Chat Keybinds master switch, raw (not SkyblockGate-gated): registration only asks whether the aliases should exist. */
    public boolean isEnabledRaw() {
        return CommandKeybindsConfig.getInstance().isEnabledRaw();
    }

    public void setEnabled(boolean enabled) {
        CommandKeybindsConfig.getInstance().setEnabled(enabled);
    }

    public boolean isGroupOn(CommandShortcutsFeature.Group g) {
        return g != null && Boolean.TRUE.equals(groups.get(g));
    }

    public void setGroupOn(CommandShortcutsFeature.Group g, boolean value) {
        if (g != null) {
            groups.put(g, value);
        }
    }

    /** Whether the given shortcut's owning {@link CommandShortcutsFeature.Group} toggle is on. */
    public boolean isOn(CommandShortcutsFeature.Shortcut s) {
        return isGroupOn(CommandShortcutsFeature.Group.forShortcut(s));
    }

    /** His own shortcuts, in the order the tab lists them. Read-only view; change them through the setters below. */
    public List<CustomShortcut> customs() {
        return Collections.unmodifiableList(customs);
    }

    /** A new, empty, enabled row (it does nothing until it has a name and a command), or null at {@link #MAX_CUSTOMS}. */
    public CustomShortcut addCustom() {
        if (customs.size() >= MAX_CUSTOMS) {
            return null;
        }
        CustomShortcut c = new CustomShortcut("", "", true, -1);
        customs.add(c);
        return c;
    }

    public void removeCustom(CustomShortcut c) {
        customs.remove(c);
    }

    /** Sets the name only when {@link CommandShortcutsFeature#nameProblem} has no objection; returns that objection. */
    public String setCustomName(CustomShortcut c, String name) {
        String n = name == null ? "" : name.trim();
        // An empty name is allowed (a row he is still filling in, or cleared): it simply registers nothing.
        String problem = n.isEmpty() ? null : CommandShortcutsFeature.nameProblem(n, c);
        if (problem == null && c != null) {
            c.name = n;
        }
        return problem;
    }

    public void setCustomCommand(CustomShortcut c, String command) {
        if (c == null) {
            return;
        }
        String s = command == null ? "" : command;
        c.command = s.length() > MAX_CUSTOM_COMMAND ? s.substring(0, MAX_CUSTOM_COMMAND) : s;
    }

    public void setCustomEnabled(CustomShortcut c, boolean on) {
        if (c != null) {
            c.enabled = on;
        }
    }

    /** Binds a key or mouse code (-1 clears it) to this row: pressing it sends the row's command. */
    public void setCustomKey(CustomShortcut c, int key) {
        if (c != null) {
            c.key = CommandKeybindsConfig.sanitizeBind(key);
        }
    }

    /** The row whose name is exactly {@code name} (Brigadier literals are case-sensitive), or null. */
    public CustomShortcut customNamed(String name) {
        for (CustomShortcut c : customs) {
            if (!c.name.isEmpty() && c.name.equals(name)) {
                return c;
            }
        }
        return null;
    }
}
