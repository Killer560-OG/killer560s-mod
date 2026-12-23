package com.killer560.hub.util;

import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;

import java.lang.reflect.Field;

/** Where vanilla's command suggestion list is open on a chat screen. Reflection, looked up once. */
public final class ChatSuggestions {

    private static Field suggestions;
    private static Field list;
    private static Field rect;

    private ChatSuggestions() {
    }

    /** Whether the list is open over (x, y): a click there picks the suggestion. */
    public static boolean at(Screen s, double x, double y) {
        Rect2i r = rect(s);
        return r != null && x >= r.getX() && x < r.getX() + r.getWidth() && y >= r.getY() && y < r.getY() + r.getHeight();
    }

    static Rect2i rect(Screen s) {
        try {
            if (suggestions == null) {
                list = CommandSuggestions.class.getDeclaredField("suggestions");
                rect = Class.forName("net.minecraft.client.gui.components.CommandSuggestions$SuggestionsList").getDeclaredField("rect");
                Field f = ChatScreen.class.getDeclaredField("commandSuggestions");
                list.setAccessible(true);
                rect.setAccessible(true);
                f.setAccessible(true);
                suggestions = f;
            }
            Object open = suggestions.get(s);
            Object shown = open == null ? null : list.get(open);
            return shown == null ? null : (Rect2i) rect.get(shown);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }
}
