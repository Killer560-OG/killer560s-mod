package com.killer560.hub.maskinvincibility;

import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.BoolFields;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Mask Invincibility Timer settings - see {@link MaskInvincibilityFeature}. Ships disabled
 *  by default. */
public final class MaskInvincibilityConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-maskinvincibility.json");

    private static MaskInvincibilityConfig instance;

    /** Bounds for {@link #getSwapStepDelayTicks()} (whole client ticks, 0-40). A 0 delay still waits one START tick between steps, so no two steps share a tick. */
    public static final int MIN_STEP_DELAY_TICKS = 0;
    public static final int MAX_STEP_DELAY_TICKS = 40;
    public static final int DEFAULT_STEP_DELAY_TICKS = 7;

    private boolean enabled = false;
    private boolean announceToParty = false;
    /** A title on screen when a mask procs. */
    private boolean procTitle = true;
    private boolean procSound = false;
    /** The Proc Sound: a {@code SecretSound.SoundChoice} name, volume 0-1 and pitch 0-2 (defaults are the old pling). */
    private String procSoundId = com.killer560.hub.dungeonalerts.SecretSound.SoundChoice.PLING.name();
    private float procSoundVolume = 1.0f;
    private float procSoundPitch = 0.8f;
    private boolean showSpirit = true;
    private boolean showBonzo = true;
    private boolean showPhoenix = true;
    /** Auto Mask's own choice of what it may swap to, separate from the HUD switches above. */
    private boolean autoSwapSpirit = true;
    private boolean autoSwapBonzo = true;
    private boolean autoSwapPhoenix = true;
    private boolean showItemIcons = false;
    private boolean hideMaskNames = false;
    private boolean onlyInDungeons = true;
    private boolean bossOnly = false;
    private boolean autoSwapEnabled = false;
    private AutoMaskMode autoMaskMode = AutoMaskMode.FULL_AUTO;
    private SwapOrder swapOrder = SwapOrder.MASK_FIRST;
    private int swapKey = com.killer560.hub.util.KeyUtil.NONE;
    private boolean maskKeyEnabled = false;
    private int maskKey = com.killer560.hub.util.KeyUtil.NONE;
    private boolean maskKeyBonzoFirst = false;
    private boolean maskKeyDungeonsOnly = true;
    private boolean maskKeyBossOnly = false;
    private boolean autoMaskDungeonsOnly = true;
    private boolean autoMaskBossOnly = false;
    private int swapStepDelayTicks = DEFAULT_STEP_DELAY_TICKS;
    private boolean rodReturnToPreviousSlot = true;
    private PhoenixRoute phoenixRoute = PhoenixRoute.ROD;

    /** How an automated swap puts Phoenix out: {@link #ROD} (throw a rod, relying on a Hypixel Autopet rule; the default) or
     *  {@link #PETS} (the {@code /pets} menu walk, which {@link MaskSwapper#request} also falls back to when no rod is found). */
    public enum PhoenixRoute {
        ROD,
        PETS
    }

    /** {@link #KEYBIND} swaps only when {@link #getSwapKey()} is pressed; {@link #FULL_AUTO} swaps the moment the worn mask (or Phoenix) procs. */
    public enum AutoMaskMode {
        KEYBIND("Keybind"),
        FULL_AUTO("Full Auto");

        private final String label;

        AutoMaskMode(String label) {
            this.label = label;
        }

        public String label() { return label; }
    }

    /** What an Auto Mask swap tries next: {@link #MASK_FIRST} the other mask (Spirit before Bonzo when none is worn), then Phoenix;
     *  {@link #PHOENIX_FIRST} Phoenix, then the masks. */
    public enum SwapOrder {
        MASK_FIRST("Mask First"),
        PHOENIX_FIRST("Phoenix First");

        private final String label;

        SwapOrder(String label) {
            this.label = label;
        }

        public String label() { return label; }
    }

    private MaskInvincibilityConfig() {
    }

    public static MaskInvincibilityConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** The plain on/off settings: key, default, and how to read and write the field. */
    private static final BoolFields<MaskInvincibilityConfig> BOOLS = new BoolFields<MaskInvincibilityConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("announceToParty", false, c -> c.announceToParty, (c, v) -> c.announceToParty = v)
            .add("procTitle", true, c -> c.procTitle, (c, v) -> c.procTitle = v)
            .add("procSound", false, c -> c.procSound, (c, v) -> c.procSound = v)
            .add("showSpirit", true, c -> c.showSpirit, (c, v) -> c.showSpirit = v)
            .add("showBonzo", true, c -> c.showBonzo, (c, v) -> c.showBonzo = v)
            .add("showPhoenix", true, c -> c.showPhoenix, (c, v) -> c.showPhoenix = v)
            .add("autoSwapSpirit", true, c -> c.autoSwapSpirit, (c, v) -> c.autoSwapSpirit = v)
            .add("autoSwapBonzo", true, c -> c.autoSwapBonzo, (c, v) -> c.autoSwapBonzo = v)
            .add("autoSwapPhoenix", true, c -> c.autoSwapPhoenix, (c, v) -> c.autoSwapPhoenix = v)
            .add("showItemIcons", false, c -> c.showItemIcons, (c, v) -> c.showItemIcons = v)
            .add("hideMaskNames", false, c -> c.hideMaskNames, (c, v) -> c.hideMaskNames = v)
            .add("onlyInDungeons", true, c -> c.onlyInDungeons, (c, v) -> c.onlyInDungeons = v)
            .add("bossOnly", false, c -> c.bossOnly, (c, v) -> c.bossOnly = v)
            .add("autoMaskDungeonsOnly", true, c -> c.autoMaskDungeonsOnly, (c, v) -> c.autoMaskDungeonsOnly = v)
            .add("maskKeyEnabled", false, c -> c.maskKeyEnabled, (c, v) -> c.maskKeyEnabled = v)
            .add("maskKeyBonzoFirst", false, c -> c.maskKeyBonzoFirst, (c, v) -> c.maskKeyBonzoFirst = v)
            .add("maskKeyDungeonsOnly", true, c -> c.maskKeyDungeonsOnly, (c, v) -> c.maskKeyDungeonsOnly = v)
            .add("maskKeyBossOnly", false, c -> c.maskKeyBossOnly, (c, v) -> c.maskKeyBossOnly = v)
            .add("autoMaskBossOnly", false, c -> c.autoMaskBossOnly, (c, v) -> c.autoMaskBossOnly = v)
            .add("rodReturnToPreviousSlot", true, c -> c.rodReturnToPreviousSlot, (c, v) -> c.rodReturnToPreviousSlot = v)
            .add("autoSwapEnabled", false, c -> c.autoSwapEnabled, (c, v) -> c.autoSwapEnabled = v);

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new MaskInvincibilityConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            MaskInvincibilityConfig cfg = new MaskInvincibilityConfig();
            BOOLS.load(cfg, obj);
            // Ticks key; an older file has only the millisecond key: ms / 50, rounded. The ms key is not written again.
            if (obj.has("swapStepDelayTicks")) {
                cfg.swapStepDelayTicks = clampDelay(ConfigJson.getInt(obj, "swapStepDelayTicks", DEFAULT_STEP_DELAY_TICKS));
            } else if (obj.has("swapStepDelayMs")) {
                cfg.swapStepDelayTicks = clampDelay((int) Math.round(ConfigJson.getInt(obj, "swapStepDelayMs", 350) / 50.0));
            }
            // A file from before Mode existed always swapped on a proc: a missing key reads as Full Auto.
            cfg.autoMaskMode = ConfigJson.getEnum(obj, "autoMaskMode", AutoMaskMode.class, AutoMaskMode.FULL_AUTO);
            cfg.swapOrder = ConfigJson.getEnum(obj, "autoMaskSwapOrder", SwapOrder.class, SwapOrder.MASK_FIRST);
            cfg.swapKey = com.killer560.hub.util.KeyUtil.sanitizeBind(
                    ConfigJson.getInt(obj, "autoMaskSwapKey", com.killer560.hub.util.KeyUtil.NONE));
            cfg.maskKey = com.killer560.hub.util.KeyUtil.sanitize(
                    ConfigJson.getInt(obj, "maskKey", com.killer560.hub.util.KeyUtil.NONE));
            cfg.phoenixRoute = ConfigJson.getEnum(obj, "phoenixRoute", PhoenixRoute.class, PhoenixRoute.ROD);
            cfg.procSoundId = com.killer560.hub.dungeonalerts.SecretSound.SoundChoice.byName(
                    ConfigJson.getString(obj, "procSoundId", cfg.procSoundId)).name();
            cfg.procSoundVolume = Math.max(0f, Math.min(1f, ConfigJson.getFloat(obj, "procSoundVolume", 1.0f)));
            cfg.procSoundPitch = Math.max(0f, Math.min(2f, ConfigJson.getFloat(obj, "procSoundPitch", 0.8f)));
            // Not gated on CHEAT_FEATURES_ENABLED here: isAutoSwapEnabled() gates every read, and gating the raw field
            // would persist false back to disk after a legit-build session.
            instance = cfg;
        } catch (Exception e) {
            instance = new MaskInvincibilityConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        BOOLS.save(this, obj);
        obj.addProperty("autoMaskMode", getAutoMaskMode().name());
        obj.addProperty("autoMaskSwapOrder", getSwapOrder().name());
        obj.addProperty("autoMaskSwapKey", swapKey);
        obj.addProperty("maskKey", maskKey);
        obj.addProperty("swapStepDelayTicks", swapStepDelayTicks);
        obj.addProperty("phoenixRoute", phoenixRoute.name());
        obj.addProperty("procSoundId", procSoundId);
        obj.addProperty("procSoundVolume", procSoundVolume);
        obj.addProperty("procSoundPitch", procSoundPitch);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    /** Party-chat announce, its own toggle next to the client-side one; default OFF. */
    public boolean isProcTitle() { return procTitle; }

    public boolean isProcSound() { return procSound; }

    public void setProcSound(boolean v) { this.procSound = v; }

    public String getProcSoundId() { return procSoundId; }

    public void setProcSoundId(String id) { this.procSoundId = id; }

    public float getProcSoundVolume() { return procSoundVolume; }

    public void setProcSoundVolume(float v) { this.procSoundVolume = Math.max(0f, Math.min(1f, v)); }

    public float getProcSoundPitch() { return procSoundPitch; }

    public void setProcSoundPitch(float v) { this.procSoundPitch = Math.max(0f, Math.min(2f, v)); }

    public void setProcTitle(boolean procTitle) { this.procTitle = procTitle; }

    public boolean isAnnounceToParty() { return announceToParty; }

    public void setAnnounceToParty(boolean announceToParty) { this.announceToParty = announceToParty; }

    /** Which masks you own; also makes Auto Mask skip a type this is off for ({@link MaskInvincibilityFeature#unusable}). */
    public boolean isShowSpirit() { return showSpirit; }

    public void setShowSpirit(boolean showSpirit) { this.showSpirit = showSpirit; }

    /** @see #isShowSpirit() */
    public boolean isShowBonzo() { return showBonzo; }

    public void setShowBonzo(boolean showBonzo) { this.showBonzo = showBonzo; }

    /** @see #isShowSpirit() */
    public boolean isShowPhoenix() { return showPhoenix; }

    public void setShowPhoenix(boolean showPhoenix) { this.showPhoenix = showPhoenix; }

    /** Auto Mask may swap to Spirit Mask (default on). Separate from the HUD's {@link #isShowSpirit()}, which
     *  also still stops a swap to a mask you have switched off there. */
    public boolean isAutoSwapSpirit() { return autoSwapSpirit; }

    public void setAutoSwapSpirit(boolean autoSwapSpirit) { this.autoSwapSpirit = autoSwapSpirit; }

    /** Auto Mask may swap to Bonzo's Mask (default on). See {@link #isAutoSwapSpirit()}. */
    public boolean isAutoSwapBonzo() { return autoSwapBonzo; }

    public void setAutoSwapBonzo(boolean autoSwapBonzo) { this.autoSwapBonzo = autoSwapBonzo; }

    /** Auto Mask may swap to Phoenix (default on). See {@link #isAutoSwapSpirit()}. */
    public boolean isAutoSwapPhoenix() { return autoSwapPhoenix; }

    public void setAutoSwapPhoenix(boolean autoSwapPhoenix) { this.autoSwapPhoenix = autoSwapPhoenix; }

    /** Draws the real item's texture next to each timer line (the stack out of your own inventory when it is
     *  there, a generic head otherwise). */
    public boolean isShowItemIcons() { return showItemIcons; }

    public void setShowItemIcons(boolean showItemIcons) { this.showItemIcons = showItemIcons; }

    /** Only the icon and the time, no "Spirit Mask:" label. Needs {@link #isShowItemIcons()} on to mean anything. */
    public boolean isHideMaskNames() { return hideMaskNames; }

    public void setHideMaskNames(boolean hideMaskNames) { this.hideMaskNames = hideMaskNames; }

    /** Only show the invulnerabilities in dungeons. */
    public boolean isOnlyInDungeons() { return onlyInDungeons; }

    public void setOnlyInDungeons(boolean onlyInDungeons) { this.onlyInDungeons = onlyInDungeons; }

    /** Boss fights only; independent of {@link #isOnlyInDungeons()}, like Secrets' Boss Only. */
    public boolean isBossOnly() { return bossOnly; }

    public void setBossOnly(boolean bossOnly) { this.bossOnly = bossOnly; }

    /** Pause between two steps of one automated swap (command -> menu -> click -> close), in whole client ticks. */
    public int getSwapStepDelayTicks() { return swapStepDelayTicks; }

    public void setSwapStepDelayTicks(int swapStepDelayTicks) { this.swapStepDelayTicks = clampDelay(swapStepDelayTicks); }

    /** Keybind or Full Auto - see {@link AutoMaskMode}. */
    public AutoMaskMode getAutoMaskMode() { return autoMaskMode == null ? AutoMaskMode.FULL_AUTO : autoMaskMode; }

    public void setAutoMaskMode(AutoMaskMode autoMaskMode) {
        this.autoMaskMode = autoMaskMode == null ? AutoMaskMode.FULL_AUTO : autoMaskMode;
    }

    /** Mask First or Phoenix First - see {@link SwapOrder}. */
    public SwapOrder getSwapOrder() { return swapOrder == null ? SwapOrder.MASK_FIRST : swapOrder; }

    public void setSwapOrder(SwapOrder swapOrder) { this.swapOrder = swapOrder == null ? SwapOrder.MASK_FIRST : swapOrder; }

    /** The Keybind mode's key or mouse button ({@link com.killer560.hub.util.KeyUtil} code), unbound by default. */
    public int getSwapKey() { return swapKey; }

    public void setSwapKey(int swapKey) { this.swapKey = com.killer560.hub.util.KeyUtil.sanitizeBind(swapKey); }

    /** Auto Mask never acts outside the Catacombs (default on). Separate from the HUD's {@link #isOnlyInDungeons()}. */
    public boolean isAutoMaskDungeonsOnly() { return autoMaskDungeonsOnly; }

    public void setAutoMaskDungeonsOnly(boolean autoMaskDungeonsOnly) { this.autoMaskDungeonsOnly = autoMaskDungeonsOnly; }

    /** Auto Mask acts only in the floor's boss fight, never in the clear (default off); implies Dungeons Only.
     *  Separate from the HUD's {@link #isBossOnly()}. */
    public boolean isAutoMaskBossOnly() { return autoMaskBossOnly; }

    public void setAutoMaskBossOnly(boolean autoMaskBossOnly) { this.autoMaskBossOnly = autoMaskBossOnly; }

    /** Switch back to the slot you were holding once the rod has been thrown. */
    public boolean isRodReturnToPreviousSlot() { return rodReturnToPreviousSlot; }

    public void setRodReturnToPreviousSlot(boolean rodReturnToPreviousSlot) {
        this.rodReturnToPreviousSlot = rodReturnToPreviousSlot;
    }

    /** Which route {@link MaskSwapper} uses to put Phoenix out. See {@link PhoenixRoute}. */
    public PhoenixRoute getPhoenixRoute() { return phoenixRoute == null ? PhoenixRoute.ROD : phoenixRoute; }

    public void setPhoenixRoute(PhoenixRoute phoenixRoute) {
        this.phoenixRoute = phoenixRoute == null ? PhoenixRoute.ROD : phoenixRoute;
    }

    private static int clampDelay(int ticks) { return Math.max(MIN_STEP_DELAY_TICKS, Math.min(MAX_STEP_DELAY_TICKS, ticks)); }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} - automatically swaps
     *  your worn mask, a real automation. */
    public boolean isAutoSwapEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoSwapEnabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setAutoSwapEnabled(boolean autoSwapEnabled) { this.autoSwapEnabled = autoSwapEnabled; }

    public boolean isMaskKeyEnabled() { return maskKeyEnabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public boolean isMaskKeyEnabledRaw() { return maskKeyEnabled; }

    public void setMaskKeyEnabled(boolean v) { maskKeyEnabled = v; }

    public int getMaskKey() { return maskKey; }

    public void setMaskKey(int code) { maskKey = com.killer560.hub.util.KeyUtil.sanitize(code); }

    public boolean isMaskKeyBonzoFirst() { return maskKeyBonzoFirst; }

    public void setMaskKeyBonzoFirst(boolean v) { maskKeyBonzoFirst = v; }

    public boolean isMaskKeyDungeonsOnly() { return maskKeyDungeonsOnly; }

    public void setMaskKeyDungeonsOnly(boolean v) { maskKeyDungeonsOnly = v; }

    public boolean isMaskKeyBossOnly() { return maskKeyBossOnly; }

    public void setMaskKeyBossOnly(boolean v) { maskKeyBossOnly = v; }
}
