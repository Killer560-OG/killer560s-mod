package com.killer560.hub.enchantcolors;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Enchant ids and the names Hypixel prints for them, shared by Enchant Colors, Missing Enchants, Slot Text and the
 *  experiments solver. */
public final class EnchantNames {

    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");

    /** NBT enchant id (lowercase) -&gt; the lore-normalized name Hypixel prints, for every id whose display name doesn't match the
     *  "id with underscores as spaces" guess (e.g. {@code dragon_hunter} prints as "Gravity"), from the repo constants. */
    static final Map<String, String> ID_TO_LORE_NAME = buildIdAliases();

    private EnchantNames() {
    }

    /** "  §9Bane of Arthropods " -&gt; "bane of arthropods". Lower-cased and whitespace-collapsed so a hand-typed
     *  override, a config key and a lore hit all land on the same string. */
    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        String stripped = net.minecraft.ChatFormatting.stripFormatting(name);
        if (stripped == null) {
            stripped = name;
        }
        String collapsed = stripped.trim();
        // Pattern hoisted: String.replaceAll compiles its regex on every call, and this runs for every lore line
        // of every tooltip, every frame that tooltip is on screen.
        return WHITESPACE_RUN.matcher(collapsed).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    /** The id of the name Hypixel shows for an enchant id ("syphon" -> "drain", "arcane" -> "woodsplitter"); other ids come back as given. */
    public static String shownId(String id) {
        String shown = ID_TO_LORE_NAME.get(id);
        return shown == null ? id : shown.replace(' ', '_').replace('-', '_');
    }

    /** The lower-case name Hypixel prints for an enchant id ("syphon" -> "drain", "bane_of_arthropods" -> "bane of arthropods"). */
    public static String loreName(String id) {
        String lore = ID_TO_LORE_NAME.get(id);
        return lore != null ? lore : id.startsWith("turbo_") ? "turbo-" + id.substring(6) : normalize(id.replace('_', ' '));
    }

    /** The enchant id for a printed lore name ("drain" -> "syphon", "turbo-wheat" -> "turbo_wheat"); {@link #loreName} reversed. */
    public static String idOf(String loreName) {
        for (Map.Entry<String, String> e : ID_TO_LORE_NAME.entrySet()) {
            if (e.getValue().equals(loreName) && !e.getKey().equals("looting_new")) {
                return e.getKey();
            }
        }
        return loreName.replace(' ', '_').replace('-', '_').replace("'", "");
    }

    private static Map<String, String> buildIdAliases() {
        Map<String, String> m = new HashMap<>();
        m.put("counter_strike", "counter-strike");
        m.put("aiming", "dragon tracer");
        m.put("syphon", "drain");
        m.put("dragon_hunter", "gravity");
        m.put("pristine", "prismatic");
        m.put("magmarizer", "pyroclasm");
        m.put("looting_new", "looting");
        m.put("triple_strike", "triple-strike");
        m.put("turbo_cactus", "turbo-cacti");
        m.put("turbo_coco", "turbo-cocoa");
        m.put("arcane", "woodsplitter");
        return m;
    }
}
