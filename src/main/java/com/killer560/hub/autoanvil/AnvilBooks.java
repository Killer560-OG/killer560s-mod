package com.killer560.hub.autoanvil;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The book rules behind Auto Anvil, free of Minecraft types.
 * Only the same tier of the exact same single-enchantment book combines ({@link Book#sameBookAs}); display names are never read.
 * {@link #ANVIL_RESULTS} lists per enchant id the levels the anvil makes; an enchant not in it is never combined.
 */
public final class AnvilBooks {

    private AnvilBooks() {
    }

    /**
     * One single-enchantment SkyBlock book.
     *
     * @param extras every other ExtraAttributes key/value except id, enchantments, uuid, timestamp and originTag, as text
     */
    public record Book(String enchant, int level, String extras) {
        public boolean sameBookAs(Book o) {
            return o != null && enchant.equals(o.enchant) && level == o.level && extras.equals(o.extras);
        }

        /** The book two of these make, or null when the anvil cannot make it. */
        public Book combined() {
            return canCombine(enchant, level) ? new Book(enchant, level + 1, extras) : null;
        }

        @Override
        public String toString() {
            return enchant + " " + level;
        }
    }

    /** The result levels Hypixel's anvil makes from two books one level lower. See the class doc for sources. */
    static final Map<String, Set<Integer>> ANVIL_RESULTS = buildTable();

    private static Map<String, Set<Integer>> buildTable() {
        Map<String, Set<Integer>> t = new HashMap<>();
        // Enchantment-table enchants whose table goes I-V: two IV make V, two V make nothing.
        for (String id : new String[]{
                // swords
                "bane_of_arthropods", "butcher", "cleave", "critical", "cubism", "ender_slayer", "execute", "giant_killer",
                "gravity", "lethality", "luck", "prosecute", "sharpness", "smite", "thunderbolt", "thunderlord",
                "titan_killer", "vampirism", "venomous",
                // bows
                "power",
                // armor
                "blast_protection", "fire_protection", "growth", "projectile_protection", "protection",
                // tools
                "efficiency", "harvesting", "woodsplitter",
                // fishing rods (pyroclasm is on both the sword and rod lists)
                "angler", "blessing", "caster", "frail", "luck_of_the_sea", "lure", "magnet", "piscary",
                "pyroclasm", "spiked_hook",
                // axes (Bazaar lists I-V; Karma and Petalfall I books combined nothing)
                "karma", "petalfall",
                // wiki "can be combined on an Anvil up to X V" and the Bazaar lists I-V
                "bug_blender", "feast", "lapidary", "respite", "smarty_pants",
                // ids are the old names, the wiki's pages are renamed: Gravity = dragon_hunter (VI is bought or an
                // Experiments drop), Prismatic = pristine, Stealth (VI is a drop); each "combined on an Anvil up to V"
                "dragon_hunter", "pristine", "stealth"}) {
            t.put(id, range(2, 5));
        }
        // Table enchants that stop at IV.
        for (String id : new String[]{"first_strike", "triple_strike"}) {
            t.put(id, range(2, 4));
        }
        // Table enchants that stop at III (the wiki's sword list says I-V for Impaling; the Bazaar and the bow list
        // say I-III, so III).
        for (String id : new String[]{"drain", "experience", "life_steal", "looting", "scavenger", "chance", "snipe",
                "depth_strider", "respiration", "thorns", "fortune", "impaling"}) {
            t.put(id, range(2, 3));
        }
        // Table enchants that stop at II.
        for (String id : new String[]{"fire_aspect", "knockback", "flame", "punch"}) {
            t.put(id, range(2, 2));
        }
        // "Combining Books" levels in the wiki tables.
        // Vitality (reworked from the Mana enchants, ids unchanged): "combined on an Anvil up to X"
        for (String id : new String[]{"ferocious_mana", "hardened_mana", "mana_vampire", "strong_mana"}) {
            t.put(id, range(2, 10));
        }
        t.put("infinite_quiver", range(2, 10));          // I-V table, VI-VII chest or combining, VIII-X combining
        Set<Integer> feather = new java.util.HashSet<>(range(2, 5));
        feather.addAll(range(7, 10));                    // VI is a dungeon drop; VII-X "Combining Feather Falling VI Books"
        t.put("feather_falling", Set.copyOf(feather));
        t.put("overload", range(2, 5));
        t.put("tabasco", range(3, 3));                   // "Combining Tabasco II Books"
        // Rejuvenate: its wiki page says the book "can be combined on an Anvil up to Rejuvenate V" (I-III drop from
        // Catacombs chests, IV-V only by combining); the Armor table names only the dungeon chest.
        t.put("rejuvenate", range(2, 5));
        t.put("ice_cold", range(2, 5));
        t.put("pesterminator", range(2, 5));             // VI is an item, not two V books
        t.put("reflection", range(2, 5));
        t.put("scuba", range(2, 5));                     // VI is Vibrant Coral
        t.put("sugar_rush", range(2, 3));
        t.put("tidal", range(2, 3));
        t.put("transylvanian", range(5, 5));
        t.put("forest_pledge", range(4, 5));             // wiki IV-VIII by combining; Bazaar lists III-V only
        t.put("dedication", range(2, 3));                // IV is a visitor reward
        t.put("paleontologist", range(2, 5));
        t.put("prismatic", range(2, 5));
        t.put("charm", range(2, 5));                     // VI is an item
        t.put("corruption", range(2, 5));
        t.put("quick_bite", range(2, 5));
        t.put("cayenne", range(5, 5));
        t.put("green_thumb", range(2, 5));
        t.put("prosperity", range(2, 5));
        t.put("quantum", range(4, 5));                   // wiki IV-VIII by combining; Bazaar lists III-V only
        // Turbo-Crop: wiki "2span4~Combining Books ; 5~Turbo Gourd" - V is also listed under the gourd, so IV is the
        // last level the table credits to combining alone.
        for (String crop : new String[]{"turbo_cactus", "turbo_cane", "turbo_carrot", "turbo_coco", "turbo_melon",
                "turbo_moonflower", "turbo_mushrooms", "turbo_potato", "turbo_pumpkin", "turbo_rose",
                "turbo_sunflower", "turbo_warts", "turbo_wheat"}) {
            t.put(crop, range(2, 4));
        }
        // Ultimates (inferred - see the class doc): max V, dropped/crafted at level I, so II-V are combined.
        for (String id : new String[]{"ultimate_bank", "ultimate_chimera", "ultimate_combo", "ultimate_fatal_tempo",
                "ultimate_flash", "ultimate_inferno", "ultimate_jerry", "ultimate_last_stand", "ultimate_legion",
                "ultimate_no_pain_no_gain", "ultimate_refrigerate", "ultimate_reiterate", "ultimate_rend",
                "ultimate_soul_eater", "ultimate_sunset", "ultimate_swarm", "ultimate_wisdom", "ultimate_wise",
                // these three are also in the Tool table with "2span4/2span5 ~ Combining Books"
                "ultimate_crop_fever", "ultimate_first_impression", "ultimate_missile"}) {
            t.put(id, range(2, 5));
        }
        t.put("ultimate_flowstate", range(2, 3));        // max III
        t.put("ultimate_bobbin_time", range(4, 5));      // crafted at III
        t.put("ultimate_habanero_tactics", range(5, 5)); // Bazaar lists IV-V
        t.put("ultimate_the_one", range(5, 5));          // Bazaar lists IV-V
        // Never combined: wiki "cannot be combined" enchants, single-level books, enchants whose higher levels only drop,
        // and every enchant the tables above do not list.
        return Map.copyOf(t);
    }

    /**
     * Every other Bazaar enchant id: deliberately never combined. A testkit case fails on one in neither this set nor
     * {@link #ANVIL_RESULTS}.
     */
    static final Set<String> NO_COMBINE = Set.of(
            // one level only (or no anvil levels)
            "absorb", "aqua_affinity", "curse_of_vanishing", "delicate", "frost_walker", "looting_new", "magmarizer",
            "piercing", "replenish", "silk_touch", "smelting_touch", "toxophilite", "true_protection",
            "ultimate_one_for_all", "wither_hunter",
            // the wiki says these cannot be combined, or ten-level books that are bought, not made
            "champion", "compact", "cultivating", "expertise", "hecatomb",
            // levels come from auctions, drops, slayers, the dark auction or Experiments, not two books
            "big_brain", "counter_strike", "divine_gift", "mana_steal", "small_brain", "smoldering", "vicious",
            "sunder",
            // not on the wiki as combinable: Aiming (now Dragon Tracer), Arcane (now Woodsplitter, in the table), Syphon (now
            // Drain: table I-III, IV Experiments, V shop); Sunder was removed in 2026
            "aiming", "arcane", "syphon");

    /** Whether the table or NO_COMBINE decides this enchant: false means a book of it is skipped only for lack of data. */
    public static boolean known(String enchant) {
        return ANVIL_RESULTS.containsKey(enchant) || NO_COMBINE.contains(enchant);
    }

    private static Set<Integer> range(int from, int to) {
        java.util.Set<Integer> s = new java.util.HashSet<>();
        for (int i = from; i <= to; i++) {
            s.add(i);
        }
        return Set.copyOf(s);
    }

    /** Whether two level-{@code level} books of {@code enchant} make a level {@code level + 1} book in the anvil. */
    public static boolean canCombine(String enchant, int level) {
        Set<Integer> results = ANVIL_RESULTS.get(enchant);
        return results != null && results.contains(level + 1);
    }

    /** A book in a player slot. */
    public record Candidate(int slot, Book book) {
    }

    /**
     * The next pair to combine, or null: lowest level first (so a cascade happens), then enchant id, then slot.
     *
     * @param budget when non-null, how many more books of each kind may be used; null = no limit
     */
    public static int[] pickPair(List<Candidate> candidates, Map<String, Integer> budget) {
        List<Candidate> sorted = new ArrayList<>(candidates);
        sorted.removeIf(c -> c.book() == null || c.book().combined() == null);
        sorted.sort(Comparator.comparingInt((Candidate c) -> c.book().level())
                .thenComparing(c -> c.book().enchant())
                .thenComparing(c -> c.book().extras())
                .thenComparingInt(Candidate::slot));
        for (int i = 0; i + 1 < sorted.size(); i++) {
            Candidate a = sorted.get(i);
            Candidate b = sorted.get(i + 1);
            if (!a.book().sameBookAs(b.book())) {
                continue;
            }
            if (budget != null && budget.getOrDefault(budgetKey(a.book()), 0) < 2) {
                continue;
            }
            return new int[]{a.slot(), b.slot()};
        }
        return null;
    }

    /** The budget map's key for a book: identity without the slot. */
    public static String budgetKey(Book b) {
        return b.enchant() + "|" + b.level() + "|" + b.extras();
    }
}
