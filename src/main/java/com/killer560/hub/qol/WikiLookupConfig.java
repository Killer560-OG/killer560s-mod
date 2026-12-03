package com.killer560.hub.qol;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.file.Path;

/** Wiki Lookup settings (see {@link WikiLookupFeature}). Off by default; the key defaults to F4. */
public final class WikiLookupConfig {

    static final Path CONFIG_PATH = ModPaths.config("killer560smod-qol-wikilookup.json");
    /** GLFW_KEY_F4: unbound in vanilla. */
    public static final int DEFAULT_KEY = 293;

    /** Which wiki the page opens on. */
    public enum Wiki {
        INDEPENDENT("Independent"), OFFICIAL("Official");

        public final String label;

        Wiki(String label) {
            this.label = label;
        }
    }

    private static WikiLookupConfig instance;

    private boolean enabled = false;
    private int keyCode = DEFAULT_KEY;
    private Wiki wiki = Wiki.INDEPENDENT;
    private boolean chatLine = false;

    private WikiLookupConfig() {
    }

    public static WikiLookupConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        WikiLookupConfig c = new WikiLookupConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            c.enabled = ConfigJson.getBool(o, "enabled", false);
            c.keyCode = KeyUtil.sanitizeBind(ConfigJson.getInt(o, "keyCode", DEFAULT_KEY));
            c.wiki = ConfigJson.getEnum(o, "wiki", Wiki.class, Wiki.INDEPENDENT);
            c.chatLine = ConfigJson.getBool(o, "chatLine", false);
        }
        instance = c;
        FeatureBits.changed();
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("keyCode", keyCode);
        o.addProperty("wiki", wiki.name());
        o.addProperty("chatLine", chatLine);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** The switch alone (the menu shows this); the feature itself also needs {@link SkyblockGate}. */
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

    public int getKeyCode() {
        return keyCode;
    }

    public void setKeyCode(int v) {
        keyCode = KeyUtil.sanitizeBind(v);
    }

    public Wiki getWiki() {
        return wiki;
    }

    public void setWiki(Wiki v) {
        wiki = v == null ? Wiki.INDEPENDENT : v;
    }

    public boolean isChatLine() {
        return chatLine;
    }

    public void setChatLine(boolean v) {
        chatLine = v;
    }
}
