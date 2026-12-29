package com.killer560.hub.onlinecount;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The /online screen: the same counts the Discord /online shows (players grouped by where they are, no names), read from the
 *  relay off the render thread, with a Refresh button. The frame is as tall as its list: 3 to 10 rows, then the list scrolls. */
public class OnlineScreen extends WindowScreen {
    private static final int ROW = 20;
    private static final int MIN_ROWS = 3;
    private static final int MAX_ROWS = 10;

    /** Island -> players, relay order (most first); null while loading or after a failure. */
    private volatile List<Map.Entry<String, Integer>> rows;
    /** " right now", or how old the relay's saved count is. */
    private volatile String when = " right now";
    private volatile String state = "Checking...";
    /** Test hook: a fixed relay reply used instead of the network. */
    private static volatile String fixtureForTest;
    private long lastFetch;
    /** The reply the lines were built from. A newer one arrives off the render thread and is laid out on the next tick. */
    private List<Map.Entry<String, Integer>> laidOut;
    private Line[] lines = new Line[0];

    /** One row as it is drawn, built once per reply. */
    private record Line(ItemStack icon, String name, String count, int countW) {
    }

    private final RowList list = new RowList(ROW) {
        @Override
        protected int size() {
            return lines.length;
        }

        /** An empty list says why it is empty. */
        @Override
        protected String empty() {
            return laidOut == null ? state : "Nobody is using killer560's Mod right now.";
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            Line line = lines[i];
            g.item(line.icon, x + 4, y + 1);
            ScreenChrome.text(g, line.name, x + 26, y + 6, MenuStyle.TXT);
            ScreenChrome.text(g, line.count, x + w - 6 - line.countW, y + 6, MenuStyle.TXT_SOFT);
        }
    };

    public OnlineScreen(Screen parent) {
        super("Online Now", parent, 300, 0);
        refresh();
    }

    /** As tall as the reply needs. */
    @Override
    protected void fit() {
        int n = rows == null ? 0 : rows.size();
        maxH = CONTENT_Y + 4 + Math.min(Math.max(n, MIN_ROWS), MAX_ROWS) * ROW + GAP + CONTROL_H + PAD;
    }

    @Override
    protected String heading() {
        return "killer560's Mod - Online Now";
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
    protected void build() {
        List<Map.Entry<String, Integer>> r = rows;
        laidOut = r;
        int n = r == null ? 0 : r.size();
        lines = new Line[n];
        int sum = 0;
        for (int i = 0; i < n; i++) {
            String count = String.valueOf(r.get(i).getValue());
            int countW = font.width(count);
            sum += r.get(i).getValue();
            String place = r.get(i).getKey();
            lines[i] = new Line(new ItemStack(OnlineIcons.of(place)), MenuStyle.ellipsize(place, inner - 52 - countW), count, countW);
        }
        say(r == null ? null : sum + (sum == 1 ? " player" : " players") + " online" + when, MenuStyle.OR);
        button("Refresh", null, right - 72, footer(CONTROL_H), 72, this::refresh);
        list.place(left, top, inner, bottom - top);
    }

    @Override
    public void tick() {
        if (rows != laidOut) rebuildWidgets();
    }

    private void refresh() {
        long now = System.currentTimeMillis();
        if (now - lastFetch < 2000) return;
        lastFetch = now;
        state = "Checking...";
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
            state = "Could not reach the relay.";
            return;
        }
        when = age(json);
        rows = r;
        state = "";
    }

    /** The relay counts at most every five minutes and says when it did ("at"); a PC clock that is off reads as now. */
    private static String age(String json) {
        var at = JsonParser.parseString(json).getAsJsonObject().get("at");
        long minutes = at == null ? 0 : (System.currentTimeMillis() - at.getAsLong()) / 60_000L;
        return minutes < 1 || minutes > 5 ? " right now" : ", counted " + minutes + " min ago";
    }
}
