package com.killer560.hub.dungeonextras;

import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import com.killer560.hub.compat.McCompat;

/**
 * "Choose Breaker Aura Config": the same panel as {@link com.killer560.hub.ap3.Ap3ConfigScreen}, one row per config file in
 * {@link BreakerAuraStore#directory()} with the active one marked, a Delete button per row (refused on the active and the last
 * config), a name box + New Config, Done. Changes go through {@link BreakerAuraStore#select} / {@link BreakerAuraStore#createConfig}
 * / {@link BreakerAuraStore#delete}; a refused name shows its reason on the panel.
 */
public class BreakerAuraConfigScreen extends Screen implements MenuThemedScreen {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "breakeraura";

    @Override
    public String themeId() {
        return THEME_ID;
    }

    /** {x, y, w, h} of the themed panel as last drawn (the testkit samples it). */
    private int[] themedBounds = new int[4];

    @Override
    public int[] themedPanelBounds() {
        return themedBounds.clone();
    }

    private static final int PANEL_W = 300;
    private static final int PAD = 10;
    private static final int ROW = 18;
    private static final int GAP = 4;
    /** Rows shown at once; the wheel scrolls the rest. */
    private static final int MAX_VISIBLE = 10;
    private static final int NEW_W = 76;
    private static final int DEL_W = 50;

    private final Screen parent;
    private int panelX, panelY, panelW, panelH;
    private int statusY;
    private int scrollRow;
    private final com.killer560.hub.gui.DragScrollbar bar = new com.killer560.hub.gui.DragScrollbar(5);
    private List<String> names = List.of();
    private String folderLabel = "";
    /** What is typed in the name box - kept across rebuilds (a failed create must not wipe it). */
    private String newName = "";
    /** The last outcome, drawn under the list: red for a refusal, green for a switch / create / delete. */
    private String status = "";

    public BreakerAuraConfigScreen(Screen parent) {
        super(Component.literal("Choose Breaker Aura Config"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        names = BreakerAuraStore.listConfigNames();
        // Once per rebuild: directory() creates the folder (file I/O), and the label is drawn every frame.
        folderLabel = BreakerAuraStore.directory().getFileName().toString() + "/";
        int maxScroll = Math.max(0, names.size() - MAX_VISIBLE);
        scrollRow = Math.max(0, Math.min(maxScroll, scrollRow));
        int visible = Math.min(MAX_VISIBLE, names.size());

        panelW = Math.min(PANEL_W, this.width - 8);
        panelH = 30 + visible * (ROW + GAP) + 16 + (ROW + GAP) + 6 + 20 + PAD;
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        int x = panelX + PAD;
        int w = panelW - PAD * 2;
        int y = panelY + 30;

        String active = DungeonExtrasConfig.getInstance().getBreakerAuraConfigFile();
        int selW = w - DEL_W - GAP;
        for (int i = scrollRow; i < scrollRow + visible; i++) {
            final String name = names.get(i);
            boolean isActive = name.equalsIgnoreCase(active);
            SettingsButtonWidget row = SettingsButtonWidget.builder(
                    Component.literal(isActive ? "§a> §f" + name : "§7" + name), btn -> {
                        BreakerAuraStore.select(name);
                        status = "§aUsing " + name;
                        rebuildWidgets();
                    }).bounds(x, y, selW, ROW).build();
            row.active = !isActive;
            this.addRenderableWidget(ScreenTip.tip(row, isActive ? "The Breaker Aura config in use now." : "Click to use this Breaker Aura config instead of the one in use."));

            SettingsButtonWidget del = SettingsButtonWidget.builder(Component.literal("§cDelete"), btn -> {
                        String error = BreakerAuraStore.delete(name);
                        status = error != null ? "§c" + error : "§aDeleted " + name;
                        // scrollRow is re-clamped to the fresh list at the top of init().
                        rebuildWidgets();
                    }).bounds(x + selW + GAP, y, DEL_W, ROW).build();
            // Refused on the active config and on the only one left, the same rules BreakerAuraStore.delete enforces.
            del.active = !isActive && names.size() > 1;
            this.addRenderableWidget(ScreenTip.tip(del, "Deletes this config file. The one in use and the last one left cannot be deleted."));
            y += ROW + GAP;
        }
        statusY = y;
        y += 16;

        ThemedEditBox nameBox = new ThemedEditBox(this.font, x, y, w - NEW_W - GAP, ROW, Component.literal("New config name"));
        nameBox.setMaxLength(BreakerAuraStore.MAX_CONFIG_NAME + 5); // room for a typed ".json"
        ((ThemedEditBox) nameBox).hint("new config name");
        nameBox.setValue(newName);
        nameBox.setResponder(text -> newName = text == null ? "" : text);
        nameBox.onEnter(this::create);
        this.addRenderableWidget(ScreenTip.tip(nameBox, "Name for a new, empty Breaker Aura config. Press Enter or New Config to make it."));
        this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("New Config"), btn -> create())
                .bounds(x + w - NEW_W, y, NEW_W, ROW).build(), "Makes an empty Breaker Aura config with the name in the box and switches to it."));
        y += ROW + GAP + 6;

