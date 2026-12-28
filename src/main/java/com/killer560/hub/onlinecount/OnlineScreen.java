package com.killer560.hub.onlinecount;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.DragScrollbar;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.hud.GuiRects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The /online screen: the same counts the Discord /online shows (players grouped by where they are, no names), read from the
 *  relay off the render thread, with a Refresh button. The frame is as tall as its list: 3 to 10 rows, then the list scrolls. */
public class OnlineScreen extends Screen implements MenuThemedScreen {
    private static final int MAX_W = 300;
    private static final int ROW = 20;
    private static final int MIN_ROWS = 3;
    private static final int MAX_ROWS = 10;
    /** From the frame's top down to the list: the header bar and the count line. */
    private static final int LIST_TOP = 46;
    /** From the list down to the frame's bottom: the button row and its padding. */
    private static final int FOOTER = 40;

    private final Screen parent;
    /** Island -> players, relay order (most first); null while loading or after a failure. */
    private volatile List<Map.Entry<String, Integer>> rows;
    /** " right now", or how old the relay's saved count is. */
    private volatile String when = " right now";
    private volatile String status = "Checking...";
    /** Test hook: a fixed relay reply used instead of the network. */
    private static volatile String fixtureForTest;
    private long lastFetch;
    private int scroll;
    private final DragScrollbar bar = new DragScrollbar(5);

    private int panelX, panelY, panelW, panelH;
    /** Rows the list has room for. */
    private int shown;
    /** The reply the lines were built from. A newer one arrives off the render thread and is laid out on the next tick. */
    private List<Map.Entry<String, Integer>> laidOut;
    private Line[] lines = new Line[0];
    private String total = "";
    private int countRight;

    /** One row as it is drawn, built once per reply. */
    private record Line(ItemStack icon, String name, String count, int countW) {
    }

    public OnlineScreen(Screen parent) {
        super(Component.literal("Online Now"));
        this.parent = parent;
    }

    public static void setFixtureForTest(String json) { fixtureForTest = json; }

    /** The rows the screen shows for a relay reply ({"total":n,"byLocation":[["Hub",2],...]}), or null if unreadable. */
    public static List<Map.Entry<String, Integer>> parse(String json) {
        try {
            JsonArray arr = JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("byLocation");
            List<Map.Entry<String, Integer>> out = new ArrayList<>();
            for (var e : arr) {
                JsonArray p = e.getAsJsonArray();
                out.add(Map.entry(p.get(0).getAsString(), p.get(1).getAsInt()));
            }
            return out;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Rows the screen would draw, for the testkit. */
    public List<Map.Entry<String, Integer>> rowsForTest() { return rows; }

    @Override
    public int[] themedPanelBounds() { return new int[]{panelX, panelY, panelW, panelH}; }

    @Override
    protected void init() {
        if (rows == null) refresh();
        layout();
        int w = Math.min(98, (panelW - 20) / 2);
        int x = this.width / 2 - w - 2;
        int y = panelY + panelH - 28;
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Refresh"), b -> refresh())
                .bounds(x, y, w, 20).build());
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Done"), b -> onClose())
                .bounds(x + w + 4, y, w, 20).build());
    }

    /** Sizes the frame to the reply and builds its rows: the icon, the name cut to its column, the count and its width. */
    private void layout() {
        List<Map.Entry<String, Integer>> r = rows;
        laidOut = r;
        int n = r == null ? 0 : r.size();
        int fit = Math.max(1, (this.height - 16 - LIST_TOP - FOOTER) / ROW);
        shown = Math.min(Math.max(n, MIN_ROWS), Math.min(MAX_ROWS, fit));
        panelW = Math.min(MAX_W, this.width - 16);
        panelH = LIST_TOP + shown * ROW + FOOTER;
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        scroll = Math.max(0, Math.min(scroll, n - shown));
        Font font = MenuStyle.font();
        String[] counts = new String[n];
        int sum = 0;
        int widest = 0;
        for (int i = 0; i < n; i++) {
            sum += r.get(i).getValue();
            counts[i] = String.valueOf(r.get(i).getValue());
            widest = Math.max(widest, font.width(counts[i]));
        }
        // Every count ends on one line, left of the scrollbar when there is one; names get what is left of the row.
        countRight = panelX + panelW - (n > shown ? 24 : 16);
        int nameW = countRight - widest - 8 - (panelX + 34);
        lines = new Line[n];
        for (int i = 0; i < n; i++) {
            String place = r.get(i).getKey();
            lines[i] = new Line(new ItemStack(OnlineIcons.of(place)), MenuStyle.ellipsize(place, nameW), counts[i],
                    font.width(counts[i]));
        }
        total = sum + (sum == 1 ? " player" : " players") + " online" + when;
    }

