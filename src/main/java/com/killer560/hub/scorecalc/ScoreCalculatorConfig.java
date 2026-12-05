package com.killer560.hub.scorecalc;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.SkyblockGate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted settings for {@link ScoreCalculatorFeature}. Everything that does something ships OFF; per-key {@link ConfigJson} readers so one bad value never resets the rest.
 *  The mimic/prince/bat kill party alerts live here; {@link #migrateLegacyDungeonInfoSettings} carries over the old {@code DungeonInfoConfig} ones once. */
public final class ScoreCalculatorConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-scorecalc.json");
    private static final Path LEGACY_DUNGEON_INFO_CONFIG_PATH =
            ModPaths.config("killer560smod-dungeoninfo.json");

    public enum PaulMode {
        AUTO("Auto"), FORCE_ON("Force On"), FORCE_OFF("Force Off");

        public final String label;

        PaulMode(String label) {
            this.label = label;
        }

        public PaulMode next() { return values()[(ordinal() + 1) % values().length]; }

        public PaulMode previous() { return values()[(values().length + ordinal() - 1) % values().length]; }
    }

    private static ScoreCalculatorConfig instance;

    private boolean enabled = false;
    // HUD content (only matters once the master toggle is on)
    private boolean showBreakdown = false;
    private boolean showSecretsNeeded = true;
    // Crypts and Deaths were one switch; an old file's single value is carried into both.
    private boolean showCrypts = true;
    private boolean showDeaths = true;
    private boolean showMimicPrince = false;
    private boolean textShadow = true;
    // HUD colors, RGB. Defaults are the menu's.
    private int labelColor = com.killer560.hub.util.ModChat.ORANGE;
    private int subLabelColor = com.killer560.hub.util.ModChat.LIGHT_ORANGE;
    private int valueColor = com.killer560.hub.util.ModChat.TEXT;
    private int goodColor = com.killer560.hub.util.ModChat.GOOD;
    private int badColor = com.killer560.hub.util.ModChat.BAD;
    // Formula options
    private PaulMode paulMode = PaulMode.AUTO;
    private boolean assumeSpiritPet = true;
    private boolean chatPuzzleDone = false;
    // 270 alerts
    private boolean title270 = false;
    private String title270Text = "270 Score!";
    private boolean party270 = false;
    private String party270Message = "270 Score!";
    // 300 alerts
    private boolean title300 = false;
    private String title300Text = "300 Score!";
    private boolean party300 = false;
    private String party300Message = "300 Score!";
    private boolean chatNote = false;
    private boolean alertSound = true;
    // Score Warning (its own tab): the pre-boss warning and the crypt reminder, both OFF. A saved crypt reminder of 180 loads as 45; anything over 2:00 loads as 2:00.
    public static final int MIN_CRYPT_REMINDER_SECONDS = 5;
    public static final int MAX_CRYPT_REMINDER_SECONDS = 120;
    public static final int CRYPT_REMINDER_STEP = 5;
    public static final int DEFAULT_CRYPT_REMINDER_SECONDS = 45;
    private static final int OLD_DEFAULT_CRYPT_REMINDER_SECONDS = 180;
    private boolean preBossWarning = false;
    /** Pre-Boss Warning only while you are playing Mage. */
    private boolean preBossMageOnly = false;
    /** Permanent: from the Watcher's line until the boss, a title that follows the score - "DO NOT ENTER PORTAL" while anything is missing, a green "ENTER THE PORTAL" once nothing is. */
    private boolean preBossPermanent = false;
    /** With Permanent: list what is missing under DO NOT ENTER PORTAL (ON) or show that line alone (OFF). */
    private boolean preBossListMissing = true;
    /** Color Portal: tints the boss portal red under 270, yellow from 270, green from 300. */
    private boolean preBossPortalColor = true;
    /** Hide Portal Particles: drops the nether portal's particles around the portal while it is colored. */
    private boolean preBossHidePortalParticles = false;
    private boolean cryptReminder = false;
    private int cryptReminderSeconds = DEFAULT_CRYPT_REMINDER_SECONDS;
    private boolean cryptReminderParty = false;
    private boolean scoreWarningSound = true;
    // Bonus-kill party alerts (self-kill only; a kill another mod already announced in party chat is never re-announced).
    private boolean mimicAlertEnabled = false;
    private String mimicAlertMessage = "Mimic Killed!";
    private boolean princeAlertEnabled = false;
    private String princeAlertMessage = "Prince Killed!";
    private boolean batAlertEnabled = false;
    private String batAlertMessage = "Bat Killed!";
    /** Guards {@link #migrateLegacyDungeonInfoSettings} to one carry-over ever: once saved true, turning these off on purpose sticks. */
    private boolean legacyAlertsMigrated = false;

    private ScoreCalculatorConfig() {
    }

    public static ScoreCalculatorConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        ScoreCalculatorConfig cfg = new ScoreCalculatorConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.showBreakdown = ConfigJson.getBool(obj, "showBreakdown", cfg.showBreakdown);
            cfg.showSecretsNeeded = ConfigJson.getBool(obj, "showSecretsNeeded", cfg.showSecretsNeeded);
            boolean oldCryptsDeaths = ConfigJson.getBool(obj, "showCryptsDeaths", true);
            cfg.showCrypts = ConfigJson.getBool(obj, "showCrypts", oldCryptsDeaths);
            cfg.showDeaths = ConfigJson.getBool(obj, "showDeaths", oldCryptsDeaths);
            cfg.labelColor = ConfigJson.getInt(obj, "labelColor", cfg.labelColor) & 0xFFFFFF;
            cfg.subLabelColor = ConfigJson.getInt(obj, "subLabelColor", cfg.subLabelColor) & 0xFFFFFF;
            cfg.valueColor = ConfigJson.getInt(obj, "valueColor", cfg.valueColor) & 0xFFFFFF;
            cfg.goodColor = ConfigJson.getInt(obj, "goodColor", cfg.goodColor) & 0xFFFFFF;
            cfg.badColor = ConfigJson.getInt(obj, "badColor", cfg.badColor) & 0xFFFFFF;
            cfg.showMimicPrince = ConfigJson.getBool(obj, "showMimicPrince", cfg.showMimicPrince);
            cfg.textShadow = ConfigJson.getBool(obj, "textShadow", cfg.textShadow);
            cfg.paulMode = ConfigJson.getEnum(obj, "paulMode", PaulMode.class, cfg.paulMode);
            cfg.assumeSpiritPet = ConfigJson.getBool(obj, "assumeSpiritPet", cfg.assumeSpiritPet);
            cfg.chatPuzzleDone = ConfigJson.getBool(obj, "chatPuzzleDone", false);
            cfg.title270 = ConfigJson.getBool(obj, "title270", cfg.title270);
            cfg.title270Text = ConfigJson.getString(obj, "title270Text", cfg.title270Text);
            cfg.party270 = ConfigJson.getBool(obj, "party270", cfg.party270);
            cfg.party270Message = ConfigJson.getString(obj, "party270Message", cfg.party270Message);
            cfg.title300 = ConfigJson.getBool(obj, "title300", cfg.title300);
            cfg.title300Text = ConfigJson.getString(obj, "title300Text", cfg.title300Text);
            cfg.party300 = ConfigJson.getBool(obj, "party300", cfg.party300);
            cfg.party300Message = ConfigJson.getString(obj, "party300Message", cfg.party300Message);
            cfg.chatNote = ConfigJson.getBool(obj, "chatNote", cfg.chatNote);
            cfg.alertSound = ConfigJson.getBool(obj, "alertSound", cfg.alertSound);
            cfg.preBossWarning = ConfigJson.getBool(obj, "preBossWarning", cfg.preBossWarning);
            cfg.preBossMageOnly = ConfigJson.getBool(obj, "preBossMageOnly", cfg.preBossMageOnly);
            cfg.preBossPermanent = ConfigJson.getBool(obj, "preBossPermanent", cfg.preBossPermanent);
            cfg.preBossListMissing = ConfigJson.getBool(obj, "preBossListMissing", cfg.preBossListMissing);
            cfg.preBossPortalColor = ConfigJson.getBool(obj, "preBossPortalColor", cfg.preBossPortalColor);
            cfg.preBossHidePortalParticles = ConfigJson.getBool(obj, "preBossHidePortalParticles", cfg.preBossHidePortalParticles);
            cfg.cryptReminder = ConfigJson.getBool(obj, "cryptReminder", cfg.cryptReminder);
            int remindAt = ConfigJson.getInt(obj, "cryptReminderSeconds", cfg.cryptReminderSeconds);
            cfg.setCryptReminderSeconds(remindAt == OLD_DEFAULT_CRYPT_REMINDER_SECONDS ? DEFAULT_CRYPT_REMINDER_SECONDS : remindAt);
            cfg.cryptReminderParty = ConfigJson.getBool(obj, "cryptReminderParty", cfg.cryptReminderParty);
            cfg.scoreWarningSound = ConfigJson.getBool(obj, "scoreWarningSound", cfg.scoreWarningSound);
            cfg.mimicAlertEnabled = ConfigJson.getBool(obj, "mimicAlertEnabled", cfg.mimicAlertEnabled);
            cfg.mimicAlertMessage = ConfigJson.getString(obj, "mimicAlertMessage", cfg.mimicAlertMessage);
            cfg.princeAlertEnabled = ConfigJson.getBool(obj, "princeAlertEnabled", cfg.princeAlertEnabled);
            cfg.princeAlertMessage = ConfigJson.getString(obj, "princeAlertMessage", cfg.princeAlertMessage);
            cfg.batAlertEnabled = ConfigJson.getBool(obj, "batAlertEnabled", cfg.batAlertEnabled);
            cfg.batAlertMessage = ConfigJson.getString(obj, "batAlertMessage", cfg.batAlertMessage);
            cfg.legacyAlertsMigrated = ConfigJson.getBool(obj, "legacyAlertsMigrated", cfg.legacyAlertsMigrated);
        }
        if (!cfg.legacyAlertsMigrated) {
            migrateLegacyDungeonInfoSettings(cfg);
            instance = cfg;
            // Persist the result and the guard flag now, or the re-read repeats every launch until a setting is touched.
            cfg.save();
            return;
        }
        instance = cfg;
    }

    /** One-time carry-over of the mimic/prince/bat kill alerts and manual 270/300 messages from the old {@code killer560smod-dungeoninfo.json} (read only).
     *  Sets and saves {@link #legacyAlertsMigrated}; a missing or unparseable file leaves the defaults. */
    private static void migrateLegacyDungeonInfoSettings(ScoreCalculatorConfig cfg) {
        cfg.legacyAlertsMigrated = true;
        if (!Files.exists(LEGACY_DUNGEON_INFO_CONFIG_PATH)) return;
        try {
            JsonObject legacy = JsonParser.parseString(Files.readString(LEGACY_DUNGEON_INFO_CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            cfg.mimicAlertEnabled = ConfigJson.getBool(legacy, "mimicMessageEnabled", cfg.mimicAlertEnabled);
            cfg.mimicAlertMessage = ConfigJson.getString(legacy, "mimicMessage", cfg.mimicAlertMessage);
            cfg.princeAlertEnabled = ConfigJson.getBool(legacy, "princeMessageEnabled", cfg.princeAlertEnabled);
            cfg.princeAlertMessage = ConfigJson.getString(legacy, "princeMessage", cfg.princeAlertMessage);
            cfg.batAlertEnabled = ConfigJson.getBool(legacy, "batMessageEnabled", cfg.batAlertEnabled);
            cfg.batAlertMessage = ConfigJson.getString(legacy, "batMessage", cfg.batAlertMessage);
            // The old manual 270/300 "Send Now" text carries over only if customized away from its old default.
            // These alerts used to fire from Dungeon Info; here they need the Score Calculator on, so switch it on if any legacy alert was on.
            // Only the LEGACY file's own keys count: the current alert fields already hold the defaults when old keys are missing.
            boolean legacyAlertOn = ConfigJson.getBool(legacy, "mimicMessageEnabled", false)
                    || ConfigJson.getBool(legacy, "princeMessageEnabled", false)
                    || ConfigJson.getBool(legacy, "batMessageEnabled", false);
            if (!cfg.enabled && legacyAlertOn) {
                cfg.enabled = true;
            }
            String legacy270 = ConfigJson.getString(legacy, "score270Message", null);
            if (legacy270 != null && !"270 score - carrying/leaving is fine from here!".equals(legacy270)) {
                cfg.party270Message = legacy270;
            }
            String legacy300 = ConfigJson.getString(legacy, "score300Message", null);
            if (legacy300 != null && !"300 score!".equals(legacy300)) {
                cfg.party300Message = legacy300;
            }
        } catch (Exception ignored) {
            // Unparseable/missing legacy file: nothing to carry over, defaults stand.
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("preBossWarning", preBossWarning);
        obj.addProperty("preBossMageOnly", preBossMageOnly);
        obj.addProperty("preBossPermanent", preBossPermanent);
        obj.addProperty("preBossListMissing", preBossListMissing);
        obj.addProperty("preBossPortalColor", preBossPortalColor);
        obj.addProperty("preBossHidePortalParticles", preBossHidePortalParticles);
        obj.addProperty("cryptReminder", cryptReminder);
        obj.addProperty("cryptReminderSeconds", cryptReminderSeconds);
        obj.addProperty("cryptReminderParty", cryptReminderParty);
        obj.addProperty("scoreWarningSound", scoreWarningSound);
        obj.addProperty("showBreakdown", showBreakdown);
        obj.addProperty("showSecretsNeeded", showSecretsNeeded);
        obj.addProperty("showCrypts", showCrypts);
        obj.addProperty("showDeaths", showDeaths);
        obj.addProperty("labelColor", labelColor);
        obj.addProperty("subLabelColor", subLabelColor);
        obj.addProperty("valueColor", valueColor);
        obj.addProperty("goodColor", goodColor);
        obj.addProperty("badColor", badColor);
        obj.addProperty("showMimicPrince", showMimicPrince);
        obj.addProperty("textShadow", textShadow);
        obj.addProperty("paulMode", paulMode.name());
        obj.addProperty("assumeSpiritPet", assumeSpiritPet);
        obj.addProperty("chatPuzzleDone", chatPuzzleDone);
        obj.addProperty("title270", title270);
        obj.addProperty("title270Text", title270Text);
        obj.addProperty("party270", party270);
        obj.addProperty("party270Message", party270Message);
        obj.addProperty("title300", title300);
        obj.addProperty("title300Text", title300Text);
        obj.addProperty("party300", party300);
        obj.addProperty("party300Message", party300Message);
        obj.addProperty("chatNote", chatNote);
        obj.addProperty("alertSound", alertSound);
        obj.addProperty("mimicAlertEnabled", mimicAlertEnabled);
        obj.addProperty("mimicAlertMessage", mimicAlertMessage);
        obj.addProperty("princeAlertEnabled", princeAlertEnabled);
        obj.addProperty("princeAlertMessage", princeAlertMessage);
        obj.addProperty("batAlertEnabled", batAlertEnabled);
        obj.addProperty("batAlertMessage", batAlertMessage);
        obj.addProperty("legacyAlertsMigrated", legacyAlertsMigrated);
        ConfigJson.write(CONFIG_PATH, obj);
    }


    public boolean isEnabled() { return enabled && SkyblockGate.allows(); }

    public void setEnabled(boolean v) { enabled = v; }


    public boolean isShowBreakdown() { return showBreakdown; }

    public void setShowBreakdown(boolean v) { showBreakdown = v; }

    public boolean isShowSecretsNeeded() { return showSecretsNeeded; }

    public void setShowSecretsNeeded(boolean v) { showSecretsNeeded = v; }

    public boolean isShowCrypts() { return showCrypts; }

    public void setShowCrypts(boolean v) { showCrypts = v; }

    public boolean isShowDeaths() { return showDeaths; }

    public void setShowDeaths(boolean v) { showDeaths = v; }

    public int getLabelColor() { return labelColor; }
    public void setLabelColor(int rgb) { labelColor = rgb & 0xFFFFFF; }
    public int getSubLabelColor() { return subLabelColor; }
    public void setSubLabelColor(int rgb) { subLabelColor = rgb & 0xFFFFFF; }
    public int getValueColor() { return valueColor; }
    public void setValueColor(int rgb) { valueColor = rgb & 0xFFFFFF; }
    public int getGoodColor() { return goodColor; }
    public void setGoodColor(int rgb) { goodColor = rgb & 0xFFFFFF; }
    public int getBadColor() { return badColor; }
    public void setBadColor(int rgb) { badColor = rgb & 0xFFFFFF; }

    /** One number that changes when any HUD color does (the HUD's line cache compares it). */
    public int colorsKey() { return java.util.Objects.hash(labelColor, subLabelColor, valueColor, goodColor, badColor); }

    public boolean isShowMimicPrince() { return showMimicPrince; }

    public void setShowMimicPrince(boolean v) { showMimicPrince = v; }

    public boolean isTextShadow() { return textShadow; }

    public void setTextShadow(boolean v) { textShadow = v; }


    public PaulMode getPaulMode() { return paulMode; }

    public void setPaulMode(PaulMode v) { paulMode = v == null ? PaulMode.AUTO : v; }

    public boolean isAssumeSpiritPet() { return assumeSpiritPet; }

    public void setAssumeSpiritPet(boolean v) { assumeSpiritPet = v; }

    public boolean isChatPuzzleDone() { return chatPuzzleDone; }

    public void setChatPuzzleDone(boolean v) { chatPuzzleDone = v; }


    public boolean isTitle270() { return title270 && SkyblockGate.allows(); }

    public void setTitle270(boolean v) { title270 = v; }

    public String getTitle270Text() { return title270Text; }

    public void setTitle270Text(String v) { title270Text = v == null ? "" : v; }

    public boolean isParty270() { return party270 && SkyblockGate.allows(); }

    public void setParty270(boolean v) { party270 = v; }

    public String getParty270Message() { return party270Message; }

    public void setParty270Message(String v) { party270Message = v == null ? "" : v; }

    public boolean isTitle300() { return title300 && SkyblockGate.allows(); }

    public void setTitle300(boolean v) { title300 = v; }

    public String getTitle300Text() { return title300Text; }

    public void setTitle300Text(String v) { title300Text = v == null ? "" : v; }

    public boolean isParty300() { return party300 && SkyblockGate.allows(); }

    public void setParty300(boolean v) { party300 = v; }

    public String getParty300Message() { return party300Message; }

    public void setParty300Message(String v) { party300Message = v == null ? "" : v; }

    public boolean isChatNote() { return chatNote && SkyblockGate.allows(); }

    public void setChatNote(boolean v) { chatNote = v; }

    public boolean isPreBossMageOnly() { return preBossMageOnly; }

    public void setPreBossMageOnly(boolean v) { preBossMageOnly = v; }

    public boolean isPreBossPermanent() { return preBossPermanent; }

    public void setPreBossPermanent(boolean v) { preBossPermanent = v; }

    public boolean isPreBossListMissing() { return preBossListMissing; }

    public void setPreBossListMissing(boolean v) { preBossListMissing = v; }

    public boolean isPreBossPortalColor() { return preBossPortalColor; }

    public void setPreBossPortalColor(boolean v) { preBossPortalColor = v; }

    public boolean isPreBossHidePortalParticles() {
        return preBossHidePortalParticles;
    }

    public void setPreBossHidePortalParticles(boolean v) {
        preBossHidePortalParticles = v;
    }

    public boolean isPreBossWarning() {
        return preBossWarning;
    }

    public void setPreBossWarning(boolean v) { preBossWarning = v; }

    public boolean isCryptReminder() { return cryptReminder; }

    public void setCryptReminder(boolean v) { cryptReminder = v; }

    public int getCryptReminderSeconds() { return cryptReminderSeconds; }

    public void setCryptReminderSeconds(int v) {
        int stepped = Math.round(v / (float) CRYPT_REMINDER_STEP) * CRYPT_REMINDER_STEP;
        cryptReminderSeconds = Math.max(MIN_CRYPT_REMINDER_SECONDS, Math.min(MAX_CRYPT_REMINDER_SECONDS, stepped));
    }

    public boolean isCryptReminderParty() { return cryptReminderParty; }

    public void setCryptReminderParty(boolean v) { cryptReminderParty = v; }

    public boolean isScoreWarningSound() { return scoreWarningSound; }

    public void setScoreWarningSound(boolean v) { scoreWarningSound = v; }

    public boolean isAlertSound() { return alertSound; }

    public void setAlertSound(boolean v) { alertSound = v; }


    public boolean isMimicAlertEnabled() { return mimicAlertEnabled && SkyblockGate.allows(); }

    public void setMimicAlertEnabled(boolean v) { mimicAlertEnabled = v; }

    public String getMimicAlertMessage() { return mimicAlertMessage; }

    public void setMimicAlertMessage(String v) { mimicAlertMessage = v == null ? "" : v; }

    public boolean isPrinceAlertEnabled() { return princeAlertEnabled && SkyblockGate.allows(); }

    public void setPrinceAlertEnabled(boolean v) { princeAlertEnabled = v; }

    public String getPrinceAlertMessage() { return princeAlertMessage; }

    public void setPrinceAlertMessage(String v) { princeAlertMessage = v == null ? "" : v; }

    public boolean isBatAlertEnabled() { return batAlertEnabled && SkyblockGate.allows(); }

    public void setBatAlertEnabled(boolean v) { batAlertEnabled = v; }

    public String getBatAlertMessage() { return batAlertMessage; }

    public void setBatAlertMessage(String v) { batAlertMessage = v == null ? "" : v; }
}
