package com.killer560.hub.autopuzzles;

import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.util.AttackCooldown;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Auto Blaze's plan for the whole room: which spots to shoot each blaze from.
 * <p>
 * The ten blazes always stand at the same spots, so what can be shot from where is worked out ahead of time
 * ({@code puzzles/blaze-plan.txt}: standing blocks, which sees which, and what each can shoot). In the room only the
 * order is new: the whole rest of the room is planned over that table, shots and the warps between them, and followed
 * only when it beats {@link AutoBlaze}'s few listed spots. When Lower Blaze's secret chest is fetched after the room, the
 * last blaze is shot from where the chest click comes soonest: the chest only appears with the kill, and the trip there
 * starts with the shot.
 */
final class BlazePlan {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final int BLAZES = 10;
    private static final int LOWER_Y = 29, HIGHER_Y = 79, SPACING = 4;
    private static final int[][] SIDES = {{15, 13}, {13, 15}, {15, 17}, {17, 15}};
    private static final int NEVER = 9999;
    /** Ticks a plan must save over the listed spots to be followed. */
    private static final int WORTH_TICKS = 1;
    /** Ticks of one warp besides the round trip: the sneak, the use, the landing and the swap back to the bow. */
    private static final int WARP_TICKS = 4;

    /** What a spot can shoot: {@code target}, once {@code others} are dead. */
    private record Line(int target, int others, int flight) {
    }

    /** {@code lines[table][spot]}, a table per room rotation without and with side arrows, then the same with Terror's
     *  extra and faster arrows; {@code listed}: the spots Auto Blaze uses without a plan; {@code walk}: warps from a spot
     *  to the secret chest's stand. */
    private record Room(BlockPos[] spots, boolean[] listed, long[] sees, int[] walk, Line[][][] lines) {
    }

    private static volatile Room[] rooms;
    private static boolean asked = false;

    private static final Set<Long> BANNED = new HashSet<>();
    /** The plan has been acted on in this room: it is followed to the end. */
    private static boolean following = false;
    private static List<Object> plannedFor = List.of();
    private static BlockPos planned;
    private static int plans = 0;

    private BlazePlan() {
    }

    static void reset() {
        BANNED.clear();
        following = false;
        plannedFor = List.of();
        planned = null;
    }

    static void moving() {
        following = true;
    }

    /** For the testkit: plans followed. */
    static int testProbe() {
        return plans;
    }

    /** No warp to {@code spot} again in this room. */
    static void ban(BlockPos spot, int[] cr) {
        Room[] table = rooms;
        for (Room room : table == null ? new Room[0] : table) {
            for (int s = 0; s < room.spots().length; s++) {
                if (PuzzleCoords.real(room.spots()[s], cr).equals(spot)) {
                    BANNED.add(-1L - s);
                }
            }
        }
        plannedFor = List.of();
    }

    /** The shortbow Auto Blaze shoots with (as {@link AutoPuzzleUtil#holdShortbow}). */
    private static ItemStack bow(LocalPlayer player) {
        if (AutoPuzzleUtil.isShortbow(player.getMainHandItem())) {
            return player.getMainHandItem();
        }
        for (int i = 0; i < 9; i++) {
            if (AutoPuzzleUtil.isShortbow(player.getInventory().getItem(i))) {
                return player.getInventory().getItem(i);
            }
        }
        return ItemStack.EMPTY;
    }

