package com.killer560.hub.luck;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.gui.profit.ProfitPanels;
import com.killer560.hub.gui.profit.ProfitPanels.Card;
import com.killer560.hub.gui.profit.ProfitScope;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * {@code /luck}: How Lucky Are You. Headline cards, the drop list on the left, and on the right the selected drop's odds
 * with a calculator (or the latest drops when none is selected), plus switches for profile, group filter and sort.
 */
public class LuckScreen extends WindowScreen {

    enum Scope { PROFILE, ALL, OTHERS }

    enum Group {
        ALL("All Drops"), CHESTS("Dungeon Chests"), SLAYERS("Slayers"), MOBS("Mobs"), SEA("Sea Creatures"),
        KUUDRA("Kuudra"), NUCLEUS("Crystal Nucleus"), EXPERIMENTS("Experiments"), DYES("Dyes"), OTHER("Other");

        final String label;

        Group(String label) {
            this.label = label;
        }
    }

    enum Sort {
        RAREST("Rarest First"), EXPECTED("Most Expected"), LUCKY("Luckiest First"), UNLUCKY("Unluckiest First"),
        NAME("Name");

        final String label;

        Sort(String label) {
            this.label = label;
        }
    }

    private static final int LIST_GAP = 6;
    private static final long[] STEPS = {1, 10, 100, 1_000, 10_000};


    /** A line of the right side; {@code right} (null for none) ends at its right edge. */
    private record Line(String text, int color, String right, int rightColor) {
        Line(String text, int color) {
            this(text, color, null, 0);
        }
    }

    private Scope scope = Scope.PROFILE;
    private Group group = Group.ALL;
    private Sort sort = Sort.RAREST;
    private String selected;
    private int selectedOther = -1;
    private long calcAttempts = -1;
    private int calcMf = -1;
    private int stepIndex = 2;
    private String summaryKey;
    private LuckStore.Summary summary;
    private long attemptsShown;

    // What the window shows, worked out again each tick.
    private List<LuckStore.Row> shown = List.of();
    private List<LuckShare.Remote> others = List.of();
    private List<Card> cards = List.of();
    private int cardsH;
    private String pageHead = "";
    private List<Line> lines = List.of();
    private int pageW;

    private final RowList list = new RowList(LINE_H) {
        @Override
        protected int size() {
            return scope == Scope.OTHERS ? others.size() : shown.size();
        }

        @Override
        protected String empty() {
            return scope == Scope.OTHERS ? "Nobody in your relay room has shared yet."
                    : "Nothing yet: claim a dungeon chest or kill a slayer boss.";
        }

        @Override
        protected boolean selected(int i) {
            return scope == Scope.OTHERS ? i == selectedOther : shown.get(i).key().equals(selected);
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            if (scope == Scope.OTHERS) {
                LuckShare.Remote r = others.get(i);
                int pct = percent(r.luck());
                drawPair(g, r.from(), pct + "%  " + r.got() + " / " + LuckMath.expected(r.expected()), pct >= 50, x, y, w);
                return;
            }
            LuckStore.Row r = shown.get(i);
            String right = r.got() + " / " + LuckMath.expected(r.expected());
            String name = r.name() + "  " + activityShort(r.activity());
            if (r.expected() > 0) {
                drawPair(g, name, right, r.got() >= r.expected(), x, y, w);
            } else {
                drawPair(g, name, right, ProfitPanels.DIM, x, y, w);
            }
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            if (McInput.button(event) != 0) {
                return false;
            }
            if (scope == Scope.OTHERS) {
                selectedOther = i;
            } else {
                String key = shown.get(i).key();
                selected = key.equals(selected) ? null : key;
                calcAttempts = -1;
                calcMf = -1;
            }
            page.scrollTo(0);
            rebuildWidgets();
            return true;
        }
    };

