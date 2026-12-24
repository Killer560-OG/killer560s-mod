package com.killer560.hub.carrytracker;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.DropdownWidget;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingTooltips;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The {@code /carry} menu: add a carry, the list of carries, and (clicking one) its edit fields, the coins that moved and
 * every counted run. Its rows are worked out only when the records change.
 */
public class CarryScreen extends Screen implements MenuThemedScreen {

    private static final int ROW_H = 34;
    private static final int HEAD = 22;
    /** Where a row's texts start: after the head, or without one when the skins library is not in the jar. */
    private static final int TEXT_X = Modules.installed("lib-social") ? 6 + HEAD + 8 : 8;
    private static final int GAP = 4;
    private static final int PICK_W = 18;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d h:mm a", Locale.US);

    private final Screen parent;
    /** The carried player whose page is open, or null for the list. */
    private String selected;
    private String name = "";
    private String runs = "";
    private String floor = "F7";
    private int minScore = CarryTracker.SCORES.get(0);
    private String every = "";
    private String amount = "";
    private String status = "";

    private int panelX, panelY, panelW, panelH;
    private int listY, listH;
    private int scroll;
    private int seenRev;
    private List<Row> rows = List.of();
    /** The runs bar of every row, as wide as the fullest row leaves room for. */
    private int barW;
    /** The open page's carry, null on the list. */
    private CarryTracker.Carry carry;
    private ThemedEditBox paidBox, backBox;
    private SettingsButtonWidget markPaid, undoPaid, minusRun;
    /** The open page's text lines. */
    private List<String> lines = List.of();

    /**
     * One carry as its row is drawn. {@code score} is empty when the row has no room for it. {@code top} / {@code bottom} are the
     * coins at the right: what is due (never with Pay Every blank: they paid up front) over what was paid.
     */
    private record Row(CarryTracker.Carry c, String name, String floor, String score, String runs, String top, String bottom,
                       int rightW) {
    }

    public CarryScreen(Screen parent) {
        super(Component.literal("Carry Tracker"));
        this.parent = parent;
        CarryTracker.refresh(null);
    }

