package com.killer560.hub.enchantcolors;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.SkyblockGate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted "Enchant Colors" settings (see {@link EnchantColorsFeature}). Ships disabled by default. Gated on {@link SkyblockGate}:
 *  it reads Hypixel's own lore text and {@code ExtraAttributes} NBT. One color per tier (Poor/Good/Great/Perfect) plus the
 *  Ultimate color; an old file's unused keys are ignored by {@link ConfigJson}'s per-key reads. */
public final class EnchantColorsConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-enchantcolors.json");

    private static EnchantColorsConfig instance;

    private boolean enabled = false;
    /** Color only enchants known to the tier table. When on, an enchant {@link EnchantColorsDefaults#TIERS} has no entry for is left exactly as Hypixel sent it. */
    private boolean onlyKnownEnchants = true;
    /** Color for a recognized-but-untiered enchant while {@link #onlyKnownEnchants} is off. In practice this
     *  should rarely fire - {@link EnchantColorsDefaults#TIERS} is sourced from the repo data - but
     *  Hypixel adding a brand new enchant before this table is updated would otherwise go uncolored. */
    private int unknownColor = EnchantColorsDefaults.UNKNOWN;
    private int poorColor = EnchantColorsDefaults.POOR;
    private int goodColor = EnchantColorsDefaults.GOOD;
    private int greatColor = EnchantColorsDefaults.GREAT;
    private int perfectColor = EnchantColorsDefaults.PERFECT;
    /** The reference's Perfect color is {@code LorenzColor.CHROMA}, an animated rainbow rather than a fixed color
     *  (see {@link EnchantColorsDefaults}), so this defaults ON. Turn it off to use {@link #perfectColor}, which
     *  the color picker can express. */
    private boolean perfectChroma = true;
    /** Chroma waterfall: how fast the color bands sweep (x, 1 = one cycle in 3 s) and how
     *  wide they are (x, 1 = one rainbow per 160 GUI units along the diagonal). See {@code util/ChromaWave}. */
    public static final float MIN_CHROMA_SPEED = 0.1f, MAX_CHROMA_SPEED = 5f;
    public static final float MIN_CHROMA_SIZE = 0.25f, MAX_CHROMA_SIZE = 4f;
    private float chromaSpeed = 1f;
    private float chromaSize = 1f;
    /** The default (boldPerfectEnchant) - kept as a toggle rather than hardcoded, same as Ultimate. */
    private boolean perfectBold = false;
    private boolean ultimateEnabled = true;
    private int ultimateColor = EnchantColorsDefaults.ULTIMATE;
    /** The reference always renders ultimates bold; kept as a toggle rather than hardcoded. */
    private boolean ultimateBold = true;
    /** {@link EnchantColorsDefaults#TIERS}' {@code maxLevel} is the enchant's real ceiling (Giant Killer's is 7, not 5), so
     *  {@code nbtLevel >= maxLevel} colors it Perfect. Defaults ON; OFF is an escape hatch if the table drifts out of date:
     *  nothing above {@code goodLevel} is then called Perfect. */
    private boolean trueMaxDetection = true;
    /** Hide Enchant Descriptions (its own feature in the same file); Enchanted Books keep theirs unless hideOnBooks. */
    private boolean hideDescriptions = false;
    private boolean hideOnBooks = false;

    private EnchantColorsConfig() {
    }

    public static EnchantColorsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new EnchantColorsConfig();
            // A profile switch that leaves no file must not keep serving tooltips cached under the old colors.
            EnchantColorsFeature.clearCache();
            return;
        }
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            EnchantColorsConfig cfg = new EnchantColorsConfig();
            // Per-key reads (util/ConfigJson): one bad value must not reset the whole file to defaults.
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.onlyKnownEnchants = ConfigJson.getBool(obj, "onlyKnownEnchants", true);
            cfg.unknownColor = ConfigJson.getInt(obj, "unknownColor", EnchantColorsDefaults.UNKNOWN);
            cfg.poorColor = ConfigJson.getInt(obj, "poorColor", EnchantColorsDefaults.POOR);
            cfg.goodColor = ConfigJson.getInt(obj, "goodColor", EnchantColorsDefaults.GOOD);
            cfg.greatColor = ConfigJson.getInt(obj, "greatColor", EnchantColorsDefaults.GREAT);
            cfg.perfectColor = ConfigJson.getInt(obj, "perfectColor", EnchantColorsDefaults.PERFECT);
            cfg.perfectChroma = ConfigJson.getBool(obj, "perfectChroma", true);
            cfg.setChromaSpeed(ConfigJson.getFloat(obj, "chromaSpeed", 1f));
            cfg.setChromaSize(ConfigJson.getFloat(obj, "chromaSize", 1f));
            cfg.perfectBold = ConfigJson.getBool(obj, "perfectBold", false);
            cfg.ultimateEnabled = ConfigJson.getBool(obj, "ultimateEnabled", true);
            cfg.ultimateColor = ConfigJson.getInt(obj, "ultimateColor", EnchantColorsDefaults.ULTIMATE);
            cfg.ultimateBold = ConfigJson.getBool(obj, "ultimateBold", true);
            cfg.trueMaxDetection = ConfigJson.getBool(obj, "trueMaxDetection", true);
            cfg.hideDescriptions = ConfigJson.getBool(obj, "hideDescriptions", false);
            cfg.hideOnBooks = ConfigJson.getBool(obj, "hideOnBooks", false);
            instance = cfg;
        } catch (Exception e) {
            instance = new EnchantColorsConfig();
        }
        EnchantColorsFeature.clearCache();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("onlyKnownEnchants", onlyKnownEnchants);
        obj.addProperty("unknownColor", unknownColor);
        obj.addProperty("poorColor", poorColor);
        obj.addProperty("goodColor", goodColor);
        obj.addProperty("greatColor", greatColor);
        obj.addProperty("perfectColor", perfectColor);
        obj.addProperty("perfectChroma", perfectChroma);
        obj.addProperty("chromaSpeed", chromaSpeed);
        obj.addProperty("chromaSize", chromaSize);
        obj.addProperty("perfectBold", perfectBold);
        obj.addProperty("ultimateEnabled", ultimateEnabled);
        obj.addProperty("ultimateColor", ultimateColor);
        obj.addProperty("ultimateBold", ultimateBold);
        obj.addProperty("trueMaxDetection", trueMaxDetection);
        obj.addProperty("hideDescriptions", hideDescriptions);
        obj.addProperty("hideOnBooks", hideOnBooks);
        ConfigJson.write(CONFIG_PATH, obj);
        // Every rendered tooltip is cached by lore identity, so an edit has to invalidate it or the new color wouldn't show
        // until you hovered something else.
        EnchantColorsFeature.clearCache();
    }

    /** Real value, ignoring "Skyblock Only" - for the settings screen, which must show what is actually on. */
    public boolean isEnabledRaw() {
        return enabled;
    }

    public boolean isEnabled() {
        return enabled && SkyblockGate.allows();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isOnlyKnownEnchants() {
        return onlyKnownEnchants;
    }

    public void setOnlyKnownEnchants(boolean onlyKnownEnchants) {
        this.onlyKnownEnchants = onlyKnownEnchants;
    }

    public int getUnknownColor() {
        return unknownColor;
    }

    public void setUnknownColor(int unknownColor) {
        this.unknownColor = unknownColor;
    }

    public int getPoorColor() {
        return poorColor;
    }

    public void setPoorColor(int poorColor) {
        this.poorColor = poorColor;
    }

    public int getGoodColor() {
        return goodColor;
    }

    public void setGoodColor(int goodColor) {
        this.goodColor = goodColor;
    }

    public int getGreatColor() {
        return greatColor;
    }

    public void setGreatColor(int greatColor) {
        this.greatColor = greatColor;
    }

    public int getPerfectColor() {
        return perfectColor;
    }

    public void setPerfectColor(int perfectColor) {
        this.perfectColor = perfectColor;
    }

    public boolean isPerfectChroma() {
        return perfectChroma;
    }

    public void setPerfectChroma(boolean perfectChroma) {
        this.perfectChroma = perfectChroma;
    }

    public float getChromaSpeed() {
        return chromaSpeed;
    }

    public void setChromaSpeed(float v) {
        chromaSpeed = Float.isFinite(v) ? Math.max(MIN_CHROMA_SPEED, Math.min(MAX_CHROMA_SPEED, v)) : 1f;
    }

    public float getChromaSize() {
        return chromaSize;
    }

    public void setChromaSize(float v) {
        chromaSize = Float.isFinite(v) ? Math.max(MIN_CHROMA_SIZE, Math.min(MAX_CHROMA_SIZE, v)) : 1f;
    }

    public boolean isPerfectBold() {
        return perfectBold;
    }

    public void setPerfectBold(boolean perfectBold) {
        this.perfectBold = perfectBold;
    }

    public boolean isUltimateEnabled() {
        return ultimateEnabled;
    }

    public void setUltimateEnabled(boolean ultimateEnabled) {
        this.ultimateEnabled = ultimateEnabled;
    }

    public int getUltimateColor() {
        return ultimateColor;
    }

    public void setUltimateColor(int ultimateColor) {
        this.ultimateColor = ultimateColor;
    }

    public boolean isUltimateBold() {
        return ultimateBold;
    }

    public void setUltimateBold(boolean ultimateBold) {
        this.ultimateBold = ultimateBold;
    }

    public boolean isTrueMaxDetection() {
        return trueMaxDetection;
    }

    public void setTrueMaxDetection(boolean trueMaxDetection) {
        this.trueMaxDetection = trueMaxDetection;
    }

    /** Hide Enchant Descriptions: the real value, for the settings screen. */
    public boolean isHideDescriptionsRaw() {
        return hideDescriptions;
    }

    /** Whether descriptions are hidden now (honors "Skyblock Only"). */
    public boolean isHideDescriptions() {
        return hideDescriptions && SkyblockGate.allows();
    }

    public void setHideDescriptions(boolean on) {
        this.hideDescriptions = on;
    }

    public boolean isHideOnBooks() {
        return hideOnBooks;
    }

    public void setHideOnBooks(boolean on) {
        this.hideOnBooks = on;
    }
}