    /** The latest drops, the selected drop's odds, or another player's drops. */
    private final Page page = new Page() {
        @Override
        protected int drawPage(GuiGraphicsExtractor g, int x, int y, int w) {
            for (int i = 0; i < lines.size(); i++) {
                if (!inView(y + i * 11, 11)) {
                    continue;
                }
                Line l = lines.get(i);
                int end = x + w;
                if (l.right() != null) {
                    end -= font.width(l.right());
                    ScreenChrome.text(g, l.right(), end, y + i * 11, l.rightColor());
                    end -= 8;
                }
                ScreenChrome.text(g, MenuStyle.ellipsize(l.text(), end - x), x, y + i * 11, l.color());
            }
            return lines.size() * 11;
        }
    };

    public LuckScreen(Screen parent) {
        super("How Lucky Are You", parent, 0, 0);
    }

    private void drawPair(GuiGraphicsExtractor g, String left, String right, boolean good, int x, int y, int w) {
        drawPair(g, left, right, good ? ScreenChrome.good() : ScreenChrome.bad(), x, y, w);
    }

    private void drawPair(GuiGraphicsExtractor g, String left, String right, int color, int x, int y, int w) {
        int rx = x + w - 6 - this.font.width(right);
        ScreenChrome.text(g, right, rx, y + 2, color);
        ScreenChrome.text(g, MenuStyle.ellipsize(left, rx - 8 - x - 6), x + 6, y + 2, MenuStyle.TXT);
    }

    private static int percent(double share) {
        return (int) Math.round(share * 100);
    }

    private String profileFilter() {
        return scope == Scope.PROFILE ? ProfitScope.currentSkyblockProfile() : null;
    }

    List<LuckStore.Row> rows() {
        LuckConfig cfg = LuckConfig.getInstance();
        List<LuckStore.Row> out = new ArrayList<>();
        for (LuckStore.Row r : LuckStore.rows(profileFilter(), false)) {
            if (matches(r)) {
                out.add(r);
            }
        }
        Comparator<LuckStore.Row> cmp = switch (sort) {
            case RAREST -> Comparator.comparingDouble(r -> r.drop() == null ? 1.0 : chanceShown(r.drop()));
            case EXPECTED -> Comparator.comparingDouble(LuckStore.Row::expected).reversed();
            case LUCKY -> Comparator.comparingDouble(LuckStore.Row::percentile).reversed();
            case UNLUCKY -> Comparator.comparingDouble(LuckStore.Row::percentile);
            case NAME -> Comparator.comparing(r -> r.name().toLowerCase(Locale.ROOT));
        };
        out.sort(cmp.thenComparing(LuckStore.Row::key));
        return out;
    }

    private boolean matches(LuckStore.Row r) {
        String cat = r.drop() == null ? "other" : r.drop().category();
        return switch (group) {
            case ALL -> true;
            case CHESTS -> r.activity().startsWith("chest:");
            case SLAYERS -> r.activity().startsWith("slayer:");
            case MOBS -> r.activity().startsWith("mob:") && !"Sea Creatures".equals(groupOf(r));
            case SEA -> "Sea Creatures".equals(groupOf(r));
            case KUUDRA -> r.activity().startsWith("kuudra:");
            case NUCLEUS -> r.activity().equals("nucleus");
            case EXPERIMENTS -> r.activity().startsWith("experiment:");
            case DYES -> "dye".equals(cat) || r.name().endsWith(" Dye");
            case OTHER -> !r.activity().startsWith("chest:") && !r.activity().startsWith("slayer:")
                    && !r.activity().startsWith("mob:") && !DropTable.claimOnly(r.activity());
        };
    }

    private static String groupOf(LuckStore.Row r) {
        return DropTable.get().activity(r.activity()).group();
    }

    static double chanceShown(DropTable.Drop d) {
        return d.chance();
    }

    @Override
    protected void fit() {
        maxW = Math.max(460, Math.min((int) (this.width * 0.85), 680));
        maxH = Math.max(262, Math.min((int) (this.height * 0.9), 380));
    }

