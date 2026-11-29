package com.killer560.hub.livemap;

import com.killer560.hub.livemap.predict.PredictiveRoomsConfig;
import com.killer560.hub.livemap.predict.RoomPredictor;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Draws Predictive Rooms ({@link RoomPredictor}) and the Special Room Guess ({@link SpecialRoomGuess}) onto the dungeon
 * map, over whatever the map would otherwise show for those tiles - and only where the map does not already name the
 * room (a room the held map shows opened, or anything on the cheat build's full map, is drawn by {@link MapPainter} as
 * before and left alone here).
 *
 * <p>A predicted room: its certain tiles in its type's color, joined where they touch, with its name. The tiles it may
 * or may not cover are not drawn (killer560, 2026-11-05: "dont show those question mark rooms"; they were gray with a
 * "?"). No doors - the map's doors come from the held map only. A guessed one-tile room: split into vertical strips of
 * the special rooms it can still be (darkened, as the guess they are), with a "?".
 */
public final class PredictedRoomsPainter {

    static final float GUESS_DARKEN = 0.6f;
    /**
     * The name (and secrets line) of a room he has seen into but not entered. killer560 (to-do Doc, 2026-11-01): "If i
     * have seen into a room to know it is there but not entered it then the name should be a bit more grey than it is
     * now. The actual color is ok just make the name more grey." It was #E0E0E0, lighter than the #AAAAAA a room he has
     * entered gets ({@link MapPainter#stateColor}); now it reads grayer than both. The room's fill is unchanged.
     */
    static final int PREDICTED_NAME_COLOR = 0xFF8A8A8A;

    private PredictedRoomsPainter() {
    }

    /**
     * Whether this map draws predictions at all. Not the Dungeon Map on Funny Map (killer560, 2026-11-02: "if i have funny
     * map on then it doesnt need to show stuff like predictive rooms and other such things that funny map already covers.
     * so have those hidden if it is toggled."): Funny Map draws the scanned floor itself, and the tab hides Predictive
     * Rooms and Special Room Guess while it is on, so they must change nothing there. The Interactive Map (a full scan
     * too, with no Funny Map of its own) keeps drawing them as before.
     */
    static boolean shown() {
        return MapPainter.fullScanActive() || !LiveMapConfig.getInstance().isFunnyMap();
    }

    static void draw(GuiGraphicsExtractor graphics, Font font, LiveMapConfig cfg, float ox, float oy, float ppu) {
        if (!shown()) {
            return;
        }
        PredictiveRoomsConfig pc = PredictiveRoomsConfig.getInstance();
        Set<Integer> drawn = new HashSet<>();
        if (pc.isEnabled()) {
            Set<String> seen = new HashSet<>();
            List<RoomPredictor.Prediction> shown = new ArrayList<>();
            for (RoomPredictor.Prediction p : RoomPredictor.predictions()) {
                if (!seen.add(p.name() + java.util.Arrays.toString(p.certainTiles())) || alreadyNamed(p.certainTiles())) {
                    continue;
                }
                shown.add(p);
                for (int t : p.certainTiles()) {
                    drawn.add(t);
                }
                for (int t : p.uncertainTiles()) {
                    drawn.add(t); // not drawn, but no Special Room Guess over a tile a predicted room may cover
                }
            }
            for (RoomPredictor.Prediction p : shown) {
                drawPrediction(graphics, font, cfg, p, ox, oy, ppu);
            }
        }
        if (pc.isSpecialGuess() && MapPainter.hideUnrevealed()) {
            for (int tile = 0; tile < DungeonLayout.GRID * DungeonLayout.GRID; tile++) {
                if ((tile % DungeonLayout.GRID) % 2 != 0 || (tile / DungeonLayout.GRID) % 2 != 0 || drawn.contains(tile)) {
                    continue;
                }
                List<String> types = SpecialRoomGuess.candidates(tile);
                if (!types.isEmpty()) {
                    drawGuess(graphics, font, cfg, tile, types, ox, oy, ppu);
                }
            }
        }
    }

