package com.killer560.hub.qol;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingTooltips;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.tab.BaseTab;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * The Reminders menu ({@code /remind}, the Reminders card's Open Reminders): a form to add or edit a reminder (note, and
 * a time from now or a clock time), and the list with the time left, Show on HUD, Edit and Delete on each row.
 */
public final class RemindersScreen extends Screen implements MenuThemedScreen {

    /** Tooltip scope: "reminders menu/add" ... in the module's menu.json. */
    private static final String TIP = "reminders menu";
    private static final int PANEL_MAX_W = 360;
    private static final int PANEL_MAX_H = 300;
    private static final int ROW_H = 20;
    private static final int PAD = 8;
    private static final int GAP = 4;
    private static final int LIST_TOP = 86;
    private static final int FOOTER_H = 22;
    private static final int HUD_W = 56;
    private static final int EDIT_W = 34;
    private static final int DEL_W = 42;
    private static final int SCROLLBAR_W = 6;
    private static final String HINT_IN = "In: 10m, 1h30m, 45s or 2d (up to 7 days)";
    private static final String HINT_AT = "At: a clock time, 7:30 PM, 7pm or 19:30";

    private final Screen parent;
    private final String prefillWhen;
    private final String prefillNote;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int listY;
    private int rows;
    private int scroll;
    private int builtRev = -1;
    private CommitEditBox note;
    private CommitEditBox when;
    private boolean at;
    /** The reminder the form edits (by identity: a fired one shifts every index), or null to add. */
    private RemindersConfig.Reminder editing;
    private String status;

    // Row text, rebuilt once a second or when the list changes.
    private long rowKey = Long.MIN_VALUE;
    private String[] rowNote = new String[0];
    private String[] rowLeft = new String[0];
    private String footer = "";

    private AbstractWidget tipWidget;
    private long tipSinceMs;

    public RemindersScreen(Screen parent) {
        this(parent, "");
    }

    /** {@code typed} is what followed /remind ("10m Check the forge"): it fills the form, nothing is added. */
    public RemindersScreen(Screen parent, String typed) {
        super(Component.literal("Reminders"));
        this.parent = parent;
        String t = typed == null ? "" : typed.trim();
        int space = t.indexOf(' ');
        prefillWhen = space < 0 ? t : t.substring(0, space);
        prefillNote = space < 0 ? "" : t.substring(space + 1).trim();
    }

    @Override
    protected void init() {
        String keepNote = note == null ? prefillNote : note.getValue();
        String keepWhen = when == null ? prefillWhen : when.getValue();
        panelW = Math.min(PANEL_MAX_W, this.width - 8);
        panelH = Math.min(PANEL_MAX_H, this.height - 8);
        panelX = (this.width - panelW) / 2;
        panelY = Math.max(2, (this.height - panelH) / 2);
        listY = panelY + LIST_TOP;
        rows = Math.max(1, (panelH - LIST_TOP - FOOTER_H) / ROW_H);
        rowKey = Long.MIN_VALUE;
        int inner = panelW - PAD * 2;
        int x = panelX + PAD;

        addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Back"), b -> onClose())
                .bounds(panelX + panelW - 52, panelY + 3, 44, 14).build());

        note = new ThemedEditBox(this.font, x, panelY + 24, inner, 18, Component.literal("Note")).hint("Note, e.g. Check the forge");
        note.setMaxLength(200);
        note.setValue(keepNote);
        addRenderableWidget(note);

