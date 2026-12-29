package com.killer560.hub.roomsim;

import com.killer560.hub.gui.DropdownWidget;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.hud.GuiRects;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.killer560.hub.compat.McCompat;

/**
 * What the Dungeon Sim button opens: a column of pages ({@link SimMenuNav}) down the left of one wide panel, the chosen
 * page filling the rest. This class draws Previous Runs, Load a Room and Route Practice.
 */
public class SimMenuScreen extends Screen implements MenuThemedScreen {

    public static final String THEME_ID = "sim";

    @Override
    public String themeId() { return THEME_ID; }

    /** {x, y, w, h} of the themed panel as last drawn (the testkit samples it). */
    private int[] themedBounds = new int[4];

    @Override
    public int[] themedPanelBounds() { return themedBounds.clone(); }

    /** The left column's "Create a New Map" entry, which opens the designer as the menu's first page. */
    public static final String NEW_MAP_LABEL = "Create a New Map";

    private final Screen parent;
    private final SimMenuPrefs prefs = SimMenuPrefs.load();
    /** The page on screen (never DESIGNER: that one is {@link SimMapEditorScreen}). */
    private SimMenuNav.Page mode;

    private EditBox search;
    /** Kept across a visit to the Filters panel, which rebuilds this screen. */
    private String searchText = "";
    private int scroll;

    private List<String> listed = List.of();

    /** Whether the room database had loaded when {@link #listed} was built; it answers NORMAL for every room until then, so the render loop rebuilds the list on arrival. */
    private boolean listedWithDatabase;

    private SimMenuNav nav;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    /** The page area right of the left column. */
    private int contentX;
    private int contentY;
    private int contentW;
    private int contentBottom;

    /** The menu on the page it was last on this session, Load a Room when that was the designer or nothing yet. */
    public SimMenuScreen(Screen parent) { this(parent, SimMenuNav.lastPage()); }

    SimMenuScreen(Screen parent, SimMenuNav.Page page) {
        super(Component.literal("Dungeon Sim"));
        this.parent = parent;
        this.mode = page == null || page == SimMenuNav.Page.DESIGNER ? SimMenuNav.Page.ROOM : page;
    }

    /** What the Dungeon Sim button and /map open: the designer first, afterward the last page. */
    public static Screen open(Screen parent) { return SimMenuNav.open(parent); }

    @Override
    protected void init() {
        DropdownWidget.closeAll();
        nav = new SimMenuNav(this.width, this.height);
        panelX = nav.panelX;
        panelY = nav.panelY;
        panelW = nav.panelW;
        panelH = nav.panelH;
        contentX = nav.contentX;
        contentY = nav.contentY;
        contentW = nav.contentW;
        contentBottom = nav.contentBottom;
        SimMenuNav.shown(mode);
        RoomLibrary.loadAsync();
        // The sim runs from the main menu, where nothing else starts the database.
        com.killer560.hub.roomdatabase.RoomDatabase.ensureLoading();

        nav.addItems(this::addRenderableWidget, mode, parent, this::showPage);
        nav.addBack(this::addRenderableWidget, this::onClose);
        switch (mode) {
            case PREVIOUS -> buildPrevious();
            case CYCLE -> buildCycle();
            default -> buildRoomPicker();
        }
    }

    /** Switches page; init remembers it for the session. */
    private void showPage(SimMenuNav.Page m) {
        mode = m;
        detail = null;
        scroll = 0;
        capturing = 0;
        rebuildWidgets();
    }

    /** Which route-practice key is waiting for a press: 0 none, 1 Next Room, 2 Previous Room. */
    private int capturing;

    /** Whether the database had loaded when the route-practice buttons were built - their counts need it. */
    private boolean cycleBuiltWithDatabase;

    private void buildCycle() {
        int x = contentX;
        int y = contentY + 24;
        boolean ready = com.killer560.hub.roomdatabase.RoomDatabase.isReady();
        cycleBuiltWithDatabase = ready;
        SimRoomDrills.preload();
        filtersButton(SimRoomFilters.CYCLE, "Narrows the rooms /next and /back step through.",
                contentX + contentW - filtersWidth(), contentY);
        int w = cycleButtonWidth();
        for (SimRoomCycle.Choice c : SimRoomCycle.Choice.values()) {
            String count = ready ? " (" + SimRoomCycle.roomsFor(c).size() + ")" : " §7(loading...)";
            var button = SettingsButtonWidget.builder(Component.literal(c.label + count), b -> {
                if (SimRoomCycle.start(this.minecraft, c)) {
                    McCompat.setScreen(this.minecraft, null);
                }
            }).bounds(x, y, w, 20).build();
            button.active = ready;
            addRenderableWidget(button);
            y += 24;
        }
        // Next Room / Previous Room keys (same as /next and /back, sim only, unbound by default), under the KEYBINDS heading.
        y = cycleKeybindsY() + 16;
        int kw = keyButtonWidth();
        addRenderableWidget(SettingsButtonWidget.builder(keyLabel("Next Room", 1, SimRoomCycle.getNextKey()), b -> {
            capturing = 1;
            b.setMessage(Component.literal("Next Room: §ePress any key..."));
        }).bounds(x + kw + 6, y, kw, 20).build());
        addRenderableWidget(SettingsButtonWidget.builder(keyLabel("Previous Room", 2, SimRoomCycle.getBackKey()),
                b -> {
                    capturing = 2;
                    b.setMessage(Component.literal("Previous Room: §ePress any key..."));
                }).bounds(x, y, kw, 20).build());
    }