    @Override
    protected void build() {
        LuckBonuses.refresh();
        int w = (inner - 2 * GAP) / 3;
        add(SettingsButtonWidget.cycling(Component.literal(scopeLabel()), (btn, dir) -> {
            scope = SettingsButtonWidget.step(scope, dir);
            selected = null;
            selectedOther = -1;
            otherRows();
        }), "Whose drops the list shows: this profile, all your profiles or other mod users. Left click forward, right click back.",
                left, top, w);
        add(SettingsButtonWidget.cycling(Component.literal(group.label), (btn, dir) -> {
            group = SettingsButtonWidget.step(group, dir);
            otherRows();
        }), "Which kind of drop the list shows, such as dungeon chests or slayers. Left click forward, right click back.",
                left + w + GAP, top, w);
        int sortX = left + 2 * (w + GAP);
        add(SettingsButtonWidget.cycling(Component.literal(sort.label), (btn, dir) -> {
            sort = SettingsButtonWidget.step(sort, dir);
            rebuildWidgets();
        }), "The order of the list, such as rarest or luckiest first. Left click forward, right click back.",
                sortX, top, right - sortX);

        footer(8);
        int listW = (inner - LIST_GAP) * 11 / 20;
        int pageX = left + listW + LIST_GAP;
        pageW = right - pageX;
        refresh();
        cardsH = ProfitPanels.cardsHeight(cards, inner);
        int y = top + CONTROL_H + PAD + cardsH + PAD;
        label(scope == Scope.OTHERS ? "PLAYER" : "DROP", left, y);
        list.place(left, y + LABEL_H, listW, bottom - y - LABEL_H);
        int[] row = list.rowBox(list.scrolled());
        if (scope != Scope.OTHERS && row != null) {
            String head = "GOT / EXPECTED"; // over its numbers
            label(head, row[0] + row[2] - 6 - this.font.width(head), y);
        }
        label(pageHead, pageX, y);
        y += LABEL_H;
        int below = scope == Scope.OTHERS ? 0 : addCalculator(pageX);
        page.place(pageX, y, pageW, bottom - y - below);
    }

    /** The list holds other rows now: from its top. */
    private void otherRows() {
        list.scrollTo(0);
        rebuildWidgets();
    }

    private String scopeLabel() {
        return switch (scope) {
            case PROFILE -> "This Profile (" + ProfitScope.currentSkyblockProfile() + ")";
            case ALL -> "All Profiles";
            case OTHERS -> "Other Mod Users";
        };
    }

    private LuckStore.Row selectedRow() {
        if (selected == null) {
            return null;
        }
        for (LuckStore.Row r : LuckStore.rows(profileFilter(), false)) {
            if (r.key().equals(selected)) {
                return r;
            }
        }
        return null;
    }

    /** The calculator's steppers under the selected drop's odds; the height they take. */
    private int addCalculator(int x) {
        LuckStore.Row r = selectedRow();
        if (r == null || r.drop() == null || !r.drop().tracked()) {
            return 0;
        }
        int half = (pageW - GAP) / 2;
        int second = x + half + GAP;
        int height = 2 * (CONTROL_H + GAP);
        int y = bottom - height + GAP;
        add(SettingsButtonWidget.builder(Component.literal(String.format(Locale.US, "Attempts: %,d", calcAttempts)), btn -> {
            calcAttempts = Math.min(100_000_000L, calcAttempts + STEPS[stepIndex]);
            rebuildWidgets();
        }).secondaryPress(btn -> {
            calcAttempts = Math.max(1, calcAttempts - STEPS[stepIndex]);
            rebuildWidgets();
        }), null, x, y, half);
        add(SettingsButtonWidget.cycling(Component.literal(String.format(Locale.US, "Step: %,d", STEPS[stepIndex])), (btn, dir) -> {
            stepIndex = SettingsButtonWidget.step(stepIndex, dir, STEPS.length);
            rebuildWidgets();
        }), null, second, y, right - second);
        y += CONTROL_H + GAP;
        if (LuckMath.magicFindApplies(r.drop())) {
            add(SettingsButtonWidget.builder(Component.literal("Magic Find: " + calcMf + "%"), btn -> {
                calcMf = Math.min(LuckConfig.MAX_MAGIC_FIND, calcMf + 10);
                rebuildWidgets();
            }).secondaryPress(btn -> {
                calcMf = Math.max(0, calcMf - 10);
                rebuildWidgets();
            }), null, x, y, half);
        }
        button("Use My Stats", null, second, y, right - second, () -> {
            calcAttempts = Math.max(1, r.attempts());
            calcMf = LuckDetector.magicFind();
            rebuildWidgets();
        });
        return height;
    }

