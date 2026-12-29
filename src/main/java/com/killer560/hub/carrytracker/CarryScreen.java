package com.killer560.hub.carrytracker;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.DropdownWidget;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingTooltips;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.gui.profit.ProfitPanels;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.runsummary.RunRecord;
import com.killer560.hub.social.PlayerHeadRenderer;
import com.killer560.hub.util.CoinText;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * The {@code /carry} menu: add a carry, the list of carries, and (clicking one) its edit fields, the coins that moved and
 * every counted run. Its rows are worked out only when the records change.
 */
public class CarryScreen extends WindowScreen {

    private static final int CARD_H = 34;
    private static final int HEAD = 22;
    /** Where a row's texts start: after the head, or without one when the skins library is not in the jar. */
    private static final int TEXT_X = Modules.installed("lib-social") ? 6 + HEAD + 8 : 8;
    private static final int PICK_W = 18;
    /** From a label's top to the text in the box under it. */
    private static final int TEXT_IN_BOX = LABEL_H + (CONTROL_H - 8) / 2;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d h:mm a", Locale.US);

    /** The carried player whose page is open, or null for the list. */
    private String selected;
    private String floor = "F7";
    private int minScore = CarryTracker.SCORES.get(0);
    private int seenRev;
    private List<Row> rows = List.of();
    /** The runs bar of every row, as wide as the fullest row leaves room for. */
    private int barW;
    /** The open page's carry, null on the list. */
    private CarryTracker.Carry carry;
    private ThemedEditBox nameBox, runsBox, everyBox, amountBox, paidBox, backBox;
    private SettingsButtonWidget markPaid, undoPaid, minusRun;
    /** The open page's text lines, and where its net coins go. */
    private List<String> lines = List.of();
    private int netX, netY;

    private final RowList list = new RowList(CARD_H) {
        @Override
        protected int size() {
            return rows.size();
        }

        @Override
        protected String empty() {
            return "Nobody is being carried. Fill in the boxes and press Add.";
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            drawCard(g, rows.get(i), x, y, w);
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            if (McInput.button(event) != 0) {
                return false;
            }
            open(rows.get(i).c().name());
            return true;
        }
    };

    private final Page page = new Page() {
        @Override
        protected int drawPage(GuiGraphicsExtractor g, int x, int y, int w) {
            for (Row r : rows) {
                if (r.c() == carry) {
                    drawCard(g, r, x - 6, y - 4, w + 12);
                }
            }
            return CARD_H + lines(g, lines, x, y + CARD_H, w, 10, MenuStyle.TXT);
        }
    };

    /**
     * One carry as its row is drawn. {@code score} is empty when the row has no room for it. {@code top} / {@code bottom} are the
     * coins at the right: what is due (never with Pay Every blank: they paid up front) over what was paid.
     */
    private record Row(CarryTracker.Carry c, String name, String floor, String score, String runs, String top, String bottom,
                       int rightW) {
    }

    public CarryScreen(Screen parent) {
        super("Carry Tracker", parent, 460, 320);
        CarryTracker.refresh(null);
    }

    @Override
    protected String headerNote() {
        return rows.size() + " carried";
    }

    @Override
    protected void back() {
        if (selected == null) {
            onClose();
        } else {
            open(null);
        }
    }

