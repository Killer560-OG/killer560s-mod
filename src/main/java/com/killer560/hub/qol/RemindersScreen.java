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
 * a time from now or a clock time), and the list: Active with the time left, HUD, Edit and Delete on each row; Past with
 * Restart, Edit and Delete.
 */
public final class RemindersScreen extends Screen implements MenuThemedScreen {

    /** Tooltip scope: "reminders menu/add" ... in the module's menu.json. */
    private static final String TIP = "reminders menu";
    private static final int PANEL_MAX_W = 360;
    private static final int PANEL_MAX_H = 300;
    private static final int ROW_H = 20;
    private static final int PAD = 8;
    private static final int GAP = 4;
    private static final int TABS_Y = 80;
    private static final int LIST_TOP = 98;
    /** The form's grid: a label column, two 18 px rows. */
    private static final int LABEL_W = 34;
    private static final int NOTE_Y = 24;
    private static final int WHEN_Y = 46;
    private static final int MODE_W = 28;
    private static final int BTN_W = 48;
    private static final int FOOTER_H = 22;
    private static final int HUD_W = 56;
    private static final int EDIT_W = 34;
    private static final int DEL_W = 42;
    private static final int RESTART_W = 46;
    private static final int TAB_W = 52;
    private static final int SCROLLBAR_W = 6;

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
    private boolean showPast;
    /** The time box as Edit filled it: left alone, the reminder keeps its due time. */
    private String prefilled;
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

        int fx = x + LABEL_W;
        int right = x + inner;
        note = new ThemedEditBox(this.font, fx, panelY + NOTE_Y, right - fx, 18, Component.literal("Note")).hint("e.g. Check the forge");
        note.setMaxLength(200);
        note.setValue(keepNote);
        addRenderableWidget(note);