        int whenW = 64;
        int btnW = 44;
        int boxW = Math.max(40, inner - whenW - btnW * (editing != null ? 2 : 1) - GAP * (editing != null ? 3 : 2));
        addRenderableWidget(SettingsButtonWidget.cycling(Component.literal(at ? "When: At" : "When: In"), (b, dir) -> {
            at = !at;
            when.setValue("");
            rebuildWidgets();
        }).bounds(x, panelY + 46, whenW, 18).build());
        when = new ThemedEditBox(this.font, x + whenW + GAP, panelY + 46, boxW, 18, Component.literal("Time"))
                .hint(at ? "7:30 PM" : "10m");
        when.setMaxLength(16);
        when.setValue(keepWhen);
        addRenderableWidget(when);
        int bx = x + whenW + GAP + boxW + GAP;
        SettingsButtonWidget commit = SettingsButtonWidget.builder(Component.literal(editing != null ? "Save" : "Add"), b -> commit())
                .bounds(bx, panelY + 46, btnW, 18).build();
        addRenderableWidget(commit);
        if (editing != null) {
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Cancel"), b -> cancelEdit())
                    .bounds(bx + btnW + GAP, panelY + 46, btnW, 18).build());
        }
        note.pressOnEnter(commit);
        when.pressOnEnter(commit);

        List<RemindersConfig.Reminder> rs = RemindersConfig.getInstance().reminders();
        builtRev = RemindersConfig.rev();
        scroll = Math.max(0, Math.min(scroll, rs.size() - rows));
        int rowW = rowW();
        for (int row = 0; row < rows && scroll + row < rs.size(); row++) {
            RemindersConfig.Reminder r = rs.get(scroll + row);
            int ry = listY + row * ROW_H + 2;
            int rx = x + rowW - DEL_W - EDIT_W - HUD_W - GAP * 2 - 2;
            addRenderableWidget(SettingsButtonWidget.builder(BaseTab.onOff("HUD", r.hud()), b -> {
                RemindersConfig.Reminder now = RemindersFeature.toggleHud(r);
                if (editing == r) {
                    editing = now;
                }
                rebuildWidgets();
            }).bounds(rx, ry, HUD_W, ROW_H - 4).build());
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Edit"), b -> startEdit(r))
                    .bounds(rx + HUD_W + GAP, ry, EDIT_W, ROW_H - 4).build());
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Delete"), b -> {
                RemindersFeature.remove(r);
                if (editing == r) {
                    editing = null;
                }
                rebuildWidgets();
            }).danger(true).bounds(rx + HUD_W + EDIT_W + GAP * 2, ry, DEL_W, ROW_H - 4).build());
        }
        if (!rs.isEmpty()) {
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Clear All"), b -> {
                RemindersFeature.clear();
                editing = null;
                scroll = 0;
                rebuildWidgets();
            }).danger(true).bounds(panelX + panelW - PAD - 60, panelY + panelH - 19, 60, 16).build());
        }
        refreshRows(rs, System.currentTimeMillis());
        setFocused(note);
        note.setFocused(true);
    }

    private int rowW() {
        return panelW - PAD * 2 - SCROLLBAR_W - GAP;
    }

    private void commit() {
        status = RemindersFeature.put(editing, when.getValue(), at, note.getValue());
        if (status == null) {
            editing = null;
            note.setValue("");
            when.setValue("");
            rebuildWidgets();
        }
    }

    private void startEdit(RemindersConfig.Reminder r) {
        editing = r;
        at = false;
        status = null;
        rebuildWidgets();
        note.setValue(r.text());
        when.setValue(RemindersFeature.compact(r.dueMs() - System.currentTimeMillis()));
    }

    private void cancelEdit() {
        editing = null;
        status = null;
        note.setValue("");
        when.setValue("");
        rebuildWidgets();
    }

    /** Rebuilds the row text when the second or the list changed. */
    private void refreshRows(List<RemindersConfig.Reminder> rs, long now) {
        long k = (now / 1000) << 20 ^ RemindersConfig.rev() ^ (long) rs.size() << 52;
        if (k == rowKey && rowNote.length == rs.size()) {
            return;
        }
        rowKey = k;
        int textW = rowW() - DEL_W - EDIT_W - HUD_W - GAP * 2 - 10;
        rowNote = new String[rs.size()];
        rowLeft = new String[rs.size()];
        for (int i = 0; i < rs.size(); i++) {
            RemindersConfig.Reminder r = rs.get(i);
            rowLeft[i] = RemindersFeature.duration(r.dueMs() - now) + " (" + RemindersFeature.clock(r.dueMs()) + ")";
            int noteW = Math.max(10, textW - this.font.width(rowLeft[i]) - 6);
            rowNote[i] = this.font.plainSubstrByWidth(r.text(), noteW);
        }
        footer = rs.size() + " of " + RemindersConfig.MAX_REMINDERS + " reminders";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(graphics, this.width, this.height);
        ScreenChrome.frame(graphics, panelX, panelY, panelW, panelH);
        ScreenChrome.headerBar(graphics, panelX + 3, panelY + 2, panelW - 6, 16, editing != null ? "Reminders - Editing" : "Reminders");

        List<RemindersConfig.Reminder> rs = RemindersConfig.getInstance().reminders();
        if (builtRev != RemindersConfig.rev()) {
            // Fired, reloaded or changed from elsewhere: the row buttons hold the old records, so build them again.
            rebuildWidgets();
        }
        refreshRows(rs, System.currentTimeMillis());
        int x = panelX + PAD;
        MenuStyle.text(graphics, status != null ? status : at ? HINT_AT : HINT_IN, x, panelY + 70,
                status != null ? ScreenChrome.bad() : MenuStyle.DIM);
        int rowW = rowW();
        for (int row = 0; row < rows && scroll + row < rs.size(); row++) {
            int i = scroll + row;
            int ry = listY + row * ROW_H;
            ScreenChrome.row(graphics, x, ry, rowW, ROW_H, false, rs.get(i) == editing, row % 2 == 1);
            MenuStyle.text(graphics, rowNote[i], x + 4, ry + 6, MenuStyle.TXT);
            int rightEdge = x + rowW - DEL_W - EDIT_W - HUD_W - GAP * 2 - 6;
            MenuStyle.text(graphics, rowLeft[i], rightEdge - this.font.width(rowLeft[i]), ry + 6, MenuStyle.DIM);
        }
        if (rs.size() > rows) {
            ScreenChrome.scrollbar(graphics, panelX + panelW - PAD - SCROLLBAR_W, listY, rows * ROW_H, scroll,
                    rs.size() - rows, rows);
        }
        if (rs.isEmpty()) {
            MenuStyle.text(graphics, "No reminders yet.", x, listY + 4, MenuStyle.DIM);
        }
        MenuStyle.text(graphics, footer, x, panelY + panelH - 14, MenuStyle.DIM);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        drawTip(graphics, mouseX, mouseY);
    }

    private void drawTip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        AbstractWidget hovered = null;
        List<? extends GuiEventListener> kids = children();
        for (int i = 0; i < kids.size(); i++) {
            if (kids.get(i) instanceof AbstractWidget w && w.visible && w.isMouseOver(mouseX, mouseY)) {
                hovered = w;
                break;
            }
        }
        long now = System.currentTimeMillis();
        if (hovered != tipWidget) {
            tipWidget = hovered;
            tipSinceMs = now;
        }
        if (hovered == null || now - tipSinceMs < 350L) {
            return;
        }
        String text = SettingTooltips.describe(TIP, hovered.getMessage().getString());
        if (text != null && !text.isBlank()) {
            ScreenTip.draw(graphics, this.font, text, mouseX, mouseY, this.width, this.height);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int max = Math.max(0, RemindersConfig.getInstance().reminders().size() - rows);
        int next = Math.max(0, Math.min(scroll - (int) Math.signum(scrollY), max));
        if (next != scroll) {
            scroll = next;
            rebuildWidgets();
        }
        return true;
    }

    @Override
    public void onClose() {
        this.minecraft.setScreenAndShow(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public int[] themedPanelBounds() {
        return new int[]{panelX, panelY, panelW, panelH};
    }

    /** Testkit: the list index the form edits (-1 adding) and the status line (null when none). */
    int editingForTest() {
        return RemindersFeature.indexOf(editing);
    }

    String statusForTest() {
        return status;
    }
}
