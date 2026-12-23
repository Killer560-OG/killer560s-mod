package com.killer560.hub.livemap;

import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;

/** The Dungeon Map HUD: draws {@link LiveMapFeature}'s grid. */
public final class LiveMapHudElement extends BasicHud {

    private static final Logger LOGGER = ModLog.get("killer560smod-livemap");

    public LiveMapHudElement() {
        super("live_map", "Dungeon Map", 10, 500);
    }

    /**
     * The map's outline: a fixed square, plus a 2px margin each side.
     *
     * <p>It is NOT an 11x11 grid of equal cells - rooms are 16 units and gaps 4, exactly like the real
     * dungeon map. Since 2026-10-04 it is also the SAME size for the whole run and on every floor:
     * killer560, "It should always have the same outline ... It shouldn't do this weird fill in and shrink
     * in real dungeons." It is {@link MapPainter#MAP_UNITS} (F7's full 6x6) at the Room Size setting, so
     * Room Size and the HUD editor's scale set the outline, and the floor only sets how big the grid is
     * drawn inside it ({@link MapPainter#floorFit}). Before this it was cut to the rooms revealed so far,
     * which is why the box changed shape as the floor was discovered.
     *
     * <p>Both {@link #width()}/{@link #height()} and the background {@link #renderMap} fills go through
     * here, which is the rule that matters: {@code HudElementRegistry} defines the element's on-screen size
     * as {@code width() * scale}, and a panel measured one way and drawn another is the bug that made the
     * Storage Overlay unclampable (see docs/LESSONS.md).
     */
    private static int mapPx() {
        return Math.round(MapPainter.MAP_UNITS * LiveMapConfig.getInstance().getRoomPx() / 16f) + 2 * MAP_MARGIN;
    }

    /**
     * Pixels of background between the rooms and the map's edge on each side. The map is a 128px box with the
     * 116px room grid inside it ({@code MapRenderer.renderBackground}, start corner 5,5 in {@code MapUtils}); 6 a side
     * gives the same 128px box, centered (2 until 2026-10-19, which left the rooms almost touching the border).
     */
    private static final int MAP_MARGIN = 6;

    /** NoammAddons style: the frame sits this many quarter pixels inside the box (rooms 5.25 from its outer edge) and its line is one quarter pixel, so both are drawn in quarter pixels. */
    private static final int NOAMM_INSET_Q = 3;

    /** Test hook: {box size, room margin, frame inset, frame line thickness} as drawn now. */
    public static float[] testFrame() {
        boolean noamm = LiveMapConfig.getInstance().noammStyle();
        return new float[]{mapPx(), MAP_MARGIN, noamm ? NOAMM_INSET_Q / 4f : 0f, noamm ? 0.25f : 1f};
    }

    /** Test hook: paints the map part at {@code (x, y)} whatever the dungeon gates say, and his own marker in the middle of room tile {@code selfTile} (none when negative). */
    public static void testPaint(GuiGraphicsExtractor graphics, int x, int y, int selfTile) {
        LiveMapFeature.ensureGroups();
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        float[] fit = MapPainter.floorFit(LiveMapFeature.groups);
        float ppu = cfg.getRoomPx() / 16f * fit[0];
        float ox = x + MAP_MARGIN + fit[1] * ppu;
        float oy = y + MAP_MARGIN + fit[2] * ppu;
        paintMap(graphics, x, y, cfg, client, DungeonLayout.current(), ox, oy, ppu);
        if (selfTile >= 0) {
            double wx = MapPainter.unitsToWorld(MapPainter.cellPos(selfTile % LiveMapFeature.GRID) + 8);
            double wz = MapPainter.unitsToWorld(MapPainter.cellPos(selfTile / LiveMapFeature.GRID) + 8);
            MapPainter.drawMarker(graphics, client.font, new InteractiveMapFeature.MapPlayer("self", wx, wz, 0f, true, null),
                    cfg, ox, oy, ppu, ppu, false, false, -1, -1);
        }
    }