    /** The practice-set buttons' one width: the longest label with a three-figure count, plus padding. */
    private int cycleButtonWidth() {
        int widest = 0;
        for (SimRoomCycle.Choice c : SimRoomCycle.Choice.values()) {
            widest = Math.max(widest, this.font.width(c.label + " (000)"));
        }
        return Math.min(contentW, Math.max(180, widest + 28));
    }

    /** Each key button's width: room for "Previous Room: Press any key...", two side by side within the page. */
    private int keyButtonWidth() {
        return Math.min((contentW - 6) / 2, Math.max(150, this.font.width("Previous Room: Press any key...") + 16));
    }

    /** The y of the route practice page's KEYBINDS heading. */
    private int cycleKeybindsY() { return contentY + 24 + SimRoomCycle.Choice.values().length * 24 + 10; }

    private Component keyLabel(String label, int which, int code) {
        if (capturing == which) return Component.literal(label + ": §ePress any key...");
        String name = code == com.killer560.hub.util.KeyUtil.NONE
                ? "§7Not Set" : "§e" + com.killer560.hub.util.KeyUtil.bindDisplayName(code);
        return Component.literal(label + ": " + name);
    }

    /** Stores a captured bind (a key code, or a mouse code) for whichever key row is listening. */
    private void applyCapture(int code) {
        if (capturing == 1) {
            SimRoomCycle.setNextKey(code);
        } else if (capturing == 2) {
            SimRoomCycle.setBackKey(code);
        }
        capturing = 0;
        rebuildWidgets();
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (DropdownWidget.keyOpen(event)) {
            return true;
        }
        if (mode == SimMenuNav.Page.CYCLE && capturing != 0) {
            // Escape, Backspace and Delete clear the bind, anything else binds (every key row).
            applyCapture(com.killer560.hub.util.KeyUtil.captured(com.killer560.hub.compat.McInput.key(event)));
            return true;
        }
        return super.keyPressed(event);
    }

    private void buildRoomPicker() {
        int x = contentX;
        int y = contentY;
        int right = contentX + contentW;
        // Sort and Filters sit beside the search; the quick chips share SimRoomFilters.PICKER with the panel.
        int fw = filtersWidth();
        int sw = Math.min(sortWidth(), right - x - fw - 4);
        // A narrow page gives the search a row of its own.
        boolean ownRow = right - x - fw - sw - 8 < 90;
        search = new ThemedEditBox(this.font, x, y, right - x - (ownRow ? 0 : fw + sw + 8), 18, Component.literal("Search"));
        ((ThemedEditBox) search).hint("Search rooms...");
        search.setValue(searchText);
        search.setResponder(v -> {
            searchText = v;
            scroll = 0;
            refreshRoomList();
        });
        addRenderableWidget(search);
        if (ownRow) {
            y += 22;
        }
        addRenderableWidget(SettingsButtonWidget.cycling(Component.literal(sortLabel()), (b, dir) -> {
            setRoomSort(SettingsButtonWidget.step(prefs.roomSort, dir), null);
        }).bounds(right - fw - sw - 4, y, sw, 18).build());
        filtersButton(SimRoomFilters.PICKER, "Narrows the Load a Room list.", right - fw, y);
        quickFilters(x, y + 22, right);
        if (ownRow) {
            quickRows++;
        }
        refreshRoomList();
    }

    /** Sorts and saves the room sort; {@code descending} null takes the key's natural direction. */
    private void setRoomSort(SimMenuPrefs.RoomSort sort, Boolean descending) {
        prefs.roomSort = sort;
        prefs.roomDescending = descending != null ? descending : defaultDescending(sort);
        prefs.save();
        scroll = 0;
        rebuildWidgets();
    }

    /** The second row: the Size chips, then Secrets and Kind, wrapping onto another line if the page is narrow. */
    private void quickFilters(int x, int y, int right) {
        SimRoomFilter f = SimRoomFilters.PICKER;
        List<SettingsButtonWidget> chips = new ArrayList<>();
        for (String size : SimRoomFilter.SIZES) {
            chips.add(SettingsButtonWidget.builder(Component.literal(size), b -> {
                f.toggleSize(size);
                scroll = 0;
                rebuildWidgets();
            }).bounds(0, 0, Math.max(28, this.font.width(size) + 14), 18).toggle(f.hasSize(size)).build());
        }
        int lastSize = chips.size() - 1;
        chips.add(SettingsButtonWidget.cycling(Component.literal("Secrets: " + f.secrets().label), (b, dir) -> {
            f.setSecrets(SettingsButtonWidget.step(f.secrets(), dir));
            scroll = 0;
            rebuildWidgets();
        }).bounds(0, 0, this.font.width("Secrets: 4 or more") + 14, 18)
                .toggle(f.secrets() != SimRoomFilter.Count.ANY).build());
        chips.add(SettingsButtonWidget.cycling(Component.literal("Kind: " + kindValue()), (b, dir) -> {
            stepKind(dir);
            scroll = 0;
            rebuildWidgets();
        }).bounds(0, 0, this.font.width("Kind: Champion") + 14, 18).toggle(!"Any".equals(kindValue())).build());
        int cx = x;
        int cy = y;
        quickRows = 1;
        for (int i = 0; i < chips.size(); i++) {
            SettingsButtonWidget chip = chips.get(i);
            if (cx > x && cx + chip.getWidth() > right) {
                cx = x;
                cy += 22;
                quickRows++;
            }
            chip.setX(cx);
            chip.setY(cy);
            addRenderableWidget(chip);
            cx += chip.getWidth() + (i == lastSize ? 12 : 4);
        }
    }

