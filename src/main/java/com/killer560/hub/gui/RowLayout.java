package com.killer560.hub.gui;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;

import java.util.ArrayList;
import java.util.List;

/**
 * The one spacing standard of every menu card: setting rows 18 high (a slider with its text above the track 28), 4 apart; section headers 12 high, 4 above their
 * first row and 6 under the row before them. {@link #normalize} applies it to what a tab built, so a tab's own y steps
 * (20, 24, 26 ...) cannot make one card look different from the next. Only y and height of plain setting rows and
 * headers change; text, boxes, previews and panels keep their size, and a gap of {@link #KEEP} or more (room a tab
 * reserves for something it draws) is kept.
 */
public final class RowLayout {

    public static final int ROW_H = 18;
    /** A slider drawn on two lines (label and value over a full-width track). */
    public static final int SLIDER_H = 28;
    public static final int ROW_GAP = 4;
    public static final int HEADER_H = 12;
    public static final int HEADER_GAP_BELOW = 4;
    public static final int HEADER_GAP_ABOVE = 6;
    public static final int KEEP = 14;

    private RowLayout() {
    }

    private enum Kind { ROW, HEADER, OTHER }

    private static Kind kind(AbstractWidget w) {
        if (w instanceof StringWidget && !w.active && w.getHeight() <= 14) {
            return Kind.HEADER;
        }
        return ModScreen.isSimpleRow(w) && w.getHeight() >= 14 && w.getHeight() <= SLIDER_H ? Kind.ROW : Kind.OTHER;
    }

    private static int rowHeight(AbstractWidget w) {
        return w instanceof RangeSliderWidget || w instanceof ThemedSliderButton s && !s.fitsOneLine() ? SLIDER_H : ROW_H;
    }

    /** Builds a tab's widgets laid out to the standard (what the menu shows). */
    public static List<AbstractWidget> build(com.killer560.hub.gui.tab.BaseTab tab, int x, int y, int width, Runnable rebuild) {
        List<AbstractWidget> built = tab.buildWidgets(x, y, width, rebuild);
        normalize(built);
        return built;
    }

    public static void normalize(List<AbstractWidget> widgets) {
        List<AbstractWidget> order = new ArrayList<>();
        for (AbstractWidget w : widgets) {
            if (w.visible && w.getHeight() > 0 && w.getWidth() > 0) {
                order.add(w);
            }
        }
        order.sort(java.util.Comparator.comparingInt(AbstractWidget::getY).thenComparingInt(AbstractWidget::getX));
        int shift = 0;
        int prevOldBottom = Integer.MIN_VALUE;
        int prevNewBottom = 0;
        Kind prevKind = null;
        int i = 0;
        while (i < order.size()) {
            int top = order.get(i).getY();
            int bottom = top;
            int j = i;
            boolean allRows = true;
            boolean allHeaders = true;
            int rowH = ROW_H;
            while (j < order.size() && order.get(j).getY() < Math.max(bottom, top + 1)) {
                AbstractWidget w = order.get(j);
                bottom = Math.max(bottom, w.getY() + w.getHeight());
                Kind k = kind(w);
                allRows &= k == Kind.ROW;
                allHeaders &= k == Kind.HEADER;
                if (k == Kind.ROW) {
                    rowH = Math.max(rowH, rowHeight(w));
                }
                j++;
            }
            Kind kind = allRows ? Kind.ROW : allHeaders ? Kind.HEADER : Kind.OTHER;
            int oldGap = prevKind == null ? 0 : top - prevOldBottom;
            int newTop = top + shift;
            if (prevKind != null && oldGap < KEEP && kind != Kind.OTHER) {
                int gap = kind == Kind.HEADER ? (prevKind == Kind.HEADER ? oldGap : HEADER_GAP_ABOVE) : prevKind == Kind.HEADER ? HEADER_GAP_BELOW : ROW_GAP;
                newTop = prevNewBottom + gap;
            } else if (prevKind != null && oldGap < KEEP && prevKind == Kind.ROW) {
                newTop = prevNewBottom + Math.max(oldGap, ROW_GAP);
            }
            int h = kind == Kind.ROW ? rowH : kind == Kind.HEADER ? HEADER_H : bottom - top;
            for (int n = i; n < j; n++) {
                AbstractWidget w = order.get(n);
                w.setY(newTop + (w.getY() - top));
                if (kind != Kind.OTHER) {
                    w.setHeight(h);
                    if (w instanceof ThemedSliderButton s) {
                        s.twoLines(h == SLIDER_H);
                    }
                }
            }
            // A row that grew pushes what follows a kept gap down too.
            shift = newTop - top + Math.max(0, h - (bottom - top));
            prevOldBottom = bottom;
            prevNewBottom = newTop + h;
            prevKind = kind;
            i = j;
        }
    }
}
