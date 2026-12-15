package com.killer560.hub.carrytracker;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.DropdownWidget;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.profit.ProfitPanels;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.runsummary.RunRecord;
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
 * The {@code /carry} menu: add a carry, the list of carries, and (clicking one) its edit fields, payments and every
 * counted run. Its rows are rebuilt only when the records change.
 */
public class CarryScreen extends Screen implements MenuThemedScreen {

    private static final int ROW_H = 22;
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
    private List<CarryTracker.Carry> carries = List.of();
    private CarryTracker.Carry carry;
    /** The open page's text lines. */
    private List<String> lines = List.of();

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
        box(bx, y, share(16), "Pay Every", every, v -> every = v, 3, commit);
        bx += share(16) + GAP;
        box(bx, y, panelX + panelW - 8 - bx, "Amount", amount, v -> amount = v, 16, commit);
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
            button(second, y + 22, bw, "Mark Paid", () -> CarryTracker.pay(who, 1, null)).active = carry.owed() > 0;
            button(third, y + 22, bw, "Undo Paid", () -> CarryTracker.pay(who, -1, null)).active = carry.paid() > 0;
            button(bx, y + 44, bw, "+1 Run", () -> CarryTracker.adjust(who, 1, null));
            button(second, y + 44, bw, "-1 Run", () -> CarryTracker.adjust(who, -1, null)).active = carry.done() > 0;
            button(third, y + 44, bw, "Remove", () -> {
                CarryTracker.remove(who, null);
                open(null);
            });
        } else {
            button(second, y + 22, bw, "Add Party", this::addParty);
            CarryTrackerConfig cfg = CarryTrackerConfig.getInstance();
            button(third, y + 22, bw, "Tracking: " + (cfg.getEnabledRaw() ? "§aON" : "§cOFF"), () -> {
                cfg.setEnabled(!cfg.getEnabledRaw());
                cfg.save();
                rebuildWidgets();
            });
        }
        listY = y + (edit ? 78 : 58);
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

    private void box(int x, int y, int w, String label, String value, Consumer<String> into, int max,
                     SettingsButtonWidget commit) {
        ThemedEditBox box = new ThemedEditBox(this.font, x, y, w, 18, Component.literal(label));
        box.setMaxLength(max);
        box.setValue(value);
        box.setResponder(into);
        box.pressOnEnter(commit);
        addRenderableWidget(box);
    }

    private SettingsButtonWidget button(int x, int y, int w, String label, Runnable action) {
        return addRenderableWidget(SettingsButtonWidget.builder(Component.literal(label), btn -> action.run())
                .bounds(x, y, w, 18).build());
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
        carries = CarryTracker.carries();
        carry = carries.stream().filter(c -> c.name().equalsIgnoreCase(selected)).findFirst().orElse(null);
        lines = carry == null ? List.of() : pageLines(carry);
    }

    private static List<String> pageLines(CarryTracker.Carry c) {
        List<CarryTracker.Entry> history = CarryTracker.history(c);
        List<String> out = new ArrayList<>();
        out.add("§f§l" + c.name() + "§r  §7" + CarryTracker.floorName(c.floor()) + ", " + CarryTracker.scoreName(c.minScore())
                + ", " + c.progress() + " runs done");
        out.add(c.every() == 0 ? "§7No payments set."
                : "§7" + ProfitPanels.coins(c.amount()) + " every " + c.every() + " runs, " + c.paid() + " paid. "
                + (c.owed() > 0 ? "§cDue now: " + ProfitPanels.coins(c.owed()) : "§aNothing due."));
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
            String when = DATE.format(Instant.ofEpochMilli(e.endedAtMs()).atZone(ZoneId.systemDefault()));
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

    List<String> pageForTest() { return lines; }

    String statusForTest() { return status; }

    /** Where the list's row {@code i} is on screen (x, y), for a real click. */
    int[] rowPointForTest(int i) { return new int[]{panelX + 30, listY + i * ROW_H - scroll + ROW_H / 2}; }

    private static String known(int v) { return v < 0 ? "-" : String.valueOf(v); }

    private int maxScroll() {
        return Math.max(0, (selected == null ? carries.size() * ROW_H : lines.size() * 10 + 6) - listH);
    }

    private CarryTracker.Carry rowAt(double mx, double my) {
        if (selected != null || mx < panelX + 8 || mx >= panelX + panelW - 8 || my < listY || my >= listY + listH) {
            return null;
        }
        int i = (int) ((my - listY + scroll) / ROW_H);
        return i >= 0 && i < carries.size() ? carries.get(i) : null;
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
                // Mark Paid / Undo Paid follow the new numbers.
                rebuildWidgets();
            }
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(g, this.width, this.height);
        ScreenChrome.frame(g, panelX, panelY, panelW, panelH);
        ScreenChrome.header(g, panelX, panelY, panelW, "Carry Tracker");
        ScreenChrome.headerRight(g, panelX, panelY, panelW, carries.size() + " carried", MenuStyle.DIM);
        // Each box's label sits above it.
        for (var child : children()) {
            if (child instanceof ThemedEditBox box) {
                ScreenChrome.text(g, box.getMessage().getString(), box.getX(), panelY + 30, MenuStyle.DIM);
            }
        }
        ScreenChrome.text(g, "Floor", floorX(), panelY + 30, MenuStyle.DIM);
        if (!status.isEmpty()) {
            ScreenChrome.text(g, this.font.plainSubstrByWidth(status, panelW - 16), panelX + 8, listY - 13, MenuStyle.TXT);
        }
        int x = panelX + 8;
        int w = panelW - 16;
        ScreenChrome.well(g, x - 1, listY - 1, w + 2, listH + 2);
        g.enableScissor(x, listY, x + w, listY + listH);
        try {
            if (selected != null) {
                drawPage(g, x + 5, w - 12);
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
        int y = listY + 4 - scroll;
        for (String line : lines) {
            if (y > listY + listH) {
                break;
            }
            if (!line.isEmpty() && y > listY - 10) {
                ScreenChrome.text(g, this.font.plainSubstrByWidth(line, w), x, y, MenuStyle.TXT);
            }
            y += 10;
        }
    }

    private void drawList(GuiGraphicsExtractor g, int x, int w, int mouseX, int mouseY) {
        if (carries.isEmpty()) {
            ScreenChrome.text(g, "Nobody is being carried. Fill in the boxes and press Add.", x + 6, listY + 8, MenuStyle.DIM);
            return;
        }
        CarryTracker.Carry hovered = rowAt(mouseX, mouseY);
        for (int i = scroll / ROW_H; i < carries.size(); i++) {
            int y = listY + i * ROW_H - scroll;
            if (y > listY + listH) {
                break;
            }
            CarryTracker.Carry c = carries.get(i);
            ScreenChrome.row(g, x, y, w, ROW_H, c == hovered, false, i % 2 == 1);
            String right = c.owed() > 0 ? "Due " + ProfitPanels.coins(c.owed()) : c.every() > 0 ? "Nothing due" : "";
            int rightW = this.font.width(right);
            ScreenChrome.text(g, this.font.plainSubstrByWidth(c.name() + "  " + CarryTracker.floorName(c.floor()) + "  "
                    + CarryTracker.scoreName(c.minScore()) + "  " + c.progress() + " runs" + (c.complete() ? "  (done)" : ""), w - rightW - 18), x + 6, y + 7,
                    c.complete() ? ScreenChrome.good() : MenuStyle.TXT);
            ScreenChrome.text(g, right, x + w - rightW - 8, y + 7, c.owed() > 0 ? ScreenChrome.bad() : MenuStyle.DIM);
        }
    }

    @Override
    public void onClose() { McCompat.setScreen(this.minecraft, parent); }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public int[] themedPanelBounds() { return new int[]{panelX, panelY, panelW, panelH}; }
}
