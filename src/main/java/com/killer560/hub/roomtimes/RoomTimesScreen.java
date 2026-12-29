package com.killer560.hub.roomtimes;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.secrets.DungeonState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** The room list, opened from the Room Times tab: every room of a floor with a kept time, sorted by the column clicked last. */
public final class RoomTimesScreen extends Screen implements MenuThemedScreen {

    private static final int ROW_H = 13;
    private static final String[] TITLES = {"Room", "Best", "Average", "Best", "Average", "Clears"};
    /** The number columns' widths, each right-aligned; the room name gets the rest. */
    private static final int[] WIDTHS = {0, 48, 48, 48, 48, 38};

    /** {@code values} by column: best and average clear, best and average secrets in ms, and the clears (0 = none yet). */
    private record Row(String name, long[] values, String[] cells) {
    }

    private final Screen parent;
    /** The records {@link #rows} was built from. */
    private Map<String, Map<String, RoomRecords.Room>> records;
    private List<String> floors = List.of();
    private String floor;
    private List<Row> rows = List.of();
    private int sortBy;
    private boolean reversed;
    private int panelX, panelY, panelW, panelH, listX, listY, listW, listH;
    private int scroll;

    public RoomTimesScreen(Screen parent) {
        super(Component.literal("Room Times"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        panelW = Math.min(this.width - 20, 420);
        panelH = Math.min(this.height - 20, 360);
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        listX = panelX + 6;
        listY = panelY + 76;
        listW = panelW - 12;
        listH = panelY + panelH - 7 - listY;
        load();
        addRenderableWidget(SettingsButtonWidget.back(panelX, panelY, this::onClose));
        if (floor != null) {
            addRenderableWidget(SettingsButtonWidget.cycling(Component.literal("Floor: " + floor), (btn, dir) -> {
                floor = floors.get(SettingsButtonWidget.step(floors.indexOf(floor), dir, floors.size()));
                scroll = 0;
                rebuildWidgets();
            }).bounds(listX, panelY + 31, 90, 18).build());
        }
    }

    /** The records may arrive, or change, while the list is open. */
    @Override
    public void tick() {
        if (RoomRecords.all() != records) rebuildWidgets();
    }

    private void load() {
        records = RoomRecords.all();
        floors = records.keySet().stream().sorted().toList();
        if (!floors.contains(floor)) {
            String now = DungeonState.getFloor();
            floor = floors.contains(now) ? now : floors.stream().max(Comparator.comparingInt(f -> records.get(f).size())).orElse(null);
        }
        List<Row> out = new ArrayList<>();
        records.getOrDefault(floor == null ? "" : floor, Map.of()).forEach((name, room) -> {
            long[] v = {0L, room.clear().best(), room.clear().average(), room.secrets().best(), room.secrets().average(), room.clear().count()};
            String[] cells = new String[v.length];
            for (int i = 1; i < v.length; i++) {
                cells[i] = v[i] == 0L ? "-" : i == v.length - 1 ? Long.toString(v[i]) : RoomTimesFeature.time(v[i]);
            }
            out.add(new Row(name, v, cells));
        });
        rows = out;
        sort();
    }

    /** By name from A to Z, by a number from the highest down; a second click turns it around. A room without the number stays last. */
    private void sort() {
        Comparator<Row> by = sortBy == 0 ? Comparator.comparing(Row::name, String.CASE_INSENSITIVE_ORDER)
                : Comparator.comparingLong((Row r) -> r.values[sortBy]).reversed();
        rows.sort(Comparator.comparing((Row r) -> sortBy != 0 && r.values[sortBy] == 0L).thenComparing(reversed ? by.reversed() : by)
                .thenComparing(Row::name));
    }

    /** The right edge of a number column. */
    private int right(int column) {
        int x = listX + listW - 10;
        for (int i = WIDTHS.length - 1; i > column; i--) x -= WIDTHS[i];
        return x;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (McInput.button(event) == 0 && event.y() >= listY - 13 && event.y() < listY - 1 && event.x() >= listX && event.x() < right(5)) {
            int column = 0;
            while (column < 5 && event.x() >= right(column + 1) - WIDTHS[column + 1]) column++;
            reversed = column == sortBy && !reversed;
            sortBy = column;
            sort();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scroll = Math.clamp(scroll - Math.round(scrollY * ROW_H * 2), 0, maxScroll());
        return true;
    }

    private int maxScroll() {
        return Math.max(0, rows.size() * ROW_H - listH);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(graphics, this.width, this.height);
        ScreenChrome.frame(graphics, panelX, panelY, panelW, panelH);
        ScreenChrome.header(graphics, panelX, panelY, panelW, "Room Times", rows.size() + (rows.size() == 1 ? " room" : " rooms"));
        if (!rows.isEmpty()) {
            centered(graphics, "Clear", 1);
            centered(graphics, "Secrets", 3);
            for (int i = 0; i < TITLES.length; i++) {
                cell(graphics, TITLES[i], i, listY - 11, i == sortBy ? MenuStyle.OR : MenuStyle.DIM);
            }
        }
        ScreenChrome.well(graphics, listX - 1, listY - 1, listW + 2, listH + 2);
        graphics.enableScissor(listX, listY, listX + listW, listY + listH);
        if (rows.isEmpty()) {
            MenuStyle.text(graphics, "No room times yet. Clear a room in a run", listX + 6, listY + 8, MenuStyle.DIM);
            MenuStyle.text(graphics, "with no teammate in it to get the first.", listX + 6, listY + 19, MenuStyle.DIM);
        }
        scroll = Math.min(scroll, maxScroll());
        for (int i = scroll / ROW_H; i < rows.size() && i * ROW_H - scroll < listH; i++) {
            int y = listY + i * ROW_H - scroll;
            boolean hover = mouseX >= listX && mouseX < listX + listW && mouseY >= Math.max(y, listY) && mouseY < Math.min(y + ROW_H, listY + listH);
            ScreenChrome.row(graphics, listX, y, listW - 6, ROW_H, hover, false, i % 2 == 1);
            Row row = rows.get(i);
            cell(graphics, row.name, 0, y + 3, MenuStyle.TXT);
            for (int c = 1; c < TITLES.length; c++) cell(graphics, row.cells[c], c, y + 3, MenuStyle.TXT);
        }
        graphics.disableScissor();
        if (maxScroll() > 0) ScreenChrome.scrollbar(graphics, listX + listW - 5, listY, listH, scroll, maxScroll(), listH);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void cell(GuiGraphicsExtractor graphics, String s, int column, int y, int color) {
        int right = right(column);
        String fit = column == 0 ? MenuStyle.ellipsize(s, right - listX - 8) : s;
        MenuStyle.text(graphics, fit, column == 0 ? listX + 5 : right - MenuStyle.font().width(fit), y, color);
    }

    /** A title over the two columns from {@code column} on. */
    private void centered(GuiGraphicsExtractor graphics, String s, int column) {
        int middle = (right(column) - WIDTHS[column] + right(column + 1)) / 2;
        MenuStyle.text(graphics, s, middle - MenuStyle.font().width(s) / 2, listY - 22, MenuStyle.TXT);
    }

    @Override
    public void onClose() { McCompat.setScreen(this.minecraft, parent); }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public int[] themedPanelBounds() { return new int[]{panelX, panelY, panelW, panelH}; }
}
