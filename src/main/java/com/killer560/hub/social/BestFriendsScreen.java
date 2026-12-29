package com.killer560.hub.social;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /bestfriends} - the Party Time Tracker menu. Reads {@link BestFriendsStore} (accumulated data) and
 * {@link BestFriendsConfig} (its own sort and filter prefs).
 */
public class BestFriendsScreen extends WindowScreen {
    private static final int HEAD_SIZE = 16;
    /** Room either side of a button's label. */
    private static final int LABEL_PAD = 12;
    /** The search box is never squeezed narrower than this; below it the Sort and filter buttons take a row of
     *  their own under the search box. */
    private static final int MIN_SEARCH_W = 60;

    private ThemedEditBox searchBox;
    private List<BestFriendsStore.Record> visible = List.of();
    private BestFriendsStore.Record selected;

    private final RowList list = new RowList(ROW_H) {
        @Override
        protected int size() {
            return visible.size();
        }

        @Override
        protected String empty() {
            return BestFriendsStore.records().isEmpty()
                    ? "Nobody tracked yet - party up with Track Party Time on and it'll fill in."
                    : "No players match this search/filter.";
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            BestFriendsStore.Record record = visible.get(i);
            int textY = y + (ROW_H - 8) / 2;
            PlayerHeadRenderer.draw(g, record.uuid, record.lastKnownName, x + 3, y + (ROW_H - HEAD_SIZE) / 2, HEAD_SIZE);
            String name = nameOf(record);
            int nameX = x + 3 + HEAD_SIZE + 6;
            String right = formatCompact(BestFriendsTracker.liveTotalMs(record)) + "  §8|§r  " + record.totalDungeonRuns() + " runs";
            int rightX = x + w - 6 - font.width(right);
            ScreenChrome.text(g, right, rightX, textY, MenuStyle.TXT);
            ScreenChrome.text(g, MenuStyle.ellipsize(PlayerLookup.isOnlineNow(record.uuid) ? "§a" + name : name,
                    Math.max(10, rightX - 8 - nameX)), nameX, textY, MenuStyle.TXT);
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            if (McInput.button(event) != 0) {
                return false;
            }
            selected = visible.get(i);
            page.scrollTo(0);
            rebuildWidgets();
            return true;
        }
    };

    private final Page page = new Page() {
        @Override
        protected int drawPage(GuiGraphicsExtractor g, int x, int y, int w) {
            PlayerHeadRenderer.draw(g, selected.uuid, selected.lastKnownName, x, y, 32);
            ScreenChrome.text(g, "§l" + nameOf(selected), x + 42, y, MenuStyle.TXT);
            ScreenChrome.text(g, PlayerLookup.isOnlineNow(selected.uuid) ? "§aOn your tab list right now"
                    : "§8Not on your tab list right now", x + 42, y + 12, MenuStyle.TXT);
            return 38 + lines(g, detailLines(selected), x, y + 38, w, 10, MenuStyle.TXT);
        }
    };

    public BestFriendsScreen(Screen parent) {
        super("Best Friends", parent, 0, 0);
    }

    @Override
    protected void fit() {
        maxW = Math.max(360, Math.min((int) (this.width * 0.75), 560));
        maxH = Math.max(220, Math.min((int) (this.height * 0.82), 440));
    }

    @Override
    protected void build() {
        // typing with no box focused goes into the search box; 26.3 sends characters only with text input on
        McInput.textInputWhileOpen(this);
        BestFriendsConfig cfg = BestFriendsConfig.getInstance();
        // Both buttons are sized from their widest label; when the row cannot hold them beside a usable search box they drop to their own row.
        int sortW = widestSortLabel() + LABEL_PAD;
        int filterW = Math.max(this.font.width(filterText(true)), this.font.width(filterText(false))) + LABEL_PAD;
        boolean oneRow = MIN_SEARCH_W + GAP + sortW + GAP + filterW <= inner;
        int boxW = oneRow ? inner - sortW - filterW - 2 * GAP : inner;
        int y = oneRow ? top : top + CONTROL_H + GAP;
        if (!oneRow && sortW + GAP + filterW > inner) {
            // Narrower than both labels: share the row.
            sortW = (inner - GAP) / 2;
            filterW = inner - GAP - sortW;
        }
        int x = oneRow ? left + boxW + GAP : left;

        searchBox = ScreenTip.tip(bareBox("Search", "Search name...", 32, left, top, boxW),
                "Filters the list to players whose name contains what you type.");
        searchBox.setResponder(text -> {
            refilter();
            list.reset();
        });
        add(SettingsButtonWidget.cycling(Component.literal(sortText(cfg.getSortMode())), (btn, dir) -> {
            cfg.setSortMode(dir > 0 ? cfg.getSortMode().next() : cfg.getSortMode().previous());
            cfg.save();
            btn.setMessage(Component.literal(sortText(cfg.getSortMode())));
            refilter();
        }), "Orders the list by time spent in parties together, dungeon runs together, or name. Left click forward, right click back.",
                x, y, sortW);
        add(SettingsButtonWidget.builder(Component.literal(filterText(cfg.isDungeonOnlyFilter())), btn -> {
            cfg.setDungeonOnlyFilter(!cfg.isDungeonOnlyFilter());
            cfg.save();
            btn.setMessage(Component.literal(filterText(cfg.isDungeonOnlyFilter())));
            refilter();
        }), "Dungeon Only: counts only time together in dungeon runs. Any Party Time: counts all time in a party together.",
                x + sortW + GAP, y, filterW);

        refilter();
        y += CONTROL_H + GAP;
        (selected == null ? list : page).place(left, y, inner, bottom - y);
    }