    @Override
    protected void build() {
        refreshRows();
        boolean edit = carry != null;
        // Six columns, the same ones on the list and on a carry's page.
        int step = (inner + GAP) / 6;
        int col = step - GAP;
        // On a narrow window Runs gives "Pay Every", the longest label, the room it needs.
        int extra = Math.max(0, this.font.width("Pay Every") + GAP - col);
        int two = step + col;
        int y = top;
        if (edit) {
            label("Player Name", left, y); // the box's place holds the name itself
        } else {
            nameBox = box("Player Name", null, 16, left, y, two - PICK_W - 2);
            nameBox.onEnter(this::commit);
            // Picking a party member fills the name box; the first row is only the list's heading.
            dropdown(partyOptions(), "", "Fills in the name of someone in your party.", left + two - PICK_W, y + LABEL_H, PICK_W,
                    v -> {
                        nameBox.setValue(v);
                        rebuildWidgets();
                    }).refreshOnOpen(CarryScreen::partyOptions);
        }
        int x = left + 2 * step;
        runsBox = box("Runs", null, 3, x, y, col - extra);
        x += step - extra;
        List<DropdownWidget.Option<String>> floors = new ArrayList<>();
        for (String f : CarryTracker.FLOORS) {
            floors.add(DropdownWidget.Option.of(f, CarryTracker.floorName(f)));
        }
        label("Floor", x, y);
        dropdown(floors, floor, null, x, y + LABEL_H, col, v -> floor = v);
        x += step;
        everyBox = ScreenTip.tip(box("Pay Every", null, 3, x, y, col + extra),
                "How many runs each payment covers. Leave it blank if they paid in full: nothing is ever due then.");
        x += step + extra;
        amountBox = ScreenTip.tip(box("Amount", null, 16, x, y, right - x),
                "The coins of each payment, like 500k or 5m. With Pay Every blank: what they paid up front (may stay blank).");
        for (ThemedEditBox box : List.of(runsBox, everyBox, amountBox)) {
            box.onEnter(this::commit);
        }

        y += LABEL_H + CONTROL_H + GAP;
        int second = left + 2 * step;
        int third = left + 4 * step;
        int last = right - third;
        add(SettingsButtonWidget.cycling(Component.literal(CarryTracker.scoreName(minScore)), (btn, dir) -> {
            minScore = CarryTracker.SCORES.get(SettingsButtonWidget.step(CarryTracker.SCORES.indexOf(minScore), dir, CarryTracker.SCORES.size()));
            btn.setMessage(Component.literal(CarryTracker.scoreName(minScore)));
        }), null, left, y, two);
        if (edit) {
            String who = selected;
            danger("Remove", null, second, y, two, () -> {
                CarryTracker.remove(who, null);
                open(null);
            });
            primary("Save", null, third, y, last, this::commit);
            y += CONTROL_H + GAP;
            button("+1 Run", null, left, y, col, () -> CarryTracker.adjust(who, 1, null));
            minusRun = button("-1 Run", null, left + step, y, col, () -> CarryTracker.adjust(who, -1, null));
            markPaid = button("Mark Paid", null, second, y, two, () -> CarryTracker.pay(who, 1, null));
            undoPaid = button("Undo Paid", null, third, y, last, () -> CarryTracker.pay(who, -1, null));
            y += CONTROL_H + GAP;
            paidBox = coinBox("Paid", false, left, y, two,
                    "Coins they have paid you. Finished trades with them count by themselves; type here to correct it.");
            backBox = coinBox("Paid Back", true, second, y, two,
                    "Coins you have paid them back. Finished trades with them count by themselves; type here to correct it.");
            label("Net", third, y);
            netX = third;
            netY = y + TEXT_IN_BOX;
            y += LABEL_H;
            syncPage();
        } else {
            button("Add Party", null, second, y, two, this::addParty);
            primary("Add", null, third, y, last, this::commit);
            y += CONTROL_H + GAP;
            CarryTrackerConfig cfg = CarryTrackerConfig.getInstance();
            boolean on = cfg.getEnabledRaw();
            toggle("Tracking", on, cfg::setEnabled, left, y, two);
            toggle("Show on HUD", cfg.isHud(), cfg::setHud, second, y, two).active = on;
            toggle("Finished Alert", cfg.isFinishedAlert(), cfg::setFinishedAlert, third, y, last).active = on;
        }
        y += CONTROL_H + PAD;
        footer(8);
        (edit ? page : list).place(left, y, inner, bottom - y);
    }

    /** The party picker's rows: a heading, then everyone in the party but you. */
    private static List<DropdownWidget.Option<String>> partyOptions() {
        List<String> party = PartyTracker.teammates();
        List<DropdownWidget.Option<String>> out = new ArrayList<>();
        out.add(new DropdownWidget.Option<>("", party.isEmpty() ? "No party" : "Party members", ""));
        for (String mate : party) {
            out.add(new DropdownWidget.Option<>(mate, mate, ""));
        }
        return out;
    }

    /** A total of the open page to correct by hand; what is typed saves when the box is left. */
    private ThemedEditBox coinBox(String label, boolean back, int x, int y, int w, String tip) {
        String who = selected;
        ThemedEditBox box = ScreenTip.tip(box(label, null, 16, x, y, w), tip);
        box.appliesOnFinish(() -> {
            Long coins = CoinText.parse(box.getValue(), CarryTracker.MAX_AMOUNT);
            if (coins == null) {
                complain(label + " must be a number like 500k or 5m.");
                box.rejected();
            } else {
                complain(null);
                CarryTracker.setCoins(who, back, coins, null);
            }
        });
        return box;
    }