    /** How many lines the quick filters took, for where the list starts. */
    private int quickRows = 1;

    /** The Kind chip's value: Any, the one kind chosen, or how many when the panel chose several. */
    private String kindValue() {
        List<String> chosen = new ArrayList<>();
        for (String k : SimRoomFilter.KINDS) {
            if (SimRoomFilters.PICKER.hasKind(k)) {
                chosen.add(k);
            }
        }
        if (chosen.isEmpty()) return "Any";
        return chosen.size() == 1 ? SimRoomFilter.kindLabel(chosen.get(0)) : chosen.size() + " kinds";
    }

    /** Any -> each kind on its own -> Any. Several kinds chosen in the panel step on from Any. */
    private void stepKind(int dir) {
        SimRoomFilter f = SimRoomFilters.PICKER;
        int current = -1;
        int chosen = 0;
        for (int i = 0; i < SimRoomFilter.KINDS.size(); i++) {
            if (f.hasKind(SimRoomFilter.KINDS.get(i))) {
                current = i;
                chosen++;
            }
        }
        if (chosen > 1) {
            current = -1;
        }
        int next = SettingsButtonWidget.step(current + 1, dir, SimRoomFilter.KINDS.size() + 1) - 1;
        for (String k : SimRoomFilter.KINDS) {
            if (f.hasKind(k)) {
                f.toggleKind(k);
            }
        }
        if (next >= 0) {
            f.toggleKind(SimRoomFilter.KINDS.get(next));
        }
    }

    private int sortWidth() { return this.font.width("Sort: Secrets ▼") + 14; }

    private String sortLabel() { return "Sort: " + prefs.roomSort.label + (prefs.roomDescending ? " ▼" : " ▲"); }

    /** Counts read best biggest first; names, types and sizes smallest first. */
    private static boolean defaultDescending(SimMenuPrefs.RoomSort sort) {
        return sort == SimMenuPrefs.RoomSort.SECRETS || sort == SimMenuPrefs.RoomSort.CRYPTS
                || sort == SimMenuPrefs.RoomSort.ROUTES;
    }

    private int filtersWidth() { return this.font.width("Filters (99)") + 12; }

    /** A "Filters" button opening the shared panel on {@code filter}. */
    private void filtersButton(SimRoomFilter filter, String note, int x, int y) {
        addRenderableWidget(filtersButton(this, filter, note, x, y, filtersWidth(), 18));
    }

    /** A Filters button for {@code filter}, lit with the chosen-chip count; shared with the designer. */
    static SettingsButtonWidget filtersButton(Screen owner, SimRoomFilter filter, String note, int x, int y, int w, int h) {
        int chosen = filter.selectedCount();
        return SettingsButtonWidget.builder(Component.literal(chosen == 0 ? "Filters" : "Filters (" + chosen + ")"),
                        b -> McCompat.setScreen(net.minecraft.client.Minecraft.getInstance(),
                                note == null ? new SimRoomFilterScreen(owner) : new SimRoomFilterScreen(owner, filter, note)))
                .bounds(x, y, w, h).toggle(chosen > 0).build();
    }

    /** Applies the search box and filters to the captured library (the sim can only load rooms it has). */
    private void refreshRoomList() {
        String query = search == null ? "" : search.getValue().toLowerCase(Locale.ROOT).trim();
        List<String> out = new ArrayList<>();
        for (String name : RoomLibrary.names()) {
            if (!query.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(query)) continue;
            if (!SimRoomFilters.PICKER.matches(name)) continue;
            out.add(name);
        }
        out.sort(roomOrder(prefs.roomSort, prefs.roomDescending));
        listed = out;
        listedWithDatabase = com.killer560.hub.roomdatabase.RoomDatabase.isReady();
    }

    /** Tiles a shape covers, so Size sorts 1x1 < 1x2 < 1x3 = L < 1x4 = 2x2. */
    private static int shapeTiles(String shape) {
        return switch (shape) {
            case "1x2" -> 2;
            case "1x3", "L" -> 3;
            case "1x4", "2x2" -> 4;
            default -> 1;
        };
    }

    /** The room list order; every key falls back to the name so ties stay alphabetical. */
    static java.util.Comparator<String> roomOrder(SimMenuPrefs.RoomSort sort, boolean descending) {
        java.util.Comparator<String> byName = String.CASE_INSENSITIVE_ORDER;
        java.util.Comparator<String> key = switch (sort) {
            case NAME -> byName;
            case TYPE -> java.util.Comparator.comparing(SimRoomFilter::kindKey);
            case SIZE -> java.util.Comparator.<String>comparingInt(n -> shapeTiles(SimRoomFilter.shapeKey(n)))
                    .thenComparing(SimRoomFilter::shapeKey);
            case SECRETS -> java.util.Comparator.comparingInt(SimRoomFilter::secretsOf);
            case CRYPTS -> java.util.Comparator.comparingInt(SimRoomFilter::cryptsOf);
            case ROUTES -> java.util.Comparator.comparingInt(SimMenuScreen::routeRank);
        };
        if (descending) {
            key = key.reversed();
        }
        return sort == SimMenuPrefs.RoomSort.NAME ? key : key.thenComparing(byName);
    }