    @Override
    public void tick() {
        if (rows != laidOut) rebuildWidgets();
    }

    private void refresh() {
        long now = System.currentTimeMillis();
        if (now - lastFetch < 2000) return;
        lastFetch = now;
        status = "Checking...";
        String fx = fixtureForTest;
        if (fx != null) {
            apply(fx);
            return;
        }
        OnlinePresence.fetchCounts(this::apply);
    }

    private void apply(String json) {
        List<Map.Entry<String, Integer>> r = json == null ? null : parse(json);
        if (r == null) {
            status = "Could not reach the relay.";
            return;
        }
        when = age(json);
        rows = r;
        status = "";
    }

    /** The relay counts at most every five minutes and says when it did ("at"); a PC clock that is off reads as now. */
    private static String age(String json) {
        var at = JsonParser.parseString(json).getAsJsonObject().get("at");
        long minutes = at == null ? 0 : (System.currentTimeMillis() - at.getAsLong()) / 60_000L;
        return minutes < 1 || minutes > 5 ? " right now" : ", counted " + minutes + " min ago";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(g, this.width, this.height);
        ScreenChrome.frame(g, panelX, panelY, panelW, panelH);
        ScreenChrome.headerBar(g, panelX, panelY, panelW);
        ScreenChrome.titleCentred(g, "killer560's Mod - Online Now", this.width / 2, panelY + 11, false);
        int top = panelY + LIST_TOP;
        if (laidOut != null) ScreenChrome.centered(g, total, this.width / 2, panelY + 32, MenuStyle.OR);
        ScreenChrome.well(g, panelX + 8, top, panelW - 16, shown * ROW + 4);
        if (lines.length == 0) {
            // An empty list says why it is empty.
            ScreenChrome.centered(g, laidOut == null ? status : "Nobody is using killer560's Mod right now.",
                    this.width / 2, top + (shown * ROW - 4) / 2, MenuStyle.DIM);
        }
        int end = Math.min(lines.length, scroll + shown);
        GuiRects stripes = GuiRects.begin(g);
        for (int i = scroll; i < end; i++) {
            ScreenChrome.row(stripes, panelX + 10, top + 2 + (i - scroll) * ROW, panelW - 20, ROW, false, false, (i & 1) == 1);
        }
        stripes.submit();
        bar.frame(mouseX, mouseY);
        bar.draw(g, 0, panelX + panelW - 10, top + 2, shown * ROW, scroll, lines.length, shown);
        for (int i = scroll; i < end; i++) {
            Line line = lines[i];
            int y = top + 2 + (i - scroll) * ROW;
            g.item(line.icon, panelX + 13, y + 1);
            ScreenChrome.text(g, line.name, panelX + 34, y + 6, MenuStyle.TXT);
            ScreenChrome.text(g, line.count, countRight - line.countW, y + 6, MenuStyle.TXT_SOFT);
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        scroll = Math.max(0, Math.min(scroll - (int) Math.signum(sy), lines.length - shown));
        return true;
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        if (bar.press(event.x(), event.y())) {
            scroll = bar.value();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        if (bar.drag(event.y())) {
            scroll = bar.value();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        return bar.release() || super.mouseReleased(event);
    }

    @Override
    public void onClose() { McCompat.setScreen(this.minecraft, parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