    @Override
    public int width() {
        return mapPx();
    }

    @Override
    public int height() {
        // killer560, 2026-09-20: "remove room name below map" - the HUD is exactly the map, plus the Extra Info
        // section under it when that is on (2026-10-07), measured from the same lines it draws.
        return mapPx() + extraInfoHeight(extraInfoLines());
    }

    /** Gap between the map and the Extra Info section, the room at its sides, and its text's size against the map. */
    private static final int EXTRA_GAP = 2;
    private static final int EXTRA_SIDE = 2;
    /**
     * Extra Info's text is drawn at {@code mapPx() / EXTRA_TEXT_MAP} of the font's size, at most 1. At the default
     * Room Size the map is 120 units, so the text is HALF the font's size: exactly one screen pixel per font pixel
     * at GUI scale 2 (two at GUI 4), so it stays sharp. It grows and shrinks with Room Size and the HUD scale like
     * the map itself. History: full size until 2026-10-07 ("Crypts 0/5  Deaths 0" filled the map's whole width),
     * then 0.75 in four rows ("The text under the map should also be smaller and fit better"), then half size in two
     * rows the same evening ("Try to make it smaller and only take up 2 rows"); 2026-10-15 the rows are centered and
     * filled ("lots of space to be used and it is used poorly") at the same sharp half size.
     */
    private static final float EXTRA_TEXT_MAP = 256f; // 240 until the map grew to 128px (2026-10-19): still half size

    /** The Extra Info text size, in map units per font unit. */
    static float extraTextScale() {
        // Times Extra Info Scale (to-do Doc, 2026-11-01: "Make the extra info overlay have a slider bar for the scale").
        return Math.min(1f, mapPx() / EXTRA_TEXT_MAP)
                * com.killer560.hub.mapping.MappingConfig.getInstance().getExtraInfoScale()
                * com.killer560.hub.mapping.MappingConfig.EXTRA_INFO_BASE;
    }

    /** One Extra Info row: a line's glyphs (8 font units) at {@link #extraTextScale()} and one unit under it. */
    static int extraRow() {
        return (int) Math.ceil(8 * extraTextScale()) + 1;
    }

    /**
     * The scale every Extra Info row is drawn at: {@link #extraTextScale()}, or smaller when the widest row would
     * not fit the map's width - one scale for all the rows, so the two rows always read as one block of text.
     */
    private static float extraDrawScale(List<String> lines) {
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        float s = extraTextScale();
        int room = mapPx() - 2 * EXTRA_SIDE;
        for (String line : lines) {
            int tw = font.width(line);
            if (tw * s > room) {
                s = room / (float) tw;
            }
        }
        return s;
    }

    /** Extra Info's lines, or none when the Map Extras toggle is off. One list for the drawing and the box. Built once
     *  a client tick (the score, crypts and deaths it shows change on ticks and chat lines): it was built twice a
     *  frame, by {@link #height()} and by the draw, each a dozen string concatenations and a score calculation. */
    private static List<String> extraInfoLines() {
        if (!com.killer560.hub.mapping.MappingConfig.getInstance().isExtraInfoEnabled()) {
            return List.of();
        }
        int tick = LiveMapFeature.tickCount();
        if (extraLinesTick != tick || extraLines == null) {
            extraLinesTick = tick;
            extraLines = wrapExtraLines(com.killer560.hub.modules.Modules.installed("scorecalc")
                    ? com.killer560.hub.scorecalc.ScoreCalculatorFeature.mapInfoLines(false) : List.of());
        }
        return extraLines;
    }

