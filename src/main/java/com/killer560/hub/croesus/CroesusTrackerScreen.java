package com.killer560.hub.croesus;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.gui.profit.ProfitPanels;
import com.killer560.hub.gui.profit.ProfitPanels.Card;
import com.killer560.hub.gui.profit.ProfitScopeBar;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The dungeon profit tracker, opened with {@code /croesus}: Overview (three headline figures, rare drops, a net-per-run
 * graph), By Floor and Loot Log, all read from the existing croesus log json. The cards and graph live in
 * {@link ProfitPanels} and know nothing about dungeons; only this screen does.
 */
public class CroesusTrackerScreen extends WindowScreen {

    /** Which tab the body is showing. */
    public enum View {
        OVERVIEW("Overview"), BY_FLOOR("By Floor"), LOOT_LOG("Loot Log");

        final String label;

        View(String label) {
            this.label = label;
        }
    }

    private record Row(String left, int leftColor, String middle, String right, int rightColor) {
    }

    private View view;
    private List<Row> rows = List.of();

    /** Session or all-time, and which floor - the two switches on the concept's performance panel. */
    private boolean sessionOnly = false;
    private String floorFilter = CroesusProfitLog.ALL;

    /** When Reset Totals was first clicked (0 = not armed). */
    private final long[] resetArmedAt = {0L};

    /** By Floor and the Loot Log. */
    private final RowList list = new RowList(LINE_H) {
        @Override
        protected int size() {
            return rows.size();
        }

        @Override
        protected String empty() {
            return "Nothing claimed yet.";
        }

        @Override
        protected boolean isHeading(int i) {
            return rows.get(i).right() == null;
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            Row row = rows.get(i);
            int right = x + w - 6;
            if (row.right() != null) {
                right -= font.width(row.right());
                ScreenChrome.text(g, row.right(), right, y + 2, ProfitPanels.themed(row.rightColor()));
            }
            String left = MenuStyle.ellipsize(row.left(), right - x - 12);
            ScreenChrome.text(g, left, x + 6, y + 2, ProfitPanels.themed(row.leftColor()));
            int middleX = x + 12 + font.width(left);
            if (row.middle() != null && right - 6 - middleX > 20) {
                ScreenChrome.text(g, MenuStyle.ellipsize(row.middle(), right - 6 - middleX), middleX, y + 2, MenuStyle.DIM);
            }
        }
    };

    public CroesusTrackerScreen(Screen parent) {
        this(parent, View.OVERVIEW);
    }

    public CroesusTrackerScreen(Screen parent, View view) {
        super("Dungeon Profit", parent, 0, 0);
        this.view = view == null ? View.OVERVIEW : view;
    }

    /** What the Overview draws, worked out from the log once per change instead of every frame (each total is a walk over
     *  every claim ever logged). Redone when {@link CroesusProfitLog#revision()} moves and whenever {@link #init} runs. */
    private int cachedRevision = -1;
    private CroesusProfitLog.Totals cachedTotals = new CroesusProfitLog.Totals();
    private long[] cachedNet = new long[0];
    private List<CroesusProfitLog.ItemTotals> cachedItems = List.of();
    private CroesusProfitLog.Claim cachedLast = null;
    private String cachedClaimsText = "";
    private List<Card> cachedCards = List.of();

    private void refreshCache() {
        int revision = CroesusProfitLog.revision();
        if (revision == cachedRevision) {
            return;
        }
        cachedRevision = revision;
        cachedTotals = selectedTotals();
        cachedNet = netPerRun();
        cachedItems = CroesusProfitLog.itemIndex();
        List<CroesusProfitLog.Claim> claims = CroesusProfitLog.claims();
        cachedLast = claims.isEmpty() ? null : claims.get(claims.size() - 1);
        cachedClaimsText = CroesusProfitLog.entryCount() + " claims";
        CroesusProfitLog.Totals t = cachedTotals;
        int net = t.profit >= 0 ? ProfitPanels.GOOD : ProfitPanels.BAD;
        cachedCards = List.of(
                new Card("Net Profit", ProfitPanels.signedCoins(t.profit), net, t.chests + " chests", net),
                new Card("Gross Value", ProfitPanels.coins(t.value), ProfitPanels.TEXT, "Before chest costs", ProfitPanels.ACCENT),
                new Card("Chest Cost", ProfitPanels.coins(t.cost), ProfitPanels.BAD, "Coins spent opening", ProfitPanels.BAD));
    }

    @Override
    protected void fit() {
        maxW = Math.max(460, Math.min((int) (this.width * 0.8), 620));
        maxH = Math.max(262, Math.min((int) (this.height * 0.85), 460));
    }

