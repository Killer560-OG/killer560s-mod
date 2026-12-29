package com.killer560.hub.whatsnew;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.hud.GuiRects;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What's New: a row of date chips (newest first, the open one lit), the open update's summary and date, and a page with
 * every section's label, blurb and lines. Reached from the Themed Main Menu's What's New button and Home's What's New
 * row. Data: {@link WhatsNewData}.
 */
public final class WhatsNewScreen extends WindowScreen {

    private static final int STEP = 10;
    private static final DateTimeFormatter CHIP = DateTimeFormatter.ofPattern("MMM d", Locale.US);
    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US);

    /** One drawn line of the open update: a section label, a blurb, a bullet line (first or continued) or a gap. */
    record Line(int kind, String text) {
        static final int SECTION = 0, BLURB = 1, ITEM = 2, MORE = 3, GAP = 4;
    }

    private List<WhatsNewData.Update> updates;
    private int selected;
    private int chipFirst;
    /** The open update's lines, its summary and its date. */
    private final List<Line> lines = new ArrayList<>();
    private String summary = "";
    private String longDate = "";
    private int pageY;

    private final Page page = new Page() {
        @Override
        protected int drawPage(GuiGraphicsExtractor g, int x, int y, int w) {
            if (lines.isEmpty()) {
                ScreenChrome.text(g, updates == null ? "Loading..." : "No updates listed.", x, y, MenuStyle.DIM);
            }
            for (int i = 0; i < lines.size(); i++) {
                int ly = y + i * STEP;
                if (inView(ly, STEP)) {
                    drawLine(g, lines.get(i), x, ly, w);
                }
            }
            return lines.size() * STEP;
        }
    };

    public WhatsNewScreen(Screen parent) {
        super("What's New", parent, 540, 320);
    }

    @Override
    protected String headerNote() {
        return updates == null || updates.isEmpty() ? "" : updates.size() + " updates";
    }

    @Override
    protected void build() {
        updates = WhatsNewData.get();
        lines.clear();
        int foot = footer(CONTROL_H);
        int count = updates == null ? 0 : updates.size();
        if (count > 0) {
            selected = Math.max(0, Math.min(selected, count - 1));
            int fit = Math.max(1, (inner + GAP) / (this.font.width("Sep 30") + 14 + GAP));
            int chipW = (inner + GAP) / fit - GAP;
            chipFirst = Math.max(Math.min(chipFirst, selected), selected - fit + 1);
            for (int i = chipFirst; i < Math.min(count, chipFirst + fit); i++) {
                int index = i;
                add(SettingsButtonWidget.builder(Component.literal(format(updates.get(i).date(), CHIP)), b -> select(index))
                        .toggle(i == selected), null, left + (i - chipFirst) * (chipW + GAP), top, chipW);
            }
            read(updates.get(selected));
        }
        pageY = top + CONTROL_H + PAD + LABEL_H + 2;
        page.place(left, pageY, inner, bottom - pageY);
        button("Older >", null, right - 64, foot, 64, () -> select(selected + 1)).active = selected < count - 1;
        button("< Newer", null, right - 2 * 64 - GAP, foot, 64, () -> select(selected - 1)).active = count > 0 && selected > 0;
    }

    /** Opens update {@code i} (clamped) at its top. */
    void select(int i) {
        selected = i;
        page.scrollTo(0);
        rebuildWidgets();
    }

    private void read(WhatsNewData.Update u) {
        longDate = format(u.date(), LONG);
        int room = inner - this.font.width(longDate) - 16;
        summary = MenuStyle.ellipsize(u.heading(t -> this.font.width(t) <= room), room);
        int textW = inner - PAGE_PAD;
        for (WhatsNewData.Section s : u.sections()) {
            lines.add(new Line(Line.SECTION, s.title()));
            for (String b : MenuStyle.wrap(s.blurb(), textW, 2)) {
                lines.add(new Line(Line.BLURB, b));
            }
            for (String item : s.items()) {
                List<String> parts = MenuStyle.wrap(item, textW - 10, 4);
                for (int k = 0; k < parts.size(); k++) {
                    lines.add(new Line(k == 0 ? Line.ITEM : Line.MORE, parts.get(k)));
                }
            }
            lines.add(new Line(Line.GAP, ""));
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (updates == null && WhatsNewData.get() != null) {
            rebuildWidgets();
        }
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        GuiRects ring = GuiRects.begin(g);
        ring.outline(left - 1, pageY - 1, inner + 2, bottom - pageY + 2, MenuStyle.OR);
        ring.submit();
        if (!lines.isEmpty()) {
            int y = pageY - LABEL_H - 2;
            ScreenChrome.title(g, summary, left, y, false);
            ScreenChrome.text(g, longDate, right - this.font.width(longDate), y, MenuStyle.DIM);
        }
    }

    private static void drawLine(GuiGraphicsExtractor g, Line l, int x, int y, int w) {
        switch (l.kind()) {
            case Line.SECTION -> ScreenChrome.section(g, l.text(), x, y, x + w, false);
            case Line.BLURB -> ScreenChrome.text(g, l.text(), x, y, MenuStyle.DIM);
            case Line.ITEM -> {
                g.fill(x + 2, y + 3, x + 5, y + 6, MenuStyle.OR);
                ScreenChrome.text(g, l.text(), x + 10, y, MenuStyle.TXT);
            }
            case Line.MORE -> ScreenChrome.text(g, l.text(), x + 10, y, MenuStyle.TXT);
            default -> {
            }
        }
    }

    /** Over the date chips the wheel steps through the updates. */
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseY < pageY) {
            select(selected - (int) Math.signum(scrollY));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean isPauseScreen() {
        return parent != null && parent.isPauseScreen();
    }

    private static String format(String isoDate, DateTimeFormatter f) {
        try {
            return LocalDate.parse(isoDate).format(f);
        } catch (Exception e) {
            return isoDate;
        }
    }
}
