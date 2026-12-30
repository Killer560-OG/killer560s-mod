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
 * Draws Predictive Rooms ({@link RoomPredictor}) and the Special Room Guess ({@link SpecialRoomGuess}) onto the dungeon map,
 * only where the map does not already name the room (a room the held map shows opened, or anything on the cheat build's
 * full map, is drawn by {@link MapPainter}).
 *
 * <p>A predicted room: its certain tiles in its type's color, joined where they touch, with its name; tiles it may or may
 * not cover are not drawn. No doors (the map's doors come from the held map only). A guessed one-tile room is split into
 * vertical strips of the special rooms it can still be (darkened), with a "?"; {@link PredictedLayout} draws that room itself,
 * by how likely each is, where it has a guess.
 */
public final class PredictedRoomsPainter {

    /**
     * The name (and secrets line) of a room he has seen into but not entered: grayer than both the #AAAAAA of an entered room
     * ({@link MapPainter#stateColor}) and the old #E0E0E0. The room's fill is unchanged.
     */
    static final int PREDICTED_NAME_COLOR = 0xFF8A8A8A;

    private PredictedRoomsPainter() {
    }

    /**
     * Whether this map draws predictions at all. Not the Dungeon Map on Funny Map, which draws the scanned floor itself (the
     * tab hides Predictive Rooms and Special Room Guess while it is on). The Interactive Map keeps drawing them.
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
                if (paints(tile, types)) {
                    drawGuess(graphics, font, cfg, tile, types, ox, oy, ppu);
                }
            }
        }
    }

    /** Whether the Special Room Guess paints this tile: a lone answer over the layout guess only where the two agree, or
     *  the map would show one special twice; the Blood Room behind its door is a fact. */
    private static boolean paints(int tile, List<String> types) {
        return !types.isEmpty() && ("BLOOD".equals(types.get(0)) || !PredictedLayout.drawsAt(tile)
                || types.size() == 1 && PredictedLayout.paints(tile, types.get(0)));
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
                            && SpecialRoomGuess.candidates(tile) instanceof List<String> one && one.size() == 1 && paints(tile, one)) {
                        NAMED_TILES.add(tile);
                    }
                }
            }
        }
        return java.util.Arrays.stream(tiles).anyMatch(NAMED_TILES::contains);
    }

    /** Whether the map already names the room on any of these tiles, a tile Map Inference completed its room onto included (such a tile is drawn as the room and its name is centered on the whole of it). */
    public static boolean alreadyNamed(int[] tiles) {
        List<LiveMapFeature.RoomGroup> groups = MapInference.rooms();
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
        int color = PredictedLayout.dim(MapPainter.typeColor(p.type(), cfg), 1);
        if (p.certainTiles().length == 0) {
            return;
        }
        int[] certain = p.certainTiles();
        for (int t : p.certainTiles()) {
            int gx = t % DungeonLayout.GRID;
            int gz = t / DungeonLayout.GRID;
            fill(graphics, ox, oy, ppu, gx, gz, color);
            // Join it to a certain neighbor on the right and below, through the gap between them.
            if (has(certain, t + 2)) {
                fill(graphics, ox, oy, ppu, gx + 1, gz, color);
            }
            if (has(certain, t + 2 * DungeonLayout.GRID)) {
                fill(graphics, ox, oy, ppu, gx, gz + 1, color);
                if (has(certain, t + 2) && has(certain, t + 2 * DungeonLayout.GRID + 2)) {
                    fill(graphics, ox, oy, ppu, gx + 1, gz + 1, color); // a 2x2's middle
                }
            }
        }
        // On the room's own tiles, not the center of its bounding box (an L's box center is its empty corner). MapPainter.labelBox is the one rule for both.
        float[] box = labelBox(p);
        String[] lines = predictionLines(p, cfg.getRoomLabels());
        MapPainter.drawFittedLines(graphics, font, lines, ox + box[0] * ppu, oy + box[1] * ppu, box[2] * ppu, box[3] * ppu,
                MapPainter.LABEL_SCALE * cfg.getFontScale() * ppu, PREDICTED_NAME_COLOR, true);
    }

    private static boolean has(int[] tiles, int tile) {
        for (int t : tiles) {
            if (t == tile) {
                return true;
            }
        }
        return false;
    }

    private static final java.util.Map<RoomPredictor.Prediction, float[]> BOXES = new java.util.IdentityHashMap<>();
    private static int boxesVersion = -1;

    /**
     * Where a prediction's text goes: the center of the room's whole known shape, not of the certain tiles alone. The tiles of
     * the map's own room around a certain tile join in, unless the room would then exceed the predicted room's shape. Cached
     * per prediction until the map's grouping changes; a changed prediction is a new object.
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

    /** Test hooks: a prediction of {@code name} certain on these tiles, and where its text goes. */
    public static Object testPrediction(String name, int[] certain) {
        return new RoomPredictor.Prediction(certain[0], name, "NORMAL", certain, new int[0], true, 1, 0);
    }

    public static float[] testLabelBox(Object prediction) {
        return labelBox((RoomPredictor.Prediction) prediction);
    }

    /**
     * A predicted room's text for a Room Labels style, the way {@link MapPainter} writes an opened room's: Name + Secrets adds
     * the secrets line ("0/4"), Secrets is that line alone. Off and Checkmarks keep the name, which Predictive Rooms is for.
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
            // Only one thing it can be (the Blood Room behind its blood door, or the miniboss room once the trap and every puzzle are accounted for): filled in that room's own color.
            int solid = MapPainter.typeColor(types.get(0), cfg);
            graphics.fill(x0, y0, x1, y1, "BLOOD".equals(types.get(0)) ? MapPainter.unexploredFill(solid, cfg)
                    : PredictedLayout.dim(solid, 1));
            if ("BLOOD".equals(types.get(0)) && cfg.getRoomLabels() >= 3) {
                // Labeled like MapPainter labels it.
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
            graphics.fill(a, y0, b, y1, PredictedLayout.dim(MapPainter.typeColor(types.get(i), cfg), 0));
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
