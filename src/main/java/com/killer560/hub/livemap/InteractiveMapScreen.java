package com.killer560.hub.livemap;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.scorecalc.ScoreCalculatorFeature;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.List;

/**
 * The Interactive Map screen: room layout, current-room highlight, hover brighten + outline, clicks that teleport-path (cheat builds),
 * player heads/arrows with names and class colors, hover tooltips and a legend. The map is a fixed size: no scroll, drag or zoom. No world dim/blur.
 */
public class InteractiveMapScreen extends Screen implements com.killer560.hub.gui.MenuThemedScreen {

    /** The Theme setting this screen's chrome follows (ScreenThemes; "Theme Default" = the menu's theme). The map itself keeps the live map's own palette. */
    public static final String THEME_ID = "interactivemap";

    @Override
    public String themeId() {
        return THEME_ID;
    }

    /** {x, y, w, h} of the themed panel as last drawn (the testkit samples it). */
    private int[] themedBounds = new int[4];

    @Override
    public int[] themedPanelBounds() {
        return themedBounds.clone();
    }

    /** Wide enough that the longest swatch label ("Entrance") fits its half-width column and a key name shares a row with its action. */
    private static final int LEGEND_W = 132;
    // The chrome's colors: the theme's, read each frame from MenuStyle after MenuStyle.use(). Hover tooltips keep fixed ones.
    private static final int LIGHT_ORANGE = 0xFFFFA040;
    /** The map's canvas, the same on every theme (the room palette is drawn for it). */
    private static final int MAP_CANVAS = 0xD00D0D0D;
    private static final int DIM = 0xFF9A8C80;

    private static int accent() {
        return MenuStyle.OR;
    }

    private static int accentSoft() {
        return MenuStyle.LIGHT ? MenuStyle.OR2
                : MenuStyle.OR_LIGHT;
    }

    private static int text() {
        return MenuStyle.TXT;
    }

    private static int dim() {
        return MenuStyle.DIM;
    }

    // Room/door colors, the 16/4 layout, checkmarks and player markers live in MapPainter, shared with the HUD map.

    private final boolean openedByKey;
    private int pressButton = -1;
    /** Last cursor position this screen was rendered with: a bound KEY press carries no coordinates, so it acts on whatever the cursor is over. -1 until the first frame. */
    private int cursorX = -1;
    private int cursorY = -1;

    public InteractiveMapScreen(boolean openedByKey) {
        super(Component.literal("Interactive Map"));
        this.openedByKey = openedByKey;
    }

    boolean openedByKey() {
        return openedByKey;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // The reference opens the map with background = false: keep the world visible, no blur or dim.
    }

    private boolean legendBeside() {
        return width >= 320;
    }

    /** Fixed panel the map lives in: {x0, y0, x1, y1}. */
    private int[] panel() {
        int legend = legendBeside() ? LEGEND_W + 8 : 0;
        int size = (int) Math.min(Math.min(height - 24, width - legend - 24), MapPainter.MAP_UNITS * basePpu() + 12);
        size = Math.max(60, size);
        int x0 = (width - legend - size) / 2;
        int y0 = (height - size) / 2;
        return new int[]{x0, y0, x0 + size, y0 + size};
    }

    private float basePpu() {
        return LiveMapConfig.getInstance().getMapScale() * 0.5f;
    }

    /**
     * Pixels per map unit. The panel is sized for {@link MapPainter#MAP_UNITS} (F7's 6x6) and the floor being played is
     * blown up to fill it ({@link MapPainter#floorFit}, as the HUD map), never re-fit to the rooms revealed so far. Every
     * screen-to-cell conversion goes through this and the two origins below.
     */
    private float ppu() {
        int[] p = panel();
        float fit = (p[2] - p[0] - 12) / (float) MapPainter.MAP_UNITS;
        refreshFit();
        return Math.min(basePpu(), fit) * fitScale;
    }

    /** The grid extent and the floor-fit scale, recomputed once a client tick (each walks all 121 cells); hover, click and drawing all read this one copy. */
    private int fitTick = Integer.MIN_VALUE;
    private int[] fitExtent = {0, 0, MapPainter.MAP_UNITS, MapPainter.MAP_UNITS};
    private float fitScale = 1f;

    private void refreshFit() {
        int tick = LiveMapFeature.tickCount();
        if (tick != fitTick) {
            fitTick = tick;
            List<LiveMapFeature.RoomGroup> groups = LiveMapFeature.groupsView();
            fitExtent = MapPainter.gridExtent(groups);
            fitScale = MapPainter.floorFit(groups)[0];
        }
    }

    /** The shown part of the grid ({@link MapPainter#gridExtent}) is centered in the panel (a sim floor not starting at slot 0 is shifted back). This is the origin of grid unit 0, which {@link #cellAt} and every drawing call measure from. */
    private float originX() {
        int[] p = panel();
        float ppu = ppu();
        int[] e = fitExtent;
        return (p[0] + p[2]) / 2f - (e[0] + e[2] / 2f) * ppu;
    }

