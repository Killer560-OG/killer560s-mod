package com.killer560.hub.util;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.ChatFormatting;

/**
 * The five {@link ChatFormatting} accessors Minecraft 26.2 deleted, rebuilt from what both versions still have.
 *
 * <p>26.2 strips {@code ChatFormatting} down to {@code code}, {@code toString()} and {@code getByCode(char)}; all five
 * are derived here from what both versions share, not in the per-version compat layer (a second copy would drift).
 * The 22 constants have the same order and codes: colors at ordinals 0-15, then the styles and {@code RESET}. So
 * {@code toString().charAt(1)} is the old {@code getChar()}, {@code isColor()} is {@code ordinal() < 16}, and
 * {@code getName()} is the lower-case {@code name()}. {@code getByName} stripped everything but a-z ({@code cleanName}),
 * so "dark blue", "DARK_BLUE" and "darkblue" all resolve; {@link #byName} keeps that because its caller feeds it
 * Hypixel API color names.
 *
 * <p>The {@link #RGB} table cannot be derived, so {@code McCompat.verifyChatColors()} checks it against the real
 * {@code getColor()} on 26.1.2 once at start-up in a dev or cheat build and logs an ERROR for any mismatch.
 */
public final class ChatColors {

    /**
     * RGB of the 16 color formats, indexed by {@link ChatFormatting#ordinal()}; read out of 26.1.2's
     * {@code ChatFormatting.<clinit>}.
     */
    public static final int[] RGB = {
            0x000000, // BLACK
            0x0000AA, // DARK_BLUE
            0x00AA00, // DARK_GREEN
            0x00AAAA, // DARK_AQUA
            0xAA0000, // DARK_RED
            0xAA00AA, // DARK_PURPLE
            0xFFAA00, // GOLD
            0xAAAAAA, // GRAY
            0x555555, // DARK_GRAY
            0x5555FF, // BLUE
            0x55FF55, // GREEN
            0x55FFFF, // AQUA
            0xFF5555, // RED
            0xFF55FF, // LIGHT_PURPLE
            0xFFFF55, // YELLOW
            0xFFFFFF, // WHITE
    };

    /** {@code cleanName(name)} of every constant, to the constant - 26.1.2's {@code FORMATTING_BY_NAME}. */
    private static final Map<String, ChatFormatting> BY_NAME = new HashMap<>();

    static {
        for (ChatFormatting f : ChatFormatting.values()) {
            BY_NAME.put(cleanName(f.name()), f);
        }
    }

    private ChatColors() {
    }

    /** The legacy code character, as {@code ChatFormatting.getChar()} gave it. */
    public static char code(ChatFormatting f) {
        // Both versions build toString as "§" + code in the constructor, so index 1 is the code.
        return f.toString().charAt(1);
    }

    /** Whether this is one of the 16 colors rather than a style or RESET, as {@code isColor()} gave it. */
    public static boolean isColor(ChatFormatting f) { return f.ordinal() < RGB.length; }

    /** RGB of a color format, or null for a style or RESET - as {@code getColor()} gave it, Integer and all. */
    public static Integer color(ChatFormatting f) { return isColor(f) ? RGB[f.ordinal()] : null; }

    /** The lower-case name, as {@code getName()} gave it: "dark_blue", underscore kept. */
    public static String name(ChatFormatting f) { return f.name().toLowerCase(Locale.ROOT); }

    /** The constant with this name, or null - as {@code getByName(String)} gave it, punctuation-insensitive. */
    public static ChatFormatting byName(String name) { return name == null ? null : BY_NAME.get(cleanName(name)); }

    /** 26.1.2's private {@code cleanName}: lower-case, then everything that is not a-z removed. */
    private static String cleanName(String name) { return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", ""); }
}