    /**
     * The Extra Info rows at {@link #extraTextScale()}: a row too wide for the map at that size is split between its
     * fields (they are joined by three spaces) onto more rows, so a larger Extra Info Scale really draws larger text
     * instead of being shrunk back to fit. A single field still too wide is shrunk ({@link #extraDrawScale}).
     */
    static List<String> wrapExtraLines(List<String> lines) {
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        float s = extraTextScale();
        int room = mapPx() - 2 * EXTRA_SIDE;
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            if (font == null || font.width(line) * s <= room) {
                out.add(line);
                continue;
            }
            StringBuilder row = new StringBuilder();
            for (String part : line.split(" {3}")) {
                String joined = row.length() == 0 ? part : row + "   " + part;
                if (row.length() > 0 && font.width(joined) * s > room) {
                    out.add(row.toString());
                    row = new StringBuilder(part);
                } else {
                    row = new StringBuilder(joined);
                }
            }
            if (row.length() > 0) {
                out.add(row.toString());
            }
        }
        return out;
    }

    private static List<String> extraLines;
    private static int extraLinesTick = Integer.MIN_VALUE;

    private static int extraInfoHeight(List<String> lines) {
        return lines.isEmpty() ? 0 : EXTRA_GAP + lines.size() * extraRow() + 1;
    }

    /**
     * Extra Info under the map (killer560, 2026-10-07: "I have the extra info overlay on for the map but the
     * info isn't coming up below the map" - the Map Extras toggle was a saved placeholder that drew nothing).
     * Score, secrets for S+, crypts, deaths and the bonus kills, from the Score Calculator's live tracking, which
     * runs for this toggle whether or not Score Calculator itself is on. On the map's own background, as wide as
     * the map; a line too long for a small Room Size is scaled down to fit rather than spilling past the box.
     */
    private static void renderExtraInfo(GuiGraphicsExtractor graphics, int x, int y, LiveMapConfig cfg,
                                        List<String> lines) {
        if (lines.isEmpty()) {
            return;
        }
        int w = mapPx();
        int h = extraInfoHeight(lines);
        // Inside the map's frame, which paintMap draws round both parts: leave its sides and bottom edge alone.
        if (cfg.noammStyle()) {
            graphics.pose().pushMatrix();
            graphics.pose().translate(x, y);
            graphics.pose().scale(0.25f, 0.25f);
            graphics.fill(NOAMM_INSET_Q, 0, w * 4 - NOAMM_INSET_Q, h * 4 - NOAMM_INSET_Q, cfg.getMapBackground());
            graphics.pose().popMatrix();
        } else {
            int edge = (cfg.drawnBorderColor() >>> 24) != 0 ? 1 : 0;
            graphics.fill(x + edge, y, x + w - edge, y + h - edge, cfg.getMapBackground());
        }
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        float s = extraDrawScale(lines);
        int row = extraRow();
        int lineY = y + EXTRA_GAP + 1;
        for (String line : lines) {
            // Each row is its own band, row units tall, centered under the map (2026-10-15).
            graphics.pose().pushMatrix();
            graphics.pose().translate(x + w / 2f, lineY);
            graphics.pose().scale(s, s);
            graphics.text(font, line, -font.width(line) / 2, 0, 0xFFFFFFFF, cfg.isTextShadow());
            graphics.pose().popMatrix();
            lineY += row;
        }
    }

    @Override
    public boolean isEnabledInSettings() {
        // Setting only - in a dungeon, out of the boss and off p3sim are all gates render() applies, and
        // the draw stamp there is what tells the HUD editor whether the map was actually up.
        return LiveMapConfig.getInstance().isEnabled();
    }

    @Override
    public void render(GuiGraphicsExtractor graphics, int x, int y) {
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        // Chat never hides the map any more (killer560: "dont make it hide the gui if i open chat").
        // killer560: "if you detect I am on the p3sim then make it hide the dungeon map just like it does in
        // boss rooms of dungeons" - isInBoss() is the one boss flag this whole package already gates room
        // matching/solvers on; p3sim now shares that same gate (via MapPainter.onP3Sim(), not a second IP
        // check) instead of a parallel hide rule. Interactive Map / teleport pathing / Auto Blood Rush are
        // untouched - those still work on p3sim off the world scan, same as before this change.
        if (!cfg.isEnabled() || HudVisibility.hidesHud() || !DungeonState.isInDungeon() || LiveMapFeature.isInBoss()
                || MapPainter.onP3Sim()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LiveMapFeature.ensureGroups();
        // Stream Safe: this draw is the normal map unless it is the capture-excluded overlay's (StreamSafeMap).
        StreamSafeMap.hudBegin(this, graphics, mapPx());

        try {
            StreamSafeMap.hudPose(graphics);
            HudSeen.markDrawn(id());
            renderMap(graphics, x, y, cfg, client);
            List<String> lines = extraInfoLines();
            if (!lines.isEmpty()) {
                int ey = y + mapPx();
                MapDrawCache.Key k = MapDrawCache.frameKey(EXTRA_KEY.begin(), graphics);
                k.add(x).add(ey).add(mapPx()).add(cfg.getMapBackground()).add(cfg.drawnBorderColor())
                        .add(cfg.isTextShadow()).add(extraTextScale()).ref(lines);
                paintGraphics = graphics;
                paintX = x;
                paintY = ey;
                paintCfg = cfg;
                paintLines = lines;
                try {
                    EXTRA_SEGMENT.draw(graphics, k, PAINT_EXTRA);
                } finally {
                    paintGraphics = null;
                    paintCfg = null;
                    paintLines = null;
                }
            }
        } finally {
            StreamSafeMap.hudEnd();
        }
    }

    /** killer560, 2026-09-17: "the live map hud does not look like the real dungeon map". It used to paint all
     *  121 cells as same-size gray squares with a 1px inset on every side, so rooms, corridors and gaps were
     *  indistinguishable and nothing ever touched. It now shares the interactive map's painter
     *  ({@link MapPainter}): 16-unit rooms, flush 4-unit connectors, real per-type colors and sprite
     *  checkmarks - the same geometry and palette as the held map itself. */
    private void renderMap(GuiGraphicsExtractor graphics, int x, int y, LiveMapConfig cfg, Minecraft client) {
        float ppu = cfg.getRoomPx() / 16f;
        // The floor's whole grid, scaled to fill the fixed outline and centered in it - chosen from the
        // floor being played, never from what has been revealed, so nothing moves or shrinks during a run.
        // Applied by moving the origin and multiplying the pixels-per-unit, so every drawing call below is
        // untouched: doors, rooms, labels, teammates and the player arrow all scale together through ppu.
        // Per-tick snapshot, never per frame: capture() walks all 121 cells and block-checks every wither/blood
        // door (fps report 2026-09-20).
        DungeonLayout layout = DungeonLayout.current();
        float[] fit = floorFitCached();
        ppu *= fit[0];
        float ox = x + MAP_MARGIN + fit[1] * ppu;
        float oy = y + MAP_MARGIN + fit[2] * ppu;

        paintGraphics = graphics;
        paintX = x;
        paintY = y;
        paintCfg = cfg;
        paintClient = client;
        paintLayout = layout;
        paintOx = ox;
        paintOy = oy;
        paintPpu = ppu;
        try {
            // Rooms, doors, labels, marks, reported and predicted rooms: painted again only when something they are
            // painted from changes (MapDrawCache); every other frame hands the same elements over again.
            MapDrawCache.Key k = MapDrawCache.frameKey(MAP_KEY.begin(), graphics);
            k.add(x).add(y).add(ox).add(oy).add(ppu);
            mapInputs(k, cfg, layout);
            MAP_SEGMENT.draw(graphics, k, PAINT_MAP);

            // Players: their positions are a per-tick snapshot (InteractiveMapFeature.playersCached), so this part
            // is painted once a tick and handed over again for the other frames of that tick.
            // The held item only changes on a tick; reading its SkyBlock id every frame was an allocation a frame.
            int tick = LiveMapFeature.tickCount();
            if (tick != namesTick) {
                namesTick = tick;
                namesThisTick = cfg.isLeapNames() && client.player != null
                        && com.killer560.hub.fastleap.LeapManager.isLeapItem(client.player.getMainHandItem());
            }
            boolean names = cfg.isLeapNames() && namesThisTick;
            paintNames = names;
            MapDrawCache.Key mk = MapDrawCache.frameKey(MARKER_KEY.begin(), graphics);
            mk.add(ox).add(oy).add(ppu).add(LiveMapFeature.tickCount()).add(LiveMapFeature.resetGeneration).add(names)
                    .add(cfg.isShowTeammates()).add(cfg.isClassRecolorTeammates()).add(cfg.isPlayerHeads()).add(cfg.isOnlyMyHead())
                    .add(cfg.getIconScale()).add(cfg.noammStyle());
            MARKER_SEGMENT.draw(graphics, mk, PAINT_MARKERS);
            LiveMapFeature.namesShown = names;
        } finally {
            paintGraphics = null;
            paintCfg = null;
            paintClient = null;
            paintLayout = null;
        }
    }

    // ---- what one frame paints from (render thread only; set around each segment's draw, cleared after) ----
    private static GuiGraphicsExtractor paintGraphics;
    private static int paintX;
    private static int paintY;
    private static LiveMapConfig paintCfg;
    private static Minecraft paintClient;
    private static DungeonLayout paintLayout;
    private static float paintOx;
    private static float paintOy;
    private static float paintPpu;
    private static boolean paintNames;
    private static List<String> paintLines;

    private static final MapDrawCache.Segment MAP_SEGMENT = new MapDrawCache.Segment("map");
    private static final MapDrawCache.Segment MARKER_SEGMENT = new MapDrawCache.Segment("marker");
    private static final MapDrawCache.Segment EXTRA_SEGMENT = new MapDrawCache.Segment("extra");
    private static final MapDrawCache.Key MAP_KEY = new MapDrawCache.Key();
    private static final MapDrawCache.Key MARKER_KEY = new MapDrawCache.Key();
    private static final MapDrawCache.Key EXTRA_KEY = new MapDrawCache.Key();
    private static final MapDrawCache.Key TICK_KEY = new MapDrawCache.Key();
    private static int tickKeyTick = Integer.MIN_VALUE;
    private static int namesTick = Integer.MIN_VALUE;
    private static boolean namesThisTick;

    private static final Runnable PAINT_MAP = () -> paintMap(paintGraphics, paintX, paintY, paintCfg, paintClient,
            paintLayout, paintOx, paintOy, paintPpu);
    private static final Runnable PAINT_MARKERS = () -> paintMarkers(paintGraphics, paintCfg, paintClient, paintOx,
            paintOy, paintPpu, paintNames);
    private static final Runnable PAINT_EXTRA = () -> renderExtraInfo(paintGraphics, paintX, paintY, paintCfg,
            paintLines);

    /**
     * Everything the map part is painted from, besides where it lands ({@link MapDrawCache#frameKey}): the settings
     * it reads, the version counters of the state it reads, and - once a client tick, because they are lookups -
     * the per-room answers that have no counter (sim puzzle states, teammates' secret counts, reported rooms, the
     * doors' lock blocks). The verify mode (testkit 95-perf-livemap) is what shows nothing is missing here.
     */
    private static void mapInputs(MapDrawCache.Key k, LiveMapConfig cfg, DungeonLayout layout) {
        for (int c : cfg.palette()) {
            k.add(c);
        }
        k.add(cfg.getDarkenUnopened()).add(MapPainter.standingTile())
                .add(cfg.getMapBackground()).add(cfg.drawnBorderColor())
                .add(cfg.isCustomCheckmarks()).add(cfg.getCheckmarkSource()).add(cfg.isFunnyMap())
                .add(cfg.isMimicScan()).add(cfg.getMimicColor()).add(cfg.isColourByType()).add(cfg.getRoomLabels())
                .add(cfg.getFontScale()).add(cfg.isTextShadow()).add(cfg.isMarkReportedRooms()).add(cfg.getRoomPx())
                .add(cfg.isWitherDoorOutline()).add(cfg.drawnWitherDoorOutlineColor())
                .add(cfg.getWitherDoorOutlineThickness())
                .add(extraInfoLines().size()); // the frame wraps the Extra Info rows too
        com.killer560.hub.livemap.predict.PredictiveRoomsConfig pc =
                com.killer560.hub.livemap.predict.PredictiveRoomsConfig.getInstance();
        boolean predicted = pc.isEnabled();
        boolean guessed = pc.isSpecialGuess() && MapPainter.hideUnrevealed();
        k.add(predicted).add(guessed);
        PredictedLayout.drawInputs(k);
        k.add(LiveMapFeature.mapVersion()).add(LiveMapFeature.resetGeneration).add(DungeonMapScanner.version())
                .add(com.killer560.hub.dungeon.SimHooks.isActive()).add(MapPainter.hideUnrevealed())
                .add(MapPainter.mimicDrawVersion()).add(MiniBossMapMarker.drawKey())
                .add(predicted ? com.killer560.hub.livemap.predict.RoomPredictor.predictionsVersion() : 0)
                .add(cfg.isCustomCheckmarks() && cfg.getCheckmarkSource() == 1 ? MapMarks.pollUserSprites() : 0);
        k.ref(DungeonState.getFloor());
        int tick = LiveMapFeature.tickCount();
        if (tick != tickKeyTick) {
            tickKeyTick = tick;
            tickInputs(TICK_KEY.begin(), layout, guessed);
        }
        k.addAll(TICK_KEY);
    }

    private static void tickInputs(MapDrawCache.Key k, DungeonLayout layout, boolean guessed) {
        for (int w = 0; w < DungeonLayout.doorBitWords(); w++) {
            k.add(layout.doorBits(w));
        }
        boolean sim = com.killer560.hub.dungeon.SimHooks.isActive();
        // No teammate has reported a room's secrets (solo, or no interop): every lookup would say so, and each one
        // normalized the name with a regex - one snapshot a tick instead.
        teammateRooms = !com.killer560.hub.interop.PartyInteropState.roomSnapshot().isEmpty();
        for (LiveMapFeature.RoomGroup group : LiveMapFeature.groups) {
            RoomEntry entry = group.entry;
            if (entry == null || entry.name == null) {
                continue;
            }
            if (sim) {
                k.add(com.killer560.hub.dungeon.SimHooks.roomState(entry.name));
            }
            if (entry.secrets > 0) {
                k.add(teammateFound(entry.name));
            }
        }
        for (PartyMapIntel.ReportedRoom rr : PartyMapIntel.reportedRoomsView()) {
            k.ref(rr);
            if (rr.entry() != null && rr.entry().secrets > 0) {
                k.add(teammateFound(rr.entry().name));
            }
        }
        for (PartyMapIntel.ReportedDoor rd : PartyMapIntel.reportedDoorsView()) {
            k.ref(rd);
        }
        k.add(guessed ? SpecialRoomGuess.puzzleCount() : 0).add(guessed ? HeldMap.drawVersion() : 0);
    }

    private static boolean teammateRooms;

    private static long teammateFound(String roomName) {
        if (!teammateRooms) {
            return Long.MIN_VALUE;
        }
        com.killer560.hub.interop.PartyInteropState.Fact<com.killer560.hub.interop.PartyInteropState.RoomSecrets> fact =
                com.killer560.hub.interop.PartyInteropState.roomSecrets(roomName);
        return fact == null ? Long.MIN_VALUE : fact.value().found();
    }

    /** {@link MapPainter#floorFit}, worked out again only when what it reads can have changed. */
    private static float[] floorFitCached() {
        int mv = LiveMapFeature.mapVersion();
        int sv = DungeonMapScanner.version();
        boolean sim = com.killer560.hub.dungeon.SimHooks.isActive();
        String floor = DungeonState.getFloor();
        if (fitCache == null || mv != fitMapVersion || sv != fitScannerVersion || sim != fitSim
                || !java.util.Objects.equals(floor, fitFloor)) {
            fitCache = MapPainter.floorFit(LiveMapFeature.groups);
            fitMapVersion = mv;
            fitScannerVersion = sv;
            fitSim = sim;
            fitFloor = floor;
        }
        return fitCache;
    }

    private static float[] fitCache;
    private static int fitMapVersion;
    private static int fitScannerVersion;
    private static boolean fitSim;
    private static String fitFloor;

    /** Test hook: the next frame paints every part of the map afresh. */
    public static void invalidateDrawCache() {
        MAP_SEGMENT.invalidate();
        MARKER_SEGMENT.invalidate();
        EXTRA_SEGMENT.invalidate();
    }

    private static void paintMap(GuiGraphicsExtractor graphics, int x, int y, LiveMapConfig cfg, Minecraft client,
                                 DungeonLayout layout, float ox, float oy, float ppu) {
        int size = mapPx();
        int border = cfg.drawnBorderColor();
        int total = size + extraInfoHeight(extraInfoLines());
        if (cfg.noammStyle()) {
            int q = NOAMM_INSET_Q;
            graphics.pose().pushMatrix();
            graphics.pose().translate(x, y);
            graphics.pose().scale(0.25f, 0.25f);
            graphics.fill(q, q, size * 4 - q, Math.min(size * 4, total * 4 - q), cfg.getMapBackground());
            if ((border >>> 24) != 0) {
                graphics.outline(q, q, size * 4 - 2 * q, total * 4 - 2 * q, border);
            }
            graphics.pose().popMatrix();
        } else {
            graphics.fill(x, y, x + size, y + size, cfg.getMapBackground());
            if ((border >>> 24) != 0) {
                // One frame round the map AND the Extra Info under it, not a box with a second strip hanging off it.
                graphics.outline(x, y, size, total, border);
            }
        }
        MapPainter.drawDoors(graphics, layout, cfg, ox, oy, ppu, -1);
        MapPainter.drawReportedDoors(graphics, cfg, ox, oy, ppu);

        // killer560, 2026-09-20: "remove the current-room colour changer" - every revealed room just draws its
        // real color now, current room or not.
        // All rooms as ONE render-state element (hud/GuiRects): rooms never overlap one another, and each separate
        // fill was placement-tested against everything already on the HUD (95-fps-bench JFR, 2026-10-07).
        com.killer560.hub.hud.GuiRects roomRects = com.killer560.hub.hud.GuiRects.begin(graphics);
        for (int gid = 0; gid < LiveMapFeature.groups.size(); gid++) {
            LiveMapFeature.RoomGroup group = LiveMapFeature.groups.get(gid);
            if (!MapPainter.isRevealed(group)) {
                continue; // legit build: the map item has not shown this room yet
            }
            MapPainter.drawRoom(roomRects, group, gid, MapPainter.roomColor(group, cfg), ox, oy, ppu);
        }
        roomRects.submit();
        MapInference.draw(graphics, cfg, ox, oy, ppu); // what the seen parts settle about the unseen (mapinfer-1105)
        PredictedLayout.draw(graphics, cfg, ox, oy, ppu);
        logLayout();

        // killer560s-mod-relay task (2026-09-21): teammate-reported rooms this client has not scanned
        // itself yet - PartyMapIntel already dropped any cell local scanning has since taken over.
        for (PartyMapIntel.ReportedRoom rr : PartyMapIntel.reportedRoomsView()) {
            MapPainter.drawReportedRoom(graphics, rr, cfg, ox, oy, ppu);
        }

        MapPainter.drawLabels(graphics, client.font, cfg.getRoomLabels(), cfg, ox, oy, ppu);
        for (PartyMapIntel.ReportedRoom rr : PartyMapIntel.reportedRoomsView()) {
            MapPainter.drawReportedLabel(graphics, client.font, cfg.getRoomLabels(), cfg, rr, ox, oy, ppu);
        }
        // Predictive Rooms and the Special Room Guess, over tiles the map does not already name (2026-10-15).
        PredictedRoomsPainter.draw(graphics, client.font, cfg, ox, oy, ppu);
        MiniBossMapMarker.draw(graphics, ox, oy, ppu);
    }

    private static int loggedLayoutVersion = Integer.MIN_VALUE;
    private static String loggedLayout = "";
    private static String loggedCells = "";

    /** The room grouping and every cell's map reading, logged when either changed, so a wrong map can be read back. */
    private static void logLayout() {
        if (LiveMapFeature.mapVersion == loggedLayoutVersion) {
            return;
        }
        loggedLayoutVersion = LiveMapFeature.mapVersion;
        int cells = 0;
        StringBuilder sb = new StringBuilder();
        for (LiveMapFeature.RoomGroup group : LiveMapFeature.groups) {
            cells += group.cells.length;
            sb.append(' ').append(group.entry != null && group.entry.name != null ? group.entry.name : "?")
                    .append(java.util.Arrays.toString(group.tiles).replace(" ", ""))
                    .append('/').append(group.cells.length);
        }
        // Every cell of every room as grid (x,z), with the map item's kind/state there (k/s, -1 before calibration) and
        // whether the map paints it (* = drawn), to match a screenshot cell by cell against the scan and Hypixel's map.
        StringBuilder cellsLine = new StringBuilder();
        boolean calibrated = DungeonMapScanner.isCalibrated();
        for (int gid = 0; gid < LiveMapFeature.groups.size(); gid++) {
            LiveMapFeature.RoomGroup group = LiveMapFeature.groups.get(gid);
            cellsLine.append(" | ").append(group.entry != null && group.entry.name != null ? group.entry.name : "?")
                    .append(':');
            for (int c : group.cells) {
                int gx = c % LiveMapFeature.GRID;
                int gz = c / LiveMapFeature.GRID;
                cellsLine.append(" (").append(gx).append(',').append(gz).append(")k")
                        .append(calibrated ? DungeonMapScanner.kindAt(c) : -1).append('s')
                        .append(calibrated ? DungeonMapScanner.stateAt(c) : -1);
                if (MapPainter.drawnCell(gid, gx, gz)) {
                    cellsLine.append('*');
                }
            }
        }
        // Most version bumps change nothing these lines show; an unchanged pair is not written again.
        String layout = "Map layout: " + LiveMapFeature.groups.size() + " rooms, " + cells + " cells, calibrated=" + calibrated + ":" + sb;
        String cellsText = "Map cells:" + cellsLine;
        if (layout.equals(loggedLayout) && cellsText.equals(loggedCells)) return;
        loggedLayout = layout;
        loggedCells = cellsText;
        LOGGER.info(layout);
        LOGGER.info(cellsText);
    }

    private static void paintMarkers(GuiGraphicsExtractor graphics, LiveMapConfig cfg, Minecraft client, float ox,
                                     float oy, float ppu, boolean names) {
        // Real arrow/head markers at the exact world position instead of a whole cell filled yellow. The list is
        // cached per tick - it used to run a fresh level.players() party scan every frame.
        for (InteractiveMapFeature.MapPlayer mp : InteractiveMapFeature.playersCached(client)) {
            if (!mp.self() && !cfg.isShowTeammates()) {
                continue;
            }
            MapPainter.drawMarker(graphics, client.font, mp, cfg, ox, oy, ppu, ppu,
                    cfg.isClassRecolorTeammates(), names && !mp.self(), -1, -1);
        }
    }
}
