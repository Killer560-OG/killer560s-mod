package com.killer560.hub.gui;

import com.killer560.hub.hud.GuiRects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.regex.Pattern;

/**
 * The text of a button or a drop-down, cut to its room. A setting ("Sort: Name") shows what it is called in the text color
 * and what it is set to in the accent, as the menu's rows do; anything else is one text. Worked out again only when the
 * text, the room or the theme changes.
 */
final class ButtonText {

    /** Codes that only decorate; green, red and the two grays say something and stay. */
    private static final Pattern DECORATION = Pattern.compile("§[^ac78]");
    private static final int GAP = 4;
    /** The box a color setting shows its color in. */
    private static final int BOX_W = 12;
    private static final int BOX_H = 8;

    private String raw;
    private int room;
    private boolean pair;
    private boolean box;
    private boolean light;
    private String label = "";
    private String value = "";
    private int labelW;
    private int valueW;

    /** Reads {@code raw} for {@code room} units. {@code pair}: split it at its colon; {@code box}: its value is a color. */
    void fit(String raw, int room, boolean pair, boolean box) {
        if (raw.equals(this.raw) && room == this.room && pair == this.pair && box == this.box && light == MenuStyle.LIGHT) {
            return;
        }
        this.raw = raw;
        this.room = room;
        this.pair = pair;
        this.box = box;
        light = MenuStyle.LIGHT;
        Font font = MenuStyle.font();
        String text = DECORATION.matcher(raw).replaceAll("§r");
        if (light) {
            text = MenuStyle.lightReadable(text);
        }
        int colon = pair ? text.indexOf(": ") : -1;
        if (colon < 0) {
            label = "";
            labelW = 0;
            value = MenuStyle.ellipsize(text, room);
            valueW = font.width(value);
            return;
        }
        label = text.substring(0, colon + 1);
        value = text.substring(colon + 2);
        if (label.charAt(0) == '§' && !value.startsWith("§")) {
            value = label.substring(0, 2) + value; // all of it is gray
        }
        // Too long for the button: the value keeps up to half of it, the label the rest.
        value = MenuStyle.ellipsize(value, Math.max(room / 2, room - GAP - font.width(label)));
        valueW = box ? BOX_W : font.width(value);
        label = MenuStyle.ellipsize(label, room - GAP - valueW);
        labelW = label.isEmpty() ? 0 : font.width(label) + GAP;
    }

    int width() {
        return labelW + valueW;
    }

    void draw(GuiGraphicsExtractor g, int x, int y, int labelColor, int color, boolean shadow) {
        if (labelW > 0) {
            g.text(MenuStyle.font(), label, x, y, labelColor, shadow);
        }
        if (box) {
            GuiRects r = GuiRects.begin(g);
            r.fill(x + labelW, y, x + labelW + BOX_W, y + BOX_H, color);
            r.outline(x + labelW, y, BOX_W, BOX_H, MenuStyle.BLACK);
            r.submit();
        } else {
            g.text(MenuStyle.font(), value, x + labelW, y, color, shadow);
        }
    }
}