    @Override
    public void tick() {
        refresh();
        super.tick();
        if (ProfitPanels.cardsHeight(cards, inner) != cardsH) {
            rebuildWidgets();
        }
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        ProfitPanels.cards(g, cards, left, top + CONTROL_H + PAD, inner);
    }

    /** A card whose stripe has the figure's color. */
    private static Card card(String label, String value, int color, String sub) {
        return new Card(label, value, color, sub, color);
    }

    private void refresh() {
        List<Line> out = new ArrayList<>();
        if (scope == Scope.OTHERS) {
            refreshOthers(out);
            say(null, 0);
        } else {
            refreshMine(out);
            int left = LuckStore.chestsLeftOut();
            say("Chest odds: each run's score (300+ is S+), " + LuckBonuses.describe(ProfitScope.currentSkyblockProfile()) + ". "
                    + (left > 0 ? left + " chests left out, run score unknown. " : "") + "Seen chests count from this version on.",
                    MenuStyle.DIM2);
        }
        lines = out;
    }

    private void refreshMine(List<Line> out) {
        shown = rows();
        String key = shown.size() + "|" + scope + "|" + group + "|" + LuckStore.rowsKey();
        if (!key.equals(summaryKey)) { // not every time: the spreads of hundreds of drops
            summaryKey = key;
            summary = LuckStore.summarize(shown);
            attemptsShown = LuckStore.attempts(profileFilter()).values().stream().mapToLong(Long::longValue).sum();
        }
        LuckStore.Summary s = summary;
        int luck = percent(s.luck());
        cards = List.of(
                card("Overall Luck", s.drops() == 0 ? "-" : luck + "%",
                        s.drops() == 0 ? ProfitPanels.DIM : luck >= 50 ? ProfitPanels.GOOD : ProfitPanels.BAD,
                        s.drops() == 0 ? "nothing tracked yet" : LuckMath.describe(s.luck())),
                card("Drops", s.got() + " / " + LuckMath.expected(s.expected()), ProfitPanels.TEXT,
                        "got / expected over " + s.drops() + " drops"),
                card("Above / Below Odds", s.above() + " / " + s.below(), ProfitPanels.ACCENT,
                        "drops ahead of / behind the odds"),
                card("Attempts", String.format(Locale.US, "%,d", attemptsShown), ProfitPanels.TEXT,
                        "chests, slayers, mobs, claims"));
        LuckStore.Row sel = selectedRow();
        if (sel == null) {
            recent(out);
        } else {
            detail(out, sel);
        }
    }

    static String activityShort(String activity) {
        if (activity.startsWith("chest:")) {
            String[] p = activity.split(":");
            return p.length == 3 ? p[1] + " " + p[2] : activity;
        }
        if (activity.startsWith("slayer:")) {
            return DropTable.get().activity(activity).label();
        }
        return "untracked".equals(activity) || "other".equals(activity) ? "" : activity;
    }

    private void recent(List<Line> out) {
        pageHead = "LATEST DROPS";
        List<LuckStore.LogEntry> recent = LuckStore.recent(20);
        if (recent.isEmpty()) {
            wrap(out, "Drop lines, slayer kills and dye pickups are counted from now on. Dungeon chests come from your Croesus "
                    + "claim log, so every chest you ever claimed counts.", MenuStyle.DIM2);
            out.add(new Line("", 0));
            wrap(out, "Click a drop for its odds and a calculator.", MenuStyle.DIM2);
        }
        for (LuckStore.LogEntry e : recent) {
            String name = e.drop().substring(e.drop().lastIndexOf('|') + 1);
            out.add(new Line((e.amount() > 1 ? e.amount() + "x " : "") + name, MenuStyle.TXT, ago(e.atMs()), MenuStyle.DIM));
        }
    }

    private void wrap(List<Line> out, String text, int color) {
        MenuStyle.wrap(text, pageW - PAGE_PAD, 8).forEach(line -> out.add(new Line(line, color)));
    }