    private float originY() {
        int[] p = panel();
        float ppu = ppu();
        int[] e = fitExtent;
        return (p[1] + p[3]) / 2f - (e[1] + e[3] / 2f) * ppu;
    }

    /** @return grid index of the cell under a screen point, or -1. */
    private int cellAt(double mouseX, double mouseY) {
        // The strip between two tiles of one room is that room's nearest tile (LiveMapFeature.mapCellAt), for hover and press alike.
        return InteractiveMapFeature.mapCellAt((mouseX - originX()) / ppu(), (mouseY - originY()) / ppu());
    }

    /** The map-unit point under the cursor, or null off the panel - what a bound KEY press acts on. */
    double[] unitsUnderCursor() {
        if (cursorX < 0 || !inside(panel(), cursorX, cursorY)) {
            return null;
        }
        return new double[]{(cursorX - originX()) / ppu(), (cursorY - originY()) / ppu()};
    }

    /** The grid cell the cursor is over right now, or -1 when off the panel or nothing has rendered yet. See {@link #cursorX}. */
    int cellUnderCursor() {
        return cursorX < 0 || !inside(panel(), cursorX, cursorY) ? -1 : cellAt(cursorX, cursorY);
    }

    /** The Interactive Map (cheat) always paints the whole scanned floor (Funny Map is the HUD's setting): its pathing needs every room, and a click on an undrawn room could not be aimed. */
    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        boolean before = MapPainter.beginFullScan();
        try {
            extractMap(graphics, mouseX, mouseY, partialTick);
        } finally {
            MapPainter.endFullScan(before);
        }
    }

    private void extractMap(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        Minecraft client = Minecraft.getInstance();
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        cursorX = mouseX;
        cursorY = mouseY;
        int[] p = panel();
        // The map's frame in the theme: the menu frame's ring and a recessed edge. The canvas stays the map's own dark on every theme (a Light one washed out the colors).
        MenuStyle.use();
        com.killer560.hub.hud.GuiRects frame = com.killer560.hub.hud.GuiRects.begin(graphics);
        frame.outline(p[0] - 2, p[1] - 2, p[2] - p[0] + 4, p[3] - p[1] + 4, MenuStyle.FRAME_RING);
        frame.outline(p[0] - 1, p[1] - 1, p[2] - p[0] + 2, p[3] - p[1] + 2, MenuStyle.BLACK);
        frame.fill(p[0], p[1], p[2], p[3], MAP_CANVAS);
        frame.submit();
        float ox = originX();
        float oy = originY();
        float ppu = ppu();

        List<LiveMapFeature.RoomGroup> groups = LiveMapFeature.groupsView();
        int hoveredCell = inside(p, mouseX, mouseY) ? cellAt(mouseX, mouseY) : -1;
        LiveMapFeature.RoomGroup hoveredRoom = MapInference.roomAt(hoveredCell);
        int hoveredDoor = hoveredCell >= 0 && hoveredRoom == null && MapPainter.isDoorCell(hoveredCell) ? hoveredCell : -1;
        // A reported room only occupies a cell local scanning has no claim on, so it never disagrees with hoveredRoom/hoveredDoor.
        PartyMapIntel.ReportedRoom hoveredReported = hoveredCell >= 0 && hoveredRoom == null && hoveredDoor < 0
                ? PartyMapIntel.reportedRoomAt(hoveredCell) : null;
        DungeonLayout layout = DungeonLayout.current();

        graphics.enableScissor(p[0], p[1], p[2], p[3]);
        try {
            MapPainter.drawDoors(graphics, layout, cfg, ox, oy, ppu, hoveredDoor);
            MapPainter.drawReportedDoors(graphics, cfg, ox, oy, ppu);
            // Every room into ONE render-state element, as the HUD map does (hud/GuiRects: rooms never overlap).
            com.killer560.hub.hud.GuiRects roomRects = com.killer560.hub.hud.GuiRects.begin(graphics);
            for (int gid = 0; gid < groups.size(); gid++) {
                MapPainter.drawRoom(roomRects, groups.get(gid), gid, MapPainter.roomColor(groups.get(gid), cfg),
                        ox, oy, ppu);
            }
            roomRects.submit();
            MapInference.draw(graphics, cfg, ox, oy, ppu);
            PredictedLayout.draw(graphics, cfg, ox, oy, ppu);
            if (hoveredRoom != null) {
                drawHoveredTile(graphics, hoveredRoom, hoveredCell, cfg, ox, oy, ppu);
            }
            // Teammate-reported rooms this client has not scanned: display only, not a click/teleport/hover-route target (unverified).
            for (PartyMapIntel.ReportedRoom rr : PartyMapIntel.reportedRoomsView()) {
                MapPainter.drawReportedRoom(graphics, rr, cfg, ox, oy, ppu);
            }
            MapPainter.drawEtherwarpPath(graphics, cfg, ox, oy, ppu);
            MapPainter.drawLabels(graphics, font, cfg.getRoomLabels(), cfg, ox, oy, ppu);
            for (PartyMapIntel.ReportedRoom rr : PartyMapIntel.reportedRoomsView()) {
                MapPainter.drawReportedLabel(graphics, font, cfg.getRoomLabels(), cfg, rr, ox, oy, ppu);
            }
            PredictedRoomsPainter.draw(graphics, font, cfg, ox, oy, ppu);
            MiniBossMapMarker.draw(graphics, ox, oy, ppu);
            List<InteractiveMapFeature.MapPlayer> players = InteractiveMapFeature.playersCached(client);
            InteractiveMapFeature.MapPlayer hoveredPlayer = null;
            boolean names = cfg.getPlayerNames() == 2 || (cfg.getPlayerNames() == 1 && holdingLeap(client));
            for (int i = players.size() - 1; i >= 0; i--) {
                InteractiveMapFeature.MapPlayer mp = players.get(i);
                if (MapPainter.drawMarker(graphics, font, mp, cfg, ox, oy, ppu, 1f, cfg.isClassBorderColour(),
                        names && !mp.self(), mouseX, mouseY)) {
                    hoveredPlayer = mp;
                }
            }
            if (hoveredPlayer != null) {
                List<Component> lines = new ArrayList<>();
                lines.add(Component.literal(hoveredPlayer.name()).withColor(hoveredPlayer.dungeonClass() != null
                        ? hoveredPlayer.dungeonClass().color() & 0xFFFFFF : 0xFFFFFF));
                if (hoveredPlayer.dungeonClass() != null) {
                    lines.add(Component.literal(hoveredPlayer.dungeonClass().displayName()).withColor(DIM & 0xFFFFFF));
                }
                graphics.setComponentTooltipForNextFrame(font, lines, mouseX, mouseY);
            } else if (hoveredRoom != null) {
                graphics.setComponentTooltipForNextFrame(font, roomTooltip(hoveredRoom), mouseX, mouseY);
            } else if (hoveredDoor >= 0) {
                graphics.setComponentTooltipForNextFrame(font, doorTooltip(layout, hoveredDoor), mouseX, mouseY);
            } else if (hoveredReported != null) {
                graphics.setComponentTooltipForNextFrame(font, reportedRoomTooltip(hoveredReported), mouseX, mouseY);
            }
        } finally {
            graphics.disableScissor();
        }
        drawLegend(graphics, p, cfg);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private static boolean inside(int[] p, double x, double y) {
        return x >= p[0] && y >= p[1] && x < p[2] && y < p[3];
    }

    /**
     * Lights up only the QUARTER of the room under the cursor, the one tile a click there will path into. The tile is chosen
     * as {@code InteractiveMapFeature}'s click chooses it (the room tile under the cursor, or the main tile on a connector
     * strip); a 1x1 room lights up whole.
     */
    private void drawHoveredTile(GuiGraphicsExtractor graphics, LiveMapFeature.RoomGroup group, int cell,
                                 LiveMapConfig cfg, float ox, float oy, float ppu) {
        int g = LiveMapFeature.GRID;
        int gx = cell % g;
        int gz = cell / g;
        int tile = gx % 2 == 0 && gz % 2 == 0 ? cell : group.mainIdx;
        int tx = tile % g;
        int tz = tile / g;
        // The Blood Room drawn before it is known has no cells of its own: -1 would match every unknown cell around it.
        int gid = group.entry == MapInference.BLOOD ? -2 : LiveMapFeature.groupIdAt(tile);
        // The strip joining this tile to the room's next one is real floor, so the hovered tile takes the half of each such
        // strip on its side (and the quarter of a 2x2's middle when both its strips are the room's); the next tile's hover
        // takes the other half. The white edge goes only along the room's outside, never across its floor.
        boolean west = tx > 0 && LiveMapFeature.groupIdAt(tile - 1) == gid;
        boolean east = tx < g - 1 && LiveMapFeature.groupIdAt(tile + 1) == gid;
        boolean north = tz > 0 && LiveMapFeature.groupIdAt(tile - g) == gid;
        boolean south = tz < g - 1 && LiveMapFeature.groupIdAt(tile + g) == gid;
        float half = MapPainter.cellSize(1) / 2f;
        float ux0 = MapPainter.cellPos(tx);
        float uz0 = MapPainter.cellPos(tz);
        float ux1 = ux0 + MapPainter.cellSize(tx);
        float uz1 = uz0 + MapPainter.cellSize(tz);
        int colour = MapPainter.multiply(MapPainter.roomColor(group, cfg), 1.15f);
        // The lit region as unit rectangles: the tile, the half strips, the 2x2 middle's quarter.
        List<float[]> parts = new ArrayList<>();
        parts.add(new float[]{ux0, uz0, ux1, uz1});
        if (west) {
            parts.add(new float[]{ux0 - half, uz0, ux0, uz1});
        }
        if (east) {
            parts.add(new float[]{ux1, uz0, ux1 + half, uz1});
        }
        if (north) {
            parts.add(new float[]{ux0, uz0 - half, ux1, uz0});
        }
        if (south) {
            parts.add(new float[]{ux0, uz1, ux1, uz1 + half});
        }
        // The corners of a 2x2's middle: only when the diagonal cell is the room's too (an L has no middle there).
        int[][] corners = {{-1, -1}, {1, -1}, {-1, 1}, {1, 1}};
        for (int[] c : corners) {
            boolean sideX = c[0] < 0 ? west : east;
            boolean sideZ = c[1] < 0 ? north : south;
            if (sideX && sideZ && MapPainter.sameRoom(gid, tx + c[0], tz + c[1])) {
                float cx0 = c[0] < 0 ? ux0 - half : ux1;
                float cz0 = c[1] < 0 ? uz0 - half : uz1;
                parts.add(new float[]{cx0, cz0, cx0 + half, cz0 + half});
            }
        }
        for (float[] r : parts) {
            fillUnits(graphics, r[0], r[1], r[2], r[3], colour, ox, oy, ppu);
        }
        // The white edge: every side of the lit region whose outside is NOT the room: its walls and the inner corner of an L.
        // A side that meets more of the room (the far half of a strip, the next tile) gets none.
        int edge = 0xB4FFFFFF;
        float eps = 0.01f;
        for (float[] r : parts) {
            int x0 = Math.round(ox + r[0] * ppu);
            int y0 = Math.round(oy + r[1] * ppu);
            int x1 = Math.round(ox + r[2] * ppu);
            int y1 = Math.round(oy + r[3] * ppu);
            float mx = (r[0] + r[2]) / 2f;
            float mz = (r[1] + r[3]) / 2f;
            if (!roomAtUnits(gid, mx, r[1] - eps)) {
                graphics.fill(x0 - 1, y0 - 1, x1 + 1, y0, edge);
            }
            if (!roomAtUnits(gid, mx, r[3] + eps)) {
                graphics.fill(x0 - 1, y1, x1 + 1, y1 + 1, edge);
            }
            if (!roomAtUnits(gid, r[0] - eps, mz)) {
                graphics.fill(x0 - 1, y0 - 1, x0, y1 + 1, edge);
            }
            if (!roomAtUnits(gid, r[2] + eps, mz)) {
                graphics.fill(x1, y0 - 1, x1 + 1, y1 + 1, edge);
            }
        }
    }

    /** Whether a map point (units) is floor of room group {@code gid} (a 2x2's middle only when it is a 2x2). */
    private static boolean roomAtUnits(int gid, float ux, float uz) {
        int gx = MapPainter.unitToGrid(ux);
        int gz = MapPainter.unitToGrid(uz);
        return gx >= 0 && gz >= 0 && MapPainter.sameRoom(gid, gx, gz);
    }

    private static void fillUnits(GuiGraphicsExtractor graphics, float ux0, float uz0, float ux1, float uz1, int colour,
                                  float ox, float oy, float ppu) {
        graphics.fill(Math.round(ox + ux0 * ppu), Math.round(oy + uz0 * ppu), Math.round(ox + ux1 * ppu),
                Math.round(oy + uz1 * ppu), colour);
    }

    private static boolean holdingLeap(Minecraft client) {
        if (client.player == null) {
            return false;
        }
        CustomData data = client.player.getMainHandItem().get(DataComponents.CUSTOM_DATA);
        String id = data == null ? null : data.copyTag().getStringOr("id", null);
        return "SPIRIT_LEAP".equals(id) || "INFINITE_SPIRIT_LEAP".equals(id) || "HAUNT_ABILITY".equals(id);
    }

    private List<Component> roomTooltip(LiveMapFeature.RoomGroup group) {
        List<Component> lines = new ArrayList<>();
        RoomEntry entry = group.entry;
        String type = MapPainter.roomType(group);
        int typeColor = MapPainter.typeColor(type, LiveMapConfig.getInstance()) & 0xFFFFFF;
        lines.add(Component.literal(entry != null ? entry.name : "Unknown Room")
                .withColor("NORMAL".equals(type) ? 0xF0E6DC : typeColor));
        lines.add(row("Type", MapPainter.typeName(type)));
        lines.add(row("State", stateName(MapPainter.visibleState(group))));
        if (entry != null) {
            if ("PUZZLE".equals(type)) {
                lines.add(row("Puzzle", entry.name));
            }
            lines.add(row("Secrets", MapPainter.secretsText(group)));
            lines.add(row("Crypts", String.valueOf(entry.crypts)));
        }
        List<String> by = InteractiveMapFeature.clearedBy(group);
        if (by != null && !by.isEmpty()) {
            lines.add(row(by.size() == 1 ? "Cleared by" : "Stacked by", String.join(", ", by)));
        }
        return lines;
    }

    /** Hover text for a cell nobody on this client has scanned but a teammate has: thin (name, type if resolved, who reported it), as the local facts do not exist. */
    private List<Component> reportedRoomTooltip(PartyMapIntel.ReportedRoom room) {
        List<Component> lines = new ArrayList<>();
        RoomEntry entry = room.entry();
        String name = entry != null && entry.name != null ? entry.name : room.reportedName();
        lines.add(Component.literal(name != null && !name.isBlank() ? name : "Unknown Room").withColor(0xF0E6DC));
        if (entry != null && entry.type != null) {
            lines.add(row("Type", MapPainter.typeName(entry.type.toUpperCase(java.util.Locale.ROOT))));
        }
        lines.add(Component.literal("Reported by " + (room.reporter() == null || room.reporter().isBlank()
                ? "a teammate" : room.reporter())).withColor(DIM & 0xFFFFFF));
        return lines;
    }

    private static List<Component> doorTooltip(DungeonLayout layout, int idx) {
        List<Component> lines = new ArrayList<>();
        String name = switch (layout.doorType(idx)) {
            case DungeonLayout.DOOR_WITHER -> "Wither Door";
            case DungeonLayout.DOOR_BLOOD -> "Blood Door";
            case DungeonLayout.DOOR_ENTRANCE -> "Entrance Door";
            default -> "Door";
        };
        lines.add(Component.literal(name).withColor(0xF0E6DC));
        if (com.killer560.hub.dungeon.SimHooks.witherDoorTheoretical(idx)) {
            // Sim only - see SimWitherDoors. On Hypixel this is never true.
            lines.add(Component.literal("A wither door on a real floor").withColor(DIM & 0xFFFFFF));
        }
        int t = layout.doorType(idx);
        if (t == DungeonLayout.DOOR_WITHER || t == DungeonLayout.DOOR_BLOOD) {
            lines.add(layout.isLocked(idx) ? Component.literal("Locked").withColor(0xFF5555)
                    : Component.literal("Opened").withColor(0x55FF55));
        }
        return lines;
    }

    private static Component row(String label, String value) {
        return Component.literal(label + ": ").withColor(DIM & 0xFFFFFF)
                .append(Component.literal(value).withColor(ThemeAccent.onDark(ThemeAccent.light(LIGHT_ORANGE)) & 0xFFFFFF));
    }

    private static String stateName(int state) {
        return switch (state) {
            case DungeonMapScanner.STATE_GREEN -> "Green";
            case DungeonMapScanner.STATE_CLEARED -> "Cleared";
            case DungeonMapScanner.STATE_FAILED -> "Failed";
            case DungeonMapScanner.STATE_UNOPENED -> "Unopened";
            case DungeonMapScanner.STATE_UNDISCOVERED -> "Undiscovered";
            default -> "Discovered";
        };
    }

    // The legend panel: swatches sit two to a row, Controls collapses behind a [+]/[-] header (saved), the height is
    // MEASURED by laying the panel out once without drawing, a row whose label and value do not both fit puts the value on
    // its own row, and anything too tall is clipped. Every text and swatch box is recorded (legendTextBoxes) for the overlap check.

    private static final int ROW = 10;
    private static final int PAD = 4;
    private static final int SECTION_GAP = 3;

    /** One drawn thing on the legend: what it says and the box it occupies, in this screen's coordinates. */
    private record LegendBox(String text, int x0, int y0, int x1, int y1) {
    }

    private final List<LegendBox> legendBoxes = new ArrayList<>();
    /** {x0, y0, x1, y1} of the legend panel, the Controls header and the Reset view row as last drawn; null when not drawn. A left click inside the legend acts on these and never reaches the map. */
    private int[] legendRect;
    private int[] controlsToggleRect;

    private void drawLegend(GuiGraphicsExtractor graphics, int[] p, LiveMapConfig cfg) {
        legendBoxes.clear();
        legendRect = null;
        controlsToggleRect = null;
        if (!legendBeside()) {
            return; // too narrow: the map gets the space
        }
        int x = p[2] + 8;
        int y = p[1];
        int maxBottom = height - 4;
        boolean expanded = cfg.isMapControlsExpanded();
        int bottom = layoutLegend(null, x, y, cfg, expanded);
        if (expanded && bottom > maxBottom) {
            // Too short a window for the full list: show the two-row hint rather than clip the score off.
            expanded = false;
            bottom = layoutLegend(null, x, y, cfg, false);
        }
        bottom = Math.min(maxBottom, bottom);
        themedBounds = new int[]{x - 1, y - 1, LEGEND_W + 2, bottom - y + 2};
        ScreenChrome.card(graphics, x - 1, y - 1, LEGEND_W + 2, bottom - y + 2, false);
        legendRect = new int[]{x, y, x + LEGEND_W, bottom};
        graphics.enableScissor(x, y, x + LEGEND_W, bottom);
        try {
            layoutLegend(graphics, x, y, cfg, expanded);
        } finally {
            graphics.disableScissor();
        }
    }

    /** Lays the legend out from {@code y}; draws only when {@code g} is non-null. @return the bottom edge. */
    private int layoutLegend(GuiGraphicsExtractor g, int x, int y, LiveMapConfig cfg, boolean expanded) {
        int ty = y + PAD;
        ty = legendHeader(g, "Rooms", null, x, ty);
        ty = swatchPair(g, x, ty, cfg.getColorNormal(), "Normal", cfg.getColorPuzzle(), "Puzzle");
        ty = swatchPair(g, x, ty, cfg.getColorTrap(), "Trap", cfg.getColorMiniboss(), "Miniboss");
        ty = swatchPair(g, x, ty, cfg.getColorRare(), "Rare", cfg.getColorFairy(), "Fairy");
        ty = swatchPair(g, x, ty, cfg.getColorBlood(), "Blood", cfg.getColorEntrance(), "Entrance");
        ty = legendHeader(g, "Doors", null, x, ty + SECTION_GAP);
        ty = swatchPair(g, x, ty, cfg.getColorWitherDoor(), "Wither",
                cfg.color(MapThemes.BLOOD_DOOR), "Blood");
        ty = legendHeader(g, "Player", null, x, ty + SECTION_GAP);
        ty = youRow(g, x, ty);

        int headerY = ty + SECTION_GAP;
        ty = legendHeader(g, "Controls", expanded ? "[-]" : "[+]", x, headerY);
        if (g != null) {
            controlsToggleRect = new int[]{x, headerY - 1, x + LEGEND_W, ty - 1};
        }
        // killer560: "the entire portion of interactive map is the teleport pathing" - this screen only ever
        // exists while Interactive Map (and therefore pathing) is on. Every row names his own binds in plain words
        // (killer560, 2026-12-02: "it shows LMB and then an X2, which is kind of complicated to read").
        List<String[]> rows = controlRows(cfg);
        int keyW = 0;
        for (int i = 0; i < (expanded ? rows.size() : 1); i++) {
            keyW = Math.max(keyW, font.width(rows.get(i)[0]));
        }
        keyW = Math.min(keyW, (LEGEND_W - 2 * PAD) * 55 / 100);
        for (int i = 0; i < (expanded ? rows.size() : 1); i++) {
            ty = control(g, x, ty, keyW, rows.get(i)[0], rows.get(i)[1]);
        }
        // The estimate is tracked whenever this toggle is on (ScoreCalculatorFeature.estimateWanted), Score Calculator or not.
        // Before the run's first estimate the section says so.
        boolean extra = cfg.isShowExtraInfo() && com.killer560.hub.modules.Modules.installed("scorecalc");
        if (extra && ScoreCalculatorFeature.currentResult() == null) {
            ty = legendHeader(g, "Extra Info", null, x, ty + SECTION_GAP);
            ty = text(g, "Waiting for the run's", x + PAD, ty, dim());
            ty = text(g, "tab list", x + PAD, ty, dim());
        } else if (extra) {
            ty = legendHeader(g, "Extra Info", null, x, ty + SECTION_GAP);
            ty = infoRow(g, x, ty, "Crypts", "Crypts", ScoreCalculatorFeature.getCrypts() + "/5", text());
            ty = flagsRow(g, x, ty, new String[]{"Bat", "Mimic", "Prince"}, new boolean[]{
                    ScoreCalculatorFeature.isBatKilled(), ScoreCalculatorFeature.isMimicKilled(),
                    ScoreCalculatorFeature.isPrinceKilled()});
            // S+ secrets as is, assuming all rooms cleared: ScoreCalculator.calculate()'s own secretsNeeded.
            ty = infoRow(g, x, ty, "S+ Secrets", "S+", ScoreCalculatorFeature.secretsNeededSummary(), accentSoft());
        }
        return ty + PAD - 2;
    }

    /** One line of text at {@code (x, y)}, recorded. @return the next row's y. */
    private int text(GuiGraphicsExtractor g, String s, int x, int y, int color) {
        if (g != null) {
            MenuStyle.flat(g, s, x, y, color);
            legendBoxes.add(new LegendBox(s, x, y, x + font.width(s), y + font.lineHeight - 1));
        }
        return y + ROW;
    }

    private int legendHeader(GuiGraphicsExtractor g, String label, String right, int x, int y) {
        text(g, label, x + PAD, y, accent());
        if (right != null) {
            text(g, right, x + LEGEND_W - PAD - font.width(right), y, dim());
        }
        return y + ROW + 1;
    }

    /** Two room swatches side by side; {@code label2} null for a single one. */
    private int swatchPair(GuiGraphicsExtractor g, int x, int y, int c1, String label1, int c2, String label2) {
        swatchAt(g, x + PAD, y, c1, label1, LEGEND_W / 2 - PAD - 2);
        if (label2 != null) {
            swatchAt(g, x + LEGEND_W / 2 + 1, y, c2, label2, LEGEND_W / 2 - PAD - 1);
        }
        return y + ROW;
    }

    private void swatchAt(GuiGraphicsExtractor g, int x, int y, int color, String label, int width) {
        if (g == null) {
            return;
        }
        g.fill(x, y, x + 7, y + 7, color);
        g.outline(x, y, 7, 7, MenuStyle.BLACK);
        legendBoxes.add(new LegendBox("swatch " + label, x, y, x + 7, y + 7));
        text(g, fit(label, width - 9), x + 9, y, text());
    }

    /** Key name in a column as wide as the longest key, the action after it, so the rows line up; a name too long for
     *  its column is cut with "..". */
    private int control(GuiGraphicsExtractor g, int x, int y, int keyW, String key, String action) {
        text(g, fit(key, keyW), x + PAD, y, accentSoft());
        text(g, fit(action, LEGEND_W - 2 * PAD - keyW - 6), x + PAD + keyW + 6, y, text());
        return y + ROW;
    }

    /** The "You" row: what the map draws for him (his own head with Player Heads on and his skin known, else the
     *  arrow in its real color), as a 7 unit icon like the swatches. */
    private int youRow(GuiGraphicsExtractor g, int x, int y) {
        if (g != null) {
            MapPainter.drawSelfIcon(g, x + PAD + 3.5f, y + 3.5f, 7);
            legendBoxes.add(new LegendBox("swatch You", x + PAD, y, x + PAD + 7, y + 7));
            text(g, "You", x + PAD + 9, y, text());
        }
        return y + ROW;
    }

    private List<String[]> controlRows = List.of();
    private long controlSig = Long.MIN_VALUE;

    /** {key names, action} for every action this screen answers to, from his binds; rebuilt only when a bind or switch
     *  changes (the legend is laid out twice a frame). */
    private List<String[]> controlRows(LiveMapConfig cfg) {
        int start = cfg.getStartKeyCode();
        long sig = ((((start * 31L + cfg.getGoSecretKeyCode()) * 31 + cfg.getLockedDoorKeyCode()) * 31
                + cfg.getOpenKeyCode()) * 31 + (cfg.isMapDoublePressStartNode() ? 1 : 0));
        if (sig == controlSig) {
            return controlRows;
        }
        controlSig = sig;
        List<String[]> rows = new ArrayList<>();
        // A key bind: that key, and the left button too (it always answers); a mouse bind: that button only.
        String go = start == KeyUtil.NONE ? "Left Click"
                : KeyUtil.isMouseCode(start) ? bindName(start) : bindName(start) + " / Left Click";
        rows.add(new String[]{go, "Go / retarget"});
        if (cfg.isMapDoublePressStartNode()) {
            StringBuilder twice = new StringBuilder();
            for (String n : go.split(" / ")) {
                twice.append(twice.length() > 0 ? " / " : "")
                        .append(n.equals("Left Click") ? "Double Click" : n.endsWith("Click") ? "Double " + n : n + " twice");
            }
            rows.add(new String[]{twice.toString(), "Start node"});
        }
        rows.add(new String[]{bindName(cfg.getGoSecretKeyCode()), "Go + secret"});
        rows.add(new String[]{bindName(cfg.getLockedDoorKeyCode()), "Locked door"});
        int open = cfg.getOpenKeyCode();
        rows.add(new String[]{open == KeyUtil.NONE ? "Esc" : "Esc / " + bindName(open), "Close"});
        controlRows = rows;
        return rows;
    }

    /** A bind in plain words: "Left Click", "Middle Click", "Mouse 4", or the key's own name; "Not set" for none. */
    private static String bindName(int code) {
        if (code == KeyUtil.NONE) {
            return "Not set";
        }
        if (!KeyUtil.isMouseCode(code)) {
            return KeyUtil.keyName(code);
        }
        int b = KeyUtil.mouseButton(code);
        return switch (b) {
            case 0 -> "Left Click";
            case 1 -> "Right Click";
            case 2 -> "Middle Click";
            default -> "Mouse " + (b + 1);
        };
    }

    /** One "label ... value" row, value right-aligned; a value that cannot share the row gets its own. */
    private int infoRow(GuiGraphicsExtractor g, int x, int y, String label, String shortLabel, String value, int valueColor) {
        int inner = LEGEND_W - 2 * PAD;
        if (font.width(label) + 6 + font.width(value) > inner && font.width(shortLabel) + 6 + font.width(value) <= inner) {
            label = shortLabel;
        }
        text(g, label, x + PAD, y, dim());
        if (font.width(label) + 6 + font.width(value) > inner) {
            y += ROW;
            value = fit(value, inner);
        }
        text(g, value, x + LEGEND_W - PAD - font.width(value), y, valueColor);
        return y + ROW;
    }

    /** "Bat ✔  Mimic ✘  Prince ✘" on one row when it fits, one row each when it does not. */
    private int flagsRow(GuiGraphicsExtractor g, int x, int y, String[] labels, boolean[] done) {
        int inner = LEGEND_W - 2 * PAD;
        int total = 0;
        for (int i = 0; i < labels.length; i++) {
            total += font.width(labels[i]) + 2 + font.width(done[i] ? "✔" : "✘") + (i > 0 ? 6 : 0);
        }
        if (total > inner) {
            for (int i = 0; i < labels.length; i++) {
                y = infoRow(g, x, y, labels[i], labels[i], done[i] ? "✔" : "✘", done[i] ? ScreenChrome.readable(0xFF55FF55)
                        : MenuStyle.RED);
            }
            return y;
        }
        int cx = x + PAD;
        for (int i = 0; i < labels.length; i++) {
            String mark = done[i] ? "✔" : "✘";
            text(g, labels[i], cx, y, dim());
            cx += font.width(labels[i]) + 2;
            text(g, mark, cx, y, done[i] ? ScreenChrome.readable(0xFF55FF55) : MenuStyle.RED);
            cx += font.width(mark) + 6;
        }
        return y + ROW;
    }

    /** {@code s}, cut down with ".." until it is at most {@code max} wide. */
    private String fit(String s, int max) {
        if (font.width(s) <= max) {
            return s;
        }
        String t = s;
        while (!t.isEmpty() && font.width(t + "..") > max) {
            t = t.substring(0, t.length() - 1);
        }
        return t + "..";
    }

    /** Test hook (no-overlap check): every legend text/swatch box from the last frame, one {@code "text|x0|y0|x1|y1"} string each, in this screen's Auto Scaled coordinates. */
    public List<String> legendTextBoxes() {
        List<String> out = new ArrayList<>(legendBoxes.size() + 1);
        for (LegendBox b : legendBoxes) {
            out.add(b.text() + "|" + b.x0() + "|" + b.y0() + "|" + b.x1() + "|" + b.y1());
        }
        return out;
    }

    /** Test hook: the legend panel's {x0, y0, x1, y1} as last drawn, or null. */
    public int[] legendPanelRect() {
        return legendRect == null ? null : legendRect.clone();
    }

    // No drag with any button moves the map: a press of any button acts on its release, however far the cursor moved.
    // Nothing changes the map's size or place.

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        pressButton = com.killer560.hub.compat.McInput.button(event);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (pressButton >= 0 && com.killer560.hub.compat.McInput.button(event) == pressButton) {
            return true; // never pans
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        int button = com.killer560.hub.compat.McInput.button(event);
        if (button == pressButton) {
            pressButton = -1;
            if (button == 0 && legendClick(event.x(), event.y())) {
                return true;
            }
            onClick(button, event.x(), event.y());
            return true;
        }
        return super.mouseReleased(event);
    }

    /** A left click on the legend: the Controls header toggles the list; any other spot does nothing (it is not the map). */
    private boolean legendClick(double mx, double my) {
        if (legendRect == null || !inside(legendRect, mx, my)) {
            return false;
        }
        if (controlsToggleRect != null && inside(controlsToggleRect, mx, my)) {
            LiveMapConfig cfg = LiveMapConfig.getInstance();
            cfg.setMapControlsExpanded(!cfg.isMapControlsExpanded());
            cfg.save();
        }
        return true;
    }

    private void onClick(int button, double mouseX, double mouseY) {
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        // A mouse button acts here when it IS one of his binds (KeyUtil stores a button in the same int as a key), or the
        // left button, which the legend documents. While the map is open InteractiveMapFeature stops polling a mouse-bound
        // key, so a bound button arrives once, through here. Tested BEFORE the middle-button reset, which owns that button.
        if (isBind(cfg.getLockedDoorKeyCode(), button)) {
            InteractiveMapFeature.pathToLockedDoor();
            return;
        }
        if (isBind(cfg.getGoSecretKeyCode(), button)) {
            if (inside(panel(), mouseX, mouseY)) {
                InteractiveMapFeature.onMapPressAt((mouseX - originX()) / ppu(), (mouseY - originY()) / ppu(), true);
            } else {
                InteractiveMapFeature.onMapSecretPress(-1);
            }
            return;
        }
        boolean startButton = isBind(cfg.getStartKeyCode(), button)
                || (button == 0 && !KeyUtil.isMouseCode(cfg.getStartKeyCode()));
        if (startButton) {
            // One dispatcher for both inputs, so a click and a key press cannot drift apart (the double-press rule is counted per ROOM). Off the panel it gets -1, as the key poll does.
            if (inside(panel(), mouseX, mouseY)) {
                InteractiveMapFeature.onMapPressAt((mouseX - originX()) / ppu(), (mouseY - originY()) / ppu(), false);
            } else {
                InteractiveMapFeature.onMapPress(-1);
            }
            return;
        }
        // Anything else does nothing (secret waypoints have their own feature and settings).
    }

    private static boolean isBind(int code, int button) {
        return KeyUtil.isMouseCode(code) && KeyUtil.mouseButton(code) == button;
    }

}