    @Override
    protected void build() {
        cachedRevision = -1;
        refreshCache();
        int bw = Math.min(90, (inner - 4 * GAP) / 5);
        String[] tabs = new String[View.values().length];
        for (View v : View.values()) {
            tabs[v.ordinal()] = v.label;
        }
        choice(left, top, bw, view.ordinal(), i -> {
            view = View.values()[i];
            list.scrollTo(0);
            rebuildWidgets();
        }, tabs);
        if (view == View.OVERVIEW) {
            // Session / Overall and the floor filter, as in the concept's performance panel.
            button(sessionOnly ? "Session" : "Overall", null, right - bw * 2 - GAP, top, bw, () -> {
                sessionOnly = !sessionOnly;
                rebuildWidgets();
            });
            add(SettingsButtonWidget.cycling(Component.literal(floorFilter), (btn, dir) -> {
                floorFilter = nextFloor(dir);
                rebuildWidgets();
            }), null, right - bw, top, bw);
        }
        ProfitScopeBar.add(this::addRenderableWidget, left, top + CONTROL_H + GAP, inner, CroesusProfitLog.view(),
                CroesusProfitLog::keys, () -> {
                    CroesusProfitLog.saveView();
                    resetArmedAt[0] = 0L;
                    list.scrollTo(0);
                    viewChanged();
                });
        // Turns red while it asks, and resets only what the switches select.
        addRenderableWidget(ProfitScopeBar.resetButton(right - 110, footer(CONTROL_H), 110, CONTROL_H, resetArmedAt,
                CroesusProfitLog.view(), CroesusProfitLog::resetView, this::viewChanged));
        rows = view == View.OVERVIEW ? List.of() : buildRows();
        if (view != View.OVERVIEW) {
            list.place(left, bodyY(), inner, bottom - bodyY());
        }
    }

    /** Top of the cards or the list, below the tab row and the account and profile switches. */
    private int bodyY() {
        return top + CONTROL_H + GAP + ProfitScopeBar.HEIGHT + GAP;
    }

    private void viewChanged() {
        if (!floorsSeen().contains(floorFilter)) {
            floorFilter = CroesusProfitLog.ALL;
        }
        rebuildWidgets();
    }

    @Override
    protected String headerNote() {
        return cachedClaimsText;
    }

    /** Floors seen in the log, so the filter only ever offers something there is data for. */
    private String nextFloor(int dir) {
        List<String> floors = new ArrayList<>(floorsSeen());
        int i = floors.indexOf(floorFilter);
        return floors.get(i < 0 ? 0 : SettingsButtonWidget.step(i, dir, floors.size()));
    }

    private Set<String> floorsSeen() {
        Set<String> floors = new LinkedHashSet<>();
        floors.add(CroesusProfitLog.ALL);
        for (String key : CroesusProfitLog.allTime().keySet()) {
            if (!CroesusProfitLog.ALL.equals(key)) {
                floors.add(key);
            }
        }
        return floors;
    }

    /** The totals behind the three cards, honoring both switches. */
    private CroesusProfitLog.Totals selectedTotals() {
        Map<String, CroesusProfitLog.Totals> map =
                sessionOnly ? CroesusProfitLog.session() : CroesusProfitLog.allTime();
        CroesusProfitLog.Totals out = new CroesusProfitLog.Totals();
        for (Map.Entry<String, CroesusProfitLog.Totals> e : map.entrySet()) {
            if (CroesusProfitLog.ALL.equals(e.getKey())) {
                continue; // it is a roll-up of the rest; adding it would double every figure
            }
            if (!CroesusProfitLog.ALL.equals(floorFilter) && !floorFilter.equals(e.getKey())) {
                continue;
            }
            CroesusProfitLog.Totals t = e.getValue();
            out.chests += t.chests;
            out.cost += t.cost;
            out.value += t.value;
            out.profit += t.profit;
        }
        return out;
    }

    /** Net profit per claim, oldest first, for the graph. */
    private long[] netPerRun() {
        List<CroesusProfitLog.Claim> claims = sessionOnly ? CroesusProfitLog.sessionClaims() : CroesusProfitLog.claims();
        List<Long> out = new ArrayList<>();
        for (CroesusProfitLog.Claim c : claims) {
            if (CroesusProfitLog.ALL.equals(floorFilter) || floorFilter.equals(c.floor())) {
                out.add(c.profit());
            }
        }
        long[] arr = new long[out.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = out.get(i);
        }
        return arr;
    }

    private List<Row> buildRows() {
        List<Row> out = new ArrayList<>();
        switch (view) {
            case BY_FLOOR -> {
                totalsBlock(out, "Session", CroesusProfitLog.session());
                out.add(new Row("", 0, null, null, 0));
                totalsBlock(out, "All-time", CroesusProfitLog.allTime());
            }
            case LOOT_LOG -> {
                List<CroesusProfitLog.ItemTotals> items = CroesusProfitLog.itemIndex();
                for (CroesusProfitLog.ItemTotals item : items) {
                    out.add(new Row("x" + item.amount() + " " + item.name(), ProfitPanels.TEXT,
                            floorsText(item.byFloor()) + (item.notableRuns().isEmpty() ? ""
                                    : "  runs " + runsText(item.notableRuns())),
                            DungeonChestValuer.formatCoins(item.value()), ProfitPanels.ACCENT));
                }
            }
            default -> { }
        }
        return out;
    }