    /**
     * The spot to warp to by the plan for {@code left} (in kill order), or null when Auto Blaze plays on from where he
     * stands or from its listed spots.
     */
    static BlockPos next(Minecraft client, LocalPlayer player, List<Entity> left, int[] cr, boolean higher,
                         boolean terminator, long sinceShot, boolean chest) {
        if (left.size() < (following ? 1 : 2)) {
            return null;
        }
        ItemStack bow = bow(player);
        if (bow.isEmpty() || terminator != "TERMINATOR".equals(ItemNbt.skyblockId(bow))) {
            return null;
        }
        Room[] table = rooms;
        if (table == null) {
            if (!asked) {
                asked = true;
                Util.ioPool().execute(BlazePlan::load);
            }
            return null;
        }
        List<Object> key = List.of(left.get(0).getId(), left.size(), player.blockPosition(), chest);
        if (!key.equals(plannedFor)) {
            plannedFor = key;
            planned = plan(client, player, left, cr, table[higher ? 1 : 0], higher, terminator, AutoBlaze.terror(player),
                    AttackCooldown.shotTicks(client, bow), sinceShot, chest);
        }
        return planned;
    }

    private static BlockPos plan(Minecraft client, LocalPlayer player, List<Entity> left, int[] cr, Room room,
                                 boolean higher, boolean terminator, boolean terror, int cooldown, long sinceShot,
                                 boolean chest) {
        int[] order = cr == null ? null : order(left, cr, higher);
        if (order == null) {
            return null;
        }
        Line[][] lines = lines(room, cr, terminator, terror);
        int trip = (com.killer560.hub.util.PingTracker.automationMsLagFree() + 49) / 50;
        int warp = WARP_TICKS + Math.max(1, trip);
        int wait = (int) Math.max(0, cooldown - sinceShot);
        // What he stands on may be no spot of the table and still have the first shot.
        boolean shotHere = AutoBlaze.canHit(client, player, player.getEyePosition(), AutoBlaze.hitboxes(left, left.get(0)),
                terminator, true) != null;
        for (int i = 0; i < 8; i++) {
            // Only the last blaze is priced to the chest, and only in Lower: in Higher the trip is not the table's warps.
            int spot = choose(player, cr, room, lines, order, cooldown, warp, trip, wait, shotHere,
                    chest && !higher && order.length == 1);
            if (spot < 0) {
                return null;
            }
            BlockPos real = PuzzleCoords.real(room.spots()[spot], cr);
            boolean here = AutoPuzzleUtil.at(player, real);
            // The shot is aimed by the usual flow: a spot it has no sure shot from is no use, whatever the table says.
            if (AutoBlaze.canHit(client, player, here ? player.getEyePosition() : eye(room, spot, cr),
                    AutoBlaze.hitboxes(left, left.get(0)), terminator, true) != null) {
                return here ? null : real;
            }
            BANNED.add(spot * 16L + order[0]);
        }
        return null;
    }

    /** The spot of the table the plan goes to next (the one he stands on to stay), -1 for the listed spots. */
    private static int choose(LocalPlayer player, int[] cr, Room room, Line[][] lines, int[] order, int cooldown, int warp,
                              int trip, int wait, boolean shotHere, boolean chest) {
        int n = room.spots().length;
        BlockPos[] spots = new BlockPos[n];
        int here = -1;
        for (int s = 0; s < n; s++) {
            spots[s] = PuzzleCoords.real(room.spots()[s], cr);
            if (AutoPuzzleUtil.at(player, spots[s])) {
                here = s;
            }
        }
        boolean[] known = room.listed().clone();
        if (here >= 0) {
            known[here] = true;
        }
        double[][] plan = rest(room, lines, order, cooldown, warp, trip, chest, null);
        double[][] today = rest(room, lines, order, cooldown, warp, trip, chest, known);
        double best = NEVER, listed = NEVER;
        int spot = -1;
        for (int s = 0; s < n; s++) {
            double from = s == here ? wait : Math.max(wait, warp) + 0.3;
            if (shotHere && order.length > 1) {
                listed = Math.min(listed, wait + Math.max(cooldown, warp) + today[1][s]);
            }
            if (from + Math.min(plan[0][s], today[0][s]) >= Math.max(best, listed)
                    || s != here && (BANNED.contains(-1L - s) || here >= 0 && (room.sees()[here] >> s & 1) == 0
                    || !lands(AutoPuzzleUtil.eyePosition(player, true), spots[s]))) {
                continue;
            }
            listed = Math.min(listed, from + today[0][s]);
            if (from + plan[0][s] < best) {
                best = from + plan[0][s];
                spot = s;
            }
        }
        if (spot < 0 || !following && best > listed - WORTH_TICKS) {
            return -1;
        }
        plans++;
        LOGGER.info("[AutoPuzzles] Blaze: plan for {} blaze(s): {} tick(s) against {} from the listed spots - at {}{}",
                order.length, Math.round(best), Math.round(listed), AutoPuzzleUtil.fmt(spots[spot]),
                spot == here ? ", standing there" : "");
        return spot;
    }

