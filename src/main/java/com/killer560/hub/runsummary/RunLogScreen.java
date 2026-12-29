package com.killer560.hub.runsummary;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.DropdownWidget;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * The run log, opened with {@code /runlog}: every run shown is a {@link RunRecord} out of {@link RunHistoryStore}, the
 * same records the Run Summary tab lists, with text lines from {@link RunSummaryFeature#summaryLines}. The map and the
 * per-player party rows are stored on the record itself. Party rows are keyed on UUID and show the CURRENT IGN (see
 * {@link RunSummaryFeature#currentIgn}), so a name change never orphans a logged run.
 */
public class RunLogScreen extends WindowScreen {

    private static final int MAP_CELL = 9;

    private enum Mode { DUNGEONS, KUUDRA }

    private Mode mode = Mode.DUNGEONS;
    private String floorFilter = "All";
    private List<String> floors = List.of("All");
    private List<RunRecord> visible = List.of();
    private RunRecord selected = null;
    /** The open run's lines, built when it is opened (and again on a rebuild). */
    private List<String> details = List.of();

    private final RowList list = new RowList(TEXT_ROW_H) {
        @Override
        protected int size() {
            return mode == Mode.KUUDRA ? 0 : visible.size();
        }

        @Override
        protected String empty() {
            return mode == Mode.KUUDRA ? "Kuudra run logging is in development."
                    : RunSummaryConfig.getInstance().isEnabledRaw()
                    ? "No runs logged yet - finish a dungeon with Run Summary on."
                    : "Run Summary is off - turn it on in the mod menu and runs will appear here.";
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            ScreenChrome.text(g, MenuStyle.ellipsize(RunSummaryFeature.listLine(visible.get(i)), w - 12), x + 6, y + 5,
                    MenuStyle.TXT);
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            if (McInput.button(event) != 0) {
                return false;
            }
            open(visible.get(i));
            return true;
        }
    };

    /** The open run: the map it finished on at the right, the lines beside it and on below it. */
    private final Page page = new Page() {
        @Override
        protected int drawPage(GuiGraphicsExtractor g, int x, int y, int w) {
            RunRecord.MapSnapshot map = selected.map();
            int mapH = 0;
            int textW = w;
            if (map != null && !map.isEmpty()) {
                int side = RunRecord.MapSnapshot.GRID * MAP_CELL;
                RunMapPainter.draw(g, map, x + w - side, y, MAP_CELL, 2);
                ScreenChrome.text(g, map.rooms().size() + " rooms", x + w - side, y + side + 4, MenuStyle.DIM);
                mapH = side + 14;
                textW = Math.max(90, w - side - 8);
            }
            int beside = Math.min(details.size(), (mapH + 9) / 10);
            lines(g, details.subList(0, beside), x, y, textW, 10, MenuStyle.TXT);
            lines(g, details.subList(beside, details.size()), x, y + beside * 10, w, 10, MenuStyle.TXT);
            return Math.max(mapH, details.size() * 10);
        }
    };

    public RunLogScreen(Screen parent) {
        super("Run Log", parent, 0, 0);
    }

    @Override
    protected void fit() {
        maxW = Math.max(380, Math.min((int) (this.width * 0.8), 620));
        maxH = Math.max(220, Math.min((int) (this.height * 0.85), 440));
    }

    @Override
    protected void build() {
        refilter();
        int bw = Math.min(100, (inner - 3 * GAP) / 4);
        choice(left, top, bw, mode.ordinal(), i -> {
            mode = Mode.values()[i];
            open(null);
        }, "Dungeons", "Kuudra");
        if (mode == Mode.DUNGEONS && selected == null) {
            List<DropdownWidget.Option<String>> options = new ArrayList<>();
            for (String f : floors) {
                options.add(new DropdownWidget.Option<>(f, f, "Floor: " + f));
            }
            dropdown(options, floorFilter, null, right - bw, top, bw, f -> {
                floorFilter = f;
                refilter();
                list.reset();
            });
        }
        details = selected == null ? List.of() : RunDetails.lines(selected);
        int y = top + CONTROL_H + GAP;
        (selected == null ? list : page).place(left, y, inner, bottom - y);
    }

    /** Opens a run's page (null: back to the list). */
    private void open(RunRecord run) {
        selected = run;
        page.scrollTo(0);
        rebuildWidgets();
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
    protected String headerNote() {
        return mode == Mode.KUUDRA ? "Kuudra" : visible.size() + " run" + (visible.size() == 1 ? "" : "s");
    }

    private void refilter() {
        List<RunRecord> all = RunHistoryStore.runs();
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        keys.add("All");
        for (RunRecord r : all) {
            keys.add(RunHistoryStore.floorKey(r));
        }
        floors = new ArrayList<>(keys);
        if (!floors.contains(floorFilter)) {
            floorFilter = "All";
        }
        List<RunRecord> out = new ArrayList<>();
        for (RunRecord r : all) {
            if (floorFilter.equals("All") || RunHistoryStore.floorKey(r).equals(floorFilter)) {
                out.add(r);
            }
        }
        visible = out;
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (mode == Mode.KUUDRA) {
            int y = top + CONTROL_H + GAP;
            ScreenChrome.centered(g, "Dungeon runs are logged now; Kuudra will use the same menu.", left + inner / 2,
                    y + (bottom - y - 8) / 2 + 12, MenuStyle.DIM);
        }
    }

    @Override
    public String themeId() {
        return "run_log";
    }
}
