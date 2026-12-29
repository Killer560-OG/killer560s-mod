package com.killer560.hub.roomsim;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.roomdatabase.RoomDatabase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The sim's Filters panel: one widget for every room filter the sim has, so they cannot look or behave differently.
 * The rules live in {@link SimRoomFilter}; this only edits one.
 *
 * <p>Styled like Design a Map ({@link SimMapEditorScreen}) in the menu theme ({@link ScreenChrome}). Chips wrap onto as
 * many lines as the width needs; when that is taller than the window the rows scroll between the header and footer.
 */
public class SimRoomFilterScreen extends WindowScreen {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "sim";

    static final int CHIP_H = 16;
    /** Below this many units for chips beside the labels, each label takes a line of its own. */
    private static final int MIN_CHIP_AREA = 150;

    private record RowLabel(String text, int x, int y) {
    }

    private final SimRoomFilter filter;
    private final String note;
    private final List<Chip> chips = new ArrayList<>();
    private final List<RowLabel> rowLabels = new ArrayList<>();
    private int labelX;
    private int chipsX;
    private int chipsEnd;
    /** Height of the rows laid out so far. */
    private int rowsH;
    private int shown;
    private int total;

    private final Column rows = new Column() {
        @Override
        protected void drawBetween(GuiGraphicsExtractor g, int y) {
            for (int i = 0; i < rowLabels.size(); i++) {
                RowLabel l = rowLabels.get(i);
                ScreenChrome.text(g, l.text, l.x, y + l.y, MenuStyle.TXT_SOFT);
            }
        }
    };

    /** The Map Designer's filters - what its Filters button opens. */
    public SimRoomFilterScreen(Screen parent) {
        this(parent, SimRoomFilters.DESIGNER,
                "Narrows the list and Generate. Required rooms always generate.");
    }

    public SimRoomFilterScreen(Screen parent, SimRoomFilter filter, String note) {
        super("Filters", parent, 480, 0);
        this.filter = filter;
        this.note = note;
    }

    /** The filter this panel edits. For the testkit. */
    public SimRoomFilter filter() { return filter; }

    @Override
    protected String headerNote() {
        return shown + " of " + total + " rooms" + (filter.isDefault() ? "" : " (filtered)");
    }

    @Override
    protected int noteColor() {
        return filter.isDefault() ? MenuStyle.DIM : MenuStyle.OR;
    }

    /** Lays the rows out from 0 down, so the window is as tall as they need. */
    @Override
    protected void fit() {
        chips.clear();
        rowLabels.clear();
        rowsH = 0;
        int labelW = 0;
        for (String l : new String[]{"Size", "Kind", "Rare room", "Secrets", "Your routes", "Puzzles", "Crypts"}) {
            labelW = Math.max(labelW, this.font.width(l));
        }
        int w = Math.min(maxW, this.width - 8);
        labelX = (this.width - w) / 2 + PAD;
        chipsEnd = labelX + w - 2 * PAD;
        chipsX = labelX + labelW + PAD;
        if (chipsEnd - chipsX < MIN_CHIP_AREA) {
            chipsX = labelX;
        }

        List<Chip> size = new ArrayList<>();
        for (String s : SimRoomFilter.SIZES) {
            size.add(chip("Size", "L".equals(s) ? "L shape" : s, filter.hasSize(s), true,
                    () -> filter.toggleSize(s)));
        }
        row("Size", size);

        List<Chip> kind = new ArrayList<>();
        for (String k : SimRoomFilter.KINDS) {
            kind.add(chip("Kind", SimRoomFilter.kindLabel(k), filter.hasKind(k), true, () -> filter.toggleKind(k)));
        }
        row("Kind", kind);

        List<Chip> rare = new ArrayList<>();
        for (SimRoomFilter.Rare r : SimRoomFilter.Rare.values()) {
            rare.add(chip("Rare room", r.label, filter.rare() == r, true, () -> filter.setRare(r)));
        }
        row("Rare room", rare);

        List<Chip> secrets = new ArrayList<>();
        for (SimRoomFilter.Count c : SimRoomFilter.Count.values()) {
            secrets.add(chip("Secrets", c.label, filter.secrets() == c, true, () -> filter.setSecrets(c)));
        }
        row("Secrets", secrets);

        List<Chip> routes = new ArrayList<>();
        for (SimRoomRoutes.Filter f : new SimRoomRoutes.Filter[]{
                SimRoomRoutes.Filter.ALL, SimRoomRoutes.Filter.HAS, SimRoomRoutes.Filter.NONE}) {
            String label = switch (f) {
                case ALL -> "Any";
                case HAS -> "Has routes";
                case NONE -> "No routes";
            };
            routes.add(chip("Your routes", label, filter.routes() == f, true, () -> filter.setRoutes(f)));
        }
        row("Your routes", routes);

        boolean puzzlesOn = filter.puzzlesInPlay();
        List<Chip> puzzles = new ArrayList<>();
        for (String p : SimRoomFilters.puzzleNames()) {
            puzzles.add(chip("Puzzles", p, filter.hasPuzzle(p), puzzlesOn, () -> filter.togglePuzzle(p)));
        }
        if (!puzzles.isEmpty()) {
            row("Puzzles", puzzles);
        }

        List<Chip> crypts = new ArrayList<>();
        for (SimRoomFilter.Count c : SimRoomFilter.Count.values()) {
            crypts.add(chip("Crypts", c.label, filter.crypts() == c, true, () -> filter.setCrypts(c)));
        }
        row("Crypts", crypts);
        maxH = CONTENT_Y + rowsH + GAP + CONTROL_H + PAD;
    }