    /** Whether the warp there surely lands: {@link AutoPuzzleUtil#etherwarpAim} also gives an aim that only just clips the block. */
    private static boolean lands(Vec3 eye, BlockPos spot) {
        TeleportUtils.Rotation r = TeleportUtils.getEtherwarpDirection(eye, spot, 57.0);
        return r != null && TeleportUtils.holdsOn(eye, r.yaw(), r.pitch(), 57.0, spot);
    }

    /** The table for the room's rotation: a stand is on its block's low corner in the world, another corner of the room's
     *  block in each rotation. */
    private static Line[][] lines(Room room, int[] cr, boolean terminator, boolean terror) {
        BlockPos zero = PuzzleCoords.real(0, 0, 0, cr);
        BlockPos x = PuzzleCoords.real(1, 0, 0, cr).subtract(zero), z = PuzzleCoords.real(0, 0, 1, cr).subtract(zero);
        boolean farX = x.getX() + x.getZ() < 0, farZ = z.getX() + z.getZ() < 0;
        return room.lines()[(farX ? farZ ? 2 : 3 : farZ ? 1 : 0) * 2 + (terminator ? 1 : 0) + (terror ? 8 : 0)];
    }

    /** The remaining blazes' places in the column from the lowest, in kill order; null when one stands anywhere else. */
    private static int[] order(List<Entity> left, int[] cr, boolean higher) {
        int[] order = new int[left.size()];
        BlockPos bottom = PuzzleCoords.real(0, higher ? HIGHER_Y : LOWER_Y, 0, cr);
        for (int i = 0; i < order.length; i++) {
            Vec3 at = left.get(i).position();
            int site = (int) Math.round((at.y - bottom.getY()) / SPACING);
            if (site < 0 || site >= BLAZES) {
                return null;
            }
            BlockPos stand = PuzzleCoords.real(SIDES[site % 4][0], (higher ? HIGHER_Y : LOWER_Y) + site * SPACING,
                    SIDES[site % 4][1], cr);
            if (at.distanceToSqr(stand.getX(), stand.getY(), stand.getZ()) > 0.01) {
                return null;
            }
            order[i] = site;
        }
        return order;
    }

    /** Whether {@code line} shoots the blaze due after {@code dead} of {@code order} and nothing else still alive. */
    private static boolean usable(int spot, Line line, int[] order, int dead) {
        if (line.target() != order[dead] || BANNED.contains(spot * 16L + line.target())) {
            return false;
        }
        for (int i = dead; i < order.length; i++) {
            if ((line.others() >> order[i] & 1) != 0) {
                return false;
            }
        }
        return true;
    }

    /** Ticks from the first shot to the last kill (with {@code chest}, to the chest click), by blazes already dead and
     *  the spot the next is shot from; {@code only} these spots, null all. */
    private static double[][] rest(Room room, Line[][] lines, int[] order, int cooldown, int warp, int trip,
                                   boolean chest, boolean[] only) {
        int n = room.spots().length;
        double[][] rest = new double[order.length][n];
        for (int dead = order.length - 1; dead >= 0; dead--) {
            for (int s = 0; s < n; s++) {
                rest[dead][s] = NEVER;
                if (only != null && !only[s]) {
                    continue;
                }
                for (Line line : lines[s]) {
                    if (usable(s, line, order, dead)) {
                        rest[dead][s] = Math.min(rest[dead][s], after(room, rest, line, dead, s, cooldown, warp, trip, chest));
                    }
                }
            }
        }
        return rest;
    }

