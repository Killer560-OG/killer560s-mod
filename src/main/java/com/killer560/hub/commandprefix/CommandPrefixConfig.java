package com.killer560.hub.commandprefix;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

/** Command Prefixes settings: which names open the mod's main command, the alternate command character and the custom open command. */
public final class CommandPrefixConfig {

    public static final String[] NAMES = {"killer560", "k", "k5", "k560"};
    public static final String[] PRESETS = {".", ",", "!", "-", "#"};

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-commandprefix.json");
    private static volatile CommandPrefixConfig instance;

    private final boolean[] names = {true, false, false, false};
    private boolean altOn;
    private boolean opensChat = true;
    private String altChar = ".";
    private boolean openOn;
    private String openCommand = "";

    /** Words too common to take out of chat without a symbol in front. */
    private static final Set<String> CHAT_WORDS = Set.of("gg", "gl", "hf", "hi", "hey", "hello", "yo", "yes", "no", "ok",
            "okay", "ty", "thx", "thanks", "np", "lol", "brb", "afk");

    private CommandPrefixConfig() {
    }

    public static CommandPrefixConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    private static final BoolFields<CommandPrefixConfig> BOOLS = new BoolFields<CommandPrefixConfig>()
            .add("killer560", true, c -> c.names[0], (c, v) -> c.names[0] = v)
            .add("k", false, c -> c.names[1], (c, v) -> c.names[1] = v)
            .add("k5", false, c -> c.names[2], (c, v) -> c.names[2] = v)
            .add("k560", false, c -> c.names[3], (c, v) -> c.names[3] = v)
            .add("altEnabled", false, c -> c.altOn, (c, v) -> c.altOn = v)
            .add("altOpensChat", true, c -> c.opensChat, (c, v) -> c.opensChat = v)
            .add("openEnabled", false, c -> c.openOn, (c, v) -> c.openOn = v);

    public static synchronized void load() {
        CommandPrefixConfig c = new CommandPrefixConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            BOOLS.load(c, o);
            c.openCommand = ConfigJson.getString(o, "openCommand", "");
            String saved = ConfigJson.getString(o, "altChar", ".");
            // A typed character outside the presets becomes the open command "<char>killer560".
            if (!c.setAltChar(saved) && c.altOn && saved.codePointCount(0, saved.length()) == 1 && !saved.equals("/")) {
                c.altOn = false;
                c.openOn = true;
                c.openCommand = saved + "killer560";
            }
        }
        instance = c;
    }

    public void save() {
        JsonObject o = new JsonObject();
        BOOLS.save(this, o);
        o.addProperty("altChar", altChar);
        o.addProperty("openCommand", openCommand);
        ConfigJson.write(CONFIG_PATH, o);
    }

    public boolean isNameOn(String name) {
        for (int i = 0; i < NAMES.length; i++) {
            if (NAMES[i].equals(name)) {
                return names[i];
            }
        }
        return false;
    }

    public void setNameOn(String name, boolean on) {
        for (int i = 0; i < NAMES.length; i++) {
            if (NAMES[i].equals(name)) {
                names[i] = on;
            }
        }
    }

    public boolean isAltOn() {
        return altOn;
    }

    public void setAltOn(boolean on) {
        altOn = on;
    }

    public boolean isOpensChat() {
        return opensChat;
    }

    public void setOpensChat(boolean on) {
        opensChat = on;
    }

    public String altChar() {
        return altChar;
    }

    /** One of {@link #PRESETS}; anything else is refused. */
    public boolean setAltChar(String s) {
        if (!Arrays.asList(PRESETS).contains(s)) {
            return false;
        }
        altChar = s;
        return true;
    }

    public boolean isOpenOn() {
        return openOn;
    }

    public void setOpenOn(boolean on) {
        openOn = on;
    }

    public String openCommand() {
        return openCommand;
    }

    /** Null when taken, else why it was refused. */
    public String setOpenCommand(String text) {
        String s = text == null ? "" : text.trim().replaceAll("\\s+", " ");
        if (s.codePoints().noneMatch(Character::isLetterOrDigit)) {
            return "Type a word, like .hi or /menu.";
        }
        if (CHAT_WORDS.contains(s.toLowerCase(Locale.ROOT))) {
            return "\"" + s + "\" is normal chat. Put a symbol in front, like ." + s + ".";
        }
        if (s.startsWith("/") && CommandPrefixFeature.isCommand(s.substring(1).split(" ")[0])) {
            return s.split(" ")[0] + " is already a command.";
        }
        openCommand = s;
        return null;
    }
}
