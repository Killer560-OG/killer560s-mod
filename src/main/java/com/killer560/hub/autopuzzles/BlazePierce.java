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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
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
 * Auto Blaze's plan for a shortbow with Piercing: one arrow through the next two blazes in the kill order.
 * <p>
 * The ten blazes always stand at the same spots, so the lines through any two of them are worked out ahead of time
 * ({@code puzzles/blaze-pierce.txt}: standing blocks, which sees which, and what each can shoot). In the room only the
 * order is new: the whole rest of the room is planned over that table, single and piercing shots and the warps between
 * them, and followed only while it beats one arrow a blaze. Before a piercing shot goes, {@link #aim} checks its line
 * against the live room.
 */
final class BlazePierce {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final int BLAZES = 10;
    private static final int LOWER_Y = 29, HIGHER_Y = 79, SPACING = 4;
    private static final int[][] SIDES = {{15, 13}, {13, 15}, {15, 17}, {17, 15}};
    private static final int NEVER = 9999;
    /** Ticks a plan with piercing shots must save over one arrow a blaze to be followed. */
    private static final int WORTH_TICKS = 1;
    /** Ticks of one warp besides the round trip: the sneak, the use, the landing and the swap back to the bow. */
    private static final int WARP_TICKS = 4;
    /** A usual flight of the last arrow, ticks. */
    private static final int LAST_FLIGHT = 4;
    /** An arrow leaves from the middle of his eye on Hypixel, not from beside it as {@link AutoPuzzleUtil#arrowOrigin} has it. */
    private static final double ARROW_BELOW_EYE = -0.1;
    /** How far off its aim an arrow may fly without reaching the second blaze past the first, degrees. */
    private static final int STRAY_DEG = 2;

    /** What a spot can shoot: {@code first} alone ({@code second} -1) or then {@code second}; {@code others} must be dead. */
    private record Line(int first, int second, int others, int flight, float yaw, float pitch) {
    }

    /** {@code lines[table][spot]}, a table per room rotation without and with side arrows. */
    private record Room(BlockPos[] spots, long[] sees, Line[][][] lines) {
    }

    /** What to do next: stand on {@code spot} ({@code here}: he does) and shoot one blaze or, with {@code pair}, two. */
    record Step(BlockPos spot, boolean here, Line pair, float yaw, long key) {
    }

    private static volatile Room[] rooms;
    private static boolean asked = false;

    private static final Set<Long> BANNED = new HashSet<>();
    /** Piercing lines already judged in this room; the ones that do not hold are in {@link #BANNED}. */
    private static final Set<Long> CHECKED = new HashSet<>();
    /** The plan has been acted on in this room: it is followed to the end, also once only single shots are left in it. */
    private static boolean following = false;
    private static List<Object> plannedFor = List.of();
    private static Step planned;
    private static Vec3 aimedFrom;
    private static Step aimedFor;
    private static float[] aimed;
    /** Piercing shots in a row that killed only the first blaze; at {@link #MAX_FAILS} the room is played without them. */
    private static int fails = 0;
    private static final int MAX_FAILS = 2;
    private static int plans = 0, fired = 0, killed = 0;

    private BlazePierce() {
    }

    static void reset() {
        BANNED.clear();
        CHECKED.clear();
        following = false;
        plannedFor = List.of();
        planned = null;
        aimedFor = null;
        aimedFrom = null;
        fails = 0;
    }

    static void shot() {
        fired++;
        following = true;
    }

    static void moving() {
        following = true;
    }

    static void result(boolean both) {
        if (both) {
            killed++;
            fails = 0;
        } else if (++fails >= MAX_FAILS) {
            LOGGER.info("[AutoPuzzles] Blaze: {} piercing shots in a row killed one blaze - one arrow a blaze from here", fails);
        }
    }

    /** For the testkit: {plans made with a piercing shot, piercing shots, piercing shots that killed both}. */
    static int[] testProbe() {
        return new int[]{plans, fired, killed};
    }

    static void ban(Step step) {
        BANNED.add(step.key());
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
     * The next step of the plan for {@code left} (in kill order), or null when Auto Blaze plays on as without Piercing:
     * the bow has none, extra arrows of Terror armor would fly too, or no piercing shot makes the rest shorter.
     */
    static Step next(Minecraft client, LocalPlayer player, List<Entity> left, int[] cr, boolean higher, boolean terminator,
                     long sinceShot) {
        if (left.size() < (following ? 1 : 2) || fails >= MAX_FAILS) {
            return null;
        }
        ItemStack bow = bow(player);
        if (ItemNbt.enchant(bow, "piercing") < 1 || terminator != "TERMINATOR".equals(ItemNbt.skyblockId(bow))
                || com.killer560.hub.modules.Modules.installed("i4sensors")
                && com.killer560.hub.i4sensors.TerrorAim.pieces(player) >= 2) {
            return null;
        }
        Room[] table = rooms;
        if (table == null) {
            if (!asked) {
                asked = true;
                Util.ioPool().execute(BlazePierce::load);
            }
            return null;
        }
        List<Object> key = List.of(left.get(0).getId(), left.size(), player.blockPosition());
        if (!key.equals(plannedFor)) {
            plannedFor = key;
            planned = plan(client, player, left, cr, table[higher ? 1 : 0], higher, terminator,
                    AttackCooldown.shotTicks(client, bow), sinceShot);
        }
        return planned;
    }

    private static Step plan(Minecraft client, LocalPlayer player, List<Entity> left, int[] cr, Room room, boolean higher,
                             boolean terminator, int cooldown, long sinceShot) {
        int[] order = cr == null ? null : order(left, cr, higher);
        if (order == null) {
            return null;
        }
        Line[][] lines = lines(room, cr, terminator);
        int trip = (com.killer560.hub.util.PingTracker.automationMsLagFree() + 49) / 50;
        int warp = WARP_TICKS + Math.max(1, trip);
        int wait = (int) Math.max(0, cooldown - sinceShot);
        check(client, player, left, cr, room, lines, order, terminator);
        for (int i = 0; i < 8; i++) {
            Step step = choose(client, player, cr, room, lines, order, cooldown, warp, trip, wait);
            if (step == null || step.pair() != null) {
                return step;
            }
            // A single shot is aimed by the usual flow: a spot it has no sure shot from is no use, whatever the table says.
            int spot = (int) (-1L - step.key());
            if (AutoBlaze.canHit(client, player, step.here() ? player.getEyePosition() : eye(room, spot, cr),
                    AutoBlaze.hitboxes(left, left.get(0)), terminator, true) != null) {
                return step;
            }
            BANNED.add(spot * 256L + order[0] * 16L + 15);
        }
        return null;
    }

    private static Step choose(Minecraft client, LocalPlayer player, int[] cr, Room room, Line[][] lines, int[] order,
                               int cooldown, int warp, int trip, int wait) {
        int n = room.spots().length;
        double[][] pierced = rest(room, lines, order, cooldown, warp, trip, true);
        double[][] single = rest(room, lines, order, cooldown, warp, trip, false);
        BlockPos[] spots = new BlockPos[n];
        int here = -1;
        for (int s = 0; s < n; s++) {
            spots[s] = PuzzleCoords.real(room.spots()[s], cr);
            if (AutoPuzzleUtil.at(player, spots[s])) {
                here = s;
            }
        }
        double best = NEVER, bestSingle = NEVER;
        int spot = -1;
        for (int s = 0; s < n; s++) {
            double from = s == here ? wait : Math.max(wait, warp) + 0.3;
            if (from + Math.min(pierced[0][s], single[0][s]) >= Math.max(best, bestSingle)
                    || s != here && (BANNED.contains(-1L - s) || here >= 0 && (room.sees()[here] >> s & 1) == 0
                    || !lands(AutoPuzzleUtil.eyePosition(player, true), spots[s]))) {
                continue;
            }
            bestSingle = Math.min(bestSingle, from + single[0][s]);
            if (from + pierced[0][s] < best) {
                best = from + pierced[0][s];
                spot = s;
            }
        }
        // One arrow a blaze is counted at its best: no warp and no flight longer than the bow's cooldown.
        bestSingle = Math.min(bestSingle, wait + (order.length - 1) * cooldown + LAST_FLIGHT);
        if (spot < 0 || !following && best > bestSingle - WORTH_TICKS) {
            return null;
        }
        plans++;
        Line pair = null;
        for (Line line : lines[spot]) {
            if (line.second() >= 0 && usable(spot, line, order, 0)
                    && (pair == null || line.flight() < pair.flight())) {
                pair = line;
            }
        }
        if (pair != null && pierced[0][spot] >= singleFirst(room, lines, order, cooldown, warp, trip, spot, pierced)) {
            pair = null;
        }
        LOGGER.info("[AutoPuzzles] Blaze: Piercing plan for {} blaze(s): {} tick(s) against {} with one arrow a blaze - {} at {}{}",
                order.length, Math.round(best), Math.round(bestSingle), pair != null ? "two with one arrow" : "one",
                AutoPuzzleUtil.fmt(spots[spot]), spot == here ? ", standing there" : "");
        long key = spot != here || pair == null ? -1L - spot : key(spot, pair);
        return new Step(spots[spot], spot == here, pair, pair == null ? 0f : pair.yaw() + turn(cr), key);
    }

    /** Whether the warp there surely lands: {@link AutoPuzzleUtil#etherwarpAim} also gives an aim that only just clips the block. */
    private static boolean lands(Vec3 eye, BlockPos spot) {
        TeleportUtils.Rotation r = TeleportUtils.getEtherwarpDirection(eye, spot, 57.0);
        return r != null && TeleportUtils.holdsOn(eye, r.yaw(), r.pitch(), 57.0, spot);
    }

    /** The table for the room's rotation: a stand is on its block's low corner in the world, another corner of the room's
     *  block in each rotation. */
    private static Line[][] lines(Room room, int[] cr, boolean terminator) {
        BlockPos zero = PuzzleCoords.real(0, 0, 0, cr);
        BlockPos x = PuzzleCoords.real(1, 0, 0, cr).subtract(zero), z = PuzzleCoords.real(0, 0, 1, cr).subtract(zero);
        boolean farX = x.getX() + x.getZ() < 0, farZ = z.getX() + z.getZ() < 0;
        return room.lines()[(farX ? farZ ? 2 : 3 : farZ ? 1 : 0) * 2 + (terminator ? 1 : 0)];
    }

    /** Degrees from a yaw in the room's own coordinates to the world's. */
    private static float turn(int[] cr) {
        BlockPos z = PuzzleCoords.real(0, 0, 1, cr).subtract(PuzzleCoords.real(0, 0, 0, cr));
        return (float) Math.toDegrees(Math.atan2(-z.getX(), z.getZ()));
    }

    private static long key(int spot, Line pair) {
        return spot * 256L + pair.first() * 16L + (pair.second() & 15);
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

    /** Whether {@code line} shoots the blaze(s) due after {@code dead} of {@code order} and nothing else still alive. */
    private static boolean usable(int spot, Line line, int[] order, int dead) {
        if (line.first() != order[dead] || BANNED.contains(key(spot, line)) || line.second() >= 0
                && (dead + 1 >= order.length || line.second() != order[dead + 1])) {
            return false;
        }
        for (int i = dead; i < order.length; i++) {
            if ((line.others() >> order[i] & 1) != 0) {
                return false;
            }
        }
        return true;
    }

    /** Ticks from the first shot to the last kill, by blazes already dead and the spot the next is shot from. */
    private static double[][] rest(Room room, Line[][] lines, int[] order, int cooldown, int warp, int trip, boolean pierce) {
        int n = room.spots().length;
        double[][] rest = new double[order.length][n];
        for (int dead = order.length - 1; dead >= 0; dead--) {
            for (int s = 0; s < n; s++) {
                rest[dead][s] = NEVER;
                for (Line line : lines[s]) {
                    if ((pierce || line.second() < 0) && usable(s, line, order, dead)) {
                        rest[dead][s] = Math.min(rest[dead][s], after(room, rest, line, dead, s, cooldown, warp, trip));
                    }
                }
            }
        }
        return rest;
    }

    /** Judges every line the order allows from its own spot in the live room, before any warp for it; once a room. */
    private static void check(Minecraft client, LocalPlayer player, List<Entity> left, int[] cr, Room room, Line[][] lines,
                              int[] order, boolean terminator) {
        for (int dead = 0; dead + 1 < order.length; dead++) {
            for (int s = 0; s < lines.length; s++) {
                for (Line line : lines[s]) {
                    if (line.second() >= 0 && usable(s, line, order, dead) && CHECKED.add(key(s, line))
                            && !holds(client, player, eye(room, s, cr), line.yaw() + turn(cr), line.pitch(),
                            left.subList(dead, left.size()), terminator)) {
                        BANNED.add(key(s, line));
                    }
                }
            }
        }
    }

    /** His eye sneaking on a spot, as an etherwarp leaves him. */
    private static Vec3 eye(Room room, int spot, int[] cr) {
        return Vec3.atBottomCenterOf(PuzzleCoords.real(room.spots()[spot], cr)).add(0, 1 + AutoPuzzleUtil.EYE_SNEAKING, 0);
    }

    private static double singleFirst(Room room, Line[][] lines, int[] order, int cooldown, int warp, int trip, int spot,
                                      double[][] rest) {
        double best = NEVER;
        for (Line line : lines[spot]) {
            if (line.second() < 0 && usable(spot, line, order, 0)) {
                best = Math.min(best, after(room, rest, line, 0, spot, cooldown, warp, trip));
            }
        }
        return best;
    }

    private static double after(Room room, double[][] rest, Line line, int dead, int spot, int cooldown, int warp, int trip) {
        int next = dead + (line.second() < 0 ? 1 : 2);
        if (next == rest.length) {
            return line.flight();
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

    /** {yaw, pitch} of the step's piercing shot from his eye as he stands, or null when the live room does not bear it out. */
    static float[] aim(Minecraft client, LocalPlayer player, Step step, List<Entity> left, boolean terminator) {
        Vec3 eye = player.getEyePosition();
        if (step != aimedFor || !eye.equals(aimedFrom)) {
            aimedFor = step;
            aimedFrom = eye;
            float[] dir = {step.yaw(), step.pair().pitch()};
            aimed = holds(client, player, eye, dir[0], dir[1], left, terminator) ? dir : null;
        }
        return aimed;
    }

    /**
     * Whether the arrow kills the first of {@code left} and then, a tick or more later, the second; can not reach the
     * second without the first even {@link #STRAY_DEG} off its aim; and no arrow of the shot touches any other blaze.
     */
    static boolean holds(Minecraft client, LocalPlayer player, Vec3 eye, float yaw, float pitch, List<Entity> left,
                         boolean terminator) {
        Vec3 from = eye.add(0, ARROW_BELOW_EYE, 0);
        AABB first = box(left.get(0), 0.35, 0.8), second = box(left.get(1), 0.35, 0.8);
        float m = AutoBlaze.MARGIN_DEG;
        for (float[] off : new float[][]{{0, 0}, {m, 0}, {-m, 0}, {0, m}, {0, -m}}) {
            if (flight(client, player, from, yaw + off[0], pitch + off[1], first, second) != BOTH) {
                return false;
            }
        }
        AABB sureFirst = box(left.get(0), 0.5, 1.0), maybeSecond = box(left.get(1), 0.75, 1.45);
        for (int dy = -STRAY_DEG; dy <= STRAY_DEG; dy++) {
            for (int dp = -STRAY_DEG; dp <= STRAY_DEG; dp++) {
                if (flight(client, player, from, yaw + dy, pitch + dp, sureFirst, maybeSecond) == WRONG) {
                    return false;
                }
            }
        }
        List<AutoBlaze.BlazeHitbox> center = new ArrayList<>(left.size()), side = new ArrayList<>(left.size());
        for (int i = 0; i < left.size(); i++) {
            AABB box = box(left.get(i), 0.75, 1.45);
            center.add(new AutoBlaze.BlazeHitbox(box, i < 2));
            side.add(new AutoBlaze.BlazeHitbox(box, i < 1));
        }
        return AutoBlaze.clearOfOthers(client, player, from, yaw, pitch, center, 3.0)
                && (!terminator || AutoBlaze.clearOfOthers(client, player, from, yaw + 5f, pitch, side, 3.0)
                && AutoBlaze.clearOfOthers(client, player, from, yaw - 5f, pitch, side, 3.0));
    }

    /** Around the blaze under a label stand, as {@link AutoBlaze}'s hitboxes. */
    private static AABB box(Entity stand, double half, double halfHeight) {
        Vec3 c = stand.getBoundingBox().getCenter();
        return new AABB(c.x - half, c.y - 1.0 - halfHeight, c.z - half, c.x + half, c.y - 1.0 + halfHeight, c.z + half);
    }

    private static final int NEITHER = 0, BOTH = 1, WRONG = 2;

    /** BOTH: the first box, then in a later tick the second. WRONG: the second without the first before it. */
    private static int flight(Minecraft client, LocalPlayer player, Vec3 from, float yaw, float pitch, AABB first, AABB second) {
        Vec3 at = from;
        Vec3 motion = AutoPuzzleUtil.look(yaw, pitch).scale(3.0);
        boolean hitFirst = false;
        for (int tick = 0; tick <= 60; tick++) {
            Vec3 to = at.add(motion);
            BlockHitResult block = client.level.clip(new net.minecraft.world.level.ClipContext(at, to,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, player));
            boolean lands = block.getType() != HitResult.Type.MISS;
            Vec3 end = lands ? block.getLocation() : to;
            boolean touchesFirst = first.contains(at) || first.clip(at, end).isPresent();
            if (second.contains(at) || second.clip(at, end).isPresent()) {
                return hitFirst ? BOTH : touchesFirst ? NEITHER : WRONG;
            }
            hitFirst |= touchesFirst;
            if (lands) {
                return NEITHER;
            }
            at = to;
            motion = new Vec3(motion.x * 0.99, motion.y * 0.99 - 0.05, motion.z * 0.99);
        }
        return NEITHER;
    }

    private static void load() {
        List<Room> out = new ArrayList<>(2);
        try (InputStream in = BlazePierce.class.getResourceAsStream("/assets/killer560smod/puzzles/blaze-pierce.txt");
             BufferedReader lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            List<BlockPos> spots = new ArrayList<>();
            List<Long> sees = new ArrayList<>();
            List<List<List<Line>>> tables = new ArrayList<>();
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                String[] p = line.split(" ");
                switch (p[0]) {
                    case "room" -> {
                        if (!spots.isEmpty()) {
                            out.add(room(spots, sees, tables));
                        }
                        spots.clear();
                        sees.clear();
                        tables.clear();
                    }
                    case "s" -> {
                        spots.add(new BlockPos(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])));
                        sees.add(Long.parseUnsignedLong(p[4], 16));
                    }
                    case "t" -> {
                        List<List<Line>> table = new ArrayList<>();
                        for (int i = 0; i < spots.size(); i++) {
                            table.add(new ArrayList<>());
                        }
                        tables.add(table);
                    }
                    default -> {
                        boolean pair = p.length > 5;
                        tables.get(tables.size() - 1).get(Integer.parseInt(p[0])).add(new Line(Integer.parseInt(p[1]),
                                pair ? Integer.parseInt(p[2]) : -1, Integer.parseInt(p[3], 16), Integer.parseInt(p[4]),
                                pair ? Float.parseFloat(p[5]) : 0f, pair ? Float.parseFloat(p[6]) : 0f));
                    }
                }
            }
            out.add(room(spots, sees, tables));
            rooms = out.toArray(new Room[0]);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[AutoPuzzles] Blaze: the Piercing table did not load - one arrow a blaze", e);
        }
    }

    private static Room room(List<BlockPos> spots, List<Long> sees, List<List<List<Line>>> tables) {
        return new Room(spots.toArray(new BlockPos[0]), sees.stream().mapToLong(Long::longValue).toArray(),
                tables.stream().map(t -> t.stream().map(l -> l.toArray(new Line[0])).toArray(Line[][]::new))
                        .toArray(Line[][][]::new));
    }

    /**
     * For the testkit, in a Blaze room: every piercing line of the table judged from its own spot with only its two blazes
     * passed, in the right order and swapped, and every warp it lists. @return {lines that hold in order, lines that hold
     * swapped, lines looked at, warps that do not surely land}
     */
    static int[] judgeTableForTest(List<Entity> all, int[] cr, boolean higher, boolean terminator) {
        Minecraft client = Minecraft.getInstance();
        if (rooms == null) {
            load();
        }
        Room room = rooms[higher ? 1 : 0];
        int[] order = order(all, cr, higher);
        Line[][] lines = lines(room, cr, terminator);
        float turn = turn(cr);
        int[] out = new int[4];
        for (int s = 0; order != null && s < lines.length; s++) {
            Vec3 eye = eye(room, s, cr);
            for (int to = 0; to < lines.length; to++) {
                if ((room.sees()[s] >> to & 1) != 0 && !lands(eye, PuzzleCoords.real(room.spots()[to], cr))) {
                    out[3]++;
                    LOGGER.info("[AutoPuzzles] Blaze: the table's warp {} to {} does not land", s, to);
                }
            }
            for (Line line : lines[s]) {
                if (line.second() < 0) {
                    continue;
                }
                Entity a = null, b = null;
                for (int i = 0; i < order.length; i++) {
                    a = order[i] == line.first() ? all.get(i) : a;
                    b = order[i] == line.second() ? all.get(i) : b;
                }
                out[2]++;
                out[0] += holds(client, client.player, eye, line.yaw() + turn, line.pitch(), List.of(a, b), terminator) ? 1 : 0;
                out[1] += holds(client, client.player, eye, line.yaw() + turn, line.pitch(), List.of(b, a), terminator) ? 1 : 0;
            }
        }
        return out;
    }
}