    /** Brings the open page's buttons and coin boxes in line with the numbers, never a box being typed in. */
    private void syncPage() {
        markPaid.active = carry.owed() > 0;
        undoPaid.active = carry.every() > 0 && carry.paid() > 0;
        minusRun.active = carry.done() > 0;
        for (ThemedEditBox box : List.of(paidBox, backBox)) {
            if (!box.isFocused() && !box.isPending()) {
                box.setValue(String.valueOf(box == backBox ? carry.back() : carry.paid()));
            }
        }
    }

    /** One of the tracker's own switches, as on its card. */
    private SettingsButtonWidget toggle(String label, boolean on, Consumer<Boolean> set, int x, int y, int w) {
        return onOff(label, on, SettingTooltips.describeScoped("Carry Tracker", null, label), x, y, w, () -> {
            set.accept(!on);
            CarryTrackerConfig.getInstance().save();
            rebuildWidgets();
        });
    }

    /** Opens a player's page (null: back to the list) with the fields as that carry has them. */
    private void open(String who) {
        selected = who;
        page.scrollTo(0);
        complain(null);
        refreshRows();
        floor = carry == null ? "F7" : carry.floor();
        minScore = carry == null ? CarryTracker.SCORES.get(0) : carry.minScore();
        rebuildWidgets();
        nameBox.setValue("");
        runsBox.setValue(carry == null ? "" : String.valueOf(carry.runs()));
        everyBox.setValue(carry == null || carry.every() == 0 ? "" : String.valueOf(carry.every()));
        amountBox.setValue(carry == null || carry.amount() == 0 ? "" : String.valueOf(carry.amount()));
    }

    /** Adds or saves what the fields say. */
    private void commit() {
        Long coins = CoinText.parse(amountBox.getValue(), CarryTracker.MAX_AMOUNT);
        int runs = number(runsBox.getValue());
        String name = nameBox.getValue();
        String bad = coins == null ? "Amount must be a number like 500k or 5m."
                : selected == null ? CarryTracker.add(name, runs, floor, minScore, payEvery(), coins, null)
                : CarryTracker.edit(selected, runs, floor, minScore, payEvery(), coins, null);
        complain(bad);
        if (bad != null) {
            return;
        }
        say(selected == null ? "Added " + name.trim() + "." : "Saved.", MenuStyle.TXT);
        if (selected == null) {
            nameBox.setValue("");
            rebuildWidgets();
        }
    }

    private void addParty() {
        Long coins = CoinText.parse(amountBox.getValue(), CarryTracker.MAX_AMOUNT);
        String bad = "Nobody else is in your party.";
        int added = 0;
        for (String mate : PartyTracker.teammates()) {
            String why = coins == null ? "Amount must be a number like 500k or 5m."
                    : CarryTracker.add(mate, number(runsBox.getValue()), floor, minScore, payEvery(), coins, null);
            if (why == null) {
                added++;
            } else {
                bad = why;
            }
        }
        if (added > 0) {
            say("Added " + added + " from your party.", MenuStyle.TXT);
        } else {
            complain(bad);
        }
    }

    private int payEvery() {
        String every = everyBox.getValue();
        return every.isBlank() ? 0 : number(every);
    }

