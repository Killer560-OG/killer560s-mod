package com.killer560.hub.mainmenu;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * What the Title Screen GUI instance's "Main Menu Looks" button opens: every look in {@link TitleScreenLooks#looks()},
 * one row per theme, the one on screen lit. A click shows that look at once and stays here, so the background behind the
 * panel (on the right, left uncovered) changes with each pick; Back or Escape goes back to the title screen.
 */
public final class TitleScreenLooksScreen extends WindowScreen {

    /** Set by a pick: the lit chip follows a tick later, never inside the click. */
    private boolean dirty;

    /** A row group's name and its place under the column's top. */
    private record Group(String name, int y) {
    }

    private final List<Group> groups = new ArrayList<>();
    private final Column column = new Column() {
        @Override
        protected void drawBetween(GuiGraphicsExtractor g, int y) {
            for (int i = 0; i < groups.size(); i++) {
                ScreenChrome.text(g, groups.get(i).name(), left, y + groups.get(i).y(), MenuStyle.DIM);
            }
        }
    };

    public TitleScreenLooksScreen(Screen parent) {
        super("Main Menu Looks", parent, 0, Integer.MAX_VALUE);
    }

    @Override
    protected void place() {
        panelX = panelY = PAD;
    }

    /** The title screen's picture stays as it is, to see what a pick changes. */
    @Override
    protected void backdrop(GuiGraphicsExtractor g) {
    }

    @Override
    protected String headerNote() {
        TitleScreenLooks.Look now = TitleScreenLooks.current();
        return now == null ? "Saved" : now.label();
    }

    @Override
    protected void fit() {
        maxW = Math.max(250, (int) (this.width * 0.5));
    }

    @Override
    protected void build() {
        List<AbstractWidget> chips = new ArrayList<>();
        groups.clear();
        List<TitleScreenLooks.Look> looks = TitleScreenLooks.looks();
        int labelW = 0;
        for (TitleScreenLooks.Look l : looks) {
            labelW = Math.max(labelW, this.font.width(l.group()));
        }
        int x0 = left + labelW + PAD;
        int on = TitleScreenLooks.currentIndex();
        String group = null;
        int x = x0;
        int y = top;
        for (int i = 0; i < looks.size(); i++) {
            TitleScreenLooks.Look l = looks.get(i);
            String name = l.name().isEmpty() ? l.group() : l.name();
            int w = this.font.width(name) + 14;
            if (!l.group().equals(group)) {
                if (group != null) {
                    y += CONTROL_H + PAD;
                }
                group = l.group();
                x = x0;
                groups.add(new Group(group, y - top + (CONTROL_H - 8) / 2));
            } else if (x + w > right) {
                x = x0;
                y += CONTROL_H + GAP;
            }
            chips.add(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal(name), b -> {
                TitleScreenLooks.apply(l);
                dirty = true;
            }).toggle(i == on).bounds(x, y, w, CONTROL_H).build(), l.label() + "\n" + l.note()));
            x += w + GAP;
        }
        int total = y + CONTROL_H - top;
        // As high as the looks need, or as the window allows; then they scroll.
        panelH = Math.min(CONTENT_Y + total + GAP + CONTROL_H + PAD, this.height - 2 * PAD);
        bottom = panelY + panelH - PAD;
        button("Saved Look", "Back to the look this instance's settings give.", right - 80, footer(CONTROL_H), 80, () -> {
            TitleScreenLooks.clear();
            dirty = true;
        }).active = TitleScreenLooks.current() != null;
        column.place(left, top, inner, bottom - top, chips, total);
    }

    @Override
    public void tick() {
        super.tick();
        if (dirty) {
            dirty = false;
            rebuildWidgets();
        }
    }
}
