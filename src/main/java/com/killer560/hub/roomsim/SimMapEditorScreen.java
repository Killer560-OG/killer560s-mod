package com.killer560.hub.roomsim;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.killer560.hub.compat.McCompat;

/**
 * Draw a floor room by room, then play it. Produces a placement per cell and hands it to
 * {@link SimFloorGen#buildExplicit}, the same path the random generator ends in. Only
 * {@link RoomLibrary.Room#usable()} rooms are listed (an old-footprint capture would paste over its neighbor).
 */
public class SimMapEditorScreen extends Screen implements MenuThemedScreen, com.killer560.hub.hud.CoversHud {

    public static final String THEME_ID = "sim";

    @Override
    public String themeId() { return THEME_ID; }

    /** {x, y, w, h} of the themed panel as last drawn (the testkit samples it). */
    private int[] themedBounds = new int[4];

    @Override
    public int[] themedPanelBounds() { return themedBounds.clone(); }

    /** Room slots per side. The 11x11 cell grid holds rooms on even cells, so six of them. */
    private static final int GRID = (com.killer560.hub.livemap.DungeonLayout.GRID + 1) / 2;

    /** A list row: two lines; 3 units between them so the gap still shows at a small Auto Scale. */
    private static final int ROW_H = 28;
    /** The second line's offset in a row; the first is at {@link #ROW_TEXT1}. */
    private static final int ROW_TEXT1 = 4;
    private static final int ROW_TEXT2 = 16;

    /** The label lines of the last frame, "Name|0/6;Name|0/4;", for the gametest to read back. */
    private static volatile String labelsDrawn = "";

    /** What the last drawn frame wrote on the grid's rooms; each room's lines are joined by "|", rooms by ";". */
    public static String labelsDrawn() { return labelsDrawn; }

    /** What the menu closes back to (the title screen, the game). Re-pointed when the session's designer is reopened. */
    private Screen parent;

    /** Anchor cell -> room name. A multi-tile room appears once, at its top-left. */
    private final Map<Integer, String> placements = new LinkedHashMap<>();

    /** Cell -> the anchor occupying it, rebuilt whenever placements change. */
    private final Map<Integer, Integer> occupiedBy = new LinkedHashMap<>();

    /** The rooms the player placed, apart from a Generate's: Clear keeps them and Generate builds around them. */
    private final Map<Integer, String> pinned = new LinkedHashMap<>();

    /** The rotation of each placed room in degrees, by anchor cell; hand-placed rooms are 0 ({@code SimFloorGen.planExplicit}). */
    private final Map<Integer, Integer> rotations = new LinkedHashMap<>();

    /** What the right-hand panel is listing. */
    private enum Panel { ROOMS, MAPS }

    private final List<String> listed = new ArrayList<>();
    private String selected;
    /** What Save will call this design. Survives a widget rebuild. */
    private Panel panel = Panel.ROOMS;
    /** The Load list: floors he played from here ({@link SimMapHistory}), newest first, as {@link #listed} shows them. */
    private final List<SimMapHistory.Entry> history = new ArrayList<>();
    private EditBox search;
    /** The search box's text, kept here because a rebuild (and coming back from the filters) makes a new box. */
    private String searchText = "";
    private int scroll;
    private final com.killer560.hub.gui.DragScrollbar listBar = new com.killer560.hub.gui.DragScrollbar(4);
    private String status = "";
    /** Usable rooms in the library (not drawn; the testkit reads it). */
    private int roomTotal;
    /** Whether the room database had loaded when {@link #listed} was built; the type filters need it. */
    private boolean listedWithDatabase;

    /**
     * The floor Generate laid out, shown on the grid and waiting for Play. Kept whole: a generated floor carries a
     * rotation per room that a drawing (rotation 0) cannot, and secret coordinates are translated through it.
     */
    private SimFloorGen.Planned generated;

    /** The doors a drawn grid will really get (the build's own plan, re-planned on each change); null while a generated plan, which carries its own, is shown. */
    private MapCode.Decoded drawnPlan;

    /** The plan {@link #witherDoors} was worked out for, and the theoretical wither doors on it. */
    private MapCode.Decoded witherFor;
    private boolean[] witherDoors = new boolean[0];

    private SimFloorGen.Floor floor = SimFloorGen.Floor.F7;
    private int roomsToBlood = 5;
    private int puzzleCount = 3;

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    /** The grid in GUI units, rounded from {@link #gx0}/{@link #gCell} (for the testkit); the grid itself is drawn in whole pixels, see {@link #layoutGrid}. */
    private int cell;
    private int gridX;
    private int gridY;
    /** Screen pixels in one GUI unit of this screen (GUI Scale times Auto Scale), as the grid was laid out at. */
    private float gridPx = 1f;
    /** Screen pixels in one GRID unit: a whole number, so every line, cell and room edge lands on a pixel. */
    private int gk = 1;
    /** The grid's top-left line, in grid units. */
    private int gx0;
    private int gy0;
    /** One cell's pitch in grid units: its line plus the inside up to the next line. */
    private int gCell = 8;
    /** The gutter between a cell's lines and the room drawn in it, in grid units, the same on all four sides. */
    private int gGap = 1;
    /** The square the grid is drawn in: an F7's whole 6x6, and a smaller floor centered in it at a bigger cell. */
    private int areaX;
    private int areaY;
    private int areaSize;
    private int listX;
    private int listW;

    public SimMapEditorScreen(Screen parent) {
        super(Component.literal("Design a map"));
        this.parent = parent;
    }

    void setParent(Screen parent) { this.parent = parent; }

    /** The shared frame and left column (SimMenuNav); this screen is the menu's Create a New Map page. */
    private SimMenuNav nav;

