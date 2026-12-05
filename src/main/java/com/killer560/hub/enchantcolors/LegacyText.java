package com.killer560.hub.enchantcolors;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import com.killer560.hub.util.ChatColors;

/**
 * Flattens a lore {@link Component} back into a legacy "§"-coded string and back again. Hypixel lore reaches the client split
 * into styled children; the enchant parser matches name and color together on the re-flattened, codes-intact form. Rebuilding
 * is safe because {@code StringDecomposer} still reads "§" codes in a literal component, and a legacy color code resets
 * bold/italic.
 */
public final class LegacyText {

    private static final Map<Integer, Character> RGB_TO_CODE = buildRgbToCode();

    private LegacyText() {
    }

    private static Map<Integer, Character> buildRgbToCode() {
        Map<Integer, Character> map = new HashMap<>();
        for (ChatFormatting fmt : ChatFormatting.values()) {
            Integer rgb = ChatColors.color(fmt);
            if (ChatColors.isColor(fmt) && rgb != null) {
                map.putIfAbsent(rgb, ChatColors.code(fmt));
            }
        }
        return map;
    }

    /** @return the component's text with "§" codes re-inserted for every style change, or "" if empty. */
    public static String toLegacy(Component component) {
        if (component == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        // visit(...) walks the tree with each child's style resolved against its parents, so no manual style merging.
        component.visit((Style style, String text) -> {
            if (!text.isEmpty()) {
                appendCodes(out, style);
                out.append(text);
            }
            return Optional.empty();
        }, Style.EMPTY);
        return out.toString();
    }

    private static void appendCodes(StringBuilder out, Style style) {
        TextColor color = style.getColor();
        Character code = color == null ? null : RGB_TO_CODE.get(color.getValue());
        if (code != null) {
            // A color code clears every other legacy flag, so it must come first.
            out.append('§').append(code.charValue());
        } else if (color != null) {
            // Truecolor (no legacy equivalent): reset, then let the flags below re-apply.
            out.append('§').append(ChatColors.code(ChatFormatting.RESET));
        }
        if (style.isObfuscated()) {
            out.append('§').append(ChatColors.code(ChatFormatting.OBFUSCATED));
        }
        if (style.isBold()) {
            out.append('§').append(ChatColors.code(ChatFormatting.BOLD));
        }
        if (style.isStrikethrough()) {
            out.append('§').append(ChatColors.code(ChatFormatting.STRIKETHROUGH));
        }
        if (style.isUnderlined()) {
            out.append('§').append(ChatColors.code(ChatFormatting.UNDERLINE));
        }
        if (style.isItalic()) {
            out.append('§').append(ChatColors.code(ChatFormatting.ITALIC));
        }
    }

    /**
     * The "§" codes still in effect at {@code index}, as a prefix (e.g. {@code "§9"}, {@code "§d§l"}), to re-state a color on an
     * enchant we are NOT recoloring (else it would inherit the earlier enchant's new code). {@code "§r"} if formatting is
     * active but no color was set, {@code ""} if nothing is.
     */
    public static String activeCodesAt(String legacy, int index) {
        char color = 0;
        StringBuilder formats = new StringBuilder();
        for (int i = 0; i + 1 < index && i + 1 < legacy.length(); i++) {
            if (legacy.charAt(i) != '§') {
                continue;
            }
            char code = Character.toLowerCase(legacy.charAt(i + 1));
            ChatFormatting fmt = ChatFormatting.getByCode(code);
            if (fmt == null) {
                continue;
            }
            if (fmt == ChatFormatting.RESET) {
                color = 0;
                formats.setLength(0);
            } else if (ChatColors.isColor(fmt)) {
                color = code;
                formats.setLength(0);
            } else if (formats.indexOf(String.valueOf(code)) < 0) {
                formats.append(code);
            }
            i++;
        }
        if (color == 0 && formats.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        out.append('§').append(color == 0 ? ChatColors.code(ChatFormatting.RESET) : color);
        for (int i = 0; i < formats.length(); i++) {
            out.append('§').append(formats.charAt(i));
        }
        return out.toString();
    }
}