    private static int namedTick = Integer.MIN_VALUE;
    private static int namedVersion = Integer.MIN_VALUE;
    private static final Set<Integer> NAMED_TILES = new HashSet<>();

    /** Whether {@link #draw} paints a Predictive Rooms name over any of these tiles. Worked out once a client tick. */
    static boolean namesAny(int[] tiles) {
        if (!shown()) {
            return false; // asked before the per-tick cache: the Interactive Map can ask in the same tick and draw them
        }
        int tick = LiveMapFeature.tickCount();
        int version = RoomPredictor.predictionsVersion();
        if (tick != namedTick || version != namedVersion) {
            namedTick = tick;
            namedVersion = version;
            NAMED_TILES.clear();
            Set<Integer> covered = new HashSet<>();
            PredictiveRoomsConfig pc = PredictiveRoomsConfig.getInstance();
            if (pc.isEnabled()) {
                for (RoomPredictor.Prediction p : RoomPredictor.predictions()) {
                    if (!alreadyNamed(p.certainTiles())) {
                        for (int t : p.certainTiles()) {
                            NAMED_TILES.add(t);
                            covered.add(t);
                        }
                        for (int t : p.uncertainTiles()) {
                            covered.add(t);
                        }
                    }
                }
            }
            // A guessed tile with one answer is filled solid in that room's color (drawGuess): no "?" under it either.
            if (pc.isSpecialGuess() && MapPainter.hideUnrevealed()) {
                for (int tile = 0; tile < DungeonLayout.GRID * DungeonLayout.GRID; tile += 2) {
                    if ((tile / DungeonLayout.GRID) % 2 == 0 && !covered.contains(tile)
                            && SpecialRoomGuess.candidates(tile).size() == 1) {
                        NAMED_TILES.add(tile);
                    }
                }
            }
        }
        return java.util.Arrays.stream(tiles).anyMatch(NAMED_TILES::contains);
    }

    /** Whether the map already names the room on any of these tiles, a tile Map Inference completed its room onto
     *  included (map-names-1129: such a tile is drawn as the room and its name is centered on the whole of it). */
    public static boolean alreadyNamed(int[] tiles) {
        List<LiveMapFeature.RoomGroup> groups = LiveMapFeature.groupsView();
        for (int t : tiles) {
            int gid = MapPainter.drawnGroupAt(t);
            if (gid < 0 || gid >= groups.size()) {
                continue;
            }
            LiveMapFeature.RoomGroup g = groups.get(gid);
            if (g.entry != null && MapPainter.isRevealed(g) && MapPainter.identityRevealed(g)) {
                return true;
            }
        }
        return false;
    }

    private static void drawPrediction(GuiGraphicsExtractor graphics, Font font, LiveMapConfig cfg,
                                       RoomPredictor.Prediction p, float ox, float oy, float ppu) {
        int color = MapPainter.multiply(MapPainter.typeColor(p.type(), cfg), 0.85f);
        if (p.certainTiles().length == 0) {
            return;
        }
        Set<Integer> certain = java.util.Arrays.stream(p.certainTiles()).boxed().collect(java.util.stream.Collectors.toSet());
        for (int t : p.certainTiles()) {
            int gx = t % DungeonLayout.GRID;
            int gz = t / DungeonLayout.GRID;
            fill(graphics, ox, oy, ppu, gx, gz, color);
            // Join it to a certain neighbor on the right and below, through the gap between them.
            if (certain.contains(t + 2)) {
                fill(graphics, ox, oy, ppu, gx + 1, gz, color);
            }
            if (certain.contains(t + 2 * DungeonLayout.GRID)) {
                fill(graphics, ox, oy, ppu, gx, gz + 1, color);
            }
        }
        // On the room's own tiles, not the center of its bounding box: an L's box center is its empty corner (killer560,
        // 2026-10-19 23:15:17, "Chambers 0/5" half outside the room). MapPainter.labelBox is the one rule for both.
        float[] box = labelBox(p);
        String[] lines = predictionLines(p, cfg.getRoomLabels());
        MapPainter.drawFittedLines(graphics, font, lines, ox + box[0] * ppu, oy + box[1] * ppu, box[2] * ppu, box[3] * ppu,
                MapPainter.LABEL_SCALE * cfg.getFontScale() * ppu, PREDICTED_NAME_COLOR, true);
    }

