package com.killer560.hub.enchantcolors;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
/**
 * Default colors by tier (poor GRAY, good BLUE, great GOLD, ultimate LIGHT_PURPLE; Perfect is an animated rainbow when
 * {@code EnchantColorsConfig#isPerfectChroma()} is on, {@link #PERFECT} the static fallback). Level >= maxLevel is Perfect, between
 * goodLevel and maxLevel Great, == goodLevel Good, below Poor. {@link #TIERS} and {@link #ULTIMATES} are keyed by the lore name
 * Hypixel prints (see {@link EnchantColorsFeature#ID_TO_LORE_NAME}); an enchant with no confirmed entry is left uncolored.
 */
public final class EnchantColorsDefaults {

    /** The reference default: {@code LorenzColor.GRAY} = legacy §7, (170,170,170). */
    public static final int POOR = 0xFFAAAAAA;
    /** The reference default: {@code LorenzColor.BLUE} = legacy §9, (85,85,255). */
    public static final int GOOD = 0xFF5555FF;
    /** The reference default: {@code LorenzColor.GOLD} = legacy §6, (255,170,0). */
    public static final int GREAT = 0xFFFFAA00;
    /** Static fallback only, used while {@code EnchantColorsConfig#isPerfectChroma} is OFF. The real
     *  default for Perfect is an animated rainbow (LorenzColor.CHROMA), not a fixed color - see this class's
     *  own doc. White was picked as a neutral fallback, not because it's the default - it isn't. */
    public static final int PERFECT = 0xFFFFFFFF;
    /** The reference default: {@code LorenzColor.LIGHT_PURPLE} = legacy §d, (255,85,255). Also the fallback color
     *  for anything the NBT says is an {@code ultimate_*} id. */
    public static final int ULTIMATE = 0xFFFF55FF;
    /** Anything not in {@link #TIERS}, when "Only Known Enchantments" is off: Hypixel's own lore blue (a recognized but untiered enchant). */
    public static final int UNKNOWN = 0xFF5555FF;

    /** Lore-normalized enchant name -&gt; {goodLevel, maxLevel}. Never mutated - copy before editing. */
    public static final Map<String, int[]> TIERS = Collections.unmodifiableMap(buildTiers());

    /** Lore-normalized names of every known ultimate enchant. Ultimate detection itself still comes from the {@code ultimate_} NBT id prefix in
     *  {@link EnchantColorsFeature}; this set only backs the lore-name fallback for the handful of ids
     *  Hypixel renamed (see {@code ULTIMATE_ID_ALIASES}). */
    public static final Set<String> ULTIMATES = Collections.unmodifiableSet(buildUltimates());

    private EnchantColorsDefaults() {
    }

