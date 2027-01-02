package com.killer560.hub.gui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one layout of every hover text: a text that explains options ("Label: text. Label: text.") or a long plain one is
 * shown in blocks with a thin line between them, labels in the theme's accent. Done as it is drawn; the text itself is
 * never changed (search and the testkit's fixtures read it).
 */
public final class HoverText {

    /** One portion: {@code label} (null for plain text) and what follows it. */
    public record Block(String label, String body) {
    }

    /** A wrapped text: {@code lines} in drawing order, a null one being a divider. */
    public record Box(List<FormattedCharSequence> lines, int w, int h, int dividers) {
    }

    public static final int LINE = 10;
    public static final int DIVIDER = 8;
    private static final int WIDTH = 220;
    /** A plain text this long is split at sentence ends; a block is closed once it holds {@link #MIN_BLOCK}. */
    private static final int LONG = 200;
    private static final int MIN_BLOCK = 90;
    private static final int MIN_TAIL = 60;

    private static final Pattern LABEL = Pattern.compile(
            "(?<=^|[.!?] |[.!?]\\) |\n)([A-Z0-9][^ :.!?\n\"]*(?: [^ :.!?\n\"']+){0,5}): ");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?]) (?=[A-Z0-9\"'/(])");
    private static final Set<String> SMALL_WORDS = Set.of("a", "an", "and", "at", "in", "of", "on", "one", "or", "the",
            "to", "with");
    /** Words before a colon that introduce a remark, not an option. */
    private static final Set<String> REMARKS = Set.of("cheat", "note", "example", "for", "tip", "also");

    private static String boxText;
    private static Font boxFont;
    private static int boxFontVersion;
    private static int boxColor;
    private static int boxScreenW;
    private static int boxScreenH;
    private static Box box;

    private HoverText() {
    }

    /** {@code text} in its portions; one block with a null label when it stays as it is. */
    public static List<Block> blocks(String text) {
        List<int[]> labels = new ArrayList<>(); // {label start, label end, body start}
        if (text.indexOf('§') < 0) {
            Matcher m = LABEL.matcher(text);
            while (m.find()) {
                if (isLabel(m.group(1)) && !enclosed(text, m.start())) {
                    labels.add(new int[]{m.start(), m.end(1), m.end()});
                }
            }
        }
        // A lone label at the very start is just the text's topic, and a couple of characters before one are no block.
        if (labels.size() == 1 && labels.get(0)[0] == 0 || !labels.isEmpty() && labels.get(0)[0] > 0 && labels.get(0)[0] < 10) {
            labels.clear();
        }
        List<Block> out = new ArrayList<>();
        String intro = labels.isEmpty() ? text : text.substring(0, labels.get(0)[0]).strip();
        if (!intro.isEmpty()) {
            sentences(intro, out);
        }
        for (int i = 0; i < labels.size(); i++) {
            int[] l = labels.get(i);
            int end = i + 1 < labels.size() ? labels.get(i + 1)[0] : text.length();
            out.add(new Block(text.substring(l[0], l[1]), text.substring(l[2], end).strip()));
        }
        return out;
    }

    private static boolean isLabel(String label) {
        String[] words = label.split(" ");
        if (REMARKS.contains(words[0].toLowerCase(java.util.Locale.ROOT)) || words[0].startsWith("'")
                || words.length == 1 && words[0].chars().allMatch(Character::isDigit)) {
            return false;
        }
        int plain = 0; // an option's name is capitalized; "Auto Water Board ignores this row" is a sentence
        for (int i = 1; i < words.length; i++) {
            if (Character.isLowerCase(words[i].charAt(0)) && !SMALL_WORDS.contains(words[i])
                    && words[i].chars().noneMatch(Character::isDigit)) {
                plain++;
            }
        }
        return plain <= 1;
    }

    /** Whether {@code at} is inside a quotation or brackets. */
    private static boolean enclosed(String text, int at) {
        int depth = 0;
        int quotes = 0;
        for (int i = 0; i < at; i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == '"') {
                quotes++;
            }
        }
        return depth > 0 || (quotes & 1) != 0;
    }

    private static void sentences(String text, List<Block> out) {
        if (text.length() < LONG || text.indexOf('\n') >= 0 || text.indexOf('§') >= 0) {
            out.add(new Block(null, text));
            return;
        }
        List<String> parts = new ArrayList<>();
        int from = 0;
        Matcher m = SENTENCE_END.matcher(text);
        while (m.find()) {
            String so = text.substring(from, m.start());
            if (so.length() >= MIN_BLOCK && !so.endsWith("e.g.") && !so.endsWith("i.e.") && !so.endsWith("vs.")
                    && !enclosed(text, m.start())) {
                parts.add(so);
                from = m.end();
            }
        }
        String rest = text.substring(from);
        if (rest.length() < MIN_TAIL && !parts.isEmpty()) {
            rest = parts.remove(parts.size() - 1) + " " + rest;
        }
        parts.add(rest);
        for (String p : parts) {
            out.add(new Block(null, p));
        }
    }

    /** {@code text} wrapped for the menu's hover box, widened as far as it takes to fit a {@code sw} x {@code sh}
     *  screen. The last one is kept, so a hover is laid out once, not every frame. */
    public static Box wrap(String text, int sw, int sh) {
        Font font = MenuStyle.font();
        int fontVersion = UiHooks.fontVersion.getAsInt();
        int color = MenuStyle.OR2 & 0xFFFFFF;
        if (box != null && text.equals(boxText) && font == boxFont && fontVersion == boxFontVersion && color == boxColor
                && sw == boxScreenW && sh == boxScreenH) {
            return box;
        }
        List<Block> blocks = blocks(text);
        int widest = Math.max(80, sw - 16);
        int max = Math.min(WIDTH, widest);
        Box out = layout(font, blocks, max, color);
        while (out.h() > sh - 12 && max < widest) {
            max = Math.min(widest, max + 40);
            out = layout(font, blocks, max, color);
        }
        boxText = text;
        boxFont = font;
        boxFontVersion = fontVersion;
        boxColor = color;
        boxScreenW = sw;
        boxScreenH = sh;
        return box = out;
    }

    private static Box layout(Font font, List<Block> blocks, int max, int color) {
        List<FormattedCharSequence> lines = new ArrayList<>();
        int w = 0;
        int h = -2;
        for (Block b : blocks) {
            if (!lines.isEmpty()) {
                lines.add(null);
                h += DIVIDER;
            }
            for (FormattedCharSequence line : font.split(component(b, color), max)) {
                lines.add(line);
                w = Math.max(w, font.width(line));
                h += LINE;
            }
        }
        return new Box(lines, w, h, blocks.size() - 1);
    }

    private static Component component(Block b, int color) {
        return b.label() == null ? Component.literal(b.body()) : Component.empty()
                .append(Component.literal(b.label() + ": ").withStyle(Style.EMPTY.withColor(color)))
                .append(b.body());
    }

    /** The same layout for a vanilla tooltip, whose divider is a struck-through run of spaces (it wraps at 170 px). */
    static Component vanilla(String text) {
        List<Block> blocks = blocks(text);
        if (blocks.size() == 1 && blocks.get(0).label() == null) {
            return Component.literal(text);
        }
        int color = ThemeAccent.onDark(ThemeAccent.light(0xFFFFAA00)) & 0xFFFFFF; // vanilla's box is always dark
        MutableComponent out = Component.empty();
        for (int i = 0; i < blocks.size(); i++) {
            if (i > 0) {
                out.append("\n").append(Component.literal(" ".repeat(42))
                        .withStyle(Style.EMPTY.withColor(color).applyFormat(ChatFormatting.STRIKETHROUGH))).append("\n");
            }
            out.append(component(blocks.get(i), color));
        }
        return out;
    }
}