        addModeButton("In", false, fx);
        addModeButton("At", true, fx + MODE_W);
        int buttons = editing != null ? BTN_W * 2 + GAP * 2 : BTN_W + GAP;
        int boxX = fx + MODE_W * 2 + GAP;
        when = new ThemedEditBox(this.font, boxX, panelY + WHEN_Y, Math.max(40, right - buttons - boxX), 18,
                Component.literal("Time")).hint(at ? "7:30 PM, 7pm or 19:30" : "10m, 1h30m, 45s or 2d");
        when.setMaxLength(16);
        when.setValue(keepWhen);
        addRenderableWidget(when);
        SettingsButtonWidget commit = SettingsButtonWidget.builder(Component.literal(editing == null ? "Add" : isPast(editing) ? "Start" : "Save"), b -> commit())
                .primary().bounds(right - BTN_W, panelY + WHEN_Y, BTN_W, 18).build();
        addRenderableWidget(commit);
        if (editing != null) {
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Cancel"), b -> cancelEdit())
                    .bounds(right - BTN_W * 2 - GAP, panelY + WHEN_Y, BTN_W, 18).build());
        }
        note.pressOnEnter(commit);
        when.pressOnEnter(commit);

        addViewButton("Active", false, x);
        addViewButton("Past", true, x + TAB_W);
        List<RemindersConfig.Reminder> rs = shown();
        builtRev = RemindersConfig.rev();
        scroll = Math.max(0, Math.min(scroll, rs.size() - rows));
        for (int row = 0; row < rows && scroll + row < rs.size(); row++) {
            RemindersConfig.Reminder r = rs.get(scroll + row);
            int ry = listY + row * ROW_H + 2;
            int rx = x + rowW() - buttonsW() - 2;
            if (showPast) {
                addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Restart"), b -> {
                    status = RemindersFeature.restart(r);
                    if (status == null && editing == r) {
                        cancelEdit();
                    } else {
                        rebuildWidgets();
                    }
                }).bounds(rx, ry, RESTART_W, ROW_H - 4).build());
                rx += RESTART_W + GAP;
            } else {
                addRenderableWidget(SettingsButtonWidget.builder(BaseTab.onOff("HUD", r.hud()), b -> {
                    RemindersConfig.Reminder now = RemindersFeature.toggleHud(r);
                    if (editing == r) {
                        editing = now;
                    }
                    rebuildWidgets();
                }).bounds(rx, ry, HUD_W, ROW_H - 4).build());
                rx += HUD_W + GAP;
            }
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Edit"), b -> startEdit(r))
                    .bounds(rx, ry, EDIT_W, ROW_H - 4).build());
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Delete"), b -> {
                if (showPast) {
                    RemindersFeature.deletePast(r);
                } else {
                    RemindersFeature.remove(r);
                }
                if (editing == r) {
                    editing = null;
                }
                rebuildWidgets();
            }).danger(true).bounds(rx + EDIT_W + GAP, ry, DEL_W, ROW_H - 4).build());
        }
        if (!rs.isEmpty()) {
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal(showPast ? "Clear Past" : "Clear All"), b -> {
                if (showPast) {
                    RemindersFeature.clearPast();
                } else {
                    RemindersFeature.clear();
                }
                editing = null;
                scroll = 0;
                rebuildWidgets();
            }).danger(true).bounds(panelX + panelW - PAD - 72, panelY + panelH - 19, 72, 16).build());
        }
        refreshRows(rs, System.currentTimeMillis());
        setFocused(note);
        note.setFocused(true);
    }

    /** One half of the In / At switch. */
    private void addModeButton(String label, boolean clock, int x) {
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal(label), b -> {
            if (at != clock) {
                at = clock;
                when.setValue("");
                rebuildWidgets();
            }
        }).toggle(at == clock).bounds(x, panelY + WHEN_Y, MODE_W, 18).build());
    }

    private void addViewButton(String label, boolean past, int x) {
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal(label), b -> {
            showPast = past;
            scroll = 0;
            rebuildWidgets();
        }).toggle(showPast == past).bounds(x, panelY + TABS_Y, TAB_W, 14).build());
    }

    private List<RemindersConfig.Reminder> shown() {
        RemindersConfig cfg = RemindersConfig.getInstance();
        return showPast ? cfg.past() : cfg.reminders();
    }

    private boolean isPast(RemindersConfig.Reminder r) {
        return RemindersConfig.getInstance().past().contains(r) && RemindersFeature.indexOf(r) < 0;
    }

    private int buttonsW() {
        return (showPast ? RESTART_W : HUD_W) + EDIT_W + DEL_W + GAP * 2;
    }

    private int rowW() {
        return panelW - PAD * 2 - SCROLLBAR_W - GAP;
    }

    private void commit() {
        if (editing != null && !isPast(editing) && RemindersFeature.indexOf(editing) >= 0 && when.getValue().equals(prefilled)) {
            RemindersFeature.rename(editing, note.getValue());
            status = null;
        } else {
            status = RemindersFeature.put(editing, when.getValue(), at, note.getValue());
        }
        if (status == null) {
            editing = null;
            note.setValue("");
            when.setValue("");
            rebuildWidgets();
        }
    }

    private void startEdit(RemindersConfig.Reminder r) {
        editing = r;
        boolean past = isPast(r);
        at = past && r.at();
        status = null;
        rebuildWidgets();
        prefilled = past ? r.when() : RemindersFeature.compact(r.dueMs() - System.currentTimeMillis());
        note.setValue(r.text());
        when.setValue(prefilled);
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
        long k = (now / 1000) << 20 ^ RemindersConfig.rev() ^ (long) rs.size() << 52 ^ (long) scroll << 40;
        if (k == rowKey && rowNote.length == rs.size()) {
            return;
        }
        rowKey = k;
        int textW = rowW() - buttonsW() - 10;
        rowNote = new String[rs.size()];
        rowLeft = new String[rs.size()];
        for (int i = scroll; i < Math.min(rs.size(), scroll + rows); i++) {
            RemindersConfig.Reminder r = rs.get(i);
            rowLeft[i] = showPast ? (r.when().isEmpty() ? "" : r.when() + " - ") + RemindersFeature.fired(r.dueMs(), now)
                    : RemindersFeature.duration(r.dueMs() - now) + " (" + RemindersFeature.clock(r.dueMs()) + ")";
            int noteW = Math.max(10, textW - this.font.width(rowLeft[i]) - 6);
            rowNote[i] = this.font.plainSubstrByWidth(r.text(), noteW);
        }
        footer = rs.isEmpty() ? "" : rs.size() + (showPast ? " past" : rs.size() == 1 ? " reminder" : " reminders");
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(graphics, this.width, this.height);
        ScreenChrome.frame(graphics, panelX, panelY, panelW, panelH);
        ScreenChrome.headerBar(graphics, panelX + 3, panelY + 2, panelW - 6, 16, editing != null ? "Reminders - Editing" : "Reminders");

        List<RemindersConfig.Reminder> rs = shown();
        if (builtRev != RemindersConfig.rev()) {
            // Fired, reloaded or changed from elsewhere: the row buttons hold the old records, so build them again.
            rebuildWidgets();
        }
        refreshRows(rs, System.currentTimeMillis());
        int x = panelX + PAD;
        MenuStyle.text(graphics, "Note", x, panelY + NOTE_Y + 5, MenuStyle.TXT);
        MenuStyle.text(graphics, "When", x, panelY + WHEN_Y + 5, MenuStyle.TXT);
        if (status != null) {
            MenuStyle.text(graphics, status, x + LABEL_W, panelY + 68, ScreenChrome.bad());
        }
        graphics.fill(x, panelY + LIST_TOP - 3, panelX + panelW - PAD, panelY + LIST_TOP - 2, MenuStyle.DIM & 0x60FFFFFF);
        int rowW = rowW();
        for (int row = 0; row < rows && scroll + row < rs.size(); row++) {
            int i = scroll + row;
            int ry = listY + row * ROW_H;
            ScreenChrome.row(graphics, x, ry, rowW, ROW_H, false, rs.get(i) == editing, row % 2 == 1);
            MenuStyle.text(graphics, rowNote[i], x + 4, ry + 6, MenuStyle.TXT);
            int rightEdge = x + rowW - buttonsW() - 6;
            MenuStyle.text(graphics, rowLeft[i], rightEdge - this.font.width(rowLeft[i]), ry + 6, MenuStyle.DIM);
        }
        if (rs.size() > rows) {
            ScreenChrome.scrollbar(graphics, panelX + panelW - PAD - SCROLLBAR_W, listY, rows * ROW_H, scroll,
                    rs.size() - rows, rows);
        }
        if (rs.isEmpty()) {
            MenuStyle.text(graphics, showPast ? "No past reminders yet." : "No reminders yet.", x, listY + 4, MenuStyle.DIM);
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
        int max = Math.max(0, shown().size() - rows);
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