    private static Map<String, int[]> buildTiers() {
        Map<String, int[]> t = new LinkedHashMap<>();
        t.put("angler", new int[]{5, 6});
        // The vitality family is the current name for the mana enchants; the old "ferocious mana" etc. keys further down are kept
        // so an old item still colors.
        t.put("hardened vitality", new int[]{0, 10});
        t.put("strong vitality", new int[]{0, 10});
        t.put("vampiric vitality", new int[]{0, 10});
        t.put("vivacious vitality", new int[]{0, 10});
        t.put("karma", new int[]{0, 6});
        t.put("petalfall", new int[]{0, 5});
        // The 26 ultimate enchants are deliberately NOT here: an ultimate is colored by its own fixed color whatever its level.
        t.put("aqua affinity", new int[]{1, 1});
        t.put("bane of arthropods", new int[]{5, 7});
        t.put("big brain", new int[]{2, 5});
        t.put("blast protection", new int[]{5, 7});
        t.put("blessing", new int[]{5, 6});
        t.put("bug blender", new int[]{0, 5});
        t.put("butcher", new int[]{4, 6});
        t.put("caster", new int[]{5, 6});
        t.put("cayenne", new int[]{3, 5});
        t.put("chance", new int[]{3, 5});
        t.put("charm", new int[]{0, 6});
        t.put("cleave", new int[]{5, 6});
        t.put("corruption", new int[]{0, 5});
        t.put("counter-strike", new int[]{2, 5});
        t.put("critical", new int[]{5, 7});
        t.put("cubism", new int[]{5, 6});
        t.put("dedication", new int[]{0, 4});
        t.put("delicate", new int[]{4, 5});
        t.put("depth strider", new int[]{3, 3});
        t.put("divine gift", new int[]{0, 3});
        t.put("dragon tracer", new int[]{5, 5});
        t.put("drain", new int[]{3, 5});
        t.put("efficiency", new int[]{5, 10});
        t.put("ender slayer", new int[]{5, 7});
        t.put("execute", new int[]{5, 6});
        t.put("experience", new int[]{3, 5});
        t.put("feast", new int[]{0, 5});
        t.put("feather falling", new int[]{5, 10});
        t.put("fire aspect", new int[]{2, 3});
        t.put("fire protection", new int[]{5, 7});
        t.put("first strike", new int[]{4, 5});
        t.put("flame", new int[]{2, 2});
        t.put("forest pledge", new int[]{2, 6});
        t.put("fortune", new int[]{3, 4});
        t.put("frail", new int[]{5, 7});
        t.put("frost walker", new int[]{2, 2});
        t.put("giant killer", new int[]{5, 7});
        t.put("gravity", new int[]{5, 6});
        t.put("great spook", new int[]{0, 1});
        t.put("green thumb", new int[]{0, 5});
        t.put("growth", new int[]{5, 7});
        t.put("hardened mana", new int[]{0, 10});
        t.put("harvesting", new int[]{5, 6});
        t.put("ice cold", new int[]{0, 5});
        t.put("impaling", new int[]{5, 5});
        t.put("infinite quiver", new int[]{5, 10});
        t.put("knockback", new int[]{2, 2});
        t.put("lapidary", new int[]{0, 5});
        t.put("lethality", new int[]{5, 6});
        t.put("life steal", new int[]{3, 5});
        t.put("looting", new int[]{5, 7});
        t.put("luck", new int[]{5, 7});
        t.put("luck of the sea", new int[]{5, 7});
        t.put("lure", new int[]{5, 6});
        t.put("magnet", new int[]{5, 6});
        t.put("mana steal", new int[]{0, 3});
        t.put("mana vampire", new int[]{0, 10});
        t.put("overload", new int[]{0, 5});
        t.put("paleontologist", new int[]{0, 5});
        t.put("pesterminator", new int[]{0, 6});
        t.put("piercing", new int[]{1, 1});
        t.put("piscary", new int[]{5, 7});
        t.put("power", new int[]{5, 7});
        t.put("prismatic", new int[]{0, 5});
        t.put("projectile protection", new int[]{5, 7});
        t.put("prosecute", new int[]{5, 6});
        t.put("prosperity", new int[]{0, 5});
        t.put("protection", new int[]{5, 7});
        t.put("punch", new int[]{2, 2});
        t.put("pyroclasm", new int[]{5, 6});
        t.put("quantum", new int[]{2, 5});
        t.put("quick bite", new int[]{0, 5});
        t.put("rainbow", new int[]{1, 3});
        t.put("reflection", new int[]{0, 5});
        t.put("rejuvenate", new int[]{0, 5});
        t.put("replenish", new int[]{0, 1});
        t.put("respiration", new int[]{3, 4});
        t.put("respite", new int[]{0, 5});
        t.put("scavenger", new int[]{3, 6});
        t.put("scuba", new int[]{0, 6});
        t.put("sharpness", new int[]{5, 7});
        t.put("silk touch", new int[]{1, 1});
        t.put("small brain", new int[]{2, 5});
        t.put("smarty pants", new int[]{0, 5});
        t.put("smelting touch", new int[]{1, 1});
        t.put("smite", new int[]{5, 7});
        t.put("smoldering", new int[]{0, 5});
        t.put("snipe", new int[]{3, 4});
        t.put("spiked hook", new int[]{5, 7});
        t.put("stealth", new int[]{0, 6});
        t.put("strong mana", new int[]{0, 10});
        t.put("sugar rush", new int[]{0, 3});
        t.put("sunder", new int[]{0, 6});
        t.put("tabasco", new int[]{1, 3});
        t.put("thorns", new int[]{3, 4});
        t.put("thunderbolt", new int[]{5, 7});
        t.put("thunderlord", new int[]{5, 7});
        t.put("tidal", new int[]{0, 3});
        t.put("titan killer", new int[]{5, 7});
        t.put("transylvanian", new int[]{3, 5});
        t.put("triple-strike", new int[]{4, 5});
        t.put("true protection", new int[]{0, 1});
        t.put("turbo-cacti", new int[]{0, 7});
        t.put("turbo-cane", new int[]{0, 7});
        t.put("turbo-carrot", new int[]{0, 7});
        t.put("turbo-cocoa", new int[]{0, 7});
        t.put("turbo-melon", new int[]{0, 7});
        t.put("turbo-moonflower", new int[]{0, 7});
        t.put("turbo-mushrooms", new int[]{0, 7});
        t.put("turbo-potato", new int[]{0, 7});
        t.put("turbo-pumpkin", new int[]{0, 7});
        t.put("turbo-rose", new int[]{0, 7});
        t.put("turbo-sunflower", new int[]{0, 7});
        t.put("turbo-warts", new int[]{0, 7});
        t.put("turbo-wheat", new int[]{0, 7});
        t.put("vampirism", new int[]{5, 6});
        t.put("venomous", new int[]{5, 7});
        t.put("vicious", new int[]{0, 5});
        t.put("ferocious mana", new int[]{0, 10});
        t.put("woodsplitter", new int[]{5, 6});
        // ---- Stacking (same tier math; this mod doesn't render their progress footer)
        t.put("absorb", new int[]{0, 10});
        t.put("champion", new int[]{0, 10});
        t.put("compact", new int[]{0, 10});
        t.put("cultivating", new int[]{0, 10});
        t.put("expertise", new int[]{0, 10});
        t.put("hecatomb", new int[]{0, 10});
        t.put("toxophilite", new int[]{0, 10});
        return t;
    }

    private static Set<String> buildUltimates() {
        Set<String> s = new LinkedHashSet<>();
        s.add("bank");
        s.add("bobbin' time");
        s.add("chimera");
        s.add("combo");
        s.add("crop fever");
        s.add("duplex");
        s.add("fatal tempo");
        s.add("first impression");
        s.add("flash");
        s.add("flowstate");
        s.add("habanero tactics");
        s.add("inferno");
        s.add("last stand");
        s.add("legion");
        s.add("missile");
        s.add("no pain no gain");
        s.add("one for all");
        s.add("refrigerate");
        s.add("rend");
        s.add("soul eater");
        s.add("sunset");
        s.add("swarm");
        s.add("the one");
        s.add("ultimate jerry");
        s.add("ultimate wise");
        s.add("wisdom");
        return s;
    }
}
