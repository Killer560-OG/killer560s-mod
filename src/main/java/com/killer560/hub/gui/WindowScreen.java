package com.killer560.hub.gui;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.tab.BaseTab;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * The one look of every window of the mod's own (Reminders, Carry Tracker, Auto Sell List, ...). A window is a framed
 * panel in the middle of the screen: a header bar with Back at its left end, the title and a count or hint at its right;
 * the content inside {@link #PAD}; and, when the window has one, a footer row with the status text at its left and
 * buttons at its right.
 *
 * <p>A window says what goes where in {@link #build} through the helpers here, and draws only its own content in
 * {@link #draw}. It never places or colors a frame, header, Back, label, text box, button, tab, drop-down, list, page or
 * scrollbar itself, so all windows change together. Sizes are GUI units; the panel shrinks to fit a small game window.
 */
public abstract class WindowScreen extends Screen implements MenuThemedScreen {

    /** Between the frame and the content. */
    public static final int PAD = 8;
    /** Between two controls, side by side or one under the other. */
    public static final int GAP = 4;
    /** Height of every text box and button. */
    public static final int CONTROL_H = 18;
    /** From a label's top to the top of the box under it. */
    public static final int LABEL_H = 10;
    /** Height of a list row that holds buttons. */
    public static final int ROW_H = 22;
    /** Height of a list row of one line of text. */
    public static final int TEXT_ROW_H = 18;
    /** Height of a line in a table that is only read. */
    public static final int LINE_H = 12;
    /** What a {@link Page}'s well takes off its lines' width: {@link #PAD} at both sides and room for the scrollbar. */
    public static final int PAGE_PAD = PAD * 2 + 4;
    /** From the panel's top to the content: the header bar and the gap under it. */
    public static final int CONTENT_Y = 4 + ScreenChrome.HEADER_H + 6;

    protected final Screen parent;
    /** The panel's size where the game window has room for it. */
    protected int maxW;
    protected int maxH;
    protected int panelX;
    protected int panelY;
    protected int panelW;
    protected int panelH;
    /** The content's box: under the header, inside {@link #PAD}; {@link #bottom} moves up when a {@link #footer} is taken. */
    protected int left;
    protected int top;
    protected int right;
    protected int bottom;
    protected int inner;
    /** Height of the window's boxes and buttons: {@link #CONTROL_H}, less where a {@link FormWindow} has to shrink. */
    protected int controlH = CONTROL_H;

    /** The mouse in this frame; -1 under the list of an open drop-down. */
    protected int mouseX;
    protected int mouseY;

    /** The text at the footer's left; null for nothing. */
    protected String status;
    private int statusColor;
    /** When {@link #flash}ed text goes away; 0 for text that stays. */
    private long statusUntil;
    private int statusY;
    /** Room for {@link #status}: up to the footer's first button, on two lines where the footer is high enough. */
    private int statusW;
    private int statusRows;
    /** {@link #status} as last drawn, its lines, and whether they leave some of it out. */
    private String statusText;
    private List<String> statusLines = List.of();
    private boolean statusCut;

    private String heading = "";
    private String note = "";
    private final List<Label> labels = new ArrayList<>();
    private final List<Area> areas = new ArrayList<>();
    private final Map<String, ThemedEditBox> boxes = new HashMap<>();
    /** What each text box holds, by its name: kept through a rebuild (a resize, a click that changes what is shown). */
    protected final Map<String, String> typed = new HashMap<>();

    private record Label(String text, int x, int y) {
    }

    protected WindowScreen(String title, Screen parent, int maxW, int maxH) {
        super(Component.literal(title));
        this.parent = parent;
        this.maxW = maxW;
        this.maxH = maxH;
    }

    /** Called before the window is laid out: the place to set {@link #maxW} and {@link #maxH} from what it holds. */
    protected void fit() {
    }

    /** Adds the window's controls and places its lists, from {@link #left}, {@link #top}, {@link #inner} and
     *  {@link #bottom}. Runs again on every rebuild. */
    protected abstract void build();

    /** Draws what is neither a control nor a list, over the panel and under the controls. */
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
    }

    /** Draws over everything (a hover box). */
    protected void drawOver(GuiGraphicsExtractor g, int mouseX, int mouseY) {
    }

    /** Called with the panel's size known: moves it from the middle of the screen ({@link #panelX}, {@link #panelY}) when
     *  what the window changes has to show beside it. */
    protected void place() {
    }

    /** The header's title; read again each tick. */
    protected String heading() {
        return title.getString();
    }

    /** True for a cheat-only window: its title is bold red. */
    protected boolean cheat() {
        return false;
    }

    /** The count or hint at the header's right; read again each tick. */
    protected String headerNote() {
        return "";
    }

    protected int noteColor() {
        return MenuStyle.DIM;
    }

    /** What Back does: leaves the window, or first the page that is open in it. */
    protected void back() {
        onClose();
    }

    /** Back's hover text, or null for the usual one. */
    protected String backTip() {
        return tip("Back");
    }

    /** The {@link SettingTooltips} scope controls added without a hover text of their own are looked up in, or null. */
    protected String tipScope() {
        return null;
    }

    private String tip(String label) {
        return tipScope() == null ? null : SettingTooltips.describe(tipScope(), label);
    }

    /** Adds a control that is none of the usual ones, with its hover text (or null). */
    protected <T extends AbstractWidget> T addTipped(T widget, String tip) {
        return addRenderableWidget(tip == null ? widget : ScreenTip.tip(widget, tip));
    }

    /** Draws what is behind the window; the account screens put the title screen's picture there. */
    protected void backdrop(GuiGraphicsExtractor g) {
        ScreenChrome.backdrop(g, this.width, this.height);
    }

    @Override
    protected final void init() {
        boxes.forEach((name, box) -> typed.put(name, box.getValue()));
        boxes.clear();
        labels.clear();
        areas.clear();
        DropdownWidget.closeAll(); // its button is about to be another one
        fit();
        panelW = Math.min(maxW, this.width - 8);
        panelH = Math.min(maxH, this.height - 8);
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        place();
        left = panelX + PAD;
        inner = panelW - PAD * 2;
        right = left + inner;
        top = panelY + CONTENT_Y;
        bottom = panelY + panelH - PAD;
        statusY = bottom - 8;
        statusRows = 1;
        statusText = null;
        build();
        // After the content, so Tab goes there first.
        addTipped(SettingsButtonWidget.back(panelX, panelY, this::back), backTip());
        statusW = inner;
        for (GuiEventListener l : children()) {
            if (l instanceof AbstractWidget w && w.getY() < statusY + 8 && w.getY() + w.getHeight() > statusY) {
                statusW = Math.min(statusW, w.getX() - left - PAD);
            }
        }
        readHeader();
    }

    private void readHeader() {
        heading = ScreenChrome.headerTitle(heading(), panelW, cheat());
        note = ScreenChrome.headerNote(headerNote(), heading, panelW, cheat());
    }

    @Override
    public void tick() {
        super.tick();
        readHeader();
        if (statusUntil != 0 && System.currentTimeMillis() >= statusUntil) {
            say(null, 0);
        }
    }

    @Override
    public void removed() {
        DropdownWidget.closeAll();
        super.removed();
    }

    /** The cursor stays where {@link #build} put it; vanilla would move it on once a Tab was pressed. */
    @Override
    protected void setInitialFocus() {
        if (getFocused() == null) {
            super.setInitialFocus();
        }
    }

    /** Builds the controls again; the cursor and the marked text stay in the text box they were in. */
    @Override
    protected void rebuildWidgets() {
        String in = null;
        int cursor = 0;
        int mark = 0;
        for (Map.Entry<String, ThemedEditBox> e : boxes.entrySet()) {
            ThemedEditBox box = e.getValue();
            if (box.isFocused()) {
                in = e.getKey();
                cursor = box.getCursorPosition();
                String marked = box.getHighlighted();
                mark = cursor + (box.getValue().startsWith(marked, cursor) ? marked.length() : -marked.length());
            }
        }
        super.rebuildWidgets();
        ThemedEditBox box = in == null ? null : boxes.get(in);
        if (box != null) {
            focus(box);
            box.setCursorPosition(cursor);
            box.setHighlightPos(mark);
        }
    }

    // ---- controls -----------------------------------------------------------------------------------------------------

    /** Keeps the bottom {@code h} units for a footer row and returns its top; {@link #bottom} ends a gap above it. */
    protected int footer(int h) {
        int y = bottom - h;
        statusY = y + (h - 8) / 2;
        statusRows = h < CONTROL_H ? 1 : 2;
        bottom = y - GAP;
        return y;
    }

    /** Shows {@code text} at the footer's left in {@code color} (null: nothing). */
    protected void say(String text, int color) {
        status = text;
        statusColor = color;
        statusUntil = 0;
    }

    /** Shows {@code text} at the footer's left for 3 seconds. */
    protected void flash(String text, boolean bad) {
        say(text, bad ? ScreenChrome.bad() : ScreenChrome.good());
        statusUntil = System.currentTimeMillis() + 3000L;
    }

    /** Shows what went wrong, or nothing for null. */
    protected void complain(String text) {
        say(text, ScreenChrome.bad());
    }

    /** A dim label (above a box, or over a group of buttons). */
    protected void label(String text, int x, int y) {
        labels.add(new Label(text, x, y));
    }

    /** A text box with {@code name} as its label above it; {@code y} is the label's top. What was typed stays through a
     *  rebuild. */
    protected ThemedEditBox box(String name, String hint, int maxLength, int x, int y, int w) {
        label(name, x, y);
        return bareBox(name, hint, maxLength, x, y + LABEL_H, w);
    }

    /** A {@link #box} without the label on screen (a search box, or one beside its own buttons). */
    protected ThemedEditBox bareBox(String name, String hint, int maxLength, int x, int y, int w) {
        ThemedEditBox box = new ThemedEditBox(this.font, x, y, w, controlH, Component.literal(name)).hint(hint);
        box.setMaxLength(maxLength);
        box.setValue(typed.getOrDefault(name, ""));
        boxes.put(name, box);
        return addTipped(box, tip(name));
    }

    /** What the box {@code name} holds, also while it is not shown. */
    protected String textOf(String name) {
        ThemedEditBox box = boxes.get(name);
        return box == null ? typed.getOrDefault(name, "") : box.getValue();
    }

    /** Puts {@code text} in the box {@code name}, also while it is not shown. */
    protected void fill(String name, String text) {
        typed.put(name, text);
        ThemedEditBox box = boxes.get(name);
        if (box != null) {
            box.setValue(text);
        }
    }

    /** Puts the cursor in {@code box}. */
    protected void focus(ThemedEditBox box) {
        setFocused(box);
        box.setFocused(true);
    }

    /** Adds {@code b} at the standard height; {@code tip} is its hover text (null: from {@link #tipScope}). */
    protected SettingsButtonWidget add(SettingsButtonWidget.Builder b, String tip, int x, int y, int w) {
        SettingsButtonWidget widget = b.bounds(x, y, w, controlH).build();
        return addTipped(widget, tip == null ? tip(widget.getMessage().getString()) : tip);
    }

    private static SettingsButtonWidget.Builder text(String label, Runnable press) {
        return SettingsButtonWidget.builder(Component.literal(label), b -> {
            CommitEditBox.finishPending(); // what was typed in a box counts before the button does
            press.run();
        });
    }

    protected SettingsButtonWidget button(String label, String tip, int x, int y, int w, Runnable press) {
        return add(text(label, press), tip, x, y, w);
    }

    /** The window's main action (Add, Save, Start). */
    protected SettingsButtonWidget primary(String label, String tip, int x, int y, int w, Runnable press) {
        return add(text(label, press).primary(), tip, x, y, w);
    }

    /** A button that deletes. */
    protected SettingsButtonWidget danger(String label, String tip, int x, int y, int w, Runnable press) {
        return add(text(label, press).danger(true), tip, x, y, w);
    }

    /** An on/off switch with its label. */
    protected SettingsButtonWidget onOff(String label, boolean on, String tip, int x, int y, int w, Runnable flip) {
        return add(SettingsButtonWidget.builder(BaseTab.onOff(label, on), b -> flip.run()), tip, x, y, w);
    }

    /** One choice out of a few side by side, {@code each} wide: tabs over a list, or a mode. Returns the right end. */
    protected int choice(int x, int y, int each, int chosen, IntConsumer pick, String... options) {
        for (int i = 0; i < options.length; i++) {
            int index = i;
            add(text(options[i], () -> pick.accept(index)).toggle(i == chosen), null, x + i * (each + 2), y, each);
        }
        return x + options.length * (each + 2) - 2;
    }

    /** A drop-down showing {@code current}; {@code pick} runs when another choice is taken. */
    protected <T> DropdownWidget<T> dropdown(List<DropdownWidget.Option<T>> options, T current, String tip,
                                             int x, int y, int w, Consumer<T> pick) {
        return addTipped(DropdownWidget.of(x, y, w, controlH, options, current, pick).within(this.width, this.height), tip);
    }

    // ---- lists and pages ----------------------------------------------------------------------------------------------

    /** Something that scrolls in a well, with the wheel or a bar to drag. Kept in a field, so its scroll stays through a
     *  rebuild; {@link #place} puts it in the window. */
    public abstract class Area {
        final DragScrollbar bar;
        int x;
        int y;
        int w;
        int h;
        int scroll;

        Area(int barW) {
            bar = new DragScrollbar(barW);
        }

        /** Puts it in this box; called from {@link WindowScreen#build}. */
        public void place(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            areas.add(this);
        }

        /** Scrolls to {@code to}, as far as there is something to show. */
        public abstract void scrollTo(int to);

        /** How far it is scrolled: units of a page, rows of a list. */
        public int scrolled() {
            return scroll;
        }

        /** How far one notch of the wheel scrolls. */
        abstract int notch();

        abstract void draw(GuiGraphicsExtractor g, int mouseX, int mouseY);

        /** True when the window's controls no longer match what this shows. */
        boolean stale() {
            return false;
        }

        boolean click(MouseButtonEvent event) {
            return false;
        }

        protected boolean inside(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    /** A page of text, or of anything else of any height: scrolls by the pixel and shows nothing outside its well. */
    public abstract class Page extends Area {
        private final int pad;
        private int total;

        protected Page() {
            this(PAD);
        }

        /** A page {@code pad} inside its well: 2 for one of rows, like a {@link RowList}. */
        protected Page(int pad) {
            super(DragScrollbar.W);
            this.pad = pad;
        }

        /** Draws the page with its top at {@code y} (above the well once it is scrolled) and returns its whole height. */
        protected abstract int drawPage(GuiGraphicsExtractor g, int x, int y, int w);

        /** False for what is scrolled out of the well and needs no drawing. */
        protected boolean inView(int y, int h) {
            return y + h > this.y && y < this.y + this.h;
        }

        /** Draws the lines that are in view, {@code step} apart, and returns the height of all of them. */
        protected int lines(GuiGraphicsExtractor g, List<String> lines, int x, int y, int w, int step, int color) {
            for (int i = Math.max(0, (this.y - y) / step); i < lines.size() && y + i * step < this.y + this.h; i++) {
                ScreenChrome.text(g, MenuStyle.ellipsize(lines.get(i), w), x, y + i * step, color);
            }
            return lines.size() * step;
        }

        /** A click {@code y} under the page's top; true when it did something. */
        protected boolean clickPage(MouseButtonEvent event, int y) {
            return false;
        }

        @Override
        boolean click(MouseButtonEvent event) {
            return inside(event.x(), event.y()) && clickPage(event, (int) event.y() - y - pad + scroll);
        }

        @Override
        public void scrollTo(int to) {
            scroll = Math.max(0, Math.min(to, total - h));
        }

        @Override
        int notch() {
            return 20;
        }

        @Override
        void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
            ScreenChrome.well(g, x, y, w, h);
            g.enableScissor(x + 1, y + 1, x + w - 1, y + h - 1);
            try {
                int barRoom = total > h ? Math.max(PAGE_PAD - 2 * PAD, 10 - pad) : 0;
                total = drawPage(g, x + pad, y + pad - scroll, w - 2 * pad - barRoom) + 2 * pad;
            } finally {
                g.disableScissor();
            }
            scrollTo(scroll);
            bar.frame(mouseX, mouseY);
            bar.draw(g, 0, x + w - 1, y + 1, h - 2, scroll, total, h);
        }
    }

    /**
     * Controls that may need more height than there is: scrolls by the pixel and hides a control its edge would cut, so
     * none is ever under the header or the footer.
     */
    public class Column extends Area {
        private final List<AbstractWidget> controls = new ArrayList<>();
        private int total;

        /** Its bar stands in the window's {@link #PAD}. */
        public Column() {
            super(6);
        }

        /** Adds {@code widgets}, laid out from {@code y} down and {@code total} high, as far scrolled as before. */
        public void place(int x, int y, int w, int h, List<? extends AbstractWidget> widgets, int total) {
            place(x, y, w, h);
            this.total = total;
            controls.clear();
            controls.addAll(widgets);
            controls.forEach(WindowScreen.this::addRenderableWidget);
            int to = scroll;
            scroll = 0;
            scrollTo(to);
        }

        /** Draws what stands between the controls (their labels) with the column's top at {@code y}. */
        protected void drawBetween(GuiGraphicsExtractor g, int y) {
        }

        @Override
        public void scrollTo(int to) {
            int next = Math.max(0, Math.min(to, total - h));
            for (AbstractWidget c : controls) {
                c.setY(c.getY() + scroll - next);
                c.visible = c.getY() >= y && c.getY() + c.getHeight() <= y + h;
            }
            scroll = next;
        }

        @Override
        int notch() {
            return 20;
        }

        @Override
        void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
            g.enableScissor(x, y, x + w, y + h);
            try {
                drawBetween(g, y - scroll);
            } finally {
                g.disableScissor();
            }
            bar.frame(mouseX, mouseY);
            bar.draw(g, 0, x + w + PAD - 1, y, h, scroll, total, h);
        }
    }

    /**
     * A list of whole rows: stripes, the band under the mouse, controls in the rows, and centered text when it is empty.
     */
    public abstract class RowList extends Area {
        private final int rowH;
        private final List<GuiEventListener> controls = new ArrayList<>();
        private int rows;
        private long built;
        /** {@link #empty} as last drawn, and its lines at this width. */
        private String emptyText;
        private List<String> emptyLines = List.of();

        protected RowList(int rowH) {
            super(DragScrollbar.W);
            this.rowH = rowH;
        }

        protected abstract int size();

        /** The text in the middle of the list while it has no rows. */
        protected abstract String empty();

        /** Draws row {@code i}'s text; its controls and its stripe are drawn by the window. */
        protected abstract void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover);

        /** Adds row {@code i}'s controls; a button's top is {@code y}. */
        protected void buildRow(int i, int x, int y, int w) {
        }

        /** Called each frame before rows {@code first} to {@code end} (not included) are drawn, {@code w} wide: the place
         *  to refresh cached row text. */
        protected void beforeRows(int first, int end, int w) {
        }

        /** Changes whenever the rows do: the window's controls are then built again. */
        protected long stamp() {
            return size();
        }

        protected boolean selected(int i) {
            return false;
        }

        /** True for a heading between rows: it has no stripe and takes no click. */
        protected boolean isHeading(int i) {
            return false;
        }

        /** A click on row {@code i} beside its controls; true when it did something. */
        protected boolean clickRow(int i, MouseButtonEvent event) {
            return false;
        }

        @Override
        public void place(int x, int y, int w, int h) {
            super.place(x, y, w, h);
            rows = Math.max(1, (h - 4) / rowH);
            emptyText = null;
            controls.clear();
            refill();
        }

        /** The rows are others now (a search): back to the top. */
        public void reset() {
            scroll = 0;
            refill();
        }

        /** Row {@code i}'s box {x, y, w, h} while it is in view, else null. */
        public int[] rowBox(int i) {
            return i < scroll || i >= end() ? null : new int[]{x + 2, rowY(i), rowW(), rowH};
        }

        private int rowW() {
            return w - 4 - (size() > rows ? 8 : 0);
        }

        private int rowY(int i) {
            return y + 2 + (i - scroll) * rowH;
        }

        private int end() {
            return Math.min(size(), scroll + rows);
        }

        /** Builds the rows' controls again, where the list is scrolled to. */
        public void refill() {
            controls.forEach(WindowScreen.this::removeWidget);
            controls.clear();
            built = stamp();
            scroll = Math.max(0, Math.min(scroll, size() - rows));
            int before = children().size();
            for (int i = scroll; i < end(); i++) {
                buildRow(i, x + 2, rowY(i) + (rowH - CONTROL_H) / 2, rowW());
            }
            controls.addAll(children().subList(before, children().size()));
        }

        /** Scrolls so row {@code first} is at the top, as far as there are rows. */
        @Override
        public void scrollTo(int first) {
            int next = Math.max(0, Math.min(first, size() - rows));
            if (next != scroll) {
                scroll = next;
                refill();
            }
        }

        @Override
        int notch() {
            return rowH < TEXT_ROW_H ? 3 : 1;
        }

        @Override
        boolean stale() {
            return stamp() != built;
        }

        @Override
        boolean click(MouseButtonEvent event) {
            int i = rowAt(event.x(), event.y());
            return i >= 0 && clickRow(i, event);
        }

        /** The row under the mouse, or -1. */
        public int rowAt(double mx, double my) {
            int i = scroll + (int) Math.floor((my - y - 2) / rowH);
            return mx >= x + 2 && mx < x + 2 + rowW() && my >= y + 2 && i < end() && !isHeading(i) ? i : -1;
        }

        @Override
        void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
            ScreenChrome.well(g, x, y, w, h);
            if (size() == 0) {
                if (!empty().equals(emptyText)) {
                    emptyText = empty();
                    emptyLines = MenuStyle.wrap(emptyText, w - 2 * PAD, h / 10);
                }
                for (int i = 0; i < emptyLines.size(); i++) {
                    ScreenChrome.centered(g, emptyLines.get(i), x + w / 2, y + (h + 2) / 2 - emptyLines.size() * 5 + i * 10,
                            MenuStyle.DIM);
                }
            }
            beforeRows(scroll, end(), rowW());
            int over = rowAt(mouseX, mouseY);
            for (int i = scroll; i < end(); i++) {
                if (!isHeading(i)) {
                    ScreenChrome.row(g, x + 2, rowY(i), rowW(), rowH, i == over, selected(i), i % 2 == 1);
                }
                drawRow(g, i, x + 2, rowY(i), rowW(), i == over);
            }
            bar.frame(mouseX, mouseY);
            bar.draw(g, 0, x + w - 1, y + 1, h - 2, scroll, size(), rows);
        }
    }

    // ---- drawing and input --------------------------------------------------------------------------------------------

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        for (int i = 0; i < areas.size(); i++) {
            if (areas.get(i).stale()) {
                rebuildWidgets();
                break;
            }
        }
        // Under an open drop-down's list nothing else shows as hovered.
        boolean covered = DropdownWidget.coversMouse(mouseX, mouseY);
        int mx = covered ? -1 : mouseX;
        int my = covered ? -1 : mouseY;
        this.mouseX = mx;
        this.mouseY = my;
        backdrop(g);
        ScreenChrome.frame(g, panelX, panelY, panelW, panelH);
        for (int i = 0; i < areas.size(); i++) {
            areas.get(i).draw(g, mx, my);
        }
        ScreenChrome.header(g, panelX, panelY, panelW, heading, cheat(), note, noteColor());
        for (int i = 0; i < labels.size(); i++) {
            Label l = labels.get(i);
            ScreenChrome.text(g, l.text, l.x, l.y, MenuStyle.DIM);
        }
        if (status != null) {
            if (!status.equals(statusText)) {
                statusText = status;
                statusLines = statusRows == 1 || this.font.width(status) <= statusW
                        ? List.of(MenuStyle.ellipsize(status, statusW)) : MenuStyle.wrap(status, statusW, 2);
                statusCut = !String.join(" ", statusLines).equals(status);
            }
            int y = statusY - (statusLines.size() - 1) * 5;
            for (int i = 0; i < statusLines.size(); i++) {
                ScreenChrome.text(g, statusLines.get(i), left, y + i * 10, statusColor);
            }
        }
        draw(g, mx, my);
        super.extractRenderState(g, mx, my, partialTick);
        DropdownWidget.extractOpen(g, mouseX, mouseY);
        drawOver(g, mouseX, mouseY);
        if (status != null && statusCut && mx >= left && mx < left + statusW && Math.abs(my - statusY - 4) < 10) {
            ScreenTip.draw(g, this.font, status, mouseX, mouseY, this.width, this.height);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (DropdownWidget.clickOpen(event)) {
            return true;
        }
        boolean leftClick = McInput.button(event) == 0;
        for (Area area : areas) {
            if (leftClick && area.bar.press(event.x(), event.y())) {
                area.scrollTo(area.bar.value());
                return true;
            }
        }
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        for (Area area : areas) {
            if (area.click(event)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        for (Area area : areas) {
            if (area.bar.drag(event.y())) {
                area.scrollTo(area.bar.value());
                return true;
            }
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        boolean dragged = false;
        for (Area area : areas) {
            dragged |= area.bar.release();
        }
        return dragged || super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (DropdownWidget.scrollOpen(mouseX, mouseY, scrollY)) {
            return true;
        }
        for (Area area : areas) {
            if (areas.size() == 1 || area.inside(mouseX, mouseY)) {
                area.scrollTo(area.scroll - (int) Math.signum(scrollY) * area.notch());
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return DropdownWidget.keyOpen(event) || super.keyPressed(event);
    }

    @Override
    public void onClose() {
        McCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public int[] themedPanelBounds() {
        return new int[]{panelX, panelY, panelW, panelH};
    }
}
