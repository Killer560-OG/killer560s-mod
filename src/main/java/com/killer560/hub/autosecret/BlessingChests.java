package com.killer560.hub.autosecret;

import com.killer560.hub.autopuzzles.RewardChest;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.cheatutils.SecretAuraFeature;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.livemap.autoclear.DungeonMapPathfinder;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.ChestBlock;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Grab Blessing Chests In M7: the chest Higher or Lower Blaze, Creeper Beams and Tic Tac Toe put up once done. Never a
 * secret or score, only a chance of a blessing for the boss, so it is the lowest errand: in the room, on the way, or after
 * the rest. Tic Tac Toe's stands behind the button wall, which falls like a wither door 30 to 56 ticks after the solve.
 */
final class BlessingChests {

    private static final Logger LOGGER = ModLog.get("killer560smod-autosecret");

    /** Room-local column and the heights the chest can be at; Blaze's rides the centre chain up or down, ~5 ticks a block. */
    private record Spot(int x, int z, int minY, int maxY) {
    }

    private static final Spot BLAZE = new Spot(15, 15, 1, 130);
    private static final String TTT = "Tic Tac Toe";
    private static final Map<String, Spot> SPOTS = Map.of("Higher Blaze", BLAZE, "Lower Blaze", BLAZE,
            "Creeper Beams", new Spot(15, 15, 69, 69), TTT, new Spot(2, 16, 70, 70));
    /** Ticks stood in Tic Tac Toe after its last click: the computer's move and the chest ~60, the wall ~56 more. */
    private static final int WALL_TICKS = 160;
    private static final int SCAN_EVERY = 5;
    /** A Blaze chest unmoved this long has arrived. */
    private static final int REST_TICKS = 30;
    /** Ticks a chest not there yet is waited for in its room, and ticks the whole claim may take. */
    private static final int APPEAR_TICKS = 40;
    private static final int CLAIM_TICKS = 600;
    private static final int MAX_TRIPS = 2;

    private static final class Chest {
        BlockPos at;
        long movedAt;
        /** Its column was read at least once. */
        boolean looked;
        boolean done;
        /** Tic Tac Toe's wall still stands. */
        boolean walled;
        int trips;
    }

    private static final Map<String, Chest> chests = new HashMap<>();
    private static final RewardChest CLAIM = new RewardChest("Blessing chest", null, null, 1);
    private static String claiming;
    private static boolean atEnd;
    private static boolean clicking;
    private static int claimTicks;
    private static long ticks;

    private BlessingChests() {
    }

