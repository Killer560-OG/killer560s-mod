package com.killer560.hub.qol;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;

/**
 * The Reminders menu ({@code /remind}, the Reminders card's Open Reminders): a form to add or edit a reminder (note, and
 * a time from now or a clock time), and the list: Active with the time left, HUD, Edit and Delete on each row; Past with
 * Restart, Edit and Delete.
 */
public final class RemindersScreen extends WindowScreen {

    private static final int MODE_W = 28;
    private static final int BTN_W = 52;
    private static final int TAB_W = 56;
    /** A row's buttons: HUD or Restart, Edit, Delete. */
    private static final int FIRST_W = 54;
    private static final int EDIT_W = 36;
    private static final int DEL_W = 46;
    private static final int BUTTONS_W = FIRST_W + EDIT_W + DEL_W + GAP * 2;

    private ThemedEditBox note;
    private ThemedEditBox when;
    private boolean at;
    private boolean showPast;
    /** The time box as Edit filled it: left alone, the reminder keeps its due time. */
    private String prefilled;
    /** The reminder the form edits (by identity: a fired one shifts every index), or null to add. */
    private RemindersConfig.Reminder editing;

    // Row text, rebuilt once a second or when the list changes.
    private long rowKey = Long.MIN_VALUE;
    private String[] rowNote = new String[0];
    private String[] rowLeft = new String[0];

    private final RowList list = new RowList(ROW_H) {
        @Override
        protected int size() {
            return shown().size();
        }

        @Override
        protected String empty() {
            return showPast ? "No past reminders yet." : "No reminders yet.";
        }

        /** The buttons hold the records, so a fired, reloaded or changed one needs them built again. */
        @Override
        protected long stamp() {
            return RemindersConfig.rev();
        }

        @Override
        protected boolean selected(int i) {
            return shown().get(i) == editing;
        }

        @Override
        protected void buildRow(int i, int x, int y, int w) {
            addRowButtons(shown().get(i), x + w - BUTTONS_W - 2, y);
        }

        @Override
        protected void beforeRows(int first, int end, int w) {
            refreshRows(first, end, w - BUTTONS_W - 14);
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            ScreenChrome.text(g, rowNote[i], x + 6, y + 7, MenuStyle.TXT);
            ScreenChrome.text(g, rowLeft[i], x + w - BUTTONS_W - 8 - font.width(rowLeft[i]), y + 7, MenuStyle.DIM);
        }
    };

    public RemindersScreen(Screen parent) {
        this(parent, "");
    }

    /** {@code typed} is what followed /remind ("10m Check the forge"): it fills the form, nothing is added. */
    public RemindersScreen(Screen parent, String typed) {
        super("Reminders", parent, 400, 332);
        String t = typed == null ? "" : typed.trim();
        int space = t.indexOf(' ');
        this.typed.put("Time", space < 0 ? t : t.substring(0, space));
        this.typed.put("Note", space < 0 ? "" : t.substring(space + 1).trim());
    }

    @Override
    protected String tipScope() {
        return "reminders menu";
    }

    @Override
    protected String heading() {
        return editing != null ? "Reminders - Editing" : "Reminders";
    }

    @Override
    protected String headerNote() {
        int n = shown().size();
        return n == 0 ? "" : n + (showPast ? " past" : n == 1 ? " reminder" : " reminders");
    }

    @Override
    protected void build() {
        int y = top;
        note = box("Note", "e.g. Check the forge", 200, left, y, inner);
        y += LABEL_H + CONTROL_H + GAP;
        label("When", left, y);
        y += LABEL_H;
        int boxX = GAP + choice(left, y, MODE_W, at ? 1 : 0, i -> {
            if (at != (i == 1)) {
                at = i == 1;
                when.setValue("");
                rebuildWidgets();
            }
        }, "In", "At");
        int end = right - BTN_W;
        SettingsButtonWidget commit = primary(editing == null ? "Add" : isPast(editing) ? "Start" : "Save", null, end, y,
                BTN_W, this::commit);
        if (editing != null) {
            end -= BTN_W + GAP;
            button("Cancel", null, end, y, BTN_W, this::cancelEdit);
        }
        when = bareBox("Time", at ? "7:30 PM, 7pm or 19:30" : "10m, 1h30m, 45s or 2d", 16, boxX, y, end - GAP - boxX);
        note.pressOnEnter(commit);
        when.pressOnEnter(commit);

        y += CONTROL_H + PAD;
        choice(left, y, TAB_W, showPast ? 1 : 0, i -> {
            showPast = i == 1;
            list.scrollTo(0);
            rebuildWidgets();
        }, "Active", "Past");
        int foot = footer(CONTROL_H);
        if (!shown().isEmpty()) {
            danger(showPast ? "Clear Past" : "Clear All", null, right - 72, foot, 72, () -> {
                if (showPast) {
                    RemindersFeature.clearPast();
                } else {
                    RemindersFeature.clear();
                }
                editing = null;
                rebuildWidgets();
            });
        }
        rowKey = Long.MIN_VALUE;
        y += CONTROL_H + GAP;
        list.place(left, y, inner, bottom - y);
        focus(note);
    }