    @Override
    protected void init() {
        DropdownWidget.closeAll();
        panelW = Math.min(this.width - 12, 460);
        panelH = Math.min(this.height - 12, 320);
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        refreshRows();
        int x = panelX + 8;
        int y = panelY + 40;
        int nameW = share(30);
        boolean edit = selected != null && carry != null;
        SettingsButtonWidget commit = SettingsButtonWidget.builder(Component.literal(edit ? "Save" : "Add"), btn -> commit())
                .bounds(x, y + 22, nameW, 18).build();
        // On a carry's page the name box's place goes to Back.
        if (edit) {
            button(x, y, nameW, "< Back", () -> open(null));
        } else {
            box(x, y, nameW - PICK_W - 2, "Player Name", name, v -> name = v, 16, commit);
            // Picking a party member fills the name box; the first row is only the list's heading.
            addRenderableWidget(DropdownWidget.of(x + nameW - PICK_W, y, PICK_W, 18, partyOptions(), "", v -> {
                name = v;
                rebuildWidgets();
            }).refreshOnOpen(CarryScreen::partyOptions).within(this.width, this.height));
        }
        int bx = x + nameW + GAP;
        box(bx, y, share(12), "Runs", runs, v -> runs = v, 3, commit);
        bx = floorX();
        List<DropdownWidget.Option<String>> floors = new ArrayList<>();
        for (String f : CarryTracker.FLOORS) {
            floors.add(DropdownWidget.Option.of(f, CarryTracker.floorName(f)));
        }
        addRenderableWidget(DropdownWidget.of(bx, y, share(20), 18, floors, floor, v -> floor = v).within(this.width, this.height));
        bx += share(20) + GAP;
        ScreenTip.tip(box(bx, y, share(16), "Pay Every", every, v -> every = v, 3, commit),
                "How many runs each payment covers. Leave it blank if they paid in full: nothing is ever due then.");
        bx += share(16) + GAP;
        ScreenTip.tip(box(bx, y, panelX + panelW - 8 - bx, "Amount", amount, v -> amount = v, 16, commit),
                "The coins of each payment, like 500k or 5m. With Pay Every blank: what they paid up front (may stay blank).");
        addRenderableWidget(commit);

        int bw = (panelW - 16 - nameW - 3 * GAP) / 3;
        bx = x + nameW + GAP;
        addRenderableWidget(SettingsButtonWidget.cycling(Component.literal(CarryTracker.scoreName(minScore)), (btn, dir) -> {
            minScore = CarryTracker.SCORES.get(SettingsButtonWidget.step(CarryTracker.SCORES.indexOf(minScore), dir, CarryTracker.SCORES.size()));
            btn.setMessage(Component.literal(CarryTracker.scoreName(minScore)));
        }).bounds(bx, y + 22, bw, 18).build());
        int second = bx + bw + GAP;
        int third = second + bw + GAP;
        if (edit) {
            String who = selected;
            markPaid = button(second, y + 22, bw, "Mark Paid", () -> CarryTracker.pay(who, 1, null));
            undoPaid = button(third, y + 22, bw, "Undo Paid", () -> CarryTracker.pay(who, -1, null));
            button(bx, y + 44, bw, "+1 Run", () -> CarryTracker.adjust(who, 1, null));
            minusRun = button(second, y + 44, bw, "-1 Run", () -> CarryTracker.adjust(who, -1, null));
            button(third, y + 44, bw, "Remove", () -> {
                CarryTracker.remove(who, null);
                open(null);
            });
            paidBox = coinBox(x, y + 76, "Paid", false,
                    "Coins they have paid you. Finished trades with them count by themselves; type here to correct it.");
            backBox = coinBox(x + share(20) + GAP, y + 76, "Paid Back", true,
                    "Coins you have paid them back. Finished trades with them count by themselves; type here to correct it.");
            syncPage();
        } else {
            button(second, y + 22, bw, "Add Party", this::addParty);
            CarryTrackerConfig cfg = CarryTrackerConfig.getInstance();
            toggle(third, y + 22, bw, "Tracking", cfg::getEnabledRaw, cfg::setEnabled);
            int half = (panelW - 16 - GAP) / 2;
            toggle(x, y + 44, half, "Show on HUD", cfg::isHud, cfg::setHud).active = cfg.getEnabledRaw();
            toggle(x + half + GAP, y + 44, half, "Finished Alert", cfg::isFinishedAlert, cfg::setFinishedAlert).active = cfg.getEnabledRaw();
        }
        listY = y + (edit ? 110 : 80);
        listH = Math.max(ROW_H, panelY + panelH - 8 - listY);
        scroll = Math.max(0, Math.min(maxScroll(), scroll));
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

    /** {@code percent} of the field row's width. */
    private int share(int percent) {
        return (panelW - 16) * percent / 100;
    }

    private int floorX() {
        return panelX + 8 + share(30) + share(12) + 2 * GAP;
    }

    private ThemedEditBox box(int x, int y, int w, String label, String value, Consumer<String> into, int max,
                     SettingsButtonWidget commit) {
        ThemedEditBox box = new ThemedEditBox(this.font, x, y, w, 18, Component.literal(label));
        box.setMaxLength(max);
        box.setValue(value);
        box.setResponder(into);
        box.pressOnEnter(commit);
        return addRenderableWidget(box);
    }

    /** A total of the open page to correct by hand; what is typed saves when the box is left. */
    private ThemedEditBox coinBox(int x, int y, String label, boolean back, String tip) {
        String who = selected;
        ThemedEditBox box = new ThemedEditBox(this.font, x, y, share(20), 18, Component.literal(label));
        box.setMaxLength(16);
        box.appliesOnFinish(() -> {
            Long coins = CoinText.parse(box.getValue(), CarryTracker.MAX_AMOUNT);
            status = coins == null ? label + " must be a number like 500k or 5m." : "";
            if (coins == null) {
                box.rejected();
            } else {
                CarryTracker.setCoins(who, back, coins, null);
            }
        });
        return addRenderableWidget(ScreenTip.tip(box, tip));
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

    private SettingsButtonWidget button(int x, int y, int w, String label, Runnable action) {
        return addRenderableWidget(SettingsButtonWidget.builder(Component.literal(label), btn -> {
            CommitEditBox.finishPending(); // a coin box typed in counts before the button does
            action.run();
        }).bounds(x, y, w, 18).build());
    }

    /** One of the tracker's own switches, as on its card. */
    private SettingsButtonWidget toggle(int x, int y, int w, String label, BooleanSupplier get, Consumer<Boolean> set) {
        SettingsButtonWidget out = button(x, y, w, label + ": " + (get.getAsBoolean() ? "§aON" : "§cOFF"), () -> {
            set.accept(!get.getAsBoolean());
            CarryTrackerConfig.getInstance().save();
            rebuildWidgets();
        });
        String tip = SettingTooltips.describeScoped("Carry Tracker", null, label);
        return tip == null ? out : ScreenTip.tip(out, tip);
    }

    private void open(String who) {
        selected = who;
        scroll = 0;
        status = "";
        refreshRows();
        name = "";
        floor = carry == null ? "F7" : carry.floor();
        minScore = carry == null ? CarryTracker.SCORES.get(0) : carry.minScore();
        runs = carry == null ? "" : String.valueOf(carry.runs());
        every = carry == null || carry.every() == 0 ? "" : String.valueOf(carry.every());
        amount = carry == null || carry.amount() == 0 ? "" : String.valueOf(carry.amount());
        rebuildWidgets();
    }

    /** Adds or saves what the fields say. */
    private void commit() {
        Long coins = CoinText.parse(amount, CarryTracker.MAX_AMOUNT);
        String bad = coins == null ? "Amount must be a number like 500k or 5m."
                : selected == null ? CarryTracker.add(name, number(runs), floor, minScore, payEvery(), coins, null)
                : CarryTracker.edit(selected, number(runs), floor, minScore, payEvery(), coins, null);
        status = bad != null ? bad : selected == null ? "Added " + name.trim() + "." : "Saved.";
        if (bad == null && selected == null) {
            name = "";
            rebuildWidgets();
        }
    }

    private void addParty() {
        Long coins = CoinText.parse(amount, CarryTracker.MAX_AMOUNT);
        String bad = "Nobody else is in your party.";
        int added = 0;
        for (String mate : PartyTracker.teammates()) {
            String why = coins == null ? "Amount must be a number like 500k or 5m."
                    : CarryTracker.add(mate, number(runs), floor, minScore, payEvery(), coins, null);
            if (why == null) {
                added++;
            } else {
                bad = why;
            }
        }
        status = added > 0 ? "Added " + added + " from your party." : bad;
    }

    private int payEvery() {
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

    private int rowW() {
        return panelW - 22;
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
                : "§7" + ProfitPanels.coins(c.amount()) + " every " + c.every() + " runs. "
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

    String statusForTest() { return status; }

    /** Where the list's row {@code i} is on screen (x, y), for a real click. */
    int[] rowPointForTest(int i) { return new int[]{panelX + 30, listY + i * ROW_H - scroll + ROW_H / 2}; }

    private static String known(int v) { return v < 0 ? "-" : String.valueOf(v); }

    private int maxScroll() {
        return Math.max(0, (selected == null ? rows.size() * ROW_H : ROW_H + lines.size() * 10 + 6) - listH);
    }

    private CarryTracker.Carry rowAt(double mx, double my) {
        if (selected != null || mx < panelX + 8 || mx >= panelX + panelW - 8 || my < listY || my >= listY + listH) {
            return null;
        }
        int i = (int) ((my - listY + scroll) / ROW_H);
        return i >= 0 && i < rows.size() ? rows.get(i).c() : null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (DropdownWidget.clickOpen(event)) {
            return true;
        }
        CarryTracker.Carry hit = McInput.button(event) == 0 ? rowAt(event.x(), event.y()) : null;
        if (hit != null) {
            open(hit.name());
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (DropdownWidget.scrollOpen(mouseX, mouseY, scrollY)) {
            return true;
        }
        if (mouseY >= listY && mouseY <= listY + listH) {
            scroll = Math.max(0, Math.min(maxScroll(), scroll - (int) Math.round(scrollY * ROW_H)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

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
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(g, this.width, this.height);
        ScreenChrome.frame(g, panelX, panelY, panelW, panelH);
        ScreenChrome.header(g, panelX, panelY, panelW, "Carry Tracker");
        ScreenChrome.headerRight(g, panelX, panelY, panelW, rows.size() + " carried", MenuStyle.DIM);
        // Each box's label sits above it.
        for (var child : children()) {
            if (child instanceof ThemedEditBox box) {
                ScreenChrome.text(g, box.getMessage().getString(), box.getX(), box.outer()[1] - 10, MenuStyle.DIM);
            }
        }
        ScreenChrome.text(g, "Floor", floorX(), panelY + 30, MenuStyle.DIM);
        if (selected != null && carry != null) {
            int nx = panelX + 8 + 2 * (share(20) + GAP) + 4;
            ScreenChrome.text(g, "Net", nx, panelY + 106, MenuStyle.DIM);
            ScreenChrome.text(g, ProfitPanels.coins(carry.net()), nx, panelY + 121, carry.net() < 0 ? ScreenChrome.bad() : ScreenChrome.good());
        }
        if (!status.isEmpty()) {
            ScreenChrome.text(g, this.font.plainSubstrByWidth(status, panelW - 16), panelX + 8, listY - 13, MenuStyle.TXT);
        }
        int x = panelX + 8;
        int w = panelW - 16;
        ScreenChrome.well(g, x - 1, listY - 1, w + 2, listH + 2);
        g.enableScissor(x, listY, x + w, listY + listH);
        try {
            if (selected != null) {
                drawPage(g, x, w - 6);
            } else {
                drawList(g, x, w - 6, mouseX, mouseY);
            }
        } finally {
            g.disableScissor();
        }
        if (maxScroll() > 0) {
            ScreenChrome.scrollbar(g, x + w - 5, listY, listH, scroll, maxScroll(), listH);
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        DropdownWidget.extractOpen(g, mouseX, mouseY);
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        return DropdownWidget.keyOpen(event) || super.keyPressed(event);
    }

    private void drawPage(GuiGraphicsExtractor g, int x, int w) {
        for (Row r : rows) {
            if (r.c() == carry) {
                drawRow(g, r, x, listY - scroll, w, false, false);
            }
        }
        int y = listY + ROW_H + 4 - scroll;
        for (String line : lines) {
            if (y > listY + listH) {
                break;
            }
            if (!line.isEmpty() && y > listY - 10) {
                ScreenChrome.text(g, this.font.plainSubstrByWidth(line, w - 6), x + 5, y, MenuStyle.TXT);
            }
            y += 10;
        }
    }

    private void drawList(GuiGraphicsExtractor g, int x, int w, int mouseX, int mouseY) {
        if (rows.isEmpty()) {
            ScreenChrome.text(g, "Nobody is being carried. Fill in the boxes and press Add.", x + 6, listY + 8, MenuStyle.DIM);
            return;
        }
        CarryTracker.Carry hovered = rowAt(mouseX, mouseY);
        for (int i = scroll / ROW_H; i < rows.size(); i++) {
            int y = listY + i * ROW_H - scroll;
            if (y > listY + listH) {
                break;
            }
            drawRow(g, rows.get(i), x, y, w, rows.get(i).c() == hovered, i % 2 == 1);
        }
    }

    /** Head, name, floor and score over the runs bar; the coins at the right. */
    private void drawRow(GuiGraphicsExtractor g, Row r, int x, int y, int w, boolean hover, boolean stripe) {
        CarryTracker.Carry c = r.c();
        ScreenChrome.row(g, x, y, w, ROW_H, hover, false, stripe);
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

    @Override
    public void onClose() { McCompat.setScreen(this.minecraft, parent); }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public int[] themedPanelBounds() { return new int[]{panelX, panelY, panelW, panelH}; }
}