    private static final java.util.Map<RoomPredictor.Prediction, float[]> BOXES = new java.util.IdentityHashMap<>();
    private static int boxesVersion = -1;

    /**
     * Where a prediction's text goes: the center of the room's whole known shape, not of the certain tiles alone
     * (killer560, 2026-11-06, "look at cathedral. that text should become recentered": Cathedral's 2x2 was labeled on its
     * left column while the map already showed all four tiles as one room). The tiles of the map's own room around a
     * certain tile join in, unless the room would then exceed the predicted room's shape. Cached per prediction until
     * the map's grouping changes; a changed prediction is a new object.
     */
    static float[] labelBox(RoomPredictor.Prediction p) {
        int version = LiveMapFeature.mapVersion();
        if (version != boxesVersion || BOXES.size() > 32) {
            BOXES.clear();
            boxesVersion = version;
        }
        float[] box = BOXES.get(p);
        if (box == null) {
            box = MapPainter.labelBox(MapPainter.knownTiles(p.certainTiles(), p.name()));
            BOXES.put(p, box);
        }
        return box;
    }

    /** Test hooks (testkit 1106-maplabel-*): a prediction of {@code name} certain on these tiles, and where its text goes. */
    public static Object testPrediction(String name, int[] certain) {
        return new RoomPredictor.Prediction(certain[0], name, "NORMAL", certain, new int[0], true, 1, 0);
    }

    public static float[] testLabelBox(Object prediction) {
        return labelBox((RoomPredictor.Prediction) prediction);
    }

    /**
     * A predicted room's text for a Room Labels style, the way {@link MapPainter} writes an opened room's: Name + Secrets
     * adds the secrets line ("0/4"; killer560, 2026-10-19: Stairs showed only its name beside "Wizard 0/4"), Secrets is the
     * secrets line alone. Off and Checkmarks keep the name, as before - the name is what Predictive Rooms is for.
     */
    static String[] predictionLines(RoomPredictor.Prediction p, int style) {
        String[] name = p.name().split(" ");
        com.killer560.hub.roomdatabase.RoomEntry entry =
                com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(p.name());
        if (entry == null || style < 2) {
            return name;
        }
        int found = LiveMapFeature.foundSecrets(p.name());
        String secrets = found > 0 && entry.secrets > 0 ? Math.min(found, entry.secrets) + "/" + entry.secrets
                : MapPainter.unvisitedSecretsText(entry.secrets);
        List<String> lines = MapPainter.labelLines(style, p.type(), name, entry.secrets, secrets, false);
        return lines.isEmpty() ? name : lines.toArray(new String[0]);
    }