    @Override
    protected void init() {
        SimMobFloor.setEnabled(SimMenuPrefs.load().mobs);
        RoomLibrary.loadAsync();
        // The sim opens from the main menu, where nothing else loads the database; without it every room types NORMAL.
        RoomDatabase.ensureLoading();
        nav = new SimMenuNav(this.width, this.height);
        SimMenuNav.shown(SimMenuNav.Page.DESIGNER);
        panelX = nav.panelX;
        panelY = nav.panelY;
        panelW = nav.panelW;
        panelH = nav.panelH;
        nav.addItems(this::addRenderableWidget, SimMenuNav.Page.DESIGNER, parent, null);
        nav.addBack(this::addRenderableWidget, this::onClose);
        int cx = nav.contentX;
        int cw = nav.contentW;

        // The grid is square and takes the left half of the page; the list takes the rest. Its height stops above the
        // status line, which stops above the two button rows.
        int top = listTop();
        int gridArea = Math.min(rowAY() - 8 - 12 - top, (cw - 14) / 2);
        // Floor of 8 so the grid can shrink clear of the settings row on a short window.
        areaSize = Math.max(8, gridArea / GRID) * GRID;
        areaX = cx;
        areaY = top;
        // Only the floor's own rectangle is drawn, scaled up to the 6x6 square.
        layoutGrid(this.minecraft == null ? 1f : Math.max(1, this.minecraft.getWindow().getGuiScale())
                * com.killer560.hub.hud.AutoScale.appliedFactor(this));
        listX = areaX + areaSize + 14;
        listW = cx + cw - listX;

        // Room filters narrow the list and Generate (SimRoomFilters); a popup, since a small window has no free space.
        int chosen = SimRoomFilters.DESIGNER.selectedCount();
        // At most half the list's width, so the box never runs under the button.
        int filtersW = Math.min(this.font.width("Filters (99)") + 12, Math.max(16, listW / 2));
        search = new ThemedEditBox(this.font, listX, nav.contentY, Math.max(1, listW - filtersW - 4), 18,
                Component.literal("Search"));
        ((ThemedEditBox) search).hint("Search rooms...");
        search.setValue(searchText);
        search.setResponder(v -> {
            searchText = v;
            scroll = 0;
            refilter();
        });
        addRenderableWidget(search);
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal(
                chosen == 0 ? "Filters" : "Filters (" + chosen + ")"), b -> {
                    panel = Panel.ROOMS;
                    McCompat.setScreen(this.minecraft, new SimRoomFilterScreen(this));
                }).bounds(listX + listW - filtersW, nav.contentY, filtersW, 18).toggle(chosen > 0).build());


        // Row A - the random floor: its settings and the button that builds one. A narrow page gives Rooms to blood, the
        // longest, more of the row; the narrowest puts Puzzles and Generate on a row of their own.
        int ay = rowAY();
        int gap = narrow() ? 4 : 6;
        int aAvail = cw - gap * (twoRows() ? 1 : 3);
        int wFloor = aAvail * (twoRows() ? 34 : narrow() ? 19 : 24) / 100;
        int wBlood = twoRows() ? aAvail - wFloor : aAvail * (narrow() ? 40 : 27) / 100;
        int wPuzzles = aAvail * (twoRows() ? 50 : narrow() ? 21 : 27) / 100;
        int ax = cx;
        addRenderableWidget(SettingsButtonWidget.cycling(
                Component.literal(floor.label), (b, dir) -> {
                    floor = SettingsButtonWidget.step(floor, dir);
                    floorChanged();
                    rebuildWidgets();
                }).bounds(ax, ay, wFloor, 20).build());
        ax += wFloor + gap;
        // Both sliders stop at what this floor can hold, and Puzzles follows Rooms to blood (they compete for cells).
        clampSliders();
        SimSlider[] puzzlesRef = new SimSlider[1];
        addRenderableWidget(new SimSlider(ax, ay, wBlood, "Rooms to blood",
                SimFloorGen.MIN_ROOMS_TO_BLOOD, floor.maxRoomsToBlood(), roomsToBlood,
                v -> {
                    roomsToBlood = v;
                    if (puzzlesRef[0] != null) {
                        puzzlesRef[0].setMax(puzzlesTop());
                    }
                }));
        ax += wBlood + gap;
        if (twoRows()) {
            ax = cx;
            ay += 24;
        }
        puzzlesRef[0] = addRenderableWidget(new SimSlider(ax, ay, wPuzzles, "Puzzles",
                SimFloorGen.MIN_PUZZLES, puzzlesTop(), puzzleCount,
                v -> puzzleCount = v));
        ax += wPuzzles + gap;
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Generate"), b -> preview())
                .bounds(ax, ay, cx + cw - ax, 20).build());

        // Row B - the drawn floor: the drawing tools, and Play for what is on the grid.
        int by = ay + 24;
        // Equal widths (the first ones take the division's remainder); the narrowest page gives each what its label needs.
        int even = cw - gap * 3;
        int wClear = twoRows() ? 36 : (even + 3) / 4;
        int wLoad = twoRows() ? 33 : (even + 2) / 4;
        int wMobs = twoRows() ? 55 : (even + 1) / 4;
        int bx = cx;

        // Clear takes the generation off first (keeping pinned rooms); with none, it wipes the drawing.
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Clear"), b -> {
            if (generated != null) {
                planStale();
                placements.clear();
                clearRotations();
                placements.putAll(pinned);
                rebuildOccupancy();
                status = pinned.isEmpty() ? "generation cleared"
                        : "generation cleared - your " + pinned.size() + " room(s) kept";
            } else {
                placements.clear();
                pinned.clear();
                clearRotations();
                rebuildOccupancy();
                status = "cleared";
            }
        }).danger(true).bounds(bx, by, wClear, 20).build());
        bx += wClear + gap;

        addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Load"), b -> {
            panel = panel == Panel.MAPS ? Panel.ROOMS : Panel.MAPS;
            scroll = 0;
            refilter();
            status = panel == Panel.MAPS ? "pick a floor you played" : "";
        }).bounds(bx, by, wLoad, 20).build());
        bx += wLoad + gap;

        // Mobs: the floor Play builds gets starred mobs, Fels, wither doors and keys (SimMobFloor). Remembered.
        addRenderableWidget(SettingsButtonWidget.cycling(mobsLabel(), (b, dir) -> {
            SimMenuPrefs prefs = SimMenuPrefs.load();
            prefs.mobs = !prefs.mobs;
            prefs.save();
            SimMobFloor.setEnabled(prefs.mobs);
            b.setMessage(mobsLabel());
            status = prefs.mobs ? "mobs, fels, wither doors and keys on the next floor" : "no mobs on the next floor";
        }).bounds(bx, by, wMobs, 20).build());
        bx += wMobs + gap;

        addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Play"), b -> play())
                .bounds(bx, by, cx + cw - bx, 20).primary().build());

        refilter();
        rebuildOccupancy();
    }

    /** The room list, filtered by the search box and sorted so puzzles and specials are easy to find. */
    private void refilter() {
        listed.clear();
        String q = search == null ? "" : search.getValue().trim().toLowerCase(Locale.ROOT);
        if (panel == Panel.MAPS) {
            history.clear();
            for (SimMapHistory.Entry e : SimMapHistory.entries()) {
                String title = historyTitle(e);
                if (q.isEmpty() || title.toLowerCase(Locale.ROOT).contains(q)
                        || e.dateText().contains(q)) {
                    history.add(e);
                    listed.add(title);
                }
            }
            return;
        }
        listedWithDatabase = RoomDatabase.isReady();
        roomTotal = 0;
        for (String name : RoomLibrary.names()) {
            RoomLibrary.Room r = RoomLibrary.get(name);
            if (r == null || !r.usable()) continue;
            roomTotal++;
            if (!SimRoomFilters.listMatches(name)) continue;
            if (!q.isEmpty()) {
                String type = SimFloorGen.typeOf(name).toLowerCase(Locale.ROOT);
                if (!name.toLowerCase(Locale.ROOT).contains(q) && !type.contains(q)) continue;
            }
            listed.add(name);
        }
        listed.sort(String.CASE_INSENSITIVE_ORDER);
    }

    private void rebuildOccupancy() {
        drawnPlan = null;
        if (generated == null && !placements.isEmpty()) {
            SimFloorGen.Planned quiet = SimFloorGen.planExplicit(placements, true);
            drawnPlan = quiet == null ? null : quiet.decoded();
        }
        occupiedBy.clear();
        for (Map.Entry<Integer, String> e : placements.entrySet()) {
            int[] size = footprintOf(e.getValue(), rotations.getOrDefault(e.getKey(), 0));
            int ax = e.getKey() % GRID;
            int az = e.getKey() / GRID;
            for (int dx = 0; dx < size[0]; dx++) {
                for (int dz = 0; dz < size[1]; dz++) {
                    int x = ax + dx;
                    int z = az + dz;
                    if (x < GRID && z < GRID) {
                        occupiedBy.put(z * GRID + x, e.getKey());
                    }
                }
            }
        }
    }

    /** Footprint in ROOM CELLS, read from the capture - the same measure the builder plans against. */
    private static int[] footprintOf(String name, int rotation) {
        RoomLibrary.Room r = RoomLibrary.get(name);
        if (r == null) return new int[]{1, 1};
        // A quarter turn swaps the axes, exactly as RoomPlacer.rotateLocal does when it pastes.
        return rotation == 90 || rotation == 270
                ? new int[]{tiles(r.sizeZ), tiles(r.sizeX)}
                : new int[]{tiles(r.sizeX), tiles(r.sizeZ)};
    }

    /** Same inverse of {@link RoomLibrary#footprint} the builder uses - they must not disagree. */
    private static int tiles(int size) { return Math.max(1, (size - 1) / (RoomLibrary.TILE + 1)); }

    /** Color per room type, so a floor reads at a glance the way the live map does. */
    private static int colourFor(String name) {
        return switch (SimFloorGen.typeOf(name)) {
            case "ENTRANCE" -> 0xFF1F8B3A;
            case "BLOOD" -> 0xFFB23030;
            case "PUZZLE" -> 0xFF7B2D8E;
            case "FAIRY" -> 0xFFD05A9E;
            case "TRAP" -> 0xFFD08A16;
            case "CHAMPION" -> 0xFFB58A2B;
            case "RARE" -> 0xFF2E5FA3;
            default -> 0xFF6B4A2F;
        };
    }

    private boolean canPlace(String name, int slot) {
        int[] size = footprintOf(name, 0);
        int ax = slot % GRID;
        int az = slot / GRID;
        if (ax + size[0] > floor.across || az + size[1] > floor.down) return false;
        for (int dx = 0; dx < size[0]; dx++) {
            for (int dz = 0; dz < size[1]; dz++) {
                if (occupiedBy.containsKey((az + dz) * GRID + ax + dx)) return false;
            }
        }
        return true;
    }

    /** A Load row's first line, what search matches. */
    private static String historyTitle(SimMapHistory.Entry e) { return e.title(); }

    /** Puts a floor from the Load list back on the grid, at its own floor size, ready for Play. */
    private void loadEntry(SimMapHistory.Entry e) {
        planStale();
        clearRotations();
        pinned.clear();
        placements.clear();
        int lost = 0;
        for (SimFloorGen.Floor f : SimFloorGen.Floor.values()) {
            if (f.code.equals(e.floorCode())) {
                floor = f;
            }
        }
        if (e.generated()) {
            MapCode.Decoded decoded;
            try {
                decoded = MapCode.decode(e.code());
            } catch (RuntimeException ex) {
                decoded = null;
            }
            if (decoded == null) {
                status = "could not read that floor";
                return;
            }
            showPlan(new SimFloorGen.Planned(decoded, e.code(), e.puzzles(), -1, 0, List.of(), List.of(), List.of(),
                    null));
        } else {
            int dropped = 0;
            for (Map.Entry<Integer, String> c : e.cells().entrySet()) {
                RoomLibrary.Room r = RoomLibrary.get(c.getValue());
                if (r == null || !r.usable()) {
                    dropped++;
                    continue;
                }
                placements.put(c.getKey(), c.getValue());
                pinned.put(c.getKey(), c.getValue());
            }
            rebuildOccupancy();
            lost = dropped;
        }
        panel = Panel.ROOMS;
        scroll = 0;
        status = lost > 0 ? "loaded - " + lost + " room(s) are no longer captured"
                : "loaded " + historyTitle(e) + " from " + e.dateText();
        rebuildWidgets();   // the grid's size follows the floor it was played on
    }

    /** A slider value, or a fresh draw from {@code min..max} when that value is {@link SimSlider#RANDOM}. */
    private static int roll(int value, int min, int max) {
        return value == SimSlider.RANDOM
                ? min + java.util.concurrent.ThreadLocalRandom.current().nextInt(max - min + 1)
                : value;
    }

    /** Forget the generated plan once the grid no longer shows it (Play builds the plan when there is one). */
    private void planStale() { generated = null; }

    /** The Puzzles slider's top: what this floor holds at the Rooms to blood set, or at its longest when that is Random. */
    private int puzzlesTop() {
        return floor.maxPuzzles(roomsToBlood == SimSlider.RANDOM ? floor.maxRoomsToBlood() : roomsToBlood);
    }

    /** Brings both slider values within this floor's limits (Random stays Random). */
    private void clampSliders() {
        if (roomsToBlood != SimSlider.RANDOM) {
            roomsToBlood = Math.min(roomsToBlood, floor.maxRoomsToBlood());
        }
        if (puzzleCount != SimSlider.RANDOM) {
            puzzleCount = Math.min(puzzleCount, puzzlesTop());
        }
    }

    /** The floor button moved: the grid becomes that rectangle, rooms outside it come off, and a generated floor is re-laid at once. */
    private void floorChanged() {
        clampSliders();
        int before = pinned.size();
        pinned.keySet().removeIf(key -> {
            int[] fp = footprintOf(pinned.get(key), 0);
            return key % GRID + fp[0] > floor.across || key / GRID + fp[1] > floor.down;
        });
        int dropped = before - pinned.size();
        for (Integer key : new ArrayList<>(placements.keySet())) {
            int[] fp = footprintOf(placements.get(key), rotations.getOrDefault(key, 0));
            if (key % GRID + fp[0] > floor.across || key / GRID + fp[1] > floor.down) {
                placements.remove(key);
                rotations.remove(key);
            }
        }
        if (generated != null) {
            preview();
            if (dropped > 0) {
                status = "took off " + dropped + " room(s) outside " + floor.label + " · " + status;
            }
            return;
        }
        rebuildOccupancy();
        status = floor.label + ": " + floor.across + "x" + floor.down
                + (dropped > 0 ? " · took off " + dropped + " room(s) outside it" : "");
    }

    /** Forget the rotations too - they belong to the plan that is being dropped. */
    private void clearRotations() { rotations.clear(); }

    /** Lays out a floor and puts it on the grid; nothing is built. */
    private void preview() {
        clampSliders();
        int blood = roll(roomsToBlood, SimFloorGen.MIN_ROOMS_TO_BLOOD, floor.maxRoomsToBlood());
        int puzzles = roll(puzzleCount, SimFloorGen.MIN_PUZZLES, floor.maxPuzzles(blood));
        // Placed rooms go in as pins. Filters narrow the pool; SimFloorGen keeps Entrance/Blood/Fairy/Trap and pins regardless.
        SimFloorGen.Planned planned = SimFloorGen.plan(floor, puzzles, blood, pinned,
                SimRoomFilters.isDefault() ? null : SimRoomFilters::generatorAllows);
        if (planned == null) {
            status = "could not lay out that floor";   // plan() has already said why, in chat
            return;
        }
        showPlan(planned);
        String pins = "";
        if (!planned.unusedPins().isEmpty()) {
            pins = " · dropped " + planned.unusedPins().size() + " pin(s)";
        } else if (!planned.keptPins().isEmpty()) {
            pins = " · kept " + planned.keptPins().size();
        }
        // Kept short: it sits under the grid. Puzzles are those placed, not the slider's ask.
        status = planned.decoded().nameTable().length + " rooms · " + planned.placedPuzzles() + " puzzles · blood "
                + planned.bloodDistance() + pins;
        // A filter note goes first: the status line is trimmed to the space under the grid.
        String note = planned.filterNote();
        if (note == null && (planned.placedPuzzles() < puzzles || planned.bloodDistance() != blood)) {
            status = "short of the sliders (" + puzzles + " puzzles, " + blood + " to blood) · " + status;
        }
        if (note != null && !"filtered".equals(note)) {
            status = note + " · " + status;
        } else if (note != null) {
            status = "filtered · " + status;
        }
    }

    /** Puts a laid-out floor on the grid as the plan Play builds - a fresh Generate, or one from the Load list. */
    private void showPlan(SimFloorGen.Planned planned) {
        generated = planned;
        placements.clear();   // `pinned` is deliberately NOT cleared: Clear restores it
        rotations.clear();
        var decoded = planned.decoded();
        java.util.Set<Integer> anchored = new java.util.HashSet<>();
        // Room ids are per placement, so the first cell with an id in reading order is its top-left.
        for (int gz = 0; gz < GRID; gz++) {
            for (int gx = 0; gx < GRID; gx++) {
                int cell = (gz * 2) * com.killer560.hub.livemap.DungeonLayout.GRID + (gx * 2);
                int id = decoded.cellRoom()[cell];
                if (id == MapCode.NO_ROOM || id < 0 || id >= decoded.nameTable().length
                        || !anchored.add(id)) {
                    continue;
                }
                placements.put(gz * GRID + gx, decoded.nameTable()[id]);
                rotations.put(gz * GRID + gx, decoded.cellRotation()[cell]);
            }
        }
        rebuildOccupancy();
    }

    private static Component mobsLabel() {
        return Component.literal("Mobs: " + (SimMobFloor.isEnabled() ? "\u00a7aOn" : "\u00a77Off"));
    }

    private void play() {
        // A generated plan wins over the drawing, because it carries rotations the drawing cannot.
        if (generated != null) {
            if (SimFloorGen.unreachable(generated.decoded()) > 0) {
                status = "not built: some rooms cannot be reached from the Entrance";
                return;
            }
            String code = generated.code();
            SimState.setFloorLabel(floor.code);
            SimMapHistory.recordGenerated(floor.code, floor.label, code, generated.decoded().nameTable().length,
                    generated.placedPuzzles());
            SimWorld.open(this.minecraft, code, c -> SimBuilder.build(c, code), "Generating " + floor.label);
            return;
        }
        if (placements.isEmpty()) {
            status = "press Generate, or place a room first";
            return;
        }
        Map<Integer, String> drawing = new LinkedHashMap<>(placements);
        String labelWas = SimState.floorLabel();
        SimState.setFloorLabel(floor.code);
        int built = SimFloorGen.buildExplicit(this.minecraft, placements);
        if (built <= 0) {
            SimState.setFloorLabel(labelWas);
        }
        if (built == -2) {
            status = "not built: some rooms cannot be reached (the Entrance, Blood, puzzles and traps have one door)";
        }
        if (built > 0) {
            int puzzles = 0;
            for (String name : drawing.values()) {
                puzzles += "PUZZLE".equals(SimFloorGen.typeOf(name)) ? 1 : 0;
            }
            SimMapHistory.recordDrawn(floor.code, floor.label, drawing, puzzles);
            McCompat.setScreen(this.minecraft, null);
        }
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        if (listBar.press(mx, my)) {
            scroll = listBar.value();
            return true;
        }

        int slot = slotAt(mx, my);
        if (slot >= 0) {
            if (com.killer560.hub.compat.McInput.button(event) == 1) {
                Integer anchor = occupiedBy.get(slot);
                if (anchor != null) {
                    planStale();
                    rotations.remove(anchor);
                    pinned.remove(anchor);
                    status = "removed " + placements.remove(anchor);
                    rebuildOccupancy();
                }
                return true;
            }
            if (selected == null) {
                status = "pick a room from the list first";
                return true;
            }
            Integer anchor = occupiedBy.get(slot);
            if (anchor != null) {
                planStale();
                rotations.remove(anchor);
                pinned.remove(anchor);
                placements.remove(anchor);
                rebuildOccupancy();
            }
            if (canPlace(selected, slot)) {
                planStale();
                rotations.remove(slot);   // placed by hand, so rotation 0
                placements.put(slot, selected);
                pinned.put(slot, selected);
                rebuildOccupancy();
                status = "placed " + selected;
                // A one-door room: refuse it when every neighbor is one too.
                if (drawnPlan != null && SimFloorLayout.isDeadEnd(selected, SimFloorGen.typeOf(selected))) {
                    int room = java.util.Arrays.asList(drawnPlan.nameTable()).indexOf(selected);
                    if (room >= 0 && SimFloorGen.doorsOf(drawnPlan, room) == 0) {
                        placements.remove(slot);
                        pinned.remove(slot);
                        rebuildOccupancy();
                        status = selected + " would have no door: it needs an ordinary room next to it";
                    }
                }
            } else {
                int[] s = footprintOf(selected, 0);
                status = selected + " needs " + s[0] + "x" + s[1] + " free cells here";
            }
            return true;
        }

        int top = listTop();
        int bottom = listBottom();
        if (mx >= listX && mx < listX + listW && my >= top && my < bottom) {
            int row = (int) ((my - top + scroll) / ROW_H);
            if (row >= 0 && row < listed.size()) {
                if (panel == Panel.MAPS) {
                    if (com.killer560.hub.compat.McInput.button(event) == 1) {
                        SimMapHistory.remove(history.get(row));
                        refilter();
                        status = "deleted that floor from the list";
                    } else {
                        loadEntry(history.get(row));
                    }
                } else {
                    selected = listed.get(row);
                    status = "selected " + selected;
                }
            }
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        if (listBar.drag(event.y())) {
            scroll = listBar.value();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        return listBar.release() || super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        if (mouseX >= listX) {
            int visible = listBottom() - listTop();
            int max = Math.max(0, listed.size() * ROW_H - visible);
            scroll = Math.max(0, Math.min(max, scroll - (int) (dy * ROW_H)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, dx, dy);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        themedBounds = new int[]{panelX, panelY, panelW, panelH};
        nav.drawFrame(g, this.width, this.height);
        // The type filters read the room database; rebuild a list built before it loaded.
        if (!listedWithDatabase && panel == Panel.ROOMS && RoomDatabase.isReady()) {
            refilter();
        }
        ScreenChrome.text(g, fit(floor.label + "  ·  " + floor.across + " x " + floor.down + " rooms",
                floor.label, areaSize), areaX, nav.contentY + 5, MenuStyle.DIM);
        drawGrid(g, mouseX, mouseY);
        drawList(g, mouseX, mouseY);

        // Under the grid, fitted to the width before the list so it never runs under it; a narrow page's list stops above it.
        ScreenChrome.text(g, fit(status.isEmpty()
                        ? "click a room, then a cell · right-click a cell to remove"
                        : status,
                status.isEmpty() ? "click a room, then a cell" : null,
                narrow() ? nav.contentW : listX - 8 - areaX), areaX, narrow() ? listBottom() + 4 : areaY + areaSize + 4, MenuStyle.DIM);
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    /** The longest of {@code full} / {@code shorter} (nullable) that fits {@code maxWidth}, ellipsized if neither does. */
    private String fit(String full, String shorter, int maxWidth) {
        if (maxWidth <= 0 || this.font.width(full) <= maxWidth) return full;
        return MenuStyle.ellipsize(shorter != null ? shorter : full, maxWidth);
    }

    /** A page too narrow for the status line to stand beside the list. */
    private boolean narrow() { return nav.contentW < 380; }

    /** The narrowest pages: the floor's settings take two rows. */
    private boolean twoRows() { return nav.contentW < 250; }

    /** The lowest pixel the room list may use, derived from the button rows. */
    private int listBottom() { return rowAY() - 8 - (narrow() ? 12 : 0); }

    /** The top of the grid and of the room list: under the search row. Read by the testkit. */
    public int listTop() { return nav.contentY + 24; }

    /** The y of the upper button row (floor, sliders, Generate); the last row (Clear, Load, Mobs, Play) ends the page. */
    private int rowAY() { return nav.contentBottom - 20 - (twoRows() ? 48 : 24); }

    /**
     * Lays the grid out in grid units of {@link #gk} whole screen pixels (a GUI unit is fractional pixels): lines sit
     * {@link #gCell} apart and a room spans its cells' insides less a {@link #gGap} gutter on every side.
     */
    private void layoutGrid(float pixelsPerUnit) {
        gridPx = pixelsPerUnit > 0f ? pixelsPerUnit : 1f;
        gk = Math.max(1, Math.round(gridPx));
        float toGrid = gridPx / gk;
        int ax0 = (int) Math.ceil(areaX * toGrid);
        int ay0 = (int) Math.ceil(areaY * toGrid);
        int size = Math.min((int) Math.floor((areaX + areaSize) * toGrid) - ax0,
                (int) Math.floor((areaY + areaSize) * toGrid) - ay0);
        gCell = Math.max(5, (size - 1) / Math.max(floor.across, floor.down));
        gGap = Math.max(1, Math.round(gCell * 0.08f));
        gx0 = ax0 + Math.max(0, size - (gCell * floor.across + 1)) / 2;
        gy0 = ay0 + Math.max(0, size - (gCell * floor.down + 1)) / 2;
        // GUI-unit values for everything but the grid's own drawing, rounded inward.
        float toUnits = gk / gridPx;
        gridX = (int) Math.ceil(gx0 * toUnits - 1e-4f);
        gridY = (int) Math.ceil(gy0 * toUnits - 1e-4f);
        cell = Math.max(1, (int) Math.floor(gCell * toUnits + 1e-4f));
    }

    /** The slot under a GUI-unit point, or -1 off the floor. */
    private int slotAt(double mx, double my) {
        double kx = mx * gridPx / gk;
        double ky = my * gridPx / gk;
        if (kx < gx0 || ky < gy0) return -1;
        int cx = (int) ((kx - gx0) / gCell);
        int cz = (int) ((ky - gy0) / gCell);
        return cx >= floor.across || cz >= floor.down ? -1 : cz * GRID + cx;
    }

    /** Cells {@code x0..x1-1} by {@code z0..z1-1}'s room box {@code {x0, y0, x1, y1}} in grid units: their insides less
     *  the gutter, straight through the lines between them. */
    private int[] cellsBox(int x0, int z0, int x1, int z1) {
        return new int[]{gx0 + x0 * gCell + 1 + gGap, gy0 + z0 * gCell + 1 + gGap,
                gx0 + x1 * gCell - gGap, gy0 + z1 * gCell - gGap};
    }

    /** Which of a placed room's tiles {@code [dx][dz]} are the room (clipped to the floor): all of its box, except an
     *  L's missing quarter (RoomLShape, the one place that is decided). */
    private boolean[][] tilesOf(int key, String name) {
        int rotation = rotations.getOrDefault(key, 0);
        int[] fp = footprintOf(name, rotation);
        int ax = key % GRID;
        int az = key / GRID;
        int w = Math.max(1, Math.min(floor.across, ax + fp[0]) - ax);
        int h = Math.max(1, Math.min(floor.down, az + fp[1]) - az);
        boolean[][] present = new boolean[w][h];
        for (boolean[] col : present) {
            java.util.Arrays.fill(col, true);
        }
        int[] missing = fp[0] == 2 && fp[1] == 2 ? lMissing(name, rotation) : null;
        if (missing != null && missing[0] < w && missing[1] < h) {
            present[missing[0]][missing[1]] = false;
        }
        return present;
    }

    /** L rooms' missing quarters by "name@rotation"; a 2x2 that is not an L maps to {@link #NOT_L}. */
    private static final Map<String, int[]> L_MISSING = new java.util.HashMap<>();
    private static final int[] NOT_L = new int[0];

    private static int[] lMissing(String name, int rotation) {
        String key = name + "@" + rotation;
        int[] known = L_MISSING.get(key);
        if (known == null) {
            if (!RoomDatabase.isReady()) {
                return null;   // shape unknown yet: drawn whole, asked again next frame
            }
            int[] m = RoomLShape.missingTilePasted(RoomLibrary.get(name), rotation);
            known = m == null ? NOT_L : m;
            L_MISSING.put(key, known);
        }
        return known == NOT_L ? null : known;
    }

    /**
     * A placed room's fills in grid units plus its label box: a rectangle is one box, an L its three cells and two
     * bridges (label on the horizontal pair).
     */
    private List<int[]> roomFills(int key, String name, int[] labelOut) {
        boolean[][] t = tilesOf(key, name);
        int ax = key % GRID;
        int az = key / GRID;
        int w = t.length;
        int h = t[0].length;
        List<int[]> out = new ArrayList<>();
        boolean whole = true;
        for (boolean[] col : t) {
            for (boolean b : col) {
                whole &= b;
            }
        }
        if (whole) {
            int[] b = cellsBox(ax, az, ax + w, az + h);
            out.add(b);
            System.arraycopy(b, 0, labelOut, 0, 4);
            return out;
        }
        for (int dx = 0; dx < w; dx++) {
            for (int dz = 0; dz < h; dz++) {
                if (!t[dx][dz]) continue;
                int[] b = cellsBox(ax + dx, az + dz, ax + dx + 1, az + dz + 1);
                out.add(b);
                if (dx + 1 < w && t[dx + 1][dz]) {
                    out.add(new int[]{b[2], b[1], b[2] + 1 + 2 * gGap, b[3]});
                }
                if (dz + 1 < h && t[dx][dz + 1]) {
                    out.add(new int[]{b[0], b[3], b[2], b[3] + 1 + 2 * gGap});
                }
            }
        }
        int[] label = null;
        for (int dz = 0; dz < h && label == null; dz++) {
            if (w == 2 && t[0][dz] && t[1][dz]) {
                label = cellsBox(ax, az + dz, ax + 2, az + dz + 1);
            }
        }
        System.arraycopy(label != null ? label : out.get(0), 0, labelOut, 0, 4);
        return out;
    }

    private void drawGrid(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int sizeW = gCell * floor.across;
        int sizeH = gCell * floor.down;
        // Grid units of gk whole screen pixels (see layoutGrid).
        float toUnits = gk / gridPx;
        g.pose().pushMatrix();
        g.pose().scale(toUnits, toUnits);
        try {
            GuiRects well = GuiRects.begin(g);
            // The well's border is the outer lines.
            MenuStyle.well(well, gx0, gy0, sizeW + 1, sizeH + 1, MenuStyle.WELL);
            int line = MenuStyle.mix(MenuStyle.WELL, MenuStyle.TXT, 0.10f);
            for (int i = 1; i < floor.across; i++) {
                well.fill(gx0 + i * gCell, gy0 + 1, gx0 + i * gCell + 1, gy0 + sizeH, line);
            }
            for (int i = 1; i < floor.down; i++) {
                well.fill(gx0 + 1, gy0 + i * gCell, gx0 + sizeW, gy0 + i * gCell + 1, line);
            }
            well.submit();
            int[] unused = new int[4];
            GuiRects rooms = GuiRects.begin(g);
            for (Map.Entry<Integer, String> e : placements.entrySet()) {
                int colour = colourFor(e.getValue());
                for (int[] b : roomFills(e.getKey(), e.getValue(), unused)) {
                    rooms.fill(b[0], b[1], b[2], b[3], colour);
                }
            }
            rooms.submit();
            drawDoors(g);
            int hover = slotAt(mouseX, mouseY);
            if (hover >= 0) {
                g.outline(gx0 + (hover % GRID) * gCell, gy0 + (hover / GRID) * gCell, gCell + 1, gCell + 1,
                        MenuStyle.OR);
            }
        } finally {
            g.pose().popMatrix();
        }
        // Labels last, so a door never covers a name. The live map's Room Labels setting picks the text; Off and
        // Checkmarks read as Room Name here.
        List<com.killer560.hub.dungeon.SimHost.MapLabel> labels = new ArrayList<>();
        for (Map.Entry<Integer, String> e : placements.entrySet()) {
            String name = e.getValue();
            // Centered in the room's drawn box (an L: its horizontal pair), converted from grid units.
            int[] b = new int[4];
            roomFills(e.getKey(), name, b);
            float x0 = b[0] * toUnits;
            float y0 = b[1] * toUnits;
            float x1 = b[2] * toUnits;
            float y1 = b[3] * toUnits;
            // Nothing is found in a designer: secrets read 0/N like an unopened room on the live map.
            RoomEntry entry = RoomDatabase.lookupByName(name);
            int secrets = entry == null ? 0 : entry.secrets;
            labels.add(new com.killer560.hub.dungeon.SimHost.MapLabel(name, SimFloorGen.typeOf(name), secrets,
                    entry != null, x0, y0, x1, y1, colourFor(name)));
        }
        labelsDrawn = com.killer560.hub.dungeon.SimHost.map.drawLabels(g, this.font, cell, labels);
    }

    /** A doorway's box {@code {x0, y0, x1, y1}} in grid units for map cell {@code (gx, gz)}: 6/16 of a room's side long (as {@code MapPainter.doorUnits}), spanning the gutter. */
    private int[] doorBox(int gx, int gz, boolean betweenX) {
        int inner = gCell - 1 - 2 * gGap;
        int len = Math.max(1, Math.round(inner * 6f / 16f));
        if ((inner - len) % 2 != 0) {
            len = len + 1 <= inner ? len + 1 : len - 1;
        }
        int along = (inner - len) / 2;
        if (betweenX) {
            int seam = gx0 + ((gx + 1) / 2) * gCell;
            int y = gy0 + (gz / 2) * gCell + 1 + gGap + along;
            return new int[]{seam - gGap, y, seam + 1 + gGap, y + len};
        }
        int seam = gy0 + ((gz + 1) / 2) * gCell;
        int x = gx0 + (gx / 2) * gCell + 1 + gGap + along;
        return new int[]{x, seam - gGap, x + len, seam + 1 + gGap};
    }

    /** The doors the build will cut (from the plan's door cells), colored as the dungeon map colors them. */
    private void drawDoors(GuiGraphicsExtractor g) {
        MapCode.Decoded plan = generated != null ? generated.decoded() : drawnPlan;
        if (plan == null) return;
        int[] doorColors = com.killer560.hub.dungeon.SimHost.map.doorColors();
        // Where a real floor would have wither doors (the sim builds none), worked out once per plan.
        if (plan != witherFor) {
            witherFor = plan;
            witherDoors = SimWitherDoors.compute(plan.cellRoom(), plan.cellDoor(), plan.nameTable());
        }
        int big = GRID * 2 - 1;
        for (int gz = 0; gz < big; gz++) {
            for (int gx = 0; gx < big; gx++) {
                boolean betweenX = gx % 2 == 1 && gz % 2 == 0;
                boolean betweenZ = gx % 2 == 0 && gz % 2 == 1;
                if (!betweenX && !betweenZ) continue;
                int idx = gz * com.killer560.hub.livemap.DungeonLayout.GRID + gx;
                if (idx >= plan.cellDoor().length) continue;
                int type = plan.cellDoor()[idx];
                if (type == com.killer560.hub.livemap.DungeonLayout.DOOR_NONE) continue;
                boolean theoretical = idx < witherDoors.length && witherDoors[idx];
                boolean normal = type == com.killer560.hub.livemap.DungeonLayout.DOOR_NORMAL && !theoretical;
                int colour = theoretical ? doorColors[0] : switch (type) {
                    case com.killer560.hub.livemap.DungeonLayout.DOOR_WITHER -> doorColors[0];
                    case com.killer560.hub.livemap.DungeonLayout.DOOR_BLOOD -> doorColors[1];
                    case com.killer560.hub.livemap.DungeonLayout.DOOR_ENTRANCE -> doorColors[2];
                    default -> 0xFF8A6A48;
                };
                boolean wither = type == com.killer560.hub.livemap.DungeonLayout.DOOR_WITHER || theoretical;
                if (wither) {
                    colour = 0xFF000000;
                } else if (type == com.killer560.hub.livemap.DungeonLayout.DOOR_BLOOD) {
                    colour = 0xFFB23030;
                } else if (normal) {
                    colour = connectorColour(plan, gx, gz, betweenX);
                }
                int[] box = doorBox(gx, gz, betweenX);
                int bx0 = box[0];
                int by0 = box[1];
                int bx1 = box[2];
                int by1 = box[3];
                g.fill(bx0, by0, bx1, by1, colour);
                if (wither) {
                    // A light-gray rim so a black door reads against the dark gap.
                    g.outline(bx0, by0, bx1 - bx0, by1 - by0, 0xFFB0B0B0);
                }
            }
        }
    }

    /** MapPainter.connectorColor's rule for the designer's palette: the joined room with the best type priority. */
    private static int connectorColour(MapCode.Decoded plan, int gx, int gz, boolean betweenX) {
        int best = Integer.MAX_VALUE;
        int colour = 0xFF6B4A2F;
        for (int side = 0; side < 2; side++) {
            int nx = betweenX ? gx + (side == 0 ? -1 : 1) : gx;
            int nz = betweenX ? gz : gz + (side == 0 ? -1 : 1);
            int idx = nz * com.killer560.hub.livemap.DungeonLayout.GRID + nx;
            if (nx < 0 || nz < 0 || idx >= plan.cellRoom().length) continue;
            int id = plan.cellRoom()[idx];
            if (id < 0 || id >= plan.nameTable().length) continue;
            String name = plan.nameTable()[id];
            int prio = com.killer560.hub.dungeon.SimHost.map.typePriority(SimFloorGen.typeOf(name));
            if (prio < best) {
                best = prio;
                colour = colourFor(name);
            }
        }
        return colour;
    }

    private void drawList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int top = listTop();
        int bottom = listBottom();
        ScreenChrome.well(g, listX - 1, top - 1, listW + 2, bottom - top + 2);
        g.enableScissor(listX, top, listX + listW, bottom);
        for (int i = 0; i < listed.size(); i++) {
            int y = top + i * ROW_H - scroll;
            if (y + ROW_H < top || y > bottom) continue;
            String name = listed.get(i);
            boolean isSelected = panel == Panel.ROOMS && name.equals(selected);
            boolean hover = mouseX >= listX && mouseX < listX + listW && mouseY >= y && mouseY < y + ROW_H;
            if (isSelected || hover) {
                GuiRects rr = GuiRects.begin(g);
                ScreenChrome.row(rr, listX, y, listX + listW - listX, ROW_H, hover, isSelected, false);
                rr.submit();
            }
            if (panel == Panel.MAPS) {
                SimMapHistory.Entry e = history.get(i);
                g.fill(listX + 3, y + 3, listX + 7, y + ROW_H - 3, MenuStyle.OR);
                // The date sits right of the first line; the title is ellipsized short of it.
                String date = e.dateText();
                int dateX = listX + listW - 6 - this.font.width(date);
                MenuStyle.text(g, MenuStyle.ellipsize(name, dateX - 8 - (listX + 10)), listX + 10, y + ROW_TEXT1,
                        MenuStyle.TXT);
                MenuStyle.text(g, date, dateX, y + ROW_TEXT1, MenuStyle.OR);
                // Puzzles are -1 for a migrated saved design.
                String counts = e.rooms() + " rooms" + (e.puzzles() >= 0 ? "  ·  " + e.puzzles() + " puzzles" : "");
                MenuStyle.text(g, fit(counts + "  ·  right-click to delete", counts, listW - 16),
                        listX + 10, y + ROW_TEXT2, MenuStyle.DIM);
                continue;
            }
            g.fill(listX + 3, y + 3, listX + 7, y + ROW_H - 3, colourFor(name));
            MenuStyle.text(g, MenuStyle.ellipsize(name, listW - 16), listX + 10, y + ROW_TEXT1,
                    isSelected ? MenuStyle.OR : MenuStyle.TXT);
            RoomEntry entry = RoomDatabase.lookupByName(name);
            String sub = SimFloorGen.typeOf(name).toLowerCase(Locale.ROOT);
            if (entry != null) {
                sub += "  ·  " + (entry.shape == null ? "?" : entry.shape)
                        + "  ·  " + entry.secrets + " secrets";
            }
            MenuStyle.text(g, MenuStyle.ellipsize(sub, listW - 16), listX + 10, y + ROW_TEXT2, MenuStyle.DIM);
        }
        g.disableScissor();
        listBar.frame(mouseX, mouseY);
        listBar.draw(g, 0, listX + listW, top, bottom - top, scroll, listed.size() * ROW_H, bottom - top);
        if (listed.isEmpty()) {
            String empty = panel == Panel.MAPS
                    ? (searchText.isBlank() ? "no floors yet - Generate, then Play" : "no floors match")
                    : !SimRoomFilters.isDefault() ? "no rooms match the filters" : "no rooms match";
            MenuStyle.text(g, empty, listX + 8, top + 8, MenuStyle.DIM);
        }
    }

    @Override
    public void onClose() { McCompat.setScreen(this.minecraft, parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
