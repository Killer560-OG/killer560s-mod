package com.killer560.hub.util;

import net.minecraft.ChatFormatting;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Hypixel menu titles: the paged ones ("(1/3) Armor Sets", or the older "Wardrobe (1/3)" form) and the player trade window. */
public final class MenuTitles {

    private static final String PREFIX = "^(?:\\((\\d{1,2})/(\\d{1,2})\\) )?";
    private static final String SUFFIX = "(?: ✦)?(?: \\((\\d{1,2})/(\\d{1,2})\\))?$";

    /** The armor wardrobe (/wardrobe): Hypixel renamed it from "Wardrobe" to "Armor Sets". */
    public static final Pattern WARDROBE = paged("(?:Armor Sets|Wardrobe)");
    public static final Pattern PETS = paged("Pets");
    public static final Pattern EQUIPMENT_SETS = paged("Equipment Sets");
    private static final Pattern TRADE = Pattern.compile("You\\s+\\w+");

    private MenuTitles() {
    }

    private static Pattern paged(String name) {
        return Pattern.compile(PREFIX + name + SUFFIX);
    }

    /** A trade with another player, titled "You            Partner". */
    public static boolean isTrade(String title) {
        return title != null && TRADE.matcher(ChatFormatting.stripFormatting(title).trim()).matches();
    }

    /** {page, pages} if {@code title} matches ({1, 1} with no page number), else null. */
    public static int[] page(Pattern pattern, String title) {
        Matcher m = pattern.matcher(title);
        if (!m.find()) {
            return null;
        }
        for (int g = 1; g < m.groupCount(); g += 2) {
            if (m.group(g) != null) {
                return new int[] {Integer.parseInt(m.group(g)), Integer.parseInt(m.group(g + 1))};
            }
        }
        return new int[] {1, 1};
    }
}