    private static void drawGuess(GuiGraphicsExtractor graphics, Font font, LiveMapConfig cfg, int tile,
                                  List<String> types, float ox, float oy, float ppu) {
        int gx = tile % DungeonLayout.GRID;
        int gz = tile / DungeonLayout.GRID;
        int x0 = Math.round(ox + MapPainter.cellPos(gx) * ppu);
        int y0 = Math.round(oy + MapPainter.cellPos(gz) * ppu);
        int x1 = Math.round(ox + (MapPainter.cellPos(gx) + MapPainter.ROOM_UNITS) * ppu);
        int y1 = Math.round(oy + (MapPainter.cellPos(gz) + MapPainter.ROOM_UNITS) * ppu);
        int n = types.size();
        if (n == 1) {
            // Only one thing it can be (the Blood Room behind its blood door, or the miniboss room once the trap and every
            // puzzle are accounted for): filled in that room's own color like any named room.
            // killer560, 2026-10-19: "it still isnt auto filling yellow room ever", and the blood-door room stayed a "?".
            graphics.fill(x0, y0, x1, y1, MapPainter.typeColor(types.get(0), cfg));
            if ("BLOOD".equals(types.get(0)) && cfg.getRoomLabels() >= 3) {
                // Labeled like MapPainter labels it (killer560, 2026-10-19: "the map is not labeling blood").
                MapPainter.drawFittedLines(graphics, font, new String[]{"Blood"},
                        ox + (MapPainter.cellPos(gx) + MapPainter.ROOM_UNITS / 2f) * ppu,
                        oy + (MapPainter.cellPos(gz) + MapPainter.ROOM_UNITS / 2f) * ppu,
                        MapPainter.ROOM_UNITS * ppu, MapPainter.ROOM_UNITS * ppu, MapPainter.LABEL_SCALE * cfg.getFontScale() * ppu,
                        PREDICTED_NAME_COLOR, true);
            }
            return;
        }
        for (int i = 0; i < n; i++) {
            int a = x0 + (x1 - x0) * i / n;
            int b = x0 + (x1 - x0) * (i + 1) / n;
            graphics.fill(a, y0, b, y1, MapPainter.multiply(MapPainter.typeColor(types.get(i), cfg), GUESS_DARKEN));
        }
        question(graphics, font, cfg, gx, gz, ox, oy, ppu);
    }

    private static void fill(GuiGraphicsExtractor graphics, float ox, float oy, float ppu, int gx, int gz, int color) {
        int x0 = Math.round(ox + MapPainter.cellPos(gx) * ppu);
        int y0 = Math.round(oy + MapPainter.cellPos(gz) * ppu);
        int x1 = Math.round(ox + (MapPainter.cellPos(gx) + MapPainter.cellSize(gx)) * ppu);
        int y1 = Math.round(oy + (MapPainter.cellPos(gz) + MapPainter.cellSize(gz)) * ppu);
        graphics.fill(x0, y0, x1, y1, color);
    }

    static void question(GuiGraphicsExtractor graphics, Font font, LiveMapConfig cfg, int gx, int gz,
                                 float ox, float oy, float ppu) {
        MapPainter.drawSampleMark(graphics, DungeonMapScanner.STATE_UNOPENED, cfg,
                ox + (MapPainter.cellPos(gx) + MapPainter.ROOM_UNITS / 2f) * ppu,
                oy + (MapPainter.cellPos(gz) + MapPainter.ROOM_UNITS / 2f) * ppu, ppu);
    }

    /** Test hook: what the painter would put on each tile now - "name" for a predicted tile, "guess:TYPE+TYPE" for a
     *  guessed one (never on a predicted room's unsure tile, which is left blank) - without drawing. Grid index to text. */
    public static java.util.Map<Integer, String> plan(boolean hideUnrevealed) {
        java.util.Map<Integer, String> out = new java.util.TreeMap<>();
        Set<Integer> unsure = new HashSet<>();
        PredictiveRoomsConfig pc = PredictiveRoomsConfig.getInstance();
        if (pc.isEnabled()) {
            for (RoomPredictor.Prediction p : RoomPredictor.predictions()) {
                if (alreadyNamed(p.certainTiles())) {
                    continue;
                }
                for (int t : p.certainTiles()) {
                    out.put(t, p.name());
                }
                for (int t : p.uncertainTiles()) {
                    unsure.add(t);
                }
            }
        }
        if (pc.isSpecialGuess() && hideUnrevealed) {
            for (int tile = 0; tile < DungeonLayout.GRID * DungeonLayout.GRID; tile += 2) {
                if ((tile / DungeonLayout.GRID) % 2 != 0 || out.containsKey(tile) || unsure.contains(tile)) {
                    continue;
                }
                List<String> types = SpecialRoomGuess.candidates(tile);
                if (!types.isEmpty()) {
                    out.put(tile, "guess:" + String.join("+", types));
                }
            }
        }
        return out;
    }
}