    /** Routes sort rank, smallest first: "-" 0, "no routes" 1, then node count above that. */
    static int routeRank(String name) {
        int nodes = SimRoomRoutes.routeNodes(name);
        if (nodes > 0) return 1 + nodes;
        return SimRoomRoutes.isEligible(name) ? 1 : 0;
    }

    /** The text at the right of a room's row, or null for a room the routes view leaves out and has no route. */
    static String routeMarker(String name) {
        int nodes = SimRoomRoutes.routeNodes(name);
        if (nodes > 0) return nodes + (nodes == 1 ? " node" : " nodes");
        return SimRoomRoutes.isEligible(name) ? "no routes" : null;
    }

    /** What the room list shows right now, in order. For the testkit; the screen itself reads the field. */
    public List<String> listedRooms() { return List.copyOf(listed); }

    /** Opens straight on "Load a Room", for the testkit. */
    public static SimMenuScreen roomPicker(Screen parent) { return new SimMenuScreen(parent, SimMenuNav.Page.ROOM); }


    private static final int ROW_H = 14;
    private static final int HEAD_H = 13;

    /** One column of the room list; {@code key} is what clicking its heading sorts by. */
    private record Col(SimMenuPrefs.RoomSort key, String label, int x, int w, boolean right) {
    }

    /** The well the room list sits in: its top, below the search row and the quick filters. */
    private int roomWellTop() { return contentY + 22 + quickRows * 22 + 2; }

    /** Where the first room row starts, under the column headings. */
    private int roomRowsTop() { return roomWellTop() + HEAD_H; }

    private int roomRowsHeight() { return contentBottom - roomRowsTop(); }

    /** The least space between two columns' text, in GUI units. */
    private static final int COL_GAP = 8;
    /** The columns right of Name, right to left as they are laid out. */
    private static final SimMenuPrefs.RoomSort[] SIDE_KEYS = {SimMenuPrefs.RoomSort.ROUTES, SimMenuPrefs.RoomSort.CRYPTS,
            SimMenuPrefs.RoomSort.SECRETS, SimMenuPrefs.RoomSort.SIZE, SimMenuPrefs.RoomSort.TYPE};
    private static final String[] SIDE_LABELS = {"Routes", "Crypts", "Secrets", "Size", "Type"};
    /** Which side column a narrow page gives up first, as indexes into {@link #SIDE_KEYS}: Type, Crypts, Size, Secrets, Routes. */
    private static final int[] DROP_ORDER = {4, 1, 3, 2, 0};

    /** {@link #columns()}'s last answer and what it was worked out for. */
    private List<Col> colsCache;
    private List<String> colsListed;
    private int colsX = Integer.MIN_VALUE;
    private int colsW;
    private boolean colsReady;
    private int colsFont;

    /**
     * The columns, laid out right to left. Each side column is as wide as its widest text (heading with either arrow,
     * every room's cell); Name takes the rest, and when that is too little columns drop per {@link #DROP_ORDER}.
     */
    private List<Col> columns() {
        boolean ready = com.killer560.hub.roomdatabase.RoomDatabase.isReady();
        net.minecraft.client.gui.Font f = MenuStyle.font();
        int probe = f.width("Secrets ▼0");
        if (colsCache != null && colsListed == listed && colsX == contentX && colsW == contentW && colsReady == ready
                && colsFont == probe) {
            return colsCache;
        }
        int[] need = new int[SIDE_KEYS.length];
        for (int i = 0; i < SIDE_KEYS.length; i++) {
            need[i] = Math.max(f.width(SIDE_LABELS[i] + " ▼"), f.width(SIDE_LABELS[i] + " ▲"));
            for (String room : listed) {
                need[i] = Math.max(need[i], f.width(cellText(SIDE_KEYS[i], room, ready)));
            }
        }
        int left = contentX + 8;
        int right = contentX + contentW - 10;
        int nameMin = Math.max(70, Math.max(f.width(nameHeading() + " ▼"), f.width(nameHeading() + " ▲")));
        boolean[] on = new boolean[SIDE_KEYS.length];
        java.util.Arrays.fill(on, true);
        for (int drop = 0; ; drop++) {
            int used = 0;
            for (int i = 0; i < SIDE_KEYS.length; i++) {
                used += on[i] ? need[i] + COL_GAP : 0;
            }
            if (right - left - used >= nameMin || drop >= DROP_ORDER.length) break;
            on[DROP_ORDER[drop]] = false;
        }
        List<Col> out = new ArrayList<>();
        int x = right;
        for (int i = 0; i < SIDE_KEYS.length; i++) {
            if (!on[i]) continue;
            x -= need[i];
            boolean alignRight = SIDE_KEYS[i] != SimMenuPrefs.RoomSort.TYPE && SIDE_KEYS[i] != SimMenuPrefs.RoomSort.SIZE;
            out.add(new Col(SIDE_KEYS[i], SIDE_LABELS[i], x, need[i], alignRight));
            x -= COL_GAP;
        }
        out.add(new Col(SimMenuPrefs.RoomSort.NAME, "Name", left, Math.max(0, x - left), false));
        java.util.Collections.reverse(out);
        colsCache = List.copyOf(out);
        colsListed = listed;
        colsX = contentX;
        colsW = contentW;
        colsReady = ready;
        colsFont = probe;
        return colsCache;
    }