    private static String ago(long atMs) {
        long s = Math.max(0, (System.currentTimeMillis() - atMs) / 1000);
        if (s < 120) {
            return s + "s ago";
        }
        if (s < 7200) {
            return s / 60 + "m ago";
        }
        return s < 172_800 ? s / 3600 + "h ago" : s / 86_400 + "d ago";
    }

    private void detail(List<Line> out, LuckStore.Row r) {
        pageHead = r.name();
        DropTable.Drop d = r.drop();
        out.add(new Line(DropTable.get().activity(r.activity()).label(), MenuStyle.DIM));
        out.add(new Line("", 0));
        if (d == null || !d.tracked()) {
            wrap(out, d != null && !d.chanceText().isEmpty() ? d.chanceText() : "Not in the drop table yet.", MenuStyle.DIM2);
            out.add(new Line("Got: " + r.got() + "  (attempts not counted yet)", MenuStyle.TXT));
            return;
        }
        if (calcAttempts < 0) {
            calcAttempts = Math.max(1, r.attempts());
        }
        if (calcMf < 0) {
            calcMf = LuckDetector.magicFind();
        }
        double chance = chanceShown(d);
        wrap(out, "Chance: " + LuckMath.oneIn(chance) + String.format(Locale.US, " (%.4f%%)", chance * 100)
                + (LuckMath.magicFindApplies(d) ? " + Magic Find" : ""), MenuStyle.TXT);
        wrap(out, String.format(Locale.US, "Attempts: %,d", r.attempts()), MenuStyle.TXT);
        wrap(out, "Expected: " + LuckMath.expected(r.expected()) + "   Got: " + r.got() + "   " + LuckMath.ratio(r.got(), r.expected()),
                MenuStyle.TXT);
        wrap(out, LuckMath.describe(r.percentile()) + String.format(Locale.US, " (%.0f%%)", r.percentile() * 100), MenuStyle.TXT);
        long half = LuckMath.attemptsFor(chance, 0.5);
        if (half > 0) {
            wrap(out, String.format(Locale.US, "50%% have one by %,d; 90%% by %,d", half, LuckMath.attemptsFor(chance, 0.9)),
                    MenuStyle.TXT);
        }
        out.add(new Line("", 0));
        out.add(new Line("CALCULATOR", MenuStyle.DIM));
        double c = LuckMath.withMagicFind(d, chance, calcMf);
        wrap(out, String.format(Locale.US, "%,d tries: %s expected, %.1f%% for at least one", calcAttempts,
                LuckMath.expected(c * calcAttempts), LuckMath.atLeastOne(c, calcAttempts) * 100), MenuStyle.TXT);
        wrap(out, "Left click adds a step, right click takes one away.", MenuStyle.DIM2);
    }

    private void refreshOthers(List<Line> out) {
        others = LuckShare.others();
        String why = LuckShare.blockReason();
        boolean seeing = com.killer560.hub.modules.Modules.installed("modusers")
                && com.killer560.hub.modusers.ModUserConfig.getInstance().isSeeOthers();
        cards = List.of(
                card("Mod Users Sharing", String.valueOf(others.size()), ProfitPanels.TEXT, "in your relay room"),
                card("Your Luck", why == null ? "Shared" : "Not Shared", why == null ? ProfitPanels.GOOD : ProfitPanels.DIM,
                        why == null ? "Share My Luck is on" : why),
                card("Seeing Others", seeing ? "On" : "Off", ProfitPanels.ACCENT, "See Other Mod Users (Mod User Tag)"));
        if (selectedOther < 0 || selectedOther >= others.size()) {
            pageHead = "";
            wrap(out, "Click a player to see their drops.", MenuStyle.DIM2);
            return;
        }
        LuckShare.Remote r = others.get(selectedOther);
        pageHead = r.from() + ": " + LuckMath.describe(r.luck());
        for (LuckShare.RemoteRow row : r.rows()) {
            out.add(new Line(row.name(), MenuStyle.TXT, row.got() + " / " + LuckMath.expected(row.expected()),
                    row.got() >= row.expected() ? ScreenChrome.good() : ScreenChrome.bad()));
        }
    }

    @Override
    public String themeId() {
        return "profit";
    }
}