    private static int number(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void refreshRows() {
        seenRev = CarryTracker.rev();
        List<CarryTracker.Carry> carries = CarryTracker.carries();
        carry = carries.stream().filter(c -> c.name().equalsIgnoreCase(selected)).findFirst().orElse(null);
        rows = carries.stream().map(this::row).toList();
        barW = 170;
        for (Row r : rows) {
            barW = Math.max(20, Math.min(barW, rowW() - TEXT_X - this.font.width(r.runs()) - r.rightW() - 20));
        }
        lines = carry == null ? List.of() : pageLines(carry);
    }

    /** A row's width in the list beside its scrollbar. */
    private int rowW() {
        return inner - 12;
    }

    private Row row(CarryTracker.Carry c) {
        String paid = c.paid() == 0 && c.back() == 0 ? "" : "Paid " + ProfitPanels.coins(c.paid())
                + (c.back() > 0 ? ", back " + ProfitPanels.coins(c.back()) : "");
        String top = c.owed() > 0 ? "Due " + ProfitPanels.coins(c.owed()) : c.every() > 0 ? "Nothing due"
                : c.back() > 0 ? "Net " + ProfitPanels.coins(c.net()) : paid;
        String bottom = top.equals(paid) ? "" : paid;
        int rightW = Math.max(this.font.width(top), this.font.width(bottom));
        String floorName = CarryTracker.floorName(c.floor());
        String score = CarryTracker.scoreName(c.minScore());
        int room = rowW() - TEXT_X - rightW - 20 - pillW(floorName);
        if (this.font.width(c.name()) + pillW(score) > room) {
            score = "";
        }
        return new Row(c, MenuStyle.ellipsize(c.name(), score.isEmpty() ? room : room - pillW(score)), floorName, score,
                c.progress() + " runs", top, bottom, rightW);
    }

    /** A small label's width with the gap before it. */
    private int pillW(String text) {
        return this.font.width(text) + 14;
    }

    private static List<String> pageLines(CarryTracker.Carry c) {
        List<CarryTracker.Entry> history = CarryTracker.history(c);
        List<String> out = new ArrayList<>();
        out.add(c.every() == 0 ? "§aPaid in full up front."
                : "§7" + ProfitPanels.coins(c.amount()) + (c.every() == 1 ? " every run. " : " every " + c.every() + " runs. ")
                + (c.owed() > 0 ? "§cDue now: " + ProfitPanels.coins(c.owed()) : "§aNothing due."));
        List<CarryTracker.Coins> coins = CarryTracker.coins(c.name());
        if (coins.stream().anyMatch(m -> m.carry() != c.addedAtMs() && m.carry() != CarryTracker.NO_CARRY)) {
            // This carry's own totals, with an up-front amount no trade brought, and every earlier carry's coins.
            long paid = c.paid(), back = c.back();
            for (CarryTracker.Coins m : coins) {
                boolean earlier = m.carry() != c.addedAtMs() && m.carry() != CarryTracker.NO_CARRY;
                paid += earlier ? m.got() : 0;
                back += earlier ? m.gave() : 0;
            }
            out.add("§7All carries: paid " + ProfitPanels.coins(paid) + ", paid back " + ProfitPanels.coins(back) + ", net "
                    + ProfitPanels.coins(paid - back));
        }
        for (CarryTracker.Coins m : coins) {
            if (m.carry() == c.addedAtMs()) {
                String what = (m.got() == 0 ? "" : m.byHand() ? "  §7Paid set by you: " + ProfitPanels.signedCoins(m.got())
                        : "  §aThey paid you " + ProfitPanels.coins(m.got()))
                        + (m.gave() == 0 ? "" : m.byHand() ? "  §7Paid Back set by you: " + ProfitPanels.signedCoins(m.gave())
                        : "  §cYou paid back " + ProfitPanels.coins(m.gave()));
                out.add("§f" + (m.atMs() == 0 ? "" : when(m.atMs())) + what);
            }
        }
        out.add("");
        if (history.isEmpty()) {
            out.add("§7No runs yet.");
            return out;
        }
        List<CarryTracker.Entry> played = history.stream().filter(e -> e.counted() && e.manual() == 0).toList();
        if (!played.isEmpty()) {
            out.add("§7Average time " + RunRecord.formatTime(Math.round(played.stream().mapToLong(CarryTracker.Entry::totalMs).average().orElse(0)))
                    + ", average score " + Math.round(played.stream().mapToInt(CarryTracker.Entry::score).filter(s -> s >= 0).average().orElse(0))
                    + ", their deaths " + played.stream().mapToInt(e -> Math.max(0, e.playerDeaths())).sum());
        }
        for (CarryTracker.Entry e : history) {
            String when = when(e.endedAtMs());
            out.add("");
            if (e.manual() != 0) {
                out.add("§f" + when + (e.manual() > 0 ? "  §aOne run added by you" : "  §cOne run removed by you"));
                continue;
            }
            out.add("§f" + when + "  " + CarryTracker.floorName(e.floor()) + "  " + RunRecord.formatTime(e.totalMs())
                    + "  score " + known(e.score()) + (e.rank().isEmpty() ? "" : " " + e.rank()));
            if (!e.why().isEmpty()) {
                out.add("§cNot counted: " + e.why());
            }
            out.add("§7Deaths: team " + known(e.teamDeaths()) + ", theirs " + known(e.playerDeaths())
                    + (e.playerClass().isEmpty() ? "" : " (" + e.playerClass() + ")"));
            out.add("§7Secrets: team " + known(e.secrets()) + ", theirs " + known(e.playerSecrets()) + "  Crypts "
                    + known(e.crypts()) + "  Puzzles failed " + known(e.puzzlesFailed()));
        }
        return out;
    }

    private static String when(long atMs) {
        return DATE.format(Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()));
    }

