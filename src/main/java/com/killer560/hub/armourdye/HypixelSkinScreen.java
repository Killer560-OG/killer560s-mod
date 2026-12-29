package com.killer560.hub.armourdye;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The Hypixel item skins picker: skins that can be applied to the selected item (matched by Skyblock id), current one
 *  marked. Returns to the Custom Color page on pick or Escape. */
public final class HypixelSkinScreen extends WindowScreen {

    private final Consumer<ItemSkins.Skin> onPick;
    private final List<ItemSkins.Skin> all;
    private final String current;
    private final List<ItemSkins.Skin> shown = new ArrayList<>();
    private ThemedEditBox search;

    private final RowList list = new RowList(TEXT_ROW_H) {
        @Override
        protected int size() {
            return shown.size();
        }

        @Override
        protected String empty() {
            return all.isEmpty() ? "No skins for this item." : "No skin matches that search.";
        }

        @Override
        protected boolean selected(int i) {
            return shown.get(i).name().equals(current);
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            onPick.accept(shown.get(i));
            onClose();
            return true;
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            String text = (selected(i) ? "> " : "  ") + shown.get(i).name();
            ScreenChrome.text(g, MenuStyle.ellipsize(text, w - 12), x + 6, y + 5,
                    hover || selected(i) ? MenuStyle.OR_HOVER : MenuStyle.TXT);
        }
    };

    public HypixelSkinScreen(Screen parent, List<ItemSkins.Skin> skins, String current, Consumer<ItemSkins.Skin> onPick) {
        super("Hypixel Skins", parent, 340, 280);
        this.all = skins == null ? List.of() : skins;
        this.current = current == null ? "" : current;
        this.onPick = onPick;
    }

    @Override
    protected void build() {
        search = bareBox("Search", "search skins by name", 64, left, top, inner);
        applyFilter();
        search.setResponder(text -> {
            applyFilter();
            list.reset();
        });
        int y = top + CONTROL_H + GAP;
        list.place(left, y, inner, bottom - y);
        focus(search);
    }

    private void applyFilter() {
        shown.clear();
        for (ItemSkins.Skin skin : all) {
            if (CustomItemsScreen.matchesQuery(skin.name(), search.getValue())) {
                shown.add(skin);
            }
        }
    }

    @Override
    public String themeId() {
        return "custom_items";
    }
}