    /** "Name (N)" - the Name heading without its sort arrow. */
    private String nameHeading() { return "Name (" + listed.size() + ")"; }

    /** What a room's row shows in column {@code key}. Measured by {@link #columns()} and drawn by the row, so they agree. */
    private static String cellText(SimMenuPrefs.RoomSort key, String name, boolean ready) {
        return switch (key) {
            case NAME -> name;
            case TYPE -> !ready ? "-"
                    : SimRoomFilter.kindLabel(SimRoomFilter.kindKey(name)) + (SimRoomFilter.isRare(name) ? " *" : "");
            case SIZE -> SimRoomFilter.shapeKey(name);
            case SECRETS -> ready ? String.valueOf(SimRoomFilter.secretsOf(name)) : "-";
            case CRYPTS -> ready ? String.valueOf(SimRoomFilter.cryptsOf(name)) : "-";
            case ROUTES -> {
                String marker = routeMarker(name);
                yield marker == null ? "-" : marker;
            }
        };
    }

    /** {x, y, w, h} of room row {@code index} as drawn now (it may be scrolled out of the well). For the testkit. */
    public int[] roomRowBounds(int index) {
        return new int[]{contentX, roomRowsTop() + index * ROW_H - scroll, contentW - 6, ROW_H};
    }

    /** {x, y, w, h} of the visible part of the room list (the rows, under the headings). For the testkit. */
    public int[] roomListBounds() { return new int[]{contentX, roomRowsTop(), contentW, roomRowsHeight()}; }

    /** {x, y, w, h} of a column heading ("NAME", "SECRETS"...), or null when the page has no such column. */
    public int[] columnHeaderBounds(String key) {
        for (Col c : columns()) {
            if (c.key().name().equalsIgnoreCase(key)) return new int[]{c.x(), roomWellTop(), c.w(), HEAD_H};
        }
        return null;
    }

    /** The room under a point, or -1. Only a point on a real row counts - not the empty well, not beside it. */
    private int roomAt(double mx, double my) {
        int top = roomRowsTop();
        if (mx < contentX || mx >= contentX + contentW - 6 || my < top || my >= top + roomRowsHeight()) return -1;
        int row = (int) Math.floor((my - top + scroll) / ROW_H);
        return row >= 0 && row < listed.size() ? row : -1;
    }

