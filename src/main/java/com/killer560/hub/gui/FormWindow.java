package com.killer560.hub.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * A window that is one form: rows of equally wide controls, as many as the thing it edits needs (a route node). It is as
 * tall as its rows, and in a small game window the rows shrink until it fits. Nothing in it has to be saved by hand: what
 * is typed or clicked goes to {@link #save}.
 */
public abstract class FormWindow extends WindowScreen {

    /** Adds one control at this place. */
    protected interface Cell {
        void put(int x, int y, int w);
    }

    /** A line of text, or else controls side by side. */
    private record Row(String text, boolean heading, Cell[] cells) {
    }

    private final List<Row> rows = new ArrayList<>();
    private int gap;

    protected FormWindow(String title, Screen parent) {
        super(title, parent, 320, 0);
    }

    /** What the window says instead of its form once the thing it edits is gone; null while it is there. */
    protected abstract String gone();

    /** Lists the form from the top with {@link #section}, {@link #text}, {@link #row}, {@link #grid} and {@link #pairs}. */
    protected abstract void list();

    /** Height of the footer row under the form. */
    protected int footH() {
        return CONTROL_H;
    }

    /** Adds the buttons right of the footer's text, their top at {@code y}. */
    protected void foot(int y) {
    }

    /** Applies the whole form; false when something in it is wrong (it says what). */
    protected abstract boolean save();

    protected void section(String heading) {
        rows.add(new Row(heading, true, null));
    }

    /** An explanation, on as many lines as it needs. */
    protected void text(String text) {
        for (String line : MenuStyle.wrap(text, Math.min(maxW, this.width - 8) - PAD * 2, 3)) {
            rows.add(new Row(line, false, null));
        }
    }

    /** A row of controls, all as wide; null keeps a place empty. */
    protected void row(Cell... cells) {
        rows.add(new Row(null, false, cells));
    }

    /** These controls in rows of {@code columns}. */
    protected void grid(int columns, List<Cell> cells) {
        Cell[] all = cells.toArray(Cell[]::new);
        for (int i = 0; i < all.length; i += columns) {
            row(Arrays.copyOfRange(all, i, i + columns));
        }
    }

    /** These controls two to a row; an odd last one gets a row of its own. */
    protected void pairs(List<Cell> cells) {
        int even = cells.size() / 2 * 2;
        grid(2, cells.subList(0, even));
        if (even < cells.size()) {
            row(cells.get(even));
        }
    }

    /** The text box {@code name} with {@code shown} in its first {@code labelW} units. */
    protected Cell field(String name, String shown, int labelW) {
        return (x, y, w) -> {
            label(shown, x, textY(y));
            ThemedEditBox box = bareBox(name, null, 32, x + labelW, y, w - labelW);
            box.setMessage(Component.literal(shown));
            box.applies(this::save);
        };
    }

    protected Cell field(String name, int labelW) {
        return field(name, name, labelW);
    }

    protected Cell button(String label, Runnable press) {
        return (x, y, w) -> button(label, null, x, y, w, press);
    }

    /** One of several choices, lit when it is the chosen one. */
    protected Cell choice(String label, boolean chosen, Runnable pick) {
        return (x, y, w) -> add(SettingsButtonWidget.builder(Component.literal(label), b -> pick.run()).toggle(chosen),
                null, x, y, w);
    }

    /** An on/off switch; {@code flip} turns the value over. */
    protected Cell onOff(String label, boolean on, Runnable flip) {
        return (x, y, w) -> onOff(label, on, null, x, y, w, () -> {
            flip.run();
            save();
            rebuildWidgets();
        });
    }

    /** A button that steps through a setting's values: left click forward, right click back. */
    protected Cell cycle(String label, IntConsumer step) {
        return (x, y, w) -> add(SettingsButtonWidget.cycling(Component.literal(label), (b, dir) -> {
            step.accept(dir);
            save();
            rebuildWidgets();
        }), null, x, y, w);
    }

    /** What follows the label of a button that opens and closes more choices under it. */
    protected static String arrow(boolean open) {
        return open ? " §7▲" : " §7▼";
    }

    /** Where a line of text goes in a row at {@code y}. */
    protected int textY(int y) {
        return y + (controlH - 8) / 2;
    }

    /** The number in the box {@code name}, or null when it holds none. */
    protected Double number(String name) {
        try {
            double v = Double.parseDouble(textOf(name).trim());
            return Double.isFinite(v) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** {@code v} at up to {@code decimals} decimals without a tail of zeros. What a box shows is read back on
     *  {@link #save}, so it has to be all the file keeps. */
    protected static String fmt(double v, int decimals) {
        String out = String.format(Locale.US, "%." + decimals + "f", v).replaceAll("\\.?0+$", "");
        return out.equals("-0") ? "0" : out;
    }

    private int height(Row row) {
        return row.text == null ? controlH + gap : 11;
    }

    @Override
    protected void fit() {
        rows.clear();
        if (gone() == null) {
            list();
        }
        controlH = CONTROL_H + 2;
        do {
            controlH -= 2;
            gap = Math.min(GAP, controlH / 2 - 4);
            maxH = CONTENT_Y + rows.stream().mapToInt(this::height).sum() + footH() + PAD;
        } while (maxH > this.height - 8 && controlH > 10);
        // A small game window with a grid open: the last rows are left out until it is closed.
        while (maxH > this.height - 8 && !rows.isEmpty()) {
            maxH -= height(rows.removeLast());
        }
    }

    @Override
    protected void build() {
        int y = footer(footH());
        if (!rows.isEmpty()) {
            foot(y + (footH() - controlH) / 2);
        }
        y = top;
        for (Row row : rows) {
            int count = row.text == null ? row.cells.length : 0;
            int each = count == 0 ? 0 : (inner - GAP * (count - 1)) / count;
            for (int i = 0; i < count; i++) {
                int x = left + i * (each + GAP);
                if (row.cells[i] != null) {
                    row.cells[i].put(x, y, i == count - 1 ? right - x : each);
                }
            }
            y += height(row);
        }
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int y = top;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (row.heading) {
                ScreenChrome.section(g, row.text, left, y + 1, right, false);
            } else if (row.text != null) {
                ScreenChrome.text(g, row.text, left, y + 1, MenuStyle.DIM);
            }
            y += height(row);
        }
        String gone = rows.isEmpty() ? gone() : null;
        if (gone != null) {
            ScreenChrome.text(g, gone, left, top, ScreenChrome.bad());
        }
    }

    @Override
    public void tick() {
        super.tick();
        if ((gone() == null) == rows.isEmpty()) {
            rebuildWidgets();
        }
    }

    @Override
    public void onClose() {
        CommitEditBox.finishPending();
        super.onClose();
    }
}
