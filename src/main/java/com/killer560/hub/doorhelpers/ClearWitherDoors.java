package com.killer560.hub.doorhelpers;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.util.ClientChunks;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Clear Wither Doors (cheat build only, off by default; killer560 2026-12-01: "It just makes them glass for wither doors and
 * for the door at green room"). While on, in a dungeon, every wither door's blocks and the green room gate's blocks are
 * swapped for glass on the CLIENT level only (all three layers of each). Glass is a full cube like coal and infested bricks, so collision and movement
 * are untouched; the server never hears of it.
 *
 * <p>Doors come from {@link DoorScanner} (ticked by {@link DoorHelpersFeature}, no second detector). Each pass (every
 * {@link #EVERY} ticks, and at once when a door's chunk is sent again) swaps any block of a door's 3x4x3 volume that still
 * reads as the door's own block and keeps the real state in {@link #SAVED}. Anything the server or a rolled back dig sets
 * there as the door's own block is turned to glass in the same call. When the door opens the server's update replaces the
 * glass (barrier, then air), which is never put back. {@link #restore} (switch off, leaving the dungeon or the boss) puts the
 * real blocks back where the glass still stands. Blood doors are never touched. Other readers of a door's block ask
 * {@link #real} so classification, the map and the openers still see coal and bricks.
 */
public final class ClearWitherDoors {

    public static final String HIDE_PARTICLES = "hidebreakparticles";
    public static final IslandConfig CFG = IslandConfig.of("clearwitherdoors", "settings").flag(HIDE_PARTICLES, false);

    private static final int EVERY = 4;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    /** Real state of every block now shown as glass: at most 36 per door, emptied with the world. */
    private static final Map<BlockPos, BlockState> SAVED = new ConcurrentHashMap<>();
    private static Level savedLevel;
    private static Level passLevel;
    private static int wait;
    /** The block the player is digging and the tick of its last dig call: a dig is computed from the REAL block, never the glass. */
    private static BlockPos digPos;

    /** Glass in the world cannot be kept out of a capture: while Stream Safe covers this, the doors stay real. */
    private static final com.killer560.hub.util.StreamSafeOverlay.Key SAFE = com.killer560.hub.util.StreamSafeOverlay.key(
            "Clear Wither Doors", com.killer560.hub.util.StreamSafeOverlay.Category.BLOCKS);

    private ClearWitherDoors() {
    }

    public static boolean wanted() {
        return BuildVariant.CHEAT_FEATURES_ENABLED && CFG.isEnabledRaw() && !SAFE.on();
    }

    /** Hide Door Break Particles: its own switch, on with or without the glass. */
    public static boolean particlesWanted() {
        return BuildVariant.CHEAT_FEATURES_ENABLED && CFG.on(HIDE_PARTICLES);
    }

    /** Whether break particles at {@code pos} are dropped: by position, since a dug block may read glass or coal. */
    public static boolean hidesParticles(BlockPos pos) {
        if (!particlesWanted()) {
            return false;
        }
        boolean[] hit = {false};
        DoorScanner.forEachDoor(d -> hit[0] |= d.type() != DoorScanner.DoorType.NORMAL && inDoor(d, pos, 0));
        return hit[0];
    }

    /** Whether {@code pos} is in the 3 wide, 3 deep column of {@code d}, from {@code minDy} to 3 above its base. */
    private static boolean inDoor(DoorScanner.Door d, BlockPos pos, int minDy) {
        int dy = pos.getY() - d.basePos().getY();
        return Math.abs(pos.getX() - d.x()) <= 1 && Math.abs(pos.getZ() - d.z()) <= 1 && dy >= minDy && dy < 4;
    }

    /** Whether {@code state} is a glassed door's own block and {@code pos} is in that kind of door (never a blood door). */
    private static boolean ownDoorBlock(BlockPos pos, BlockState state, int minDy) {
        DoorScanner.DoorType type = state.is(Blocks.COAL_BLOCK) ? DoorScanner.DoorType.WITHER
                : state.is(Blocks.INFESTED_CHISELED_STONE_BRICKS) ? DoorScanner.DoorType.ENTRANCE : null;
        if (type == null) {
            return false;
        }
        boolean[] hit = {false};
        DoorScanner.forEachDoor(d -> hit[0] |= d.type() == type && inDoor(d, pos, minDy));
        return hit[0];
    }

    /** Break and dig particles of a glassed door are glass ones, also just below it, where its blocks sink to. */
    public static BlockState particleState(BlockPos pos, BlockState state) {
        return wanted() && ownDoorBlock(pos, state, -4) ? Blocks.GLASS.defaultBlockState() : state;
    }

    /** A door's chunk came again with its real blocks: glass them now, not at the next pass. */
    static void chunkSent(Level level, int chunkX, int chunkZ) {
        if (level != savedLevel || SAVED.isEmpty() || !wanted()) {
            return;
        }
        passLevel = level;
        DoorScanner.forEachDoor(d -> {
            if (Math.abs(d.x() - (chunkX << 4) - 8) <= 9 && Math.abs(d.z() - (chunkZ << 4) - 8) <= 9) {
                door(d);
            }
        });
    }

    /** The block's real state: the one under the glass where this feature swapped it, else what the level holds. */
    public static BlockState real(Level level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        if (SAVED.isEmpty() || !s.is(Blocks.GLASS) || level != savedLevel) {
            return s;
        }
        BlockState o = SAVED.get(pos);
        return o != null ? o : s;
    }

    /** Test hook: how many blocks are shown as glass now. */
    public static int swapped() {
        return SAVED.size();
    }

    static void tick(Minecraft client) {
        if (client.level != savedLevel) {
            SAVED.clear();
            savedLevel = client.level;
        }
        if (--wait > 0) {
            return;
        }
        wait = EVERY;
        passLevel = client.level;
        DoorScanner.forEachDoor(ClearWitherDoors::door);
    }

    private static void door(DoorScanner.Door d) {
        boolean wither = d.type() == DoorScanner.DoorType.WITHER;
        if ((!wither && d.type() != DoorScanner.DoorType.ENTRANCE) || !ClientChunks.isLoadedAt(passLevel, d.x(), d.z())) {
            return;
        }
        Block own = wither ? Blocks.COAL_BLOCK : Blocks.INFESTED_CHISELED_STONE_BRICKS;
        // An odd grid column joins rooms side by side in x, so its wall (the slab) runs along z.
        boolean alongZ = Math.floorMod(Math.floorDiv(d.x() + 185, 16), 2) == 1;
        BlockPos base = d.basePos();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        // Three layers deep (the side nearest you, the middle, the side nearest the next room), 3 wide, 4 tall. A layer
        // only goes to glass where it reads as the door's own block, so a wall block of a room is never touched.
        for (int t = -1; t <= 1; t++) {
            for (int w = -1; w <= 1; w++) {
                for (int dy = 0; dy < 4; dy++) {
                    p.set(base.getX() + (alongZ ? t : w), base.getY() + dy, base.getZ() + (alongZ ? w : t));
                    BlockState cur = passLevel.getBlockState(p);
                    if (SAVED.containsKey(p)) {
                        // Air is kept too: it can be a dig's prediction, whose rollback must still read as this door.
                        if (cur.is(Blocks.GLASS) || cur.isAir()) {
                            continue;
                        }
                        SAVED.remove(p); // the server changed it (door opening, chunk resent)
                    }
                    if (cur.is(own)) {
                        SAVED.put(p.immutable(), cur);
                        passLevel.setBlock(p, Blocks.GLASS.defaultBlockState(), FLAGS);
                    }
                }
            }
        }
    }

    /**
     * Called before vanilla starts or continues a dig (MultiPlayerGameMode): puts the real block back under the player's
     * dig, so its speed, its STOP_DESTROY timing and its outcome are those of coal or bricks, never of glass (0.3 hardness
     * would send the stop early and drop the door to air on his screen).
     */
    public static void beforeDig(BlockPos pos) {
        var level = Minecraft.getInstance().level;
        BlockState real = SAVED.remove(pos);
        if (level == null || (real == null && !pos.equals(digPos))) {
            return;
        }
        if (real != null && level == savedLevel && level.getBlockState(pos).is(Blocks.GLASS)) {
            level.setBlock(pos, real, FLAGS);
        }
        digPos = pos.immutable();
    }

    /** Called after the dig call: the glass goes back over a door block the dig left standing, so a click never shows the real block. */
    public static void afterDig(BlockPos pos) {
        var level = Minecraft.getInstance().level;
        if (level == null || level != savedLevel || !pos.equals(digPos)) {
            return;
        }
        BlockState cur = level.getBlockState(pos);
        if (!cur.isAir() && !cur.is(Blocks.GLASS) && (cur.is(Blocks.COAL_BLOCK) || cur.is(Blocks.INFESTED_CHISELED_STONE_BRICKS))) {
            SAVED.put(pos.immutable(), cur);
            level.setBlock(pos, Blocks.GLASS.defaultBlockState(), FLAGS);
        }
    }

    /**
     * A block the server sets on a glassed door (update, the dig's ack, or a predicted dig rolled back) stays glass, its
     * real state kept, however long ago the dig was: otherwise the real block shows until the next pass.
     */
    public static BlockState glassFor(BlockPos pos, BlockState state) {
        Level level = Minecraft.getInstance().level;
        if (level == null || level != savedLevel
                || !(state.is(Blocks.COAL_BLOCK) || state.is(Blocks.INFESTED_CHISELED_STONE_BRICKS))
                || !(SAVED.containsKey(pos) || ownDoorBlock(pos, state, 0))) {
            return state;
        }
        SAVED.put(pos.immutable(), state);
        return Blocks.GLASS.defaultBlockState();
    }

    /**
     * Hypixel drops an opened door as falling-block entities riding invisible bats: one spawned in a
     * wither or entrance door's column with the door's own block shows as glass for its whole fall.
     */
    public static BlockState fallingGlass(double x, double z, BlockState state) {
        if (!(state.is(Blocks.COAL_BLOCK) || state.is(Blocks.INFESTED_CHISELED_STONE_BRICKS))) {
            return state;
        }
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        boolean[] hit = {false};
        DoorScanner.forEachDoor(d -> hit[0] |= (d.type() == DoorScanner.DoorType.WITHER || d.type() == DoorScanner.DoorType.ENTRANCE)
                && Math.abs(bx - d.x()) <= 1 && Math.abs(bz - d.z()) <= 1);
        return hit[0] ? Blocks.GLASS.defaultBlockState() : state;
    }

    /** Puts every real block back where the glass still stands, and forgets them all. */
    static void restore(Minecraft client) {
        if (client.level != null && client.level == savedLevel) {
            SAVED.forEach((pos, real) -> {
                if (client.level.getBlockState(pos).is(Blocks.GLASS)) {
                    client.level.setBlock(pos, real, FLAGS);
                }
            });
        }
        SAVED.clear();
        wait = 0;
    }
}