    private int maxScroll() { return Math.max(0, listed.size() * ROW_H - roomRowsHeight()); }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (DropdownWidget.scrollOpen(mouseX, mouseY, scrollY)) {
            return true;
        }
        int step = (int) Math.round(scrollY * ROW_H * 2);
        if (mode == SimMenuNav.Page.PREVIOUS && detail != null) {
            detailScroll = Math.max(0, Math.min(detailMaxScroll(), detailScroll - step));
        } else if (mode == SimMenuNav.Page.PREVIOUS) {
            scroll = Math.max(0, Math.min(runsMaxScroll(), scroll - step));
        } else {
            scroll = Math.max(0, Math.min(maxScroll(), scroll - step));
        }
        return true;
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        if (DropdownWidget.clickOpen(event)) {
            return true;
        }
        // A key row waiting for a bind takes the next mouse press as the bind, as the settings tabs do.
        if (mode == SimMenuNav.Page.CYCLE && capturing != 0) {
            applyCapture(com.killer560.hub.util.KeyUtil.codeForMouseButton(com.killer560.hub.compat.McInput.button(event)));
            return true;
        }
        if (mode == SimMenuNav.Page.ROOM && com.killer560.hub.compat.McInput.button(event) == 0) {
            // A heading sorts by its column; the same one again turns the order round.
            if (event.y() >= roomWellTop() && event.y() < roomRowsTop()) {
                for (Col c : columns()) {
                    if (event.x() >= c.x() - 3 && event.x() < c.x() + c.w() + 3) {
                        setRoomSort(c.key(), c.key() == prefs.roomSort ? !prefs.roomDescending : null);
                        return true;
                    }
                }
            }
            int row = roomAt(event.x(), event.y());
            if (row >= 0) {
                SimBuilder.buildSingleRoom(this.minecraft, listed.get(row));
                McCompat.setScreen(this.minecraft, null);
                return true;
            }
        }
        if (mode == SimMenuNav.Page.PREVIOUS && detail == null && com.killer560.hub.compat.McInput.button(event) == 0) {
            int i = runAt(event.x(), event.y());
            if (i >= 0) {
                detail = runs.get(i);
                detailScroll = 0;
                rebuildWidgets();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        themedBounds = new int[]{panelX, panelY, panelW, panelH};
        nav.drawFrame(g, this.width, this.height);
        switch (mode) {
            case CYCLE -> {
                if (com.killer560.hub.roomdatabase.RoomDatabase.isReady() != cycleBuiltWithDatabase) {
                    rebuildWidgets();
                }
                ScreenChrome.section(g, "PRACTICE SET", contentX, contentY + 5,
                        contentX + contentW - filtersWidth() - 8, false);
                ScreenChrome.section(g, "KEYBINDS (sim only)", contentX, cycleKeybindsY(), contentX + contentW, false);
            }
            case ROOM -> drawRoomList(g, mouseX, mouseY);
            case PREVIOUS -> drawRunList(g, mouseX, mouseY);
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        DropdownWidget.extractOpen(g, mouseX, mouseY);
    }

    private void drawRoomList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        boolean needsDatabase = !SimRoomFilters.PICKER.isDefault() || prefs.roomSort != SimMenuPrefs.RoomSort.NAME;
        boolean ready = com.killer560.hub.roomdatabase.RoomDatabase.isReady();
        if (needsDatabase && ready != listedWithDatabase) {
            refreshRoomList();
        }
        int wellTop = roomWellTop();
        int top = roomRowsTop();
        int h = roomRowsHeight();
        ScreenChrome.well(g, contentX - 1, wellTop - 1, contentW + 2, h + HEAD_H + 2);
        List<Col> cols = columns();
        // The headings: the sorted one in the accent with its arrow, the rest dim; each one sorts.
        GuiRects hr = GuiRects.begin(g);
        hr.fill(contentX, top - 1, contentX + contentW, top, MenuStyle.alpha(MenuStyle.BLACK, 0x80));
        hr.submit();
        for (Col c : cols) {
            boolean sorted = c.key() == prefs.roomSort;
            String label = MenuStyle.ellipsize((c.key() == SimMenuPrefs.RoomSort.NAME ? nameHeading() : c.label())
                    + (sorted ? (prefs.roomDescending ? " ▼" : " ▲") : ""), c.w());
            boolean hot = mouseY >= wellTop && mouseY < top && mouseX >= c.x() - 3 && mouseX < c.x() + c.w() + 3;
            int colour = sorted ? MenuStyle.OR : hot ? MenuStyle.TXT_HOVER : MenuStyle.DIM;
            int lw = MenuStyle.font().width(label);
            MenuStyle.text(g, label, c.right() ? c.x() + c.w() - lw : c.x(), wellTop + 3, colour);
        }
        int hovered = roomAt(mouseX, mouseY);
        g.enableScissor(contentX, top, contentX + contentW, top + h);
        try {
            if (listed.isEmpty()) {
                String none = needsDatabase && !listedWithDatabase ? "Loading the room database..." : "No rooms match";
                ScreenChrome.text(g, none, contentX + 8, top + 6, MenuStyle.DIM);
            }
            int first = Math.max(0, scroll / ROW_H);
            GuiRects rr = GuiRects.begin(g);
            for (int i = first; i < listed.size(); i++) {
                int rowY = top + i * ROW_H - scroll;
                if (rowY > top + h) break;
                ScreenChrome.row(rr, contentX, rowY, contentW - 6, ROW_H, i == hovered, false, i % 2 == 1);
            }
            rr.submit();
            for (int i = first; i < listed.size(); i++) {
                int rowY = top + i * ROW_H - scroll;
                if (rowY > top + h) break;
                drawRoomRow(g, cols, listed.get(i), rowY + 3, i == hovered, ready);
            }
        } finally {
            g.disableScissor();
        }
        if (maxScroll() > 0) {
            ScreenChrome.scrollbar(g, contentX + contentW - 5, top, h, scroll, maxScroll(), h);
        }
    }

    private void drawRoomRow(GuiGraphicsExtractor g, List<Col> cols, String name, int y, boolean hover, boolean ready) {
        for (Col c : cols) {
            int colour = switch (c.key()) {
                case NAME -> hover ? MenuStyle.TXT_HOVER : MenuStyle.TXT;
                case TYPE -> ready ? kindColour(SimRoomFilter.kindKey(name)) : MenuStyle.DIM;
                // Green when the room has a route, dim for "no routes" and the dash.
                case ROUTES -> SimRoomRoutes.routeNodes(name) > 0 ? ScreenChrome.readable(0xFF55FF55) : MenuStyle.DIM;
                default -> MenuStyle.TXT;
            };
            // The side columns are measured to fit their cells (columns()); only Name can be cut, with "...".
            String fitted = MenuStyle.ellipsize(cellText(c.key(), name, ready), c.w());
            int x = c.right() ? c.x() + c.w() - MenuStyle.font().width(fitted) : c.x();
            MenuStyle.text(g, fitted, x, y, colour);
        }
    }

    /** A kind's color in the list: the dungeon map's room colors, made readable on the theme. */
    private static int kindColour(String kind) {
        return switch (kind) {
            case "PUZZLE" -> ScreenChrome.readable(0xFFB67FE8);
            case "TRAP" -> ScreenChrome.readable(0xFFE89A45);
            case "CHAMPION" -> ScreenChrome.readable(0xFFE5D25A);
            case "BLOOD" -> ScreenChrome.readable(0xFFE05A5A);
            case "ENTRANCE" -> ScreenChrome.readable(0xFF55C46A);
            case "FAIRY" -> ScreenChrome.readable(0xFFF29AD0);
            default -> MenuStyle.TXT;
        };
    }


    /** The saved runs as listed, in the chosen order. */
    private List<com.killer560.hub.runsummary.RunRecord> runs = List.of();
    /** The run whose detail page is open, or null for the list. */
    private com.killer560.hub.runsummary.RunRecord detail;
    private int detailScroll;

    private static final int THUMB_CELL = 4;
    private static final int CARD_H = 56;
    private static final int CARD_GAP = 6;

    /** Run cards (map thumbnail plus info) under Sort and Floor buttons; a card opens the run's page, which has Load This Run. */
    private void buildPrevious() {
        if (detail != null) {
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("< Runs"), b -> {
                detail = null;
                detailScroll = 0;
                rebuildWidgets();
            }).bounds(contentX, contentY, 60, 18).build());
            com.killer560.hub.runsummary.RunRecord run = detail;
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Load This Run"), b -> {
                SimRunHistory.load(this.minecraft, run);
                McCompat.setScreen(this.minecraft, null);
            }).bounds(contentX + contentW - 100, contentY, 100, 18).primary().build());
            return;
        }
        List<String> floors = SimRunHistory.floors();
        if (!floors.contains(prefs.runFloor)) {
            prefs.runFloor = "All";
        }
        runs = SimRunHistory.runs(prefs.runSort, prefs.runFloor);
        int sw = runSortWidth();
        addRenderableWidget(SettingsButtonWidget.cycling(Component.literal("Sort: " + prefs.runSort.label), (b, dir) -> {
            prefs.runSort = SettingsButtonWidget.step(prefs.runSort, dir);
            prefs.save();
            scroll = 0;
            rebuildWidgets();
        }).bounds(contentX, contentY, sw, 18).build());
        int fw = runFloorWidth();
        List<DropdownWidget.Option<String>> floorChoices = new ArrayList<>();
        for (String f : SimRunHistory.floors()) {
            floorChoices.add(new DropdownWidget.Option<>(f, f, "Floor: " + f));
        }
        addRenderableWidget(DropdownWidget.of(contentX + sw + 4, contentY, fw, 18, floorChoices, prefs.runFloor, f -> {
            prefs.runFloor = f;
            prefs.save();
            scroll = 0;
            rebuildWidgets();
        }).within(this.width, this.height));
    }

    private int runSortWidth() { return this.font.width("Sort: Best Score") + 14; }

    private int runFloorWidth() { return this.font.width("Floor: M7 (Master)") + 14; }

    /** Sort and Floor side by side, from the page's left edge. */
    private int runButtonsWidth() { return runSortWidth() + 4 + runFloorWidth(); }

    private int cardsTop() { return contentY + 24; }

    private int cardsHeight() { return contentBottom - cardsTop(); }

    /** Two columns of cards when the page is wide enough for two readable ones. */
    private int cardColumns() { return contentW - 6 >= 2 * 300 + CARD_GAP ? 2 : 1; }

    private int cardWidth() {
        int cols = cardColumns();
        return (contentW - 6 - (cols - 1) * CARD_GAP) / cols;
    }

    /** {x, y, w, h} of run card {@code i} as drawn now (it may be scrolled out of view). For the testkit too. */
    public int[] runCardBounds(int i) {
        int cols = cardColumns();
        int w = cardWidth();
        return new int[]{contentX + (i % cols) * (w + CARD_GAP), cardsTop() + (i / cols) * (CARD_H + CARD_GAP) - scroll,
                w, CARD_H};
    }

    /** {x, y, w, h} of card {@code i}'s map thumbnail (the grid itself, inside its 1-unit backdrop). */
    public int[] runThumbBounds(int i) {
        int[] c = runCardBounds(i);
        return new int[]{c[0] + 6, c[1] + 6, com.killer560.hub.runsummary.RunMapPainter.size(THUMB_CELL),
                com.killer560.hub.runsummary.RunMapPainter.size(THUMB_CELL)};
    }

    /** The runs as listed, in order. For the testkit. */
    public List<com.killer560.hub.runsummary.RunRecord> listedRuns() { return List.copyOf(runs); }

    /** The open run page's text, § codes included. For the testkit. */
    public List<String> detailLines() {
        return detail == null ? List.of() : com.killer560.hub.dungeon.SimHost.runs.detailLines(detail);
    }

    private int runAt(double mx, double my) {
        if (my < cardsTop() || my >= cardsTop() + cardsHeight()) return -1;
        for (int i = 0; i < runs.size(); i++) {
            int[] c = runCardBounds(i);
            if (mx >= c[0] && mx < c[0] + c[2] && my >= c[1] && my < c[1] + c[3]) return i;
        }
        return -1;
    }

    private int runsMaxScroll() {
        int rows = (runs.size() + cardColumns() - 1) / cardColumns();
        return Math.max(0, rows * (CARD_H + CARD_GAP) - CARD_GAP - cardsHeight());
    }

    private void drawRunList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (detail != null) {
            drawRunDetail(g);
            return;
        }
        int top = cardsTop();
        int h = cardsHeight();
        String count = runs.size() + (runs.size() == 1 ? " run" : " runs");
        // Only when it fits right of Sort and Floor.
        int countX = contentX + contentW - this.font.width(count);
        if (countX >= contentX + runButtonsWidth() + COL_GAP) {
            MenuStyle.text(g, count, countX, contentY + 5, MenuStyle.DIM);
        }
        if (runs.isEmpty()) {
            ScreenChrome.well(g, contentX - 1, top - 1, contentW + 2, h + 2);
            String none = SimRunHistory.runs().isEmpty()
                    ? "No saved runs yet - runs with a map are saved by Run Summary"
                    : "No runs on " + prefs.runFloor;
            ScreenChrome.text(g, MenuStyle.ellipsize(none, contentW - 16), contentX + 8, top + 6, MenuStyle.DIM);
            return;
        }
        int hovered = runAt(mouseX, mouseY);
        g.enableScissor(contentX, top, contentX + contentW, top + h);
        try {
            GuiRects r = GuiRects.begin(g);
            for (int i = 0; i < runs.size(); i++) {
                int[] c = runCardBounds(i);
                if (c[1] > top + h || c[1] + c[3] < top) continue;
                ScreenChrome.card(r, c[0], c[1], c[2], c[3], i == hovered);
            }
            r.submit();
            for (int i = 0; i < runs.size(); i++) {
                int[] c = runCardBounds(i);
                if (c[1] > top + h || c[1] + c[3] < top) continue;
                drawRunCard(g, runs.get(i), c, i == hovered);
            }
        } finally {
            g.disableScissor();
        }
        if (runsMaxScroll() > 0) {
            ScreenChrome.scrollbar(g, contentX + contentW - 5, top, h, scroll, runsMaxScroll(), h);
        }
    }

    private void drawRunCard(GuiGraphicsExtractor g, com.killer560.hub.runsummary.RunRecord run, int[] c, boolean hover) {
        int[] thumb = {c[0] + 6, c[1] + 6};
        com.killer560.hub.runsummary.RunMapPainter.draw(g, run.map(), thumb[0], thumb[1], THUMB_CELL, 1);
        int tx = thumb[0] + com.killer560.hub.runsummary.RunMapPainter.size(THUMB_CELL) + 9;
        int tw = c[0] + c[2] - 6 - tx;
        String score = run.effectiveScore() >= 0 ? String.valueOf(run.effectiveScore()) : "-";
        String rank = run.effectiveRank() == null ? "" : " §7(" + run.effectiveRank() + ")";
        String time = run.hypixelTime() != null ? run.hypixelTime()
                : com.killer560.hub.runsummary.RunRecord.formatTime(run.totalMs());
        String best = run.bestTime() || run.bestScore() ? " §a*PB*" : "";
        List<String> lines = new ArrayList<>();
        lines.add("§6" + run.floorLabel() + "  §fscore §6" + score + rank + "  §f" + time + best);
        lines.add("§7" + run.dateText() + "  §8|  §7" + run.map().rooms().size() + " rooms");
        List<String> names = new ArrayList<>();
        for (com.killer560.hub.runsummary.RunRecord.PartyMember m : run.party()) {
            names.add(com.killer560.hub.dungeon.SimHost.runs.currentIgn(m));
        }
        lines.add(names.isEmpty() ? "§7Party: -" : "§7Party: §f" + String.join(", ", names));
        String secrets = run.secretsFound() >= 0
                ? run.secretsFound() + (run.totalSecrets() > 0 ? "/" + run.totalSecrets() : "") : "-";
        lines.add("§f" + secrets + " §7secrets  §f" + (run.crypts() >= 0 ? run.crypts() : "-") + " §7crypts  §f"
                + (run.deaths() >= 0 ? run.deaths() : "-") + " §7deaths");
        int y = c[1] + 6;
        for (String line : lines) {
            MenuStyle.text(g, ScreenChrome.readable(MenuStyle.ellipsize(line, tw)), tx, y,
                    hover ? MenuStyle.TXT_HOVER : MenuStyle.TXT);
            y += 11;
        }
    }

    /** The run page: the map large on the left, everything the run recorded beside it, scrolling. */
    private int detailMapCell() {
        int areaH = contentBottom - cardsTop() - 16;
        int byWidth = (int) (contentW * 0.4) / RunRecordGrid.GRID;
        return Math.max(6, Math.min(14, Math.min(byWidth, areaH / RunRecordGrid.GRID)));
    }

    /** The run map's grid size. */
    private static final class RunRecordGrid {
        static final int GRID = com.killer560.hub.runsummary.RunRecord.MapSnapshot.GRID;
    }

    private int detailTextX() { return contentX + 6 + RunRecordGrid.GRID * detailMapCell() + 12; }

    private int detailMaxScroll() {
        int lines = detailLines().size();
        return Math.max(0, lines * 10 + 8 - cardsHeight());
    }

    private void drawRunDetail(GuiGraphicsExtractor g) {
        int top = cardsTop();
        int h = cardsHeight();
        ScreenChrome.well(g, contentX - 1, top - 1, contentW + 2, h + 2);
        int cell = detailMapCell();
        com.killer560.hub.runsummary.RunMapPainter.draw(g, detail.map(), contentX + 6, top + 6, cell, 2);
        MenuStyle.text(g, detail.map().rooms().size() + " rooms", contentX + 6,
                top + 6 + RunRecordGrid.GRID * cell + 5, MenuStyle.DIM);
        int tx = detailTextX();
        int tw = contentX + contentW - 8 - tx;
        g.enableScissor(tx, top, contentX + contentW, top + h);
        try {
            int y = top + 6 - detailScroll;
            for (String line : detailLines()) {
                if (y > top + h) break;
                if (!line.isEmpty() && y + 10 >= top) {
                    MenuStyle.text(g, ScreenChrome.readable(MenuStyle.ellipsize(line, tw)), tx, y,
                            MenuStyle.TXT);
                }
                y += 10;
            }
        } finally {
            g.disableScissor();
        }
        if (detailMaxScroll() > 0) {
            ScreenChrome.scrollbar(g, contentX + contentW - 5, top, h, detailScroll, detailMaxScroll(), h);
        }
    }

    @Override
    public void onClose() { McCompat.setScreen(this.minecraft, parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
