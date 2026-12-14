package com.killer560.hub.chattidy;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persisted Chat Hider settings: one master switch over Chat Tidy's two rules (see {@link ChatTidy}) and the six hides
 * matched in {@code objecthider/ObjectHiderFeature}. The file keeps Chat Tidy's name ({@code killer560smod-chattidy.json}).
 * <p>
 * A file without {@code enabled} predates Chat Hider and is migrated once (see {@link #load()}) and saved at once: the
 * master is ON if either old feature had anything on, and the six hides come from Object Hider's file.
 */
public final class ChatTidyConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-chattidy.json");
    /** Where Hide Chat Messages' six switches lived before the migration. */
    private static final Path OBJECT_HIDER_PATH = ModPaths.config("killer560smod-objecthider.json");
    static final String[] HIDE_CHAT_KEYS = {"hideUselessMessages", "hideDiscordWarnings", "hideMicrosoftWarnings",
            "hideEmptyChatMessages", "hideActionbar", "hideNonRankInvites"};

    private static volatile ChatTidyConfig instance;

    private boolean enabled = false;
    private boolean stackDuplicates = false;
    private boolean hideDamageMessages = false;
    private boolean hideUselessMessages = false;
    private boolean hideDiscordWarnings = false;
    private boolean hideMicrosoftWarnings = false;
    private boolean hideEmptyChatMessages = false;
    private boolean hideActionbar = false;
    private boolean hideNonRankInvites = false;
    private boolean hideBanAnnouncements = false;
    // Mining pack: default ON, still under the Chat Hider master switch.
    private boolean hideMiningReminders = true;
    private boolean hideSackMessages = true;
    private boolean hideAlreadyLooted = true;
    private boolean hideUnknownCommand = true;
    private boolean hideKillCombo = false;
    // Dungeon pack: each hides one family of dungeon chat, only while in a dungeon (ChatTidy).
    private boolean hideBossDialogue = false;
    private boolean hideMort = false;
    private boolean hideBlessings = false;
    private boolean hideOthersPickups = false;
    private boolean hideAbilitySpam = false;
    private boolean hideDungeonBreaker = false;
    private boolean hideMelodyProgress = false;
    private boolean muteMelody = false;
    /** Custom hide list: words or lines separated by '|', typed in the tab. */
    private String hideCustom = "";
    private String[] hideCustomLower = new String[0];

    private ChatTidyConfig() {
    }

    public static ChatTidyConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static synchronized void load() {
        ChatTidyConfig cfg = new ChatTidyConfig();
        boolean migrate = true;
        JsonObject obj = null;
        if (Files.exists(CONFIG_PATH)) {
            try {
                obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception e) {
                obj = null;
            }
        }
        if (obj != null) {
            cfg.stackDuplicates = ConfigJson.getBool(obj, "stackDuplicates", false);
            cfg.hideDamageMessages = ConfigJson.getBool(obj, "hideDamageMessages", false);
            if (obj.has("enabled")) {
                migrate = false;
                cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
                cfg.hideUselessMessages = ConfigJson.getBool(obj, "hideUselessMessages", false);
                cfg.hideDiscordWarnings = ConfigJson.getBool(obj, "hideDiscordWarnings", false);
                cfg.hideMicrosoftWarnings = ConfigJson.getBool(obj, "hideMicrosoftWarnings", false);
                cfg.hideEmptyChatMessages = ConfigJson.getBool(obj, "hideEmptyChatMessages", false);
                cfg.hideActionbar = ConfigJson.getBool(obj, "hideActionbar", false);
                cfg.hideNonRankInvites = ConfigJson.getBool(obj, "hideNonRankInvites", false);
                cfg.hideBanAnnouncements = ConfigJson.getBool(obj, "hideBanAnnouncements", false);
                cfg.hideMiningReminders = ConfigJson.getBool(obj, "hideMiningReminders", true);
                cfg.hideSackMessages = ConfigJson.getBool(obj, "hideSackMessages", true);
                cfg.hideAlreadyLooted = ConfigJson.getBool(obj, "hideAlreadyLooted", true);
                cfg.hideUnknownCommand = ConfigJson.getBool(obj, "hideUnknownCommand", true);
                cfg.hideKillCombo = ConfigJson.getBool(obj, "hideKillCombo", false);
                cfg.hideBossDialogue = ConfigJson.getBool(obj, "hideBossDialogue", false);
                cfg.hideMort = ConfigJson.getBool(obj, "hideMort", false);
                cfg.hideBlessings = ConfigJson.getBool(obj, "hideBlessings", false);
                cfg.hideOthersPickups = ConfigJson.getBool(obj, "hideOthersPickups", false);
                cfg.hideAbilitySpam = ConfigJson.getBool(obj, "hideAbilitySpam", false);
                cfg.setHideCustom(ConfigJson.getString(obj, "hideCustom", ""));
                cfg.hideDungeonBreaker = ConfigJson.getBool(obj, "hideDungeonBreaker", false);
                cfg.hideMelodyProgress = ConfigJson.getBool(obj, "hideMelodyProgress", false);
                cfg.muteMelody = ConfigJson.getBool(obj, "muteMelody", false);
            }
        }
        if (migrate) {
            // Decided from the OLD files' keys only (docs/LESSONS.md: never from fields a carry-over already filled).
            JsonObject old = readObjectHider();
            boolean anyHideChat = false;
            if (old != null) {
                cfg.hideUselessMessages = ConfigJson.getBool(old, "hideUselessMessages", false);
                cfg.hideDiscordWarnings = ConfigJson.getBool(old, "hideDiscordWarnings", false);
                cfg.hideMicrosoftWarnings = ConfigJson.getBool(old, "hideMicrosoftWarnings", false);
                cfg.hideEmptyChatMessages = ConfigJson.getBool(old, "hideEmptyChatMessages", false);
                cfg.hideActionbar = ConfigJson.getBool(old, "hideActionbar", false);
                cfg.hideNonRankInvites = ConfigJson.getBool(old, "hideNonRankInvites", false);
                for (String k : HIDE_CHAT_KEYS) {
                    anyHideChat |= ConfigJson.getBool(old, k, false);
                }
            }
            boolean anyTidy = obj != null && (ConfigJson.getBool(obj, "stackDuplicates", false)
                    || ConfigJson.getBool(obj, "hideDamageMessages", false));
            cfg.enabled = anyHideChat || anyTidy;
            instance = cfg;
            if (obj != null || old != null) {
                cfg.save();
            }
            return;
        }
        instance = cfg;
    }

    private static JsonObject readObjectHider() {
        if (!Files.exists(OBJECT_HIDER_PATH)) {
            return null;
        }
        try {
            return JsonParser.parseString(Files.readString(OBJECT_HIDER_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("stackDuplicates", stackDuplicates);
        obj.addProperty("hideDamageMessages", hideDamageMessages);
        obj.addProperty("hideUselessMessages", hideUselessMessages);
        obj.addProperty("hideDiscordWarnings", hideDiscordWarnings);
        obj.addProperty("hideMicrosoftWarnings", hideMicrosoftWarnings);
        obj.addProperty("hideEmptyChatMessages", hideEmptyChatMessages);
        obj.addProperty("hideActionbar", hideActionbar);
        obj.addProperty("hideNonRankInvites", hideNonRankInvites);
        obj.addProperty("hideBanAnnouncements", hideBanAnnouncements);
        obj.addProperty("hideMiningReminders", hideMiningReminders);
        obj.addProperty("hideSackMessages", hideSackMessages);
        obj.addProperty("hideAlreadyLooted", hideAlreadyLooted);
        obj.addProperty("hideUnknownCommand", hideUnknownCommand);
        obj.addProperty("hideKillCombo", hideKillCombo);
        obj.addProperty("hideBossDialogue", hideBossDialogue);
        obj.addProperty("hideMort", hideMort);
        obj.addProperty("hideBlessings", hideBlessings);
        obj.addProperty("hideOthersPickups", hideOthersPickups);
        obj.addProperty("hideAbilitySpam", hideAbilitySpam);
        obj.addProperty("hideDungeonBreaker", hideDungeonBreaker);
        obj.addProperty("hideMelodyProgress", hideMelodyProgress);
        obj.addProperty("muteMelody", muteMelody);
        obj.addProperty("hideCustom", hideCustom);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    // ---- gated (what the features read): master AND rule AND Skyblock Only ------------------------------------

    public String getHideCustom() {
        return hideCustom;
    }

    /** Sets the custom list: entries split on '|', trimmed, empty ones dropped, at most 50 of 100 characters each. */
    public void setHideCustom(String v) {
        String[] parts = (v == null ? "" : v).split("[|]");
        java.util.List<String> keep = new java.util.ArrayList<>();
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty() && keep.size() < 50) {
                keep.add(t.length() > 100 ? t.substring(0, 100) : t);
            }
        }
        hideCustom = String.join(" | ", keep);
        hideCustomLower = keep.stream().map(x -> x.toLowerCase(java.util.Locale.ROOT)).toArray(String[]::new);
    }

    public boolean hidesAnyCustom() {
        return hideCustomLower.length > 0 && isEnabled();
    }

    /** True when the Chat Hider is on and {@code plain} contains one of the player's own entries (any case). */
    public boolean hidesCustom(String plain) {
        if (hideCustomLower.length == 0 || !isEnabled()) {
            return false;
        }
        String low = plain.toLowerCase(java.util.Locale.ROOT);
        for (String e : hideCustomLower) {
            if (low.contains(e)) {
                return true;
            }
        }
        return false;
    }

    private boolean on(boolean rule) {
        return enabled && rule && SkyblockGate.allows();
    }

    public boolean isEnabled() {
        return enabled && SkyblockGate.allows();
    }

    public boolean isStackDuplicates() {
        return on(stackDuplicates);
    }

    /** Hide Damage Messages: ability-damage AND incoming-hit lines (one switch). */
    public boolean isHideDamageMessages() {
        return on(hideDamageMessages);
    }

    public boolean isHideMiningReminders() {
        return on(hideMiningReminders);
    }

    public boolean getHideMiningRemindersRaw() {
        return hideMiningReminders;
    }

    public void setHideMiningReminders(boolean v) {
        hideMiningReminders = v;
    }

    public boolean isHideSackMessages() {
        return on(hideSackMessages);
    }

    public boolean getHideSackMessagesRaw() {
        return hideSackMessages;
    }

    public void setHideSackMessages(boolean v) {
        hideSackMessages = v;
    }

    public boolean isHideAlreadyLooted() {
        return on(hideAlreadyLooted);
    }

    public boolean getHideAlreadyLootedRaw() {
        return hideAlreadyLooted;
    }

    public void setHideAlreadyLooted(boolean v) {
        hideAlreadyLooted = v;
    }

    public boolean isHideUnknownCommand() {
        return on(hideUnknownCommand);
    }

    public boolean getHideUnknownCommandRaw() {
        return hideUnknownCommand;
    }

    public void setHideUnknownCommand(boolean v) {
        hideUnknownCommand = v;
    }

    public boolean isHideKillCombo() {
        return on(hideKillCombo);
    }

    public boolean getHideKillComboRaw() {
        return hideKillCombo;
    }

    public void setHideKillCombo(boolean v) {
        hideKillCombo = v;
    }

    public boolean isHideUselessMessages() {
        return on(hideUselessMessages);
    }

    public boolean isHideDiscordWarnings() {
        return on(hideDiscordWarnings);
    }

    public boolean isHideMicrosoftWarnings() {
        return on(hideMicrosoftWarnings);
    }

    public boolean isHideEmptyChatMessages() {
        return on(hideEmptyChatMessages);
    }

    public boolean isHideActionbar() {
        return on(hideActionbar);
    }

    public boolean isHideNonRankInvites() {
        return on(hideNonRankInvites);
    }

    /** Hide Ban Announcements: Watchdog's "has banned N players" / staff's "banned an additional N". */
    public boolean isHideBanAnnouncements() {
        return on(hideBanAnnouncements);
    }

    public boolean isHideBossDialogue() {
        return on(hideBossDialogue);
    }

    public boolean isHideMort() {
        return on(hideMort);
    }

    public boolean isHideBlessings() {
        return on(hideBlessings);
    }

    public boolean isHideOthersPickups() {
        return on(hideOthersPickups);
    }

    public boolean isHideAbilitySpam() {
        return on(hideAbilitySpam);
    }

    public boolean isHideDungeonBreaker() {
        return on(hideDungeonBreaker);
    }

    public boolean isHideMelodyProgress() {
        return on(hideMelodyProgress);
    }

    public boolean isMuteMelody() {
        return on(muteMelody);
    }

    // ---- raw (what the settings menu shows) -----------------------------------------------------------------

    public boolean getEnabledRaw() {
        return enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
    }

    public boolean getStackDuplicatesRaw() {
        return stackDuplicates;
    }

    public void setStackDuplicates(boolean v) {
        stackDuplicates = v;
    }

    public boolean getHideDamageMessagesRaw() {
        return hideDamageMessages;
    }

    public void setHideDamageMessages(boolean v) {
        hideDamageMessages = v;
    }

    public boolean getHideUselessMessagesRaw() {
        return hideUselessMessages;
    }

    public void setHideUselessMessages(boolean v) {
        hideUselessMessages = v;
    }

    public boolean getHideDiscordWarningsRaw() {
        return hideDiscordWarnings;
    }

    public void setHideDiscordWarnings(boolean v) {
        hideDiscordWarnings = v;
    }

    public boolean getHideMicrosoftWarningsRaw() {
        return hideMicrosoftWarnings;
    }

    public void setHideMicrosoftWarnings(boolean v) {
        hideMicrosoftWarnings = v;
    }

    public boolean getHideEmptyChatMessagesRaw() {
        return hideEmptyChatMessages;
    }

    public void setHideEmptyChatMessages(boolean v) {
        hideEmptyChatMessages = v;
    }

    public boolean getHideActionbarRaw() {
        return hideActionbar;
    }

    public void setHideActionbar(boolean v) {
        hideActionbar = v;
    }

    public boolean getHideNonRankInvitesRaw() {
        return hideNonRankInvites;
    }

    public void setHideNonRankInvites(boolean v) {
        hideNonRankInvites = v;
    }

    public boolean getHideBanAnnouncementsRaw() {
        return hideBanAnnouncements;
    }

    public void setHideBanAnnouncements(boolean v) {
        hideBanAnnouncements = v;
    }

    public boolean getHideBossDialogueRaw() {
        return hideBossDialogue;
    }

    public void setHideBossDialogue(boolean v) {
        hideBossDialogue = v;
    }

    public boolean getHideMortRaw() {
        return hideMort;
    }

    public void setHideMort(boolean v) {
        hideMort = v;
    }

    public boolean getHideBlessingsRaw() {
        return hideBlessings;
    }

    public void setHideBlessings(boolean v) {
        hideBlessings = v;
    }

    public boolean getHideOthersPickupsRaw() {
        return hideOthersPickups;
    }

    public void setHideOthersPickups(boolean v) {
        hideOthersPickups = v;
    }

    public boolean getHideAbilitySpamRaw() {
        return hideAbilitySpam;
    }

    public void setHideAbilitySpam(boolean v) {
        hideAbilitySpam = v;
    }

    public boolean getHideDungeonBreakerRaw() {
        return hideDungeonBreaker;
    }

    public void setHideDungeonBreaker(boolean v) {
        hideDungeonBreaker = v;
    }

    public boolean getHideMelodyProgressRaw() {
        return hideMelodyProgress;
    }

    public void setHideMelodyProgress(boolean v) {
        hideMelodyProgress = v;
    }

    public boolean getMuteMelodyRaw() {
        return muteMelody;
    }

    public void setMuteMelody(boolean v) {
        muteMelody = v;
    }
}
