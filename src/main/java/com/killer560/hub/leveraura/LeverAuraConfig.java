package com.killer560.hub.leveraura;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/** Persisted Lever Aura settings ({@link LeverAuraFeature}). Cheat build only; ships disabled. Every getter that can make
 *  the aura click is gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} and
 *  {@link com.killer560.hub.util.SkyblockGate#allows()} ({@code ...Raw()} getters are for tab labels).
 *  <p>
 *  The Lever Aura is the "In Boss" part of the Secret Aura tab: its switch is Secret Aura's {@code auraBossLevers}
 *  ({@link com.killer560.hub.cheatutils.CheatUtilsConfig#isAuraBossLevers}), not a key of this file; an old file with
 *  {@code "enabled": true} turns In Boss on at load, then is rewritten without it ({@link #load}).
 *  <p>
 *  The Lights device is its own feature ({@code lightsdevice.LightsDeviceConfig}): an old file's {@code lightsPreFlick} /
 *  {@code lightsFinish} and the settings they ran with go to {@code LightsDeviceConfig#migrateFromLeverAura} at load.
 *  What is left here is S2's section levers and their range, CPS, swing and chat. */
public final class LeverAuraConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-leveraura.json");

    public static final double MIN_RANGE = 2.1;
    // Capped at the reach measured to be accepted and unflagged - see CheatUtilsConfig.MEASURED_MAX_REACH.
    public static final double MAX_RANGE = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH;
    /** Lever cooldown slider ends in ms: 50 is one flick a tick. */
    public static final int MIN_COOLDOWN_MS = 50;
    public static final int MAX_COOLDOWN_MS = 1000;
    /** Default cooldown, 50 ms; a saved value is kept. */
    public static final int DEFAULT_COOLDOWN_MS = 50;
    private static final int DEFAULT_CPS = 4;

    private static LeverAuraConfig instance;

    /** S2's two section levers ("Not Activated" stand above) once S2 is open. */
    private boolean sectionLevers = false;
    /** ...and also before S2 is open. */
    private boolean sectionLeversEarly = false;
    /** Owner exception (flags Grim): click on the heard look when no packet can carry a look; draws RotationPlace. Default OFF. */
    private boolean noLookClick = false;
    private double range = MAX_RANGE;
    private int cooldownMs = DEFAULT_COOLDOWN_MS;
    private boolean swingHand = true;
    private boolean chatFeedback = true;

    private LeverAuraConfig() {
    }

    public static LeverAuraConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        LeverAuraConfig cfg = new LeverAuraConfig();
        boolean migrateEnabled = false;
        boolean migrateLights = false;
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            // A file from before the merge into Secret Aura: its switch becomes In Boss (never turns it off).
            migrateEnabled = o.has("enabled");
            if (migrateEnabled && ConfigJson.getBool(o, "enabled", false)) {
                com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().setAuraBossLevers(true);
                com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().save();
            }
            cfg.sectionLevers = ConfigJson.getBool(o, "sectionLevers", cfg.sectionLevers);
            cfg.sectionLeversEarly = ConfigJson.getBool(o, "sectionLeversEarly", cfg.sectionLeversEarly);
            cfg.noLookClick = ConfigJson.getBool(o, "noLookClick", cfg.noLookClick);
            cfg.setRange(ConfigJson.getDouble(o, "range", cfg.range));
            if (o.has("cooldownMs")) {
                cfg.setCooldownMs(ConfigJson.getInt(o, "cooldownMs", DEFAULT_COOLDOWN_MS));
            } else if (o.has("cps")) { // the old Lever CPS: cooldown = 1000 / cps
                cfg.setCooldownMs((int) Math.round(1000.0 / Math.max(1, ConfigJson.getInt(o, "cps", DEFAULT_CPS))));
            } else if (o.has("minDelayMs") || o.has("maxDelayMs")) {
                // A config or profile from before the CPS slider: the old random delay band's middle, as clicks a second.
                int min = ConfigJson.getInt(o, "minDelayMs", 150);
                int max = Math.max(min, ConfigJson.getInt(o, "maxDelayMs", 300));
                cfg.setCooldownMs((min + max) / 2);
            }
            cfg.swingHand = ConfigJson.getBool(o, "swingHand", cfg.swingHand);
            cfg.chatFeedback = ConfigJson.getBool(o, "chatFeedback", cfg.chatFeedback);
            // A file from before the Lights Device was its own feature: its Lights options, and the In Boss switch
            // they ran under (already migrated above when the file is older still), move there once.
            migrateLights = o.has("lightsPreFlick") || o.has("lightsFinish");
            if (migrateLights) {
                boolean preFlick = ConfigJson.getBool(o, "lightsPreFlick", true);
                boolean finish = ConfigJson.getBool(o, "lightsFinish", true);
                boolean inBoss = com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().isAuraBossLevers();
                double range = cfg.range;
                int cooldownMs = cfg.cooldownMs;
                boolean swing = cfg.swingHand;
                boolean chat = cfg.chatFeedback;
                oldLights = m -> m.take(preFlick, finish, inBoss, range, cooldownMs, swing, chat);
                if (lightsMigration != null) {
                    lightsMigration(lightsMigration);
                }
            }
        }
        instance = cfg;
        if (migrateEnabled || migrateLights) {
            cfg.save(); // drops the old "enabled" and Lights keys, so each is migrated once
        }
    }

    /** Lights Device takes the Lights options of a file from before it was its own feature. */
    public interface LightsMigration {
        void take(boolean preFlick, boolean finish, boolean inBossOn, double range, int cooldownMs, boolean swingHand,
                  boolean chatFeedback);
    }

    private static LightsMigration lightsMigration;
    /** Old options read before Lights Device registered; without it they are dropped. */
    private static java.util.function.Consumer<LightsMigration> oldLights;

    public static void lightsMigration(LightsMigration taker) {
        lightsMigration = taker;
        if (oldLights != null) {
            java.util.function.Consumer<LightsMigration> hand = oldLights;
            oldLights = null;
            hand.accept(taker);
        }
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("sectionLevers", sectionLevers);
        o.addProperty("sectionLeversEarly", sectionLeversEarly);
        o.addProperty("noLookClick", noLookClick);
        o.addProperty("range", range);
        o.addProperty("cooldownMs", cooldownMs);
        o.addProperty("swingHand", swingHand);
        o.addProperty("chatFeedback", chatFeedback);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** The legit jar can never report true here, even from a copied cheat-build config file. */
    public boolean isEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && isEnabledRaw() && com.killer560.hub.util.SkyblockGate.allows();
    }

    /** The In Boss switch of the Secret Aura tab. */
    public boolean isEnabledRaw() { return com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().isAuraBossLevers(); }
    public void setEnabled(boolean v) { com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().setAuraBossLevers(v); }

    public boolean isSectionLevers() { return isEnabled() && sectionLevers; }
    public boolean isSectionLeversRaw() { return sectionLevers; }
    public void setSectionLevers(boolean v) { sectionLevers = v; }

    public boolean isSectionLeversEarly() { return isSectionLevers() && sectionLeversEarly; }
    public boolean isSectionLeversEarlyRaw() { return sectionLeversEarly; }
    public void setSectionLeversEarly(boolean v) { sectionLeversEarly = v; }
    public boolean isNoLookClick() { return noLookClick; }
    public void setNoLookClick(boolean v) { noLookClick = v; }

    public double getRange() { return range; }
    public void setRange(double v) { range = Math.max(MIN_RANGE, Math.min(MAX_RANGE, Math.round(v * 10.0) / 10.0)); }

    /** Cooldown between flicks in ms, 50-1000 (50 is one a tick, the most the mod-wide gate allows anyway). */
    public int getCooldownMs() { return cooldownMs; }
    public void setCooldownMs(int v) { cooldownMs = Math.max(MIN_COOLDOWN_MS, Math.min(MAX_COOLDOWN_MS, v)); }

    public boolean isSwingHand() { return swingHand; }
    public void setSwingHand(boolean v) { swingHand = v; }

    public boolean isChatFeedback() { return chatFeedback; }
    public void setChatFeedback(boolean v) { chatFeedback = v; }
}
