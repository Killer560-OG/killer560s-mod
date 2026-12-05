package com.killer560.hub.blessings;

import com.killer560.hub.secrets.DungeonState;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Matcher;

/**
 * The run's current blessing levels, parsed from the player-list footer through the existing tab-list hook
 * ({@code WitherDragonsPackets.onTabList}). No chat lines are matched; a pickup is a footer level increase.
 */
public final class BlessingTracker {

    private static final Map<Blessing, Integer> LEVELS = new EnumMap<>(Blessing.class);

    private BlessingTracker() {
    }

    /** Called with the tab-list footer on the client thread; only parsed inside a dungeon. */
    public static void onTabFooter(Component footer) {
        if (footer == null || !DungeonState.isInDungeon()) {
            return;
        }
        String text = ChatFormatting.stripFormatting(footer.getString());
        if (text == null || !text.contains("Blessing of ")) {
            return;
        }
        for (Blessing blessing : Blessing.values()) {
            Matcher m = blessing.pattern().matcher(text);
            if (!m.find()) {
                continue;
            }
            int level = Blessing.parseRoman(m.group(1));
            if (level <= 0) {
                continue;
            }
            int previous = level(blessing);
            if (level == previous) {
                continue;
            }
            LEVELS.put(blessing, level);
        }
    }

    public static int level(Blessing blessing) {
        Integer value = LEVELS.get(blessing);
        return value == null ? 0 : value;
    }

    public static boolean any() {
        for (Blessing blessing : Blessing.values()) {
            if (level(blessing) > 0) {
                return true;
            }
        }
        return false;
    }

    /** Cleared on world change. */
    public static void reset() {
        LEVELS.clear();
    }
}
