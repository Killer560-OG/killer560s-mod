package com.killer560.hub.gui.profit;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.gui.profit.ProfitPanels.Card;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

import java.util.ArrayList;
import java.util.List;

/**
 * A standalone profit screen for a tracker (Experimentation Table, Mining Profit, Nucleus Runs): headline cards, a ranked
 * list on the left, and on the right a graph or a few detail lines, drawn with {@link ProfitPanels}; a subclass supplies
 * the numbers. Back and Escape return to {@code parent} (the {@code /profit} hub, or the game when opened directly).
 */
public abstract class ProfitTrackerScreen extends WindowScreen {

    private static final int WELL_GAP = 6;

    /** When Reset Totals was first clicked (0 = not armed); an array so {@link ProfitScopeBar} can hold it. */
    private final long[] resetArmedAt = {0L};

    // What the window shows, read again each tick; texts are cut into lines for the width they have.
    private List<String> warning = List.of();
    private List<Card> cards = List.of();
    private List<String> listed = List.of();
    private boolean nothing;
    private List<String> detail = List.of();
    private long[] graph;

    protected ProfitTrackerScreen(Screen parent, String heading) {
        super(heading, parent, 0, 0);
    }

    protected abstract List<Card> cards();

    /** This screen's Theme id (the profit screens share the Experiments tab's). */
    @Override
    public String themeId() {
        return "profit";
    }

    protected abstract String listTitle();

    /** Left list, one entry per line, best first; empty draws {@link #emptyText()}. */
    protected abstract List<String> listLines();

    protected abstract String emptyText();

    protected abstract String detailTitle();

    /** Right panel graph values (oldest first), or null to draw {@link #detailLines()} instead. */
    protected long[] graph() {
        return null;
    }

    protected List<String> detailLines() {
        return List.of();
    }

    /** A warning under the header (tracker switched off), or null. */
    protected abstract String note();

    /** Clears what the filter selects (an all-null filter is everything); the screen passes what it shows
     *  ({@link ProfitScope#resolve}). */
    protected abstract void reset(ProfitScope.Filter filter);

    /** What the account / profile / mod profile switches currently select (the tracker keeps and saves it). */
    protected abstract ProfitScope.Filter filter();

    /** Persists {@link #filter()} after a switch changed it. */
    protected abstract void saveFilter();

    /** Every account / profile / mod profile this tracker has data for. */
    protected abstract java.util.Collection<ProfitScope.Key> keys();

    @Override
    protected void fit() {
        maxW = Math.max(460, Math.min((int) (this.width * 0.8), 620));
        maxH = Math.max(262, Math.min((int) (this.height * 0.85), 330));
    }

    @Override
    protected void build() {
        ProfitScopeBar.add(this::addRenderableWidget, left, top, inner, filter(), this::keys, () -> {
            saveFilter();
            resetArmedAt[0] = 0L;
            rebuildWidgets();
        });
        addRenderableWidget(ProfitScopeBar.resetButton(right - 110, footer(CONTROL_H), 110, CONTROL_H, resetArmedAt,
                filter(), () -> reset(ProfitScope.resolve(filter())), this::rebuildWidgets));
        read();
    }

    private int listW() {
        return (inner - WELL_GAP) * 2 / 5;
    }

    private void read() {
        warning = MenuStyle.wrap(note(), inner, 2);
        cards = cards();
        listed = listLines().stream().map(line -> MenuStyle.ellipsize(line, listW() - 2 * PAD)).toList();
        nothing = listed.isEmpty();
        if (nothing) {
            listed = MenuStyle.wrap(emptyText(), listW() - 2 * PAD, 3);
        }
        graph = graph();
        detail = new ArrayList<>();
        for (String line : graph == null ? detailLines() : List.<String>of()) {
            detail.addAll(MenuStyle.wrap(line, inner - WELL_GAP - listW() - 2 * PAD, 4));
        }
    }

    @Override
    public void tick() {
        super.tick();
        read();
        if (ProfitScopeBar.expired(resetArmedAt)) {
            rebuildWidgets(); // the red "Reset ...?" times out back to Reset Totals
        }
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int y = top + ProfitScopeBar.HEIGHT + GAP;
        for (String line : warning) {
            MenuStyle.text(g, line, left, y, ScreenChrome.bad());
            y += LINE_H;
        }
        ProfitPanels.cards(g, cards, left, y, inner);
        y += ProfitPanels.cardsHeight(cards, inner) + WELL_GAP;
        int h = bottom - y;
        well(g, listTitle(), listed, nothing ? MenuStyle.DIM2 : MenuStyle.TXT, left, y, listW(), h);
        int x = left + listW() + WELL_GAP;
        well(g, detailTitle(), detail, MenuStyle.TXT, x, y, right - x, h);
        if (graph != null) {
            ProfitPanels.themedBarGraph(g, this.font, x + 6, y + 22, right - x - 12, h - 28, graph);
        }
    }

    private static void well(GuiGraphicsExtractor g, String title, List<String> lines, int color, int x, int y, int w, int h) {
        ScreenChrome.well(g, x, y, w, h);
        MenuStyle.text(g, MenuStyle.ellipsize(title, w - 2 * PAD), x + PAD, y + PAD, MenuStyle.DIM);
        int rowY = y + 22;
        for (int i = 0; i < lines.size() && rowY <= y + h - 12; i++) {
            ScreenChrome.text(g, lines.get(i), x + PAD, rowY, color);
            rowY += LINE_H;
        }
    }
}
