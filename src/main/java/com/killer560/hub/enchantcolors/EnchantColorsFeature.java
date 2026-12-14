package com.killer560.hub.enchantcolors;

import com.killer560.hub.slottext.SlotTextFeature;
import com.killer560.hub.util.ChromaWave;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Enchant Colors": recolors enchantment names in Hypixel item lore by TIER (Poor / Good / Great / Perfect from
 * {@link EnchantColorsDefaults}; ultimates by the {@code ultimate_} NBT id prefix), only when the stack carries Hypixel's
 * {@code ExtraAttributes.enchantments} compound. An "only enchants" gate ({@link #ENCHANT_LINE}) runs before the extractor
 * ({@link #ENCHANT}) on the "§"-coded text ({@link LegacyText}); text is recolored in place as styled {@link Component}s.
 */
public final class EnchantColorsFeature {

    /** The Perfect tier's chroma: a waterfall from top left to bottom right. A Perfect segment is styled with this spec's color, and {@code ChromaGlyphColorMixin} colors
     *  each glyph from its own screen position as the tooltip is drawn, so every enchant line of a tooltip is one
     *  diagonal waterfall and the cached components never need rebuilding to animate. Speed and size follow the
     *  tab's Chroma Speed / Chroma Size, synced on every {@link #recolor}. */
    private static final ChromaWave.Spec PERFECT_CHROMA = ChromaWave.rainbowSpec(EnchantColorsDefaults.PERFECT);

    /** Gate: the whole line is nothing but {@code Name Level} entries, optionally comma-separated, optionally
     *  with a trailing {@code §8<number>} stacking counter. Adapted from the
     *  {@code enchantmentExclusivePattern}. Must NOT match e.g. {@code §7by §c10% §7per hit, capped at}. */
    private static final Pattern ENCHANT_LINE = Pattern.compile(
            "^(?:(?:§.)*[A-Za-z][A-Za-z '-]+ (?:[IVXLCDM]+|[0-9]+)"
                    + "(?:(?:§.)*, |$| (?:§r)?§8\\d{1,3}(?:[,.]\\d{1,3})*[kKmMbB]?))+$");

    /** Extractor, run only on lines the gate accepted. The name class {@code [A-Za-z][A-Za-z '-]+} covers
     *  "Bane of Arthropods", "Counter-Strike" and "Bobbin' Time"; the level is roman or arabic because
     *  Hypixel uses both. Adapted from the {@code enchants.new} pattern. */
    private static final Pattern ENCHANT = Pattern.compile(
            "(?<codes>(?:§.)*)(?<enchant>[A-Za-z][A-Za-z '-]+) (?<level>[IVXLCDM]+|[0-9]+)");

    /** Ultimate NBT ids whose lore name doesn't contain the id - Hypixel renamed the display text but not
     *  the id. Without these, ultimate auto-detection would silently miss them. */
    private static final Map<String, String> ULTIMATE_ID_ALIASES = Map.of(
            "reiterate", "duplex",
            "bobbin_time", "bobbin' time");

    /** NBT ids that stayed *_mana while Hypixel's lore renamed them: the id's level is kept under this name too. */
    private static final Map<String, String> VITALITY_LORE_NAMES = Map.of(
            "hardened_mana", "hardened vitality", "strong_mana", "strong vitality",
            "mana_vampire", "vampiric vitality", "ferocious_mana", "vivacious vitality");

    /** Recolored tooltips keyed by stack identity (ItemStack has no value equality), validated against the
     *  exact lore/custom-data instances the stack still holds. */
    private static final Map<ItemStack, CacheEntry> CACHE = new WeakHashMap<>();

    /** Set from the (possibly off-render-thread) disconnect event and from config saves; the render thread
     *  does the actual clear, since {@link WeakHashMap} isn't thread-safe. */
    private static volatile boolean clearRequested;

    /** Set the first time the tooltip mixin actually calls {@link #recolor}, regardless of whether the
     *  feature is enabled. The mixin config is {@code required:false} so a signature change after a
     *  Minecraft update can never stop the game booting - but that also means it could silently do nothing, so the
     *  tab reads this flag to say so (same as {@code ArmourDye.renderHookSeen}). */
    private static volatile boolean renderHookSeen;

    public static boolean renderHookSeen() {
        return renderHookSeen;
    }

    private EnchantColorsFeature() {
    }

    public static void register() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clearRequested = true);
    }

    public static void clearCache() {
        clearRequested = true;
    }

    /**
     * Called from the tooltip mixin with the lines vanilla is about to show. Returns {@code lines} itself
     * when nothing changed, so a non-Skyblock item costs one map lookup.
     */
    public static List<Component> recolor(ItemStack stack, List<Component> lines) {
        renderHookSeen = true;
        EnchantColorsConfig cfg = EnchantColorsConfig.getInstance();
        if (!(cfg.isEnabled() || cfg.isHideDescriptions()) || stack == null || stack.isEmpty() || lines == null
                || lines.isEmpty()) {
            return lines;
        }
        if (clearRequested) {
            clearRequested = false;
            CACHE.clear();
            lastHoverIn = null;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return lines;
        }
        if (cfg.isEnabled()) {
            PERFECT_CHROMA.speed(cfg.getChromaSpeed()).size(cfg.getChromaSize());
        }
        CacheEntry cached = CACHE.get(stack);
        // A chroma Perfect segment carries PERFECT_CHROMA's color and is colored per glyph as it is drawn (see
        // that field), so a cached result animates by itself and needs no rebuild.
        if (cached != null && cached.lore == lore && cached.data == data && cached.size == lines.size()) {
            return cached.result == null ? lines : cached.result;
        }
        List<Component> result;
        try {
            result = apply(cfg, data, lines);
        } catch (Exception e) {
            result = null;
        }
        CACHE.put(stack, new CacheEntry(lore, data, lines.size(), result));
        return result == null ? lines : result;
    }

    /** The Perfect chroma spec (the testkit matches tooltip styles against its color). */
    public static ChromaWave.Spec perfectChroma() {
        return PERFECT_CHROMA;
    }

    /**
     * A chat hover's text. Hypixel's /show sends the item as show_text (name and lore joined by newlines, no item data), so
     * the enchants and levels are read from the text: only names in the tier or ultimate tables count.
     * @return {@code text} itself when nothing changed; the last answer is kept, since the same component is hovered every frame.
     */
    public static Component recolorHover(Component text) {
        EnchantColorsConfig cfg = EnchantColorsConfig.getInstance();
        if (text == null || !(cfg.isEnabled() || cfg.isHideDescriptions())) {
            return text;
        }
        if (clearRequested) {
            clearRequested = false;
            CACHE.clear();
            lastHoverIn = null;
        }
        if (text == lastHoverIn) {
            return lastHoverOut;
        }
        Component out = text;
        try {
            List<Component> lines = hoverLines(text);
            Map<String, Integer> levels = new HashMap<>();
            Map<String, Boolean> isUltimate = new HashMap<>();
            if (lines.size() > 1 && textLevels(lines, levels, isUltimate)) {
                if (cfg.isEnabled()) {
                    PERFECT_CHROMA.speed(cfg.getChromaSpeed()).size(cfg.getChromaSize());
                }
                boolean book = "Enchanted Book".equals(lines.get(0).getString().trim());
                List<Component> result = colorLines(cfg, lines, levels, isUltimate, book);
                if (result != null) {
                    out = joinLines(result);
                }
            }
        } catch (Exception ignored) {
            // visual only
        }
        lastHoverIn = text;
        lastHoverOut = out;
        return out;
    }

    private static Component lastHoverIn;
    private static Component lastHoverOut;

    /** {@code text} split at its newlines into one flat styled component per line ("§" codes carried onto the next line). */
    public static List<Component> hoverLines(Component text) {
        List<Component> out = new ArrayList<>();
        MutableComponent[] cur = {Component.empty()};
        text.visit((Style style, String s) -> {
            int from = 0;
            for (int nl; (nl = s.indexOf('\n', from)) >= 0; from = nl + 1) {
                addPiece(cur[0], s, from, nl, style);
                out.add(cur[0]);
                cur[0] = Component.empty();
            }
            addPiece(cur[0], s, from, s.length(), style);
            return Optional.empty();
        }, Style.EMPTY);
        out.add(cur[0]);
        return out;
    }

    private static void addPiece(MutableComponent into, String s, int from, int to, Style style) {
        if (from < to) {
            String piece = s.substring(from, to);
            into.append(Component.literal(from > 0 && s.indexOf('§') >= 0 && !piece.startsWith("§")
                    ? LegacyText.activeCodesAt(s, from) + piece : piece).withStyle(style));
        }
    }

    private static Component joinLines(List<Component> lines) {
        MutableComponent out = Component.empty();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                out.append("\n");
            }
            out.append(lines.get(i));
        }
        return out;
    }

    /** The enchants and levels named in an item's chat text, empty when none. */
    public static Map<String, Integer> textEnchants(Component text) {
        Map<String, Integer> levels = new HashMap<>();
        textLevels(hoverLines(text), levels, new HashMap<>());
        return levels;
    }

    /** Fills lore name -> printed level from the text's enchant lines (known names only). @return whether any was found. */
    public static boolean textLevels(List<Component> lines, Map<String, Integer> levels, Map<String, Boolean> isUltimate) {
        for (Component line : lines) {
            String legacy = LegacyText.toLegacy(line);
            if (legacy.isEmpty() || !ENCHANT_LINE.matcher(legacy).matches()) {
                continue;
            }
            Matcher m = ENCHANT.matcher(legacy);
            while (m.find()) {
                String name = EnchantNames.normalize(m.group("enchant"));
                String lv = m.group("level");
                int level = Character.isDigit(lv.charAt(0)) ? (lv.length() > 4 ? 0 : Integer.parseInt(lv)) : SlotTextFeature.roman(lv);
                boolean ultimate = EnchantColorsDefaults.ULTIMATES.contains(name.startsWith("ultimate ") ? name.substring(9) : name);
                if (level > 0 && (ultimate || EnchantColorsDefaults.TIERS.containsKey(name))) {
                    putName(levels, isUltimate, name, level, ultimate);
                }
            }
        }
        return !levels.isEmpty();
    }

    /** @return the recolored lines, or null when nothing on this item needed recoloring. */
    private static List<Component> apply(EnchantColorsConfig cfg, CustomData data, List<Component> lines) {
        CompoundTag tag = data.copyTag();
        // Hypixel's ExtraAttributes arrives as the item's custom-data root. No enchantments compound means the item has no
        // enchants: bail there rather than guess from text.
        CompoundTag enchants = tag.getCompoundOrEmpty("enchantments");
        if (enchants.isEmpty()) {
            return null;
        }

        // Lore name -> NBT level, for every enchant on the item (both the plain and, for ultimates, the
        // "ultimate ..." spelling Hypixel actually prints). Keyed by the REAL printed name via
        // EnchantNames.ID_TO_LORE_NAME, not a guess - see EnchantNames.
        Map<String, Integer> levels = new HashMap<>();
        Map<String, Boolean> isUltimate = new HashMap<>();
        for (String id : enchants.keySet()) {
            String bare = id.toLowerCase(Locale.ROOT);
            int level = enchants.getIntOr(id, 1);
            if (bare.startsWith("ultimate_")) {
                String rest = bare.substring("ultimate_".length());
                String alias = ULTIMATE_ID_ALIASES.get(rest);
                String spaced = alias != null ? alias : EnchantNames.normalize(rest.replace('_', ' '));
                putName(levels, isUltimate, spaced, level, true);
                putName(levels, isUltimate, "ultimate " + spaced, level, true);
            } else {
                String lore = EnchantNames.ID_TO_LORE_NAME.get(bare);
                if (lore == null && bare.startsWith("turbo_")) {
                    // Every Turbo-Crop prints hyphenated ("Turbo-Wheat"), so the underscore-as-space guess below
                    // missed all but the two aliased above, so Turbo VII never got chroma.
                    lore = "turbo-" + bare.substring("turbo_".length());
                }
                String spaced = lore != null ? lore : EnchantNames.normalize(bare.replace('_', ' '));
                putName(levels, isUltimate, spaced, level, false);
                // Hypixel now prints the four *_mana ids as Vitality names; old lore still says Mana: store both.
                putName(levels, isUltimate, VITALITY_LORE_NAMES.get(bare), level, false);
            }
        }

        return colorLines(cfg, lines, levels, isUltimate, "ENCHANTED_BOOK".equals(tag.getStringOr("id", "")));
    }

    private static List<Component> colorLines(EnchantColorsConfig cfg, List<Component> lines, Map<String, Integer> levels,
                                              Map<String, Boolean> isUltimate, boolean book) {
        final List<Component> origLines = lines;
        // Hide Enchant Descriptions first; an Enchanted Book keeps its description unless "Also On Enchanted Books".
        boolean hide = cfg.isHideDescriptions() && (cfg.isHideOnBooks() || !book);
        List<Component> base = hide ? stripDescriptions(lines, levels) : lines;
        if (!cfg.isEnabled()) {
            return base == lines ? null : base;
        }
        lines = base;
        List<Component> out = null;
        for (int i = 0; i < lines.size(); i++) {
            Component line = lines.get(i);
            String legacy = LegacyText.toLegacy(line);
            if (legacy.isEmpty() || !ENCHANT_LINE.matcher(legacy).matches()) {
                continue;
            }
            Component rebuilt = rebuildLine(cfg, line, legacy, levels, isUltimate);
            if (rebuilt == null) {
                continue;
            }
            if (out == null) {
                out = new ArrayList<>(lines);
            }
            out.set(i, rebuilt);
        }
        return out != null ? out : (base == origLines ? null : base);
    }

    /** A blank line (only codes and spaces) ends an enchant block. */
    private static final Pattern BLANK = Pattern.compile("^(?:§.|\s)*$");
    /** A description line opens gray (optionally behind style codes such as the italic Hypixel lore carries). */
    private static final Pattern GRAY_START = Pattern.compile("^(?:§[^78])*§[78]");

    /** Drops the gray description lines that follow an expanded-layout enchant name line (exactly one enchant on the
     *  line, known from the item's data, not the comma layout), up to the next blank line or enchant line. A line that
     *  is not gray ends the run and is kept, so nothing outside an enchant's own text is ever removed.
     *  @return {@code lines} itself when nothing was removed. */
    private static List<Component> stripDescriptions(List<Component> lines, Map<String, Integer> levels) {
        List<Component> out = null;
        boolean skipping = false;
        boolean compact = false;
        for (int i = 0; i < lines.size(); i++) {
            String legacy = LegacyText.toLegacy(lines.get(i));
            boolean drop = false;
            if (BLANK.matcher(legacy).matches()) {
                skipping = false;
                compact = false;
            } else if (ENCHANT_LINE.matcher(legacy).matches()) {
                skipping = !compact && singleKnown(legacy, levels);
                compact = legacy.endsWith(",") || legacy.endsWith(", ") || legacy.contains(", ");
            } else if (skipping) {
                drop = GRAY_START.matcher(legacy).find();
                skipping = drop;
            } else {
                compact = false;
            }
            if (drop && out == null) {
                out = new ArrayList<>(lines.subList(0, i));
            }
            if (!drop && out != null) {
                out.add(lines.get(i));
            }
        }
        return out == null ? lines : out;
    }

    /** The line holds exactly one enchant (plus an optional counter) and the item's data has it. */
    private static boolean singleKnown(String legacy, Map<String, Integer> levels) {
        Matcher m = ENCHANT.matcher(legacy);
        if (!m.find() || !levels.containsKey(EnchantNames.normalize(m.group("enchant")))) {
            return false;
        }
        return !m.find();
    }

    private static void putName(Map<String, Integer> levels, Map<String, Boolean> isUltimate, String name,
                                 int level, boolean ultimate) {
        if (name == null || name.isEmpty()) {
            return;
        }
        levels.put(name, level);
        if (ultimate) {
            isUltimate.put(name, Boolean.TRUE);
        }
    }

    /** @return the recolored line, or null if nothing on it was a recognized enchant. */
    private static Component rebuildLine(EnchantColorsConfig cfg, Component original, String legacy,
                                         Map<String, Integer> levels, Map<String, Boolean> isUltimate) {
        Matcher m = ENCHANT.matcher(legacy);
        MutableComponent rebuilt = Component.empty().withStyle(original.getStyle());
        int cursor = 0;
        boolean changed = false;

        while (m.find()) {
            String name = EnchantNames.normalize(m.group("enchant"));
            Integer nbtLevel = levels.get(name);
            // Primary detection is the ultimate_ NBT id prefix (isUltimate); EnchantColorsDefaults.ULTIMATES is a name-based
            // safety net for a future Hypixel rename the id-to-lore guess doesn't know.
            boolean ultimate = cfg.isUltimateEnabled() && nbtLevel != null
                    && (Boolean.TRUE.equals(isUltimate.get(name)) || EnchantColorsDefaults.ULTIMATES.contains(name));

            Integer color;
            boolean bold;
            boolean chroma = false;
            if (ultimate) {
                color = cfg.getUltimateColor();
                bold = cfg.isUltimateBold();
            } else if (nbtLevel != null) {
                // Level to tier against is the NBT's own value, not the parsed roman/arabic text.
                int[] tier = EnchantColorsDefaults.TIERS.get(name);
                if (tier != null) {
                    int goodLevel = tier[0];
                    int maxLevel = tier[1];
                    // maxLevel is the enchant's real ceiling (Giant Killer's is 7, not the enchant-table 5), so a level at or above
                    // it is the rarest tier. Gated behind trueMaxDetection in case the ceiling table falls behind a Hypixel cap raise.
                    boolean perfect = cfg.isTrueMaxDetection() && nbtLevel >= maxLevel;
                    if (perfect && cfg.isPerfectChroma()) {
                        // The Perfect default is an animated rainbow; cfg.getPerfectColor() is only the static fallback while that toggle is off.
                        color = EnchantColorsDefaults.PERFECT;
                        chroma = true;
                    } else {
                        color = perfect ? cfg.getPerfectColor()
                                : nbtLevel > goodLevel ? cfg.getGreatColor()
                                : nbtLevel == goodLevel ? cfg.getGoodColor()
                                : cfg.getPoorColor();
                    }
                    bold = perfect && cfg.isPerfectBold();
                } else if (!cfg.isOnlyKnownEnchants()) {
                    // "Only Known Enchantments" off: an enchant on this item (by the NBT) that the tier table has not caught up with.
                    color = cfg.getUnknownColor();
                    bold = false;
                } else {
                    color = null;
                    bold = false;
                }
            } else {
                // Not one of this item's actual enchants at all (e.g. a lore line that merely LOOKS
                // enchant-shaped, like "Tier IX") - always left alone regardless of "Only Known Enchantments".
                color = null;
                bold = false;
            }
            if (color == null) {
                continue;
            }

            // Text before this enchant goes through untouched but carries the codes in effect there, else it would inherit
            // the NEW color of an earlier replaced enchant.
            appendRaw(rebuilt, legacy, cursor, m.start());
            Style style = Style.EMPTY
                    .withColor(chroma ? PERFECT_CHROMA.textColor() : TextColor.fromRgb(color & 0xFFFFFF))
                    .withItalic(Boolean.FALSE)
                    .withBold(bold ? Boolean.TRUE : Boolean.FALSE);
            rebuilt.append(Component.literal(m.group("enchant") + " " + m.group("level")).withStyle(style));
            cursor = m.end();
            changed = true;
        }
        if (!changed) {
            return null;
        }
        appendRaw(rebuilt, legacy, cursor, legacy.length());
        return rebuilt;
    }

    private static void appendRaw(MutableComponent into, String legacy, int from, int to) {
        if (from >= to) {
            return;
        }
        String chunk = legacy.substring(from, to);
        String active = LegacyText.activeCodesAt(legacy, from);
        // Only re-state the codes when the chunk doesn't already open with one of its own.
        into.append(Component.literal(chunk.startsWith("§") ? chunk : active + chunk));
    }

    private static final class CacheEntry {
        final ItemLore lore;
        final CustomData data;
        final int size;
        /** null = this stack needs no recoloring at all. */
        final List<Component> result;

        CacheEntry(ItemLore lore, CustomData data, int size, List<Component> result) {
            this.lore = lore;
            this.data = data;
            this.size = size;
            this.result = result;
        }
    }
}