    @Override
    protected void build() {
        button("Clear all", null, right - 72, footer(CONTROL_H), 72, () -> {
            filter.clear();
            rebuildWidgets();
        });
        chips.forEach(c -> c.setY(c.getY() + top));
        rows.place(left, top, inner, bottom - top, chips, rowsH);
        recount();
        showNote();
    }

    private void showNote() {
        say(RoomDatabase.isReady() ? note : "room database loading...", MenuStyle.DIM);
    }

    @Override
    public void tick() {
        super.tick();
        showNote();
    }

    private Chip chip(String row, String label, boolean on, boolean active, Runnable change) {
        return new Chip(label, row, on, active, () -> {
            change.run();
            rebuildWidgets();
        });
    }

    /** Lays a row's chips out left to right beside its label (or under it), wrapping at the right edge. */
    private void row(String label, List<Chip> row) {
        if (chipsX == labelX) {
            rowLabels.add(new RowLabel(label, labelX, rowsH));
            rowsH += LABEL_H;
        } else {
            rowLabels.add(new RowLabel(label, labelX, rowsH + (CHIP_H - 8) / 2));
        }
        int x = chipsX;
        for (Chip c : row) {
            int w = Math.min(chipsEnd - chipsX, this.font.width(c.label) + 16);
            if (x + w > chipsEnd && x > chipsX) {
                x = chipsX;
                rowsH += CHIP_H + GAP;
            }
            c.setRectangle(w, CHIP_H, x, rowsH);
            chips.add(c);
            x += w + GAP;
        }
        rowsH += CHIP_H + PAD;
    }

    private void recount() {
        List<String> all = SimRoomFilters.usableNames();
        total = all.size();
        int n = 0;
        for (String name : all) {
            n += filter.matches(name) ? 1 : 0;
        }
        shown = n;
    }

    @Override
    public String themeId() { return THEME_ID; }

    /** One chip: a toggle drawn as a {@link SettingsButtonWidget} box; its message is the bare label (colored only when drawn). */
    public static final class Chip extends AbstractWidget {
        private final String label;
        private final String row;
        private final boolean selected;
        private final Runnable press;

        Chip(String label, String row, boolean selected, boolean active, Runnable press) {
            super(0, 0, 0, CHIP_H, Component.literal(label));
            this.label = label;
            this.row = row;
            this.selected = selected;
            this.press = press;
            this.active = active;
        }

        /** The row's label ("Size", "Kind", ...), or "" for an action chip. */
        public String row() { return row; }

        public boolean selected() { return selected; }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
            // The menu's value pill: recessed when not chosen, lit in the accent when chosen.
            boolean hover = isHovered && active;
            GuiRects r = GuiRects.begin(g);
            MenuStyle.pill(r, getX(), getY(), getWidth(), getHeight(), selected && active, hover);
            r.submit();
            var font = Minecraft.getInstance().font;
            String shown = MenuStyle.ellipsize(label, getWidth() - 8);
            int colour = !active ? MenuStyle.DIM2 : selected
                    ? (MenuStyle.luminance(MenuStyle.OR) > 0.55f ? 0xFF1A120A : 0xFFFFFFFF)
                    : (hover ? MenuStyle.TXT_HOVER : MenuStyle.TXT);
            g.text(font, shown, getX() + (getWidth() - font.width(shown)) / 2, getY() + (getHeight() - 8) / 2, colour,
                    MenuStyle.TEXT_SHADOW && !(selected && active));
        }

        @Override
        public void onClick(MouseButtonEvent event, boolean doubleClick) { press.run(); }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            output.add(NarratedElementType.TITLE, Component.literal(row.isEmpty() ? label
                    : row + ": " + label + (selected ? " (selected)" : "")));
        }
    }
}