    /** His eye sneaking on a spot, as an etherwarp leaves him. */
    private static Vec3 eye(Room room, int spot, int[] cr) {
        return Vec3.atBottomCenterOf(PuzzleCoords.real(room.spots()[spot], cr)).add(0, 1.05 + AutoPuzzleUtil.EYE_SNEAKING, 0);
    }

    private static double after(Room room, double[][] rest, Line line, int dead, int spot, int cooldown, int warp, int trip,
                                boolean chest) {
        int next = dead + 1;
        if (next == rest.length) {
            // The trip leaves the tick after the shot, one warp a tick; the chest is there once the arrow has landed.
            return chest ? Math.max(line.flight(), 1 + room.walk()[spot]) : line.flight();
        }
        int ready = Math.max(cooldown, line.flight() + trip + 1);
        double best = ready + rest[next][spot];
        double moved = Math.max(ready, warp) + 0.3;
        for (int to = 0; to < rest[next].length; to++) {
            if (moved + rest[next][to] < best && (room.sees()[spot] >> to & 1) != 0 && !BANNED.contains(-1L - to)) {
                best = moved + rest[next][to];
            }
        }
        return best;
    }

    private static void load() {
        List<Room> out = new ArrayList<>(2);
        try (InputStream in = BlazePlan.class.getResourceAsStream("/assets/killer560smod/puzzles/blaze-plan.txt");
             BufferedReader lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            List<BlockPos> spots = new ArrayList<>();
            List<Long> sees = new ArrayList<>();
            List<Integer> walk = new ArrayList<>();
            List<List<List<Line>>> tables = new ArrayList<>();
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                String[] p = line.split(" ");
                switch (p[0]) {
                    case "room" -> {
                        if (!spots.isEmpty()) {
                            out.add(room(spots, sees, walk, tables, AutoBlaze.LOWER_SPOTS));
                        }
                        spots.clear();
                        sees.clear();
                        walk.clear();
                        tables.clear();
                    }
                    case "s" -> {
                        spots.add(new BlockPos(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])));
                        sees.add(Long.parseUnsignedLong(p[4], 16));
                        walk.add(Integer.parseInt(p[5]));
                    }
                    case "t" -> {
                        List<List<Line>> table = new ArrayList<>();
                        for (int i = 0; i < spots.size(); i++) {
                            table.add(new ArrayList<>());
                        }
                        tables.add(table);
                    }
                    default -> tables.get(tables.size() - 1).get(Integer.parseInt(p[0])).add(new Line(
                            Integer.parseInt(p[1]), Integer.parseInt(p[2], 16), Integer.parseInt(p[3])));
                }
            }
            out.add(room(spots, sees, walk, tables, AutoBlaze.HIGHER_SPOTS));
            rooms = out.toArray(new Room[0]);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[AutoPuzzles] Blaze: the table of spots did not load - the listed ones only", e);
        }
    }

    private static Room room(List<BlockPos> spots, List<Long> sees, List<Integer> walk, List<List<List<Line>>> tables,
                             BlockPos[] listed) {
        List<BlockPos> known = List.of(listed);
        boolean[] on = new boolean[spots.size()];
        for (int i = 0; i < on.length; i++) {
            on[i] = known.contains(spots.get(i));
        }
        return new Room(spots.toArray(new BlockPos[0]), on, sees.stream().mapToLong(Long::longValue).toArray(),
                walk.stream().mapToInt(Integer::intValue).toArray(), tables.stream().map(t -> t.stream().map(l -> l.toArray(new Line[0])).toArray(Line[][]::new))
                        .toArray(Line[][][]::new));
    }
}
