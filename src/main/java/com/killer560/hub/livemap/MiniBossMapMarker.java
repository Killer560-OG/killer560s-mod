package com.killer560.hub.livemap;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.killer560.hub.autoroutes.RouteCoords;
import com.killer560.hub.bloodrush.BloodRushConfig;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.mobesp.MobEspFeature;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Dungeon Map Mini Boss (br-minimap-1202; Blood Rush Helper's switch of that name): a small marker on the Dungeon Map and the
 * Interactive Map where the miniboss of a big room (2x1, 3x1, 4x1, L) will stand, in the room's real rotation. Only the mini,
 * never ordinary mobs. The spots are recorded first sightings ({@code br-minispots.json}, rebuilt by tools/bloodrush/build-mini-spots.py);
 * a room with no recording has none. A room whose mini Auto Clear and Mob ESP ignore ({@link MobEspFeature#ignoresMinibossIn}) has none.
 * Shown only on a room the map shows revealed and named with a known rotation, gone once the map shows it cleared or the
 * mini is seen dead, and moved onto the real mini while it is in sight. Painted inside the map's cached segments: the draw
 * key carries {@link #drawKey}, so nothing is repainted unless a sighting changes.
 */
public final class MiniBossMapMarker {

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-bloodrush");
    private static final String TABLE = "/assets/killer560smod/bloodrush/br-minispots.json";
    private static final int SCAN_TICKS = 10;
    /** A mini missing this close to the player (blocks) is dead, not unloaded. */
    private static final double LOADED = 40;

    private static Map<String, int[][]> table;
    /** room -> world pos (block centers) of the spots for the frame of the map version the cache was built for. */
    private static final Map<String, double[][]> WORLD = new HashMap<>();
    private static int worldVersion = Integer.MIN_VALUE;
    /** room -> {x, z, entity id} of the mini in sight; rooms whose mini was seen dead. Cleared with the map. */
    private static final Map<String, double[]> LIVE = new HashMap<>();
    private static final Set<String> DEAD = new HashSet<>();
    private static final Set<String> EMITTED = new HashSet<>();
    private static int version;
    private static int resetGen = -1;

    private MiniBossMapMarker() {
    }

    private static Map<String, int[][]> table() {
        if (table == null) {
            Map<String, int[][]> t = new HashMap<>();
            try (InputStream in = MiniBossMapMarker.class.getResourceAsStream(TABLE)) {
                for (Map.Entry<String, JsonElement> e : JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject().entrySet()) {
                    var rows = e.getValue().getAsJsonArray();
                    int[][] spots = new int[rows.size()][];
                    for (int i = 0; i < spots.length; i++) {
                        var r = rows.get(i).getAsJsonArray();
                        spots[i] = new int[]{r.get(0).getAsInt(), r.get(1).getAsInt(), r.get(2).getAsInt()};
                    }
                    t.put(e.getKey(), spots);
                }
            } catch (Exception e) {
                LOGGER.error("[MiniBossMap] spot table unreadable", e);
            }
            table = t;
        }
        return table;
    }

    private static final boolean BLOOD_RUSH = com.killer560.hub.modules.Modules.installed("bloodrush");

    private static boolean on() {
        return BLOOD_RUSH && BloodRushConfig.getInstance().isMiniMap();
    }

    /** The map's draw-cache key part: 0 while off, else changes with a sighting, the color or the switch. */
    public static int drawKey() {
        return on() ? 31 * version + BloodRushConfig.getInstance().getMiniMapColor() + 1 : 0;
    }

    /** Called by the map's own client tick: forgets a finished run, and every half second notes the mini in sight. */
    static void tick(Minecraft client, int tick) {
        int gen = LiveMapFeature.resetGeneration();
        if (gen != resetGen) {
            resetGen = gen;
            if (!LIVE.isEmpty() || !DEAD.isEmpty()) {
                LIVE.clear();
                DEAD.clear();
                version++;
            }
        }
        if (tick % SCAN_TICKS != 0 || client.level == null || client.player == null || !on()
                || !com.killer560.hub.secrets.DungeonState.isInDungeon()) {
            return;
        }
        Set<String> seen = null;
        for (Player p : client.level.players()) {
            if (p == client.player || p.getUUID().version() != 2 || !(com.killer560.hub.modules.Modules.installed("mobesp")
                    && MobEspFeature.isMinibossName(p.getName().getString()))) {
                continue;
            }
            String room = LiveMapFeature.roomNameAt(p.getX(), p.getZ());
            if (room == null || !table().containsKey(room) || ignored(room) || DEAD.contains(room)) {
                continue;
            }
            if (p.isDeadOrDying() || p.getHealth() <= 0) {
                markDead(room);
                continue;
            }
            if (seen == null) {
                seen = new HashSet<>();
            }
            seen.add(room);
            double[] old = LIVE.get(room);
            double x = Math.floor(p.getX()) + 0.5;
            double z = Math.floor(p.getZ()) + 0.5;
            if (old == null || old[0] != x || old[1] != z) {
                LIVE.put(room, new double[]{x, z, p.getId()});
                version++;
            }
        }
        // A mini we followed that is gone from the level while we stand close: killed, not just out of range.
        for (var it = LIVE.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (seen != null && seen.contains(e.getKey())) {
                continue;
            }
            double dx = client.player.getX() - e.getValue()[0];
            double dz = client.player.getZ() - e.getValue()[1];
            if (dx * dx + dz * dz < LOADED * LOADED) {
                DEAD.add(e.getKey());
                it.remove();
                version++;
            }
        }
    }

    private static void markDead(String room) {
        if (DEAD.add(room)) {
            LIVE.remove(room);
            version++;
        }
    }

    /** World positions of {@code room}'s spots in its real rotation (cached per map version), or null. */
    private static double[][] worldSpots(String room, int[] cr, int mapVersion) {
        if (mapVersion != worldVersion) {
            WORLD.clear();
            worldVersion = mapVersion;
        }
        double[][] w = WORLD.get(room);
        if (w == null) {
            int[][] spots = table().get(room);
            RouteCoords.Frame f = new RouteCoords.Frame(room, cr[0], cr[1], cr[2]);
            w = new double[spots.length][];
            for (int i = 0; i < spots.length; i++) {
                BlockPos b = RouteCoords.toRealBlock(f, new BlockPos(spots[i][0], spots[i][1], spots[i][2]));
                w[i] = new double[]{b.getX() + 0.5, b.getZ() + 0.5};
            }
            WORLD.put(room, w);
        }
        return w;
    }

    /** Draws the markers over the rooms; both maps call it after the room fills and labels. */
    static void draw(GuiGraphicsExtractor graphics, float ox, float oy, float ppu) {
        if (!on()) {
            return;
        }
        BloodRushConfig cfg = BloodRushConfig.getInstance();
        int color = cfg.getMiniMapColor() != 0 ? cfg.getMiniMapColor() : ThemeAccent.light(0xFFFFAA00);
        int fill = (color & 0xFFFFFF) | 0xA0000000;
        each(ox, oy, ppu, (room, x, y, half) -> {
            graphics.fill(x - half, y - half, x + half, y + half, fill);
            graphics.outline(x - half, y - half, half * 2, half * 2, color);
        });
    }

    private interface Sink {
        void mark(String room, int x, int y, int half);
    }

    /** Every marker that shows now, in map pixels: the one place that decides which rooms get one. */
    private static void each(float ox, float oy, float ppu, Sink sink) {
        int mapVersion = LiveMapFeature.mapVersion();
        EMITTED.clear();
        for (LiveMapFeature.RoomGroup group : LiveMapFeature.groupsView()) {
            String room = group.entry == null ? null : group.entry.name;
            if (room == null || EMITTED.contains(room) || !table().containsKey(room) || ignored(room) || DEAD.contains(room)
                    || !MapPainter.isRevealed(group) || !MapPainter.identityRevealed(group)) {
                continue;
            }
            int state = MapPainter.markState(group);
            int[] cr = LiveMapFeature.clayAndRotation(group);
            if (cr == null || state == DungeonMapScanner.STATE_CLEARED || state == DungeonMapScanner.STATE_GREEN) {
                continue;
            }
            EMITTED.add(room); // one marker per room, whatever number of groups the map split it into
            double[] live = LIVE.get(room);
            double[][] spots = live != null ? new double[][]{live} : worldSpots(room, cr, mapVersion);
            int half = Math.max(2, Math.round(ppu * 1.5f));
            for (double[] s : spots) {
                sink.mark(room, MapPainter.px(ox, MapPainter.worldToUnits(s[0]), ppu),
                        MapPainter.px(oy, MapPainter.worldToUnits(s[1]), ppu), half);
            }
        }
    }

    /** Test hook (testkit 1202-logic-br-minimap): the markers that would draw, as "Room:x,y;..." in map pixels. */
    public static String testPixels(float ox, float oy, float ppu) {
        StringBuilder sb = new StringBuilder();
        if (on()) {
            each(ox, oy, ppu, (room, x, y, half) -> sb.append(room).append(':').append(x).append(',').append(y).append(';'));
        }
        return sb.toString();
    }

    /** Test hook: where a room's first spot stands in the world for its found frame, "x,z" in blocks, or null. */
    public static String testWorldSpot(String room, int clayX, int clayZ, int rotation) {
        int[][] spots = table().get(room);
        if (spots == null) {
            return null;
        }
        BlockPos b = RouteCoords.toRealBlock(new RouteCoords.Frame(room, clayX, clayZ, rotation), new BlockPos(spots[0][0], spots[0][1], spots[0][2]));
        return b.getX() + "," + b.getZ();
    }

    /** Test hook: the mini of {@code room} seen dead (true) or forgotten again (false). */
    public static void testDead(String room, boolean dead) {
        resetGen = LiveMapFeature.resetGeneration();
        if (dead ? DEAD.add(room) : DEAD.remove(room)) {
            version++;
        }
    }

    /** Test hook: the mini of {@code room} in sight at block ({@code x}, {@code z}), or forgotten (NaN). */
    public static void testSighted(String room, double x, double z) {
        resetGen = LiveMapFeature.resetGeneration();
        if (Double.isNaN(x)) {
            LIVE.remove(room);
        } else {
            LIVE.put(room, new double[]{x, z, -1});
        }
        version++;
    }

    /** Test hook: how many rooms have spots, and whether the room is in the table. */
    public static boolean testHasSpots(String room) {
        return table().containsKey(room);
    }

    private static boolean ignored(String room) {
        return com.killer560.hub.modules.Modules.installed("mobesp") && MobEspFeature.ignoresMinibossIn(room);
    }
}
