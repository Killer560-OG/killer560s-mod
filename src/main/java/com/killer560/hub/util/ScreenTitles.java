package com.killer560.hub.util;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A screen title's text, worked out once per title object: per-tick and per-frame readers otherwise build a new String each call. */
public final class ScreenTitles {

    private record Memo(Component title, String text, String plain) {
    }

    private static volatile Memo last = new Memo(null, "", "");

    private ScreenTitles() {
    }

    private static Memo memo(Screen screen) {
        Component title = screen.getTitle();
        Memo m = last;
        if (m.title() != title) {
            String text = title.getString();
            String stripped = ChatFormatting.stripFormatting(text);
            m = new Memo(title, text, stripped == null ? "" : stripped.trim());
            last = m;
        }
        return m;
    }

    /** {@code screen.getTitle().getString()}. */
    public static String text(Screen screen) {
        return memo(screen).text();
    }

    /** The title without formatting codes, trimmed. */
    public static String plain(Screen screen) {
        return memo(screen).plain();
    }
}
