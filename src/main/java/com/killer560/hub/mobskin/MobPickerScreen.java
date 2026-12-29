package com.killer560.hub.mobskin;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * The "My Mob" picker: lists the mobs this version has, Player first, narrowing as you type (any typed word in a mob's name
 * or id, case-insensitive). Clicking a row sends the choice to {@code onPick} and returns to the parent; Escape changes
 * nothing. The stored value is a {@link MobSkins} id, or "" for the normal player.
 */
public final class MobPickerScreen extends WindowScreen {

    /** The entry for the normal player: stored as "". */
    private static final String PLAYER = "";

    private final String current;
    private final Consumer<String> onPick;
    private final List<String> all = new ArrayList<>();
    private final List<String> shown = new ArrayList<>();
    private ThemedEditBox search;

    private final RowList list = new RowList(TEXT_ROW_H) {
        @Override
        protected int size() {
            return shown.size();
        }

        @Override
        protected String empty() {
            return "No mob matches that search.";
        }

        @Override
        protected boolean selected(int i) {
            return shown.get(i).equals(current);
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            onPick.accept(shown.get(i));
            onClose();
            return true;
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            String id = shown.get(i);
            ScreenChrome.text(g, MenuStyle.ellipsize(label(id), w - 82), x + 6, y + 5,
                    hover || selected(i) ? MenuStyle.OR_HOVER : MenuStyle.TXT);
            if (!id.isEmpty() && !MobSkins.isPet(id)) {
                String wire = MenuStyle.ellipsize(id, 64);
                ScreenChrome.text(g, wire, x + w - 6 - font.width(wire), y + 5, MenuStyle.DIM);
            }
        }
    };

    /**
     * @param parent  the screen to return to on pick or Escape (the Player Cosmetics tab's screen)
     * @param current the stored choice ({@link MobSkins} id, or "" for the player), shown as the selected row
     * @param onPick  receives the picked id ("" for the player)
     */
    public MobPickerScreen(Screen parent, String current, Consumer<String> onPick) {
        super("My Mob", parent, 300, 280);
        this.current = current == null ? PLAYER : current;
        this.onPick = onPick;
    }

    @Override
    protected void build() {
        all.clear();
        all.add(PLAYER);
        all.addAll(MobSkins.available());
        all.addAll(MobSkins.petIds());
        search = bareBox("Search", "search mobs by name", 64, left, top, inner);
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
        for (String id : all) {
            if (matches(id, search.getValue())) {
                shown.add(id);
            }
        }
    }

    /** True when the query is blank or any of its words is in the mob's name or id (case-insensitive). */
    static boolean matches(String id, String query) {
        if (query == null || query.isBlank()) return true;
        String name = label(id).toLowerCase(Locale.ROOT);
        String wireId = id.replace('_', ' ');
        for (String word : query.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
            if (!word.isEmpty() && (name.contains(word) || wireId.contains(word))) return true;
        }
        return false;
    }

    private static String label(String id) { return id.isEmpty() ? "Player" : MobSkins.displayName(id); }
}
