package com.killer560.hub.armourdye;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.List;
import java.util.function.Consumer;

/**
 * A dropdown list for the Custom Items menu. Each value is one row; the blank value is "Off". The current value is
 * highlighted and marked with ">". Clicking a row hands the value to {@code onPick} and returns to the menu.
 */
public final class ChoiceListScreen extends WindowScreen {

    private final List<String> values;
    private final String current;
    private final Consumer<String> onPick;

    private final RowList list = new RowList(TEXT_ROW_H) {
        @Override
        protected int size() {
            return values.size();
        }

        @Override
        protected String empty() {
            return "No choices yet (a world must be loaded).";
        }

        @Override
        protected boolean selected(int i) {
            return values.get(i).equals(current);
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            onPick.accept(values.get(i));
            onClose();
            return true;
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            String text = (selected(i) ? "> " : "  ") + displayName(values.get(i));
            ScreenChrome.text(g, MenuStyle.ellipsize(text, w - 12), x + 6, y + 5,
                    hover || selected(i) ? MenuStyle.OR_HOVER : MenuStyle.TXT);
        }
    };

    public ChoiceListScreen(Screen parent, String title, List<String> values, String current, Consumer<String> onPick) {
        super(title, parent, 260, 260);
        this.values = values;
        this.current = current == null ? "" : current;
        this.onPick = onPick;
    }

    @Override
    protected void build() {
        list.place(left, top, inner, bottom - top);
    }

    /**
     * A choice as the player reads it: "Off" for blank, else the identifier without its namespace and with spaces for
     * underscores - "emerald", not "minecraft:emerald".
     */
    public static String displayName(String value) {
        if (value == null || value.isBlank()) {
            return "Off";
        }
        int colon = value.indexOf(':');
        return (colon < 0 ? value : value.substring(colon + 1)).replace('_', ' ');
    }

    @Override
    public String themeId() {
        return "custom_items";
    }
}