        this.addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("Done"), btn -> onClose())
                .bounds(x, y, w, 20).build(), "Closes this list and goes back to the menu."));
    }

    /** New Config: an EMPTY file with the typed name, selected at once; a refused name says why and keeps the text. */
    private void create() {
        String error = BreakerAuraStore.createConfig(newName);
        if (error != null) {
            status = "§c" + error;
        } else {
            status = "§aCreated and using " + DungeonExtrasConfig.getInstance().getBreakerAuraConfigFile();
            newName = "";
            scrollRow = 0;
        }
        rebuildWidgets();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // The menu theme: panel and header bar, the title in the cheat red (a cheat-only screen), the folder under it, the
        // config rows as the menu's raised buttons.
        ScreenChrome.backdrop(graphics, this.width, this.height);
        themedBounds = new int[]{panelX, panelY, panelW, panelH};
        ScreenChrome.frame(graphics, panelX, panelY, panelW, panelH);
        ScreenChrome.headerBar(graphics, panelX, panelY, panelW);
        ScreenChrome.titleCentred(graphics, this.title.getString(), panelX + panelW / 2, panelY + 6, true);
        String where = names.size() > MAX_VISIBLE
                ? String.format(Locale.US, "%d files - scroll", names.size())
                : folderLabel;
        ScreenChrome.centered(graphics, where, panelX + panelW / 2, panelY + 17, MenuStyle.DIM);
        if (!status.isEmpty()) {
            ScreenChrome.text(graphics, status, panelX + PAD, statusY + 2, MenuStyle.TXT);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        bar.frame(mouseX, mouseY);
        bar.draw(graphics, 0, panelX + panelW - 2, panelY + 30, Math.min(MAX_VISIBLE, names.size()) * (ROW + GAP) - GAP,
                scrollRow, names.size(), MAX_VISIBLE);
    }

    private void barTo(int row) {
        if (row != scrollRow) {
            scrollRow = row;
            rebuildWidgets();
        }
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        if (bar.press(event.x(), event.y())) {
            barTo(bar.value());
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        if (bar.drag(event.y())) {
            barTo(bar.value());
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        return bar.release() || super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (names.size() > MAX_VISIBLE && mouseX >= panelX && mouseX <= panelX + panelW
                && mouseY >= panelY && mouseY <= panelY + panelH) {
            int before = scrollRow;
            scrollRow = Math.max(0, Math.min(names.size() - MAX_VISIBLE, scrollRow - (int) Math.signum(scrollY)));
            if (scrollRow != before) {
                rebuildWidgets();
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void onClose() {
        McCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
