package com.killer560.hub.roomsim;


import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * One mimic per map (Floor 5 and up), chosen from the eligible chests. No mimic in the entrance, blood, fairy, puzzle
 * or trap rooms; matching is deliberately generous, since wrongly excluding a room would shrink the candidates.
 */
public final class SimMimic {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-roomsim");

    private static final Random RNG = new Random();

    /** Room-name fragments that mean no mimic can spawn there. Lower case; matched as substrings. */
    private static final String[] INELIGIBLE = {
        "entrance", "blood", "fairy", "puzzle", "trap", "boss"
    };

    /** Every chest that could be the mimic. Copy-on-write: a build adds from the server thread while the picker reads, and the picker relies on insertion order. */
    private static final Set<BlockPos> CANDIDATES = new java.util.concurrent.CopyOnWriteArraySet<>();

    /** The one that actually is. */
    private static volatile BlockPos mimic;
    private static volatile boolean found;
    /** The mimic itself once its chest is opened - a baby zombie, as on Hypixel. Server thread. */
    private static volatile java.util.UUID mimicMob;
    /** Where the mimic mob was last seen (server thread), to tell "dead" from "in a section not ticking". */
    private static volatile BlockPos mimicAt;

    /** Chests already counted, so re-opening one does not count twice. */
    private static final Set<BlockPos> OPENED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Puzzle reward chests (Water Board's, Boulder's): not secrets. Not cleared by {@link #reset}, since a puzzle can place its chest before a reset; each puzzle removes its own. */
    private static final Set<BlockPos> PUZZLE_REWARDS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Marks a puzzle's reward chest, so opening it is not counted as a secret. */
    public static void markPuzzleReward(BlockPos pos) { PUZZLE_REWARDS.add(pos.immutable()); }

    /** Forgets a puzzle reward chest the puzzle has taken away (or whose floor is gone). */
    public static void unmarkPuzzleReward(BlockPos pos) { PUZZLE_REWARDS.remove(pos); }

    private SimMimic() {
    }

    /** Hooks chest interaction so opening one can be the mimic. */
    public static void register() {
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            // Server side, when the use-on-block packet arrives, so a click that skips the client's gameMode still spawns the mimic first.
            if (player instanceof net.minecraft.server.level.ServerPlayer sp && SimAbilities.simServer(sp)) {
                net.minecraft.core.BlockPos pos = hit.getBlockPos();
                // A chest is a secret whether or not it bites.
                if ((level.getBlockState(pos).is(Blocks.CHEST) || level.getBlockState(pos).is(Blocks.TRAPPED_CHEST))
                        && !PUZZLE_REWARDS.contains(pos) && OPENED.add(pos.immutable())) {
                    SimScore.secretFound(pos.immutable());
                }
                openOnServer((net.minecraft.server.level.ServerLevel) level, pos);
            }
            // PASS: the chest still opens.
            return net.minecraft.world.InteractionResult.PASS;
        });
    }

    /** Whether a room of this name can hold the mimic. */
    public static boolean roomEligible(String roomName) {
        if (roomName == null) return false;
        String lower = roomName.toLowerCase(Locale.ROOT);
        for (String bad : INELIGIBLE) {
            if (lower.contains(bad)) return false;
        }
        // A puzzle's name rarely says "puzzle" (Tic Tac Toe, Quiz...): ask the room database for its type.
        com.killer560.hub.roomdatabase.RoomEntry entry = com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(roomName);
        if (entry != null && entry.type != null) {
            String type = entry.type.toLowerCase(Locale.ROOT);
            for (String bad : INELIGIBLE) {
                if (type.contains(bad)) return false;
            }
        }
        return true;
    }

    /** Forgets the map's mimic, for a new one. */
    public static void reset() {
        CANDIDATES.clear();
        OPENED.clear();
        mimic = null;
        found = false;
        mimicMob = null;
    }

    /** Records a chest that could be the mimic, as a room is placed. */
    public static void addCandidate(BlockPos pos) { CANDIDATES.add(pos.immutable()); }

    /** Picks the one mimic chest once the whole map is placed (picking per room would favor early rooms). */
    public static void chooseForMap(net.minecraft.server.level.ServerLevel level) { chooseForMap(level, null); }

    /** The chest chosen as this map's mimic, or null when it has none. */
    public static BlockPos chosen() { return mimic; }

    /** As above, but {@code prefer} is the mimic when still a candidate ({@code /reset} keeps it). */
    public static void chooseForMap(net.minecraft.server.level.ServerLevel level, BlockPos prefer) {
        mimic = null;
        found = false;
        mimicMob = null;
        if (!floorHasMimic()) {
            LOGGER.info("Sim mimic: none on {} - mimics start at Floor 5", SimState.floorLabel());
            return;
        }
        if (CANDIDATES.isEmpty()) {
            // Loud: every room was ineligible or chestless, a generator problem.
            LOGGER.warn("Sim mimic: {} should have one and there is no eligible chest on the floor to be it",
                    SimState.floorLabel());
            return;
        }
        // The mimic is a room's SECRET chest (a database position), where MapPainter.hasLiveMimic and Secret Waypoints
        // look; any other chest only when no secret chest is a candidate.
        List<BlockPos> pool = new ArrayList<>();
        for (BlockPos c : CANDIDATES) {
            if (SimSecrets.PLACED_CHESTS.contains(c)) {
                pool.add(c);
            }
        }
        if (pool.isEmpty()) {
            pool.addAll(CANDIDATES);
        }
        mimic = prefer != null && pool.contains(prefer) ? prefer : pool.get(RNG.nextInt(pool.size()));
        LOGGER.info("Sim mimic: 1 of {} candidate chest(s) on {}, at {}",
                pool.size(), SimState.floorLabel(), mimic);
        // The mimic's chest is a trapped chest (how the map, Secret Waypoints and Kill Mimic tell it apart).
        var state = level.getBlockState(mimic);
        if (SimSecretItems.trapPendingChest(mimic)) {
            // A secret chest that appears when the player comes near appears as the trapped one.
            LOGGER.info("Sim mimic: its chest appears when he comes near it");
        } else if (state.is(Blocks.CHEST)) {
            level.setBlockAndUpdate(mimic, Blocks.TRAPPED_CHEST.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.ChestBlock.FACING,
                            state.getValue(net.minecraft.world.level.block.ChestBlock.FACING)));
        }
    }

    /** Whether this floor gets a mimic: F5 and up exactly one, below none (one lower than {@code SimScore}'s bonus note, on purpose). */
    private static boolean floorHasMimic() {
        String floor = SimState.floorLabel();
        if (floor == null || floor.length() < 2 || floor.charAt(0) != 'F') {
            return false;   // the Entrance, and anything that did not name a floor
        }
        try {
            return Integer.parseInt(floor.substring(1)) >= 5;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** The chest at {@code pos} was opened (server thread): the mimic bites in the same tick, as a baby zombie. It scores when it dies ({@link #tickServer}), not on opening. */
    static boolean openOnServer(net.minecraft.server.level.ServerLevel level, BlockPos pos) {
        if (found || mimic == null || !mimic.equals(pos)) return false;
        found = true;
        BlockPos at = pos.immutable();
        level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        mimicMob = SimMobs.spawnMimic(level, at);
        mimicAt = at;
        // Logged, never said: Hypixel sends no chat line for a mimic.
        LOGGER.info("Sim mimic: chest at {} opened, mimic {} spawned", at.toShortString(), mimicMob);
        return true;
    }

    /** Server thread, every tick (from {@code SimMobs}): the mimic's death is the kill. */
    static void tickServer(net.minecraft.server.level.ServerLevel level) {
        java.util.UUID id = mimicMob;
        if (id == null) return;
        var e = level.getEntity(id);
        if (e == null && (mimicAt == null || !level.isPositionEntityTicking(mimicAt))) {
            return;   // missing in a section the server is not ticking: unknown, not killed
        }
        if (e != null) {
            mimicAt = e.blockPosition();
        }
        if (e == null || !e.isAlive()) {
            mimicMob = null;
            SimScore.mimicKilled();
            LOGGER.info("Sim mimic: killed");
        }
    }

    /** Its mob was discarded (a run restart), not killed - so it must not score. */
    static void forgetMob() { mimicMob = null; }

    /** The live mimic's id, or null - for tests. */
    public static java.util.UUID mimicMob() { return mimicMob; }

    /** Where the mimic's chest is (or was), or null. */
    public static BlockPos position() { return mimic; }
}