    private void addRowButtons(RemindersConfig.Reminder r, int x, int y) {
        if (showPast) {
            button("Restart", null, x, y, FIRST_W, () -> {
                complain(RemindersFeature.restart(r));
                if (status == null && editing == r) {
                    cancelEdit();
                } else {
                    rebuildWidgets();
                }
            });
        } else {
            onOff("HUD", r.hud(), null, x, y, FIRST_W, () -> {
                RemindersConfig.Reminder now = RemindersFeature.toggleHud(r);
                if (editing == r) {
                    editing = now;
                }
                rebuildWidgets();
            });
        }
        button("Edit", null, x + FIRST_W + GAP, y, EDIT_W, () -> startEdit(r));
        danger("Delete", null, x + BUTTONS_W - DEL_W, y, DEL_W, () -> {
            if (showPast) {
                RemindersFeature.deletePast(r);
            } else {
                RemindersFeature.remove(r);
            }
            if (editing == r) {
                editing = null;
            }
            rebuildWidgets();
        });
    }

    private List<RemindersConfig.Reminder> shown() {
        RemindersConfig cfg = RemindersConfig.getInstance();
        return showPast ? cfg.past() : cfg.reminders();
    }

    private boolean isPast(RemindersConfig.Reminder r) {
        return RemindersConfig.getInstance().past().contains(r) && RemindersFeature.indexOf(r) < 0;
    }

    private void commit() {
        if (editing != null && !isPast(editing) && RemindersFeature.indexOf(editing) >= 0 && when.getValue().equals(prefilled)) {
            RemindersFeature.rename(editing, note.getValue());
            complain(null);
        } else {
            complain(RemindersFeature.put(editing, when.getValue(), at, note.getValue()));
        }
        if (status == null) {
            cancelEdit();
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

    /** Empties the form, back to adding. */
    private void cancelEdit() {
        editing = null;
        status = null;
        note.setValue("");
        when.setValue("");
        rebuildWidgets();
    }

    /** Rebuilds the row text when the second, the list or the scroll changed. */
    private void refreshRows(int first, int end, int textW) {
        List<RemindersConfig.Reminder> rs = shown();
        long now = System.currentTimeMillis();
        long k = (now / 1000) << 20 ^ RemindersConfig.rev() ^ (long) rs.size() << 52 ^ (long) first << 40;
        if (k == rowKey && rowNote.length == rs.size()) {
            return;
        }
        rowKey = k;
        rowNote = new String[rs.size()];
        rowLeft = new String[rs.size()];
        for (int i = first; i < end; i++) {
            RemindersConfig.Reminder r = rs.get(i);
            String left = showPast ? RemindersFeature.fired(r.dueMs(), now) : RemindersFeature.duration(r.dueMs() - now);
            String more = !showPast ? left + " (" + RemindersFeature.clock(r.dueMs()) + ")"
                    : r.when().isEmpty() ? left : r.when() + " - " + left;
            // A narrow window keeps the note readable.
            rowLeft[i] = textW - this.font.width(more) < 66 ? left : more;
            rowNote[i] = MenuStyle.ellipsize(r.text(), Math.max(10, textW - this.font.width(rowLeft[i]) - 6));
        }
    }

    /** Testkit: the list index the form edits (-1 adding) and the status line (null when none). */
    int editingForTest() {
        return RemindersFeature.indexOf(editing);
    }

    String statusForTest() {
        return status;
    }
}