    /** The open page as drawn: its carry's row, then its lines. */
    List<String> pageForTest() {
        List<String> out = new ArrayList<>(lines);
        rows.stream().filter(r -> r.c() == carry).forEach(r -> out.add(0, text(r)));
        return out;
    }

    /** The list's rows, each one's texts joined by a space. */
    List<String> rowsForTest() { return rows.stream().map(CarryScreen::text).toList(); }

    private static String text(Row r) {
        return String.join(" ", r.name(), r.floor(), r.score(), r.runs(), r.top(), r.bottom());
    }

    String statusForTest() { return status == null ? "" : status; }

    /** Where the list's row {@code i} is on screen (x, y), for a real click. */
    int[] rowPointForTest(int i) {
        int[] box = list.rowBox(i);
        return new int[]{box[0] + 22, box[1] + CARD_H / 2};
    }

    private static String known(int v) { return v < 0 ? "-" : String.valueOf(v); }

    @Override
    public void tick() {
        super.tick();
        if (seenRev == CarryTracker.rev()) {
            return;
        }
        refreshRows();
        if (selected != null) {
            if (carry == null) {
                open(null);
            } else {
                syncPage();
            }
        }
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (carry != null) {
            ScreenChrome.text(g, carry.name(), left, top + TEXT_IN_BOX, MenuStyle.TXT);
            ScreenChrome.text(g, ProfitPanels.coins(carry.net()), netX, netY, carry.net() < 0 ? ScreenChrome.bad() : ScreenChrome.good());
        }
    }

    /** Head, name, floor and score over the runs bar; the coins at the right. */
    private void drawCard(GuiGraphicsExtractor g, Row r, int x, int y, int w) {
        CarryTracker.Carry c = r.c();
        int tx = x + TEXT_X;
        int floorX = tx + this.font.width(r.name()) + 5;
        int scoreX = floorX + pillW(r.floor()) - 1;
        GuiRects shapes = GuiRects.begin(g);
        if (Modules.installed("lib-social")) {
            shapes.fill(x + 5, y + 5, x + 7 + HEAD, y + 7 + HEAD, MenuStyle.alpha(MenuStyle.BLACK, 0xC0));
        }
        MenuStyle.pill(shapes, floorX, y + 5, pillW(r.floor()) - 5, 12, true, false);
        if (!r.score().isEmpty()) {
            MenuStyle.pill(shapes, scoreX, y + 5, pillW(r.score()) - 5, 12, false, false);
        }
        shapes.submit();
        if (Modules.installed("lib-social")) {
            PlayerHeadRenderer.draw(g, null, c.name(), x + 6, y + 6, HEAD);
        }
        ScreenChrome.text(g, r.name(), tx, y + 7, c.complete() ? ScreenChrome.good() : MenuStyle.TXT);
        g.text(this.font, r.floor(), floorX + 5, y + 7, MenuStyle.luminance(MenuStyle.OR) > 0.55f ? 0xFF160C02 : 0xFFFFFFFF, false);
        ScreenChrome.text(g, r.score(), scoreX + 5, y + 7, MenuStyle.DIM);
        ScreenChrome.progress(g, tx, y + 21, barW, 6, Math.min(1.0, (double) c.done() / c.runs()),
                c.complete() ? ScreenChrome.good() : MenuStyle.OR);
        ScreenChrome.text(g, r.runs(), tx + barW + 5, y + 20, c.complete() ? ScreenChrome.good() : MenuStyle.DIM);
        int right = x + w - 8;
        ScreenChrome.text(g, r.top(), right - this.font.width(r.top()), r.bottom().isEmpty() ? y + 13 : y + 7,
                c.owed() > 0 ? ScreenChrome.bad() : c.every() > 0 ? MenuStyle.DIM : ScreenChrome.good());
        ScreenChrome.text(g, r.bottom(), right - this.font.width(r.bottom()), y + 20, MenuStyle.DIM);
    }
}