    private static void totalsBlock(List<Row> out, String heading, Map<String, CroesusProfitLog.Totals> totals) {
        out.add(new Row(heading + (totals.isEmpty() ? "  (nothing claimed yet)" : ""), ProfitPanels.ACCENT,
                null, null, 0));
        for (Map.Entry<String, CroesusProfitLog.Totals> e : totals.entrySet()) {
            CroesusProfitLog.Totals t = e.getValue();
            out.add(new Row("  " + e.getKey(), ProfitPanels.TEXT,
                    t.chests + " chests  cost " + DungeonChestValuer.formatCoins(t.cost)
                            + "  value " + DungeonChestValuer.formatCoins(t.value),
                    (t.profit >= 0 ? "+" : "") + DungeonChestValuer.formatCoins(t.profit),
                    t.profit >= 0 ? ProfitPanels.GOOD : ProfitPanels.BAD));
        }
    }

    private static String floorsText(Map<String, Integer> byFloor) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : byFloor.entrySet()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(e.getKey()).append(" x").append(e.getValue());
        }
        return sb.toString();
    }

    private static String runsText(List<Integer> runs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.size() && i < 6; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append('#').append(runs.get(i));
        }
        return sb.toString();
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        refreshCache();
        if (view != View.OVERVIEW) {
            return;
        }
        ProfitPanels.cards(g, cachedCards, left, bodyY(), inner);
        int gap = 6;
        int y = bodyY() + ProfitPanels.cardsHeight(cachedCards, inner) + gap;
        int leftW = (inner - gap) * 2 / 5;
        renderRareDrops(g, left, y, leftW, bottom - y);
        renderPerformance(g, left + leftW + gap, y, inner - gap - leftW, bottom - y, cachedTotals);
    }

    private void renderRareDrops(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        ScreenChrome.well(g, x, y, w, h);
        MenuStyle.text(g, "RARE DROPS", x + 8, y + 8, MenuStyle.DIM);
        List<CroesusProfitLog.ItemTotals> items = cachedItems;
        int rowY = y + 22;
        int shown = 0;
        for (CroesusProfitLog.ItemTotals item : items) {
            if (rowY > y + h - 14) {
                break;
            }
            if (!CroesusProfitLog.isNotable(item.id(), item.value())) {
                continue;
            }
            String name = MenuStyle.ellipsize(item.name(), w - 70);
            MenuStyle.text(g, ScreenChrome.readable(name), x + 8, rowY, MenuStyle.TXT);
            String count = "x" + item.amount();
            MenuStyle.text(g, count, x + 8, rowY + 10, MenuStyle.DIM);
            String val = ProfitPanels.coins(item.value());
            MenuStyle.text(g, val, x + w - 8 - this.font.width(val), rowY + 5, MenuStyle.OR);
            rowY += 22;
            shown++;
        }
        if (shown == 0) {
            MenuStyle.text(g, MenuStyle.ellipsize("No notable drops yet", w - 16), x + 8, y + 22, MenuStyle.DIM2);
        }
    }

    private void renderPerformance(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                   CroesusProfitLog.Totals t) {
        ScreenChrome.well(g, x, y, w, h);
        MenuStyle.text(g, (sessionOnly ? "SESSION" : "OVERALL") + " PERFORMANCE", x + 8, y + 8, MenuStyle.DIM);
        MenuStyle.text(g, ProfitPanels.signedCoins(t.profit), x + 8, y + 20,
                t.profit >= 0 ? ScreenChrome.good() : ScreenChrome.bad());
        String per = t.chests > 0 ? ProfitPanels.coins(t.profit / t.chests) + " avg" : "no chests yet";
        MenuStyle.text(g, t.chests + " chests  •  " + per, x + 8, y + 32, MenuStyle.DIM);

        int graphY = y + 46;
        int graphH = h - 46 - 18;
        ProfitPanels.themedBarGraph(g, this.font, x + 6, graphY, w - 12, graphH, cachedNet);

        CroesusProfitLog.Claim last = cachedLast;
        if (last != null) {
            String recent = "RECENT  " + last.floor() + " " + last.chest();
            MenuStyle.text(g, ScreenChrome.readable(MenuStyle.ellipsize(recent, w - 80)), x + 8, y + h - 12,
                    MenuStyle.DIM);
            String v = ProfitPanels.signedCoins(last.profit());
            MenuStyle.text(g, v, x + w - 8 - this.font.width(v), y + h - 12,
                    last.profit() >= 0 ? ScreenChrome.good() : ScreenChrome.bad());
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (ProfitScopeBar.expired(resetArmedAt)) {
            rebuildWidgets();
        }
    }

    @Override
    public String themeId() {
        return "croesus";
    }
}