    static boolean on() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED || !AutoSecretConfig.getInstance().isGrabBlessingChests()) {
            return false;
        }
        String floor = DungeonState.getFloor();
        return floor != null && floor.endsWith("7") && DungeonState.isMasterMode() && !DungeonState.isBossPhaseActive();
    }

    /** A new run. */
    static void reset() {
        cancel();
        chests.clear();
    }

    static void cancel() {
        if (claiming != null) {
            CLAIM.reset(Minecraft.getInstance());
            claiming = null;
        }
    }

    /** One tick of a running Autopilot: where each chest is, and whether someone has had it. */
    static void watch(Minecraft client) {
        if (++ticks % SCAN_EVERY != 0 || !on() || client.level == null) {
            return;
        }
        DungeonLayout layout = DungeonLayout.current();
        for (RoomStatus.Room r : RoomStatus.rooms()) {
            Spot s = SPOTS.get(r.name());
            if (s != null) {
                look(client, layout, r, s);
            }
        }
    }

    private static void look(Minecraft client, DungeonLayout layout, RoomStatus.Room r, Spot s) {
        Chest c = chests.computeIfAbsent(r.name(), n -> new Chest());
        int[] cr = layout.clayRotation(r.room());
        if (c.done || cr == null) {
            return;
        }
        BlockPos column = PuzzleCoords.real(s.x(), s.minY(), s.z(), cr);
        if (!client.level.getChunkSource().hasChunk(column.getX() >> 4, column.getZ() >> 4)) {
            return;   // unknown, not "none": what was seen stands
        }
        c.looked = true;
        if (TTT.equals(r.name())) {
            c.walled = !client.level.getBlockState(PuzzleCoords.real(7, 70, 16, cr)).isAir();
        }
        BlockPos found = null;
        BlockPos.MutableBlockPos p = column.mutable();
        for (int y = s.minY(); y <= s.maxY() && found == null; y++) {
            p.setY(y + column.getY() - s.minY());   // the sim floor's shift
            if (client.level.getBlockState(p).getBlock() instanceof ChestBlock) {
                found = p.immutable();
            }
        }
        if (found != null && (SecretAuraFeature.isDone(found) || com.killer560.hub.util.ChestWindows.lidOpen(client.level, found))
                && !(clicking && r.name().equals(claiming))) {
            c.done = true;
            LOGGER.info("[AutoSecret] blessing chest in {}: already opened", r.name());
        } else if (found == null || !found.equals(c.at)) {
            c.at = found;
            c.movedAt = ticks;
        }
    }

    private static boolean atRest(String room, Chest c) {
        return !c.walled && (SPOTS.get(room) != BLAZE || ticks - c.movedAt >= REST_TICKS);
    }

    /**
     * The room whose chest to get now, or null. Before the end only one that costs next to nothing: in the room he is in,
     * or in a room no further round than {@code next}. At the end any of them, the nearest first.
     *
     * @param next the room he is bound for, -1 for none
     */
    static RoomStatus.Room pick(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist, int here,
                                int next, boolean end, Set<String> puzzlesDone) {
        if (!on()) {
            return null;
        }
        RoomStatus.Room best = null;
        for (RoomStatus.Room r : rooms) {
            Spot s = SPOTS.get(r.name());
            if (s == null || !dist.containsKey(r.room())) {
                continue;
            }
            look(Minecraft.getInstance(), layout, r, s); // a lid already up is never set off for
            Chest c = chests.get(r.name());
            if (c.done || c.trips >= MAX_TRIPS || r.failed()) {
                continue;
            }
            boolean there = c.at != null;
            boolean unread = !c.looked && r.cleared();   // done, its chunk never sent: go and see
            // Creeper Beams puts the chest up the moment they are done: the answer may still be on its way.
            // Tic Tac Toe takes ~6 s from the last click to an open wall: only waited for with nothing else left.
            boolean ttt = TTT.equals(r.name());
            boolean due = (ttt ? end : r.room() == here && SPOTS.get(r.name()) != BLAZE) && puzzlesDone.contains(r.name());
            if (!there && !unread && !due) {
                continue;
            }
            if (!end && (there && !atRest(r.name(), c) || r.room() != here && !onTheWay(layout, dist, r.room(), next))) {
                continue;
            }
            if (best == null || dist.get(r.room()) < dist.get(best.room())) {
                best = r;
            }
        }
        if (best != null) {
            claiming = best.name();
            atEnd = end;
            clicking = false;
            claimTicks = 0;
            chests.get(claiming).trips++;
        }
        return best;
    }

    private static boolean onTheWay(DungeonLayout layout, Map<Integer, Integer> dist, int room, int next) {
        if (next < 0 || !dist.containsKey(next)) {
            return false;
        }
        List<DungeonMapPathfinder.RoomStep> on = DungeonMapPathfinder.findPath(layout, room, next, false);
        return on != null && dist.get(room) + on.size() - 1 <= dist.get(next);
    }

    /** One tick in the chest's room; true once he is done here. */
    static boolean claim(Minecraft client) {
        String room = claiming;
        Chest c = room == null ? null : chests.get(room);
        if (c == null) {
            return true;
        }
        claimTicks++;
        if (!clicking) {
            DungeonLayout layout = DungeonLayout.current();
            for (RoomStatus.Room r : RoomStatus.rooms()) {
                if (r.name().equals(room)) {
                    look(client, layout, r, SPOTS.get(room));
                }
            }
            if (c.done) {
                return over("someone else had it");
            }
            if (c.at == null) {
                return claimTicks > (TTT.equals(room) ? WALL_TICKS : APPEAR_TICKS) && over("there is none");
            }
            if (!atRest(room, c)) {
                if (TTT.equals(room)) {
                    return claimTicks > WALL_TICKS && over("the wall stayed shut");
                }
                // Nothing else waiting: stand for it. Otherwise leave it and come back.
                if (atEnd && claimTicks < CLAIM_TICKS) {
                    return false;
                }
                c.trips--;
                claiming = null;
                LOGGER.info("[AutoSecret] blessing chest in {}: still moving - later", room);
                return true;
            }
            clicking = true;
            LOGGER.info("[AutoSecret] blessing chest in {} is at {}", room, c.at.toShortString());
            CLAIM.startAt(c.at);
        }
        CLAIM.tick(client);
        if (CLAIM.isFinished()) {
            return over("claimed");
        }
        return (CLAIM.noWay() || claimTicks > CLAIM_TICKS) && over("could not be opened");
    }

    private static boolean over(String why) {
        chests.get(claiming).done = true;
        LOGGER.info("[AutoSecret] blessing chest in {}: {} after {} tick(s)", claiming, why, claimTicks);
        cancel();
        return true;
    }
}
