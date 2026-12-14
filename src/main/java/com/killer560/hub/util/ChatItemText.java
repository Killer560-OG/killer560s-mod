package com.killer560.hub.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads a chat hover's text: is it a shown item (a name, then a rarity line), and which rarity. */
public final class ChatItemText {

    private static final Pattern RARITY = Pattern.compile(
            "^(?:a )?(VERY SPECIAL|COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL)\\b.*");

    private ChatItemText() {
    }

    public static boolean isItem(String text) { return rarity(text.split("\n")) != null; }

    /** The rarity of the last rarity line under the name, or null. */
    public static String rarity(String[] lines) {
        for (int i = lines.length - 1; i > 0; i--) {
            Matcher m = RARITY.matcher(ChatObserver.strip(lines[i]).trim());
            if (m.matches()) {
                return m.group(1);
            }
        }
        return null;
    }
}
