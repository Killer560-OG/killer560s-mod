package com.killer560.hub.qol;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.file.Path;

/** Chat Mention Alert settings (see {@link MentionAlertFeature}). Everything is off by default. */
public final class MentionAlertConfig {

    static final Path CONFIG_PATH = ModPaths.config("killer560smod-qol-mentionalert.json");
    public static final int MAX_WORDS_LENGTH = 200;

    private static MentionAlertConfig instance;

    private boolean enabled = false;
    private boolean party = false;
    private boolean guild = false;
    private boolean coop = false;
    private boolean privateMessages = false;
    private boolean allChat = false;
    private boolean title = false;
    private boolean sound = false;
    private String extraWords = "";

    private MentionAlertConfig() {
    }

    public static MentionAlertConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    private static final BoolFields<MentionAlertConfig> BOOLS = new BoolFields<MentionAlertConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("party", false, c -> c.party, (c, v) -> c.party = v)
            .add("guild", false, c -> c.guild, (c, v) -> c.guild = v)
            .add("coop", false, c -> c.coop, (c, v) -> c.coop = v)
            .add("privateMessages", false, c -> c.privateMessages, (c, v) -> c.privateMessages = v)
            .add("allChat", false, c -> c.allChat, (c, v) -> c.allChat = v)
            .add("title", false, c -> c.title, (c, v) -> c.title = v)
            .add("sound", false, c -> c.sound, (c, v) -> c.sound = v);

    public static void load() {
        MentionAlertConfig c = new MentionAlertConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            BOOLS.load(c, o);
            c.setExtraWords(ConfigJson.getString(o, "extraWords", ""));
        }
        instance = c;
        FeatureBits.changed();
    }

    public void save() {
        JsonObject o = new JsonObject();
        BOOLS.save(this, o);
        o.addProperty("extraWords", extraWords);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** The switch alone (the menu shows this). */
    public boolean isEnabledRaw() {
        return enabled;
    }

    public boolean isEnabled() {
        return enabled && SkyblockGate.allows();
    }

    public void setEnabled(boolean v) {
        enabled = v;
        FeatureBits.changed();
    }

    public boolean isParty() {
        return party;
    }

    public void setParty(boolean v) {
        party = v;
    }

    public boolean isGuild() {
        return guild;
    }

    public void setGuild(boolean v) {
        guild = v;
    }

    public boolean isCoop() {
        return coop;
    }

    public void setCoop(boolean v) {
        coop = v;
    }

    public boolean isPrivateMessages() {
        return privateMessages;
    }

    public void setPrivateMessages(boolean v) {
        privateMessages = v;
    }

    public boolean isAllChat() {
        return allChat;
    }

    public void setAllChat(boolean v) {
        allChat = v;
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

    /** Extra words that count as a mention, comma separated. */
    public String getExtraWords() {
        return extraWords;
    }

    public void setExtraWords(String v) {
        String s = v == null ? "" : v;
        extraWords = s.length() > MAX_WORDS_LENGTH ? s.substring(0, MAX_WORDS_LENGTH) : s;
    }
}