    @Override
    protected void back() {
        if (selected == null) {
            onClose();
            return;
        }
        selected = null;
        rebuildWidgets();
    }

    @Override
    protected String backTip() {
        return selected == null ? null : "Goes back from this player's page to the full list.";
    }

    @Override
    protected String headerNote() {
        return BestFriendsConfig.getInstance().getEnabledRaw() ? visible.size() + " tracked"
                : "Track Party Time is OFF - turn it on in the Best Friends tab";
    }

    @Override
    protected int noteColor() {
        return BestFriendsConfig.getInstance().getEnabledRaw() ? MenuStyle.DIM : MenuStyle.RED;
    }

    private static String nameOf(BestFriendsStore.Record record) {
        return record.lastKnownName == null || record.lastKnownName.isBlank() ? "?" : record.lastKnownName;
    }

    private static String sortText(BestFriendsConfig.SortMode mode) {
        return "Sort: " + mode.label;
    }

    private static String filterText(boolean dungeonOnly) { return dungeonOnly ? "Dungeon Only" : "Any Party Time"; }

    private int widestSortLabel() {
        int w = 0;
        for (BestFriendsConfig.SortMode mode : BestFriendsConfig.SortMode.values()) {
            w = Math.max(w, this.font.width(sortText(mode)));
        }
        return w;
    }


    private void refilter() {
        BestFriendsConfig cfg = BestFriendsConfig.getInstance();
        String query = searchBox == null ? "" : searchBox.getValue().trim().toLowerCase(Locale.US);
        List<BestFriendsStore.Record> out = new ArrayList<>();
        for (BestFriendsStore.Record record : BestFriendsStore.records()) {
            if (cfg.isDungeonOnlyFilter() && record.totalDungeonRuns() == 0) continue;
            String name = record.lastKnownName == null ? "" : record.lastKnownName;
            if (!query.isEmpty() && !name.toLowerCase(Locale.US).contains(query)) continue;
            out.add(record);
        }
        Comparator<BestFriendsStore.Record> comparator = switch (cfg.getSortMode()) {
            case TIME -> Comparator.comparingLong(BestFriendsTracker::liveTotalMs).reversed();
            case RUNS -> Comparator.comparingInt((BestFriendsStore.Record r) -> r.totalDungeonRuns()).reversed();
            case NAME -> Comparator.comparing(r -> r.lastKnownName == null ? "" : r.lastKnownName.toLowerCase(Locale.US));
        };
        out.sort(comparator);
        visible = out;
    }

    /** Typing with no box focused goes into the search box (as on the Friends List), so typing a name narrows the list. */
    @Override
    public boolean charTyped(net.minecraft.client.input.CharacterEvent event) {
        if (searchBox != null && !(getFocused() instanceof EditBox)) {
            setFocused(searchBox);
            searchBox.setFocused(true);
        }
        return super.charTyped(event);
    }

    private List<String> detailLines(BestFriendsStore.Record record) {
        List<String> out = new ArrayList<>();
        out.add("");
        // Down to the second, read live so it ticks while partied.
        out.add("§6§lTime together§r  §f" + formatDetailed(BestFriendsTracker.liveTotalMs(record))
                + (BestFriendsTracker.isAccruing(record.uuid) ? "  §a(partied now)" : ""));
        out.add("§7First partied  §f" + formatDate(record.firstPartiedAtMs));
        out.add("§7Last partied  §f" + formatDate(record.lastPartiedAtMs));
        out.add("");
        out.add("§6§lDungeon runs together§r  §f" + record.totalDungeonRuns());
        if (record.dungeonRunsByFloor.isEmpty()) {
            out.add("§7  None yet.");
        } else {
            for (Map.Entry<String, Integer> e : record.dungeonRunsByFloor.entrySet()) {
                out.add("§7  " + e.getKey() + " §fx" + e.getValue());
            }
        }
        out.add("");
        out.add("§6§lKuudra runs together§r  §f" + record.kuudraRuns);
        out.add("§7  Kuudra run detection is a work in progress - see the mod's notes.");
        return out;
    }

    /** The list's form: "10d 3h 10m", "1h 32m", "45m", or "38s" under a minute. Hours roll into days. */
    public static String formatCompact(long totalMs) {
        long total = Math.max(0L, totalMs) / 1000L;
        long d = total / 86_400L;
        long h = (total % 86_400L) / 3600L;
        long m = (total % 3600L) / 60L;
        if (d > 0) return d + "d " + h + "h " + m + "m";
        if (h > 0) return h + "h " + m + "m";
        return m > 0 ? m + "m" : total + "s";
    }

    /** A clicked player's form, to the second: "10d 3h 10m 5s", "1h 32m 5s", "45m 0s", "38s". */
    public static String formatDetailed(long totalMs) {
        long total = Math.max(0L, totalMs) / 1000L;
        long d = total / 86_400L;
        long h = (total % 86_400L) / 3600L;
        long m = (total % 3600L) / 60L;
        long sec = total % 60L;
        if (d > 0) return d + "d " + h + "h " + m + "m " + sec + "s";
        if (h > 0) return h + "h " + m + "m " + sec + "s";
        return m > 0 ? m + "m " + sec + "s" : sec + "s";
    }

    private static String formatDate(long epochMs) {
        if (epochMs <= 0) return "-";
        return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
                .withZone(java.time.ZoneId.systemDefault())
                .format(java.time.Instant.ofEpochMilli(epochMs));
    }

    /** This screen's own Theme setting (Theme Default follows the menu). */
    public static final String THEME_ID = "bestfriends";

    @Override
    public String themeId() { return THEME_ID; }
}
