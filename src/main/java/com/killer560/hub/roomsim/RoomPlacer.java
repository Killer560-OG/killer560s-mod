package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;

import java.util.HashSet;
import java.util.Set;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.compat.McBlocks;

/**
 * Writes a captured {@link RoomLibrary.Room} back into a world. The coordinate rotation is vanilla's own
 * {@code StructureTemplate.transform} (Mirror.NONE), with dx = x - pivotX, dz = z - pivotZ:
 * <pre>
 *   CLOCKWISE_90:        (dx, dz) -&gt; (-dz,  dx)
 *   CLOCKWISE_180:       (dx, dz) -&gt; (-dx, -dz)
 *   COUNTERCLOCKWISE_90: (dx, dz) -&gt; ( dz, -dx)
 * </pre>
 * {@link #rotateLocal} is that transform with the pivot at the room's center, on plain ints.
 */
public final class RoomPlacer {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /**
     * Flags for a bulk build. {@link Block#UPDATE_CLIENTS} is deliberately off (millions of per-block client updates;
     * the chunks are sent once at the end), and so is {@link Block#UPDATE_NEIGHBORS} (a shape recalculation per
     * neighbor of every block would hang the server).
     */
    private static final int PLACE_FLAGS = Block.UPDATE_SKIP_ALL_SIDEEFFECTS;

    /** Same flags for wiping a region before a paste - see {@code SimBuildQueue.ClearJob}. */
    public static final int CLEAR_FLAGS = PLACE_FLAGS;

    /** Positions a paste may look at in one tick, as opposed to write. */
    private static final int SCAN_BUDGET = 400_000;

    /**
     * Writes a block straight into its chunk section, bypassing {@code Level.setBlock}, which re-finds the chunk and
     * section and updates heightmaps and light on every call. The section is kept between writes. Nothing here
     * updates lighting or heightmaps: {@code SimBuildQueue.FinishJob} does that once at the end.
     */
    public static final class SectionWriter {

        private final ServerLevel level;
        private net.minecraft.world.level.chunk.LevelChunk chunk;
        private int chunkX = Integer.MIN_VALUE;
        private int chunkZ = Integer.MIN_VALUE;
        private net.minecraft.world.level.chunk.LevelChunkSection section;
        private int sectionIndex = Integer.MIN_VALUE;

        /** Blocks this writer could not place because they fell outside the world's build range. */
        private int outsideWorld;

        /** Whether {@link SimAltitude#offset} is added (a room's captured heights); the boss sits at Hypixel's own. */
        private final boolean shifted;

        SectionWriter(ServerLevel level) {
            this(level, true);
        }

        public SectionWriter(ServerLevel level, boolean shifted) {
            this.level = level;
            this.shifted = shifted;
        }

        /** The block at a position, read from the section like {@link #set} writes it (no shift applied). */
        public BlockState get(int x, int y, int z) {
            if (!at(x, y, z)) return null;
            return section.getBlockState(x & 15, y & 15, z & 15);
        }

        /** Points the writer at the section holding (x, y, z); false outside the world's height. */
        private boolean at(int x, int y, int z) {
            int cx = x >> 4;
            int cz = z >> 4;
            if (cx != chunkX || cz != chunkZ || chunk == null) {
                chunk = level.getChunk(cx, cz);
                chunkX = cx;
                chunkZ = cz;
                sectionIndex = Integer.MIN_VALUE;
            }
            int idx = chunk.getSectionIndex(y);
            if (idx < 0 || idx >= chunk.getSections().length) {
                return false;
            }
            if (idx != sectionIndex) {
                section = chunk.getSections()[idx];
                sectionIndex = idx;
            }
            return true;
        }

        /** How many blocks were dropped for being outside the world. Zero on a healthy build. */
        int outsideWorld() { return outsideWorld; }

        /** @return whether the block was written */
        public boolean set(int x, int y, int z, BlockState state) {
            // The floor-wide SimAltitude shift is applied here, where every pasted block passes.
            if (shifted) y += SimAltitude.offset();
            if (!at(x, y, z)) {
                // Counted, not dropped silently: a non-zero count means SimAltitude's build-limit guard is wrong.
                outsideWorld++;
                return false;
            }
            BlockState old = section.setBlockState(x & 15, y & 15, z & 15, state, false);
            // The raw section write skips setBlock's block-entity handling: remove the old one (else vanilla throws
            // "Invalid block entity" on the next chunk walk) ...
            if (old.hasBlockEntity() && !state.is(old.getBlock())) {
                chunk.removeBlockEntity(new net.minecraft.core.BlockPos(x, y, z));
            }
            // ... and create the new state's own, or chests, signs, banners and skulls render as nothing.
            if (state.hasBlockEntity()
                    && state.getBlock() instanceof net.minecraft.world.level.block.EntityBlock entityBlock) {
                net.minecraft.core.BlockPos bePos = new net.minecraft.core.BlockPos(x, y, z);
                net.minecraft.world.level.block.entity.BlockEntity be =
                        entityBlock.newBlockEntity(bePos, state);
                if (be != null) {
                    chunk.setBlockEntity(be);
                }
            }
            chunk.markUnsaved();
            return true;
        }
    }

    /** Stand-in floor for a column the recorder has not seen yet, and the height it goes at. */
    private static final net.minecraft.world.level.block.state.BlockState MARKER =
            McBlocks.RED_CONCRETE.defaultBlockState();

    /** Dungeon floors sit here, so a placeholder at this height lines up with the real ones either side. */
    private static final int MARKER_Y = 69;

    /** Palette strings already warned about this JVM run, so a renamed/removed block warns once, not per block. */
    private static final Set<String> WARNED_UNRESOLVED = new HashSet<>();

    private RoomPlacer() {
    }

    /**
     * A paste, done a slice at a time (see {@link SimBuildQueue}). Pastes {@code room} with its unrotated top-left
     * corner at grid cell {@code (gridX, gridZ)}, the corner {@link RoomLibrary#capture} used, so rotation 0 at the
     * capture's own coordinates reproduces the original position.
     *
     * <p>{@code rotation} is degrees clockwise (+X east / +Z south), 0/90/180/270 (anything else throws), applied about
     * the room's center to the block positions ({@link #rotatedX}/{@link #rotatedZ}) and to each state via
     * {@link BlockState#rotate(Rotation)}.
     *
     * <p>Palette index -1 ("never read") is skipped, not written as air, so an incomplete capture never punches a hole.
     * An unresolvable palette entry is skipped too, with one warning per string.
     */
    public static final class PasteJob extends SimBuildQueue.CountedJob {

        private final ServerLevel level;
        private final RoomLibrary.Room room;
        private final Rotation vanillaRotation;
        private final int rotation;
        private final int worldX0;
        private final int worldZ0;
        /** World box {minX, minZ, maxX, maxZ} another room stands in, or null. */
        private final int[] skip;

        private int y;
        private int x;
        private int z;
        private final SectionWriter writer;
        /** Where the "never captured" marker goes: {@link #MARKER_Y} clamped into this room's band, else no marker is placed. */
        private final int markerY;

        public PasteJob(ServerLevel level, RoomLibrary.Room room, int gridX, int gridZ, int rotation, int[] skip) {
            this.skip = skip;
            if (room == null) throw new IllegalArgumentException("room is null");
            this.level = level;
            this.room = room;
            this.rotation = rotation;
            this.vanillaRotation = toVanillaRotation(rotation);
            // The room's own band, not the global one.
            this.y = room.minY;
            this.markerY = Math.min(room.maxY, Math.max(room.minY, MARKER_Y));
            this.total = (long) room.sizeX * room.sizeZ * (room.maxY - room.minY + 1);
            this.writer = new SectionWriter(level);
            BlockPos origin = DungeonLayout.cellCenter(gridZ * DungeonLayout.GRID + gridX);
            // Must match capture's offset, wall margin included, or seams stop lining up.
            this.worldX0 = origin.getX() - RoomLibrary.TILE / 2 - room.margin;
            this.worldZ0 = origin.getZ() - RoomLibrary.TILE / 2 - room.margin;
            java.util.Map<Long, BlockState> pieces = doorOverrides(room, rotation);
            this.doorPieces = pieces.isEmpty() ? null : pieces;
            this.pieceMinY = pieceMinY(room);
            this.pieceMaxY = pieceMaxY(room);
            if (DeucesChestDoorway.isRoom(room)) {
                markDeucesDoorway(room, rotation, worldX0, worldZ0);
            }
        }

        /** Capture-frame blocks pasted instead of the capture's over doorways, or null when there are none. */
        private final java.util.Map<Long, BlockState> doorPieces;
        /** The capture y band {@link #doorPieces} can hold, so the per-block loop only looks it up there. */
        private final int pieceMinY;
        private final int pieceMaxY;

        /** Each palette entry's rotated state, parsed on first use: parsing per block was most of a floor build's allocation. */
        private BlockState[] rotatedStates;
        private boolean[] resolvedStates;

        private BlockState rotatedState(int paletteIdx) {
            if (rotatedStates == null) {
                rotatedStates = new BlockState[room.palette.size()];
                resolvedStates = new boolean[room.palette.size()];
            }
            if (paletteIdx >= rotatedStates.length) {
                BlockState state = resolve(room.palette.get(paletteIdx));
                return state == null ? null : state.rotate(vanillaRotation);
            }
            if (!resolvedStates[paletteIdx]) {
                BlockState state = resolve(room.palette.get(paletteIdx));
                rotatedStates[paletteIdx] = state == null ? null : state.rotate(vanillaRotation);
                resolvedStates[paletteIdx] = true;
            }
            return rotatedStates[paletteIdx];
        }

        @Override
        public String stage() { return "Placing rooms"; }

        private static final short SKIP = -2;

        private boolean skipped() {
            if (skip == null) return false;
            int wx = worldX0 + rotatedX(x, z, room.sizeX, room.sizeZ, rotation);
            int wz = worldZ0 + rotatedZ(x, z, room.sizeX, room.sizeZ, rotation);
            return wx >= skip[0] && wx <= skip[2] && wz >= skip[1] && wz <= skip[3];
        }

        /** Places up to {@code budget} blocks and returns how many were WRITTEN; skipped (never captured) positions are not charged to the budget. */
        @Override
        public int step(int budget) {
            int placed = 0;
            int scanned = 0;
            // Also bounded by positions scanned, so a sparse room cannot run entirely in one tick.
            while (placed < budget && scanned < SCAN_BUDGET) {
                scanned++;
                visited++;
                if (y > room.maxY) {
                    done = true;
                    if (writer.outsideWorld() > 0) {
                        LOGGER.warn("Sim build: \"{}\" lost {} block(s) that fell outside the world - the "
                                + "floor's offset puts part of this room past the build limit, so what is "
                                + "standing there is only the part that fitted", room.name,
                                writer.outsideWorld());
                    }
                    return placed;
                }
                short paletteIdx = skipped() ? SKIP : room.at(x, y, z);
                if (paletteIdx < 0 && paletteIdx != SKIP && y == markerY && !room.seenColumn[z * room.sizeX + x]) {
                    // A never-captured column gets red concrete: something to stand on that visibly is not the dungeon.
                    int lx = rotatedX(x, z, room.sizeX, room.sizeZ, rotation);
                    int lz = rotatedZ(x, z, room.sizeX, room.sizeZ, rotation);
                    writer.set(worldX0 + lx, y, worldZ0 + lz, MARKER);
                    SimBuildQueue.touched(worldX0 + lx, worldZ0 + lz);
                    placed++;
                }
                if (paletteIdx >= 0) {
                    BlockState rotated = rotatedState(paletteIdx);
                    if (doorPieces != null && y >= pieceMinY && y <= pieceMaxY) {
                        BlockState piece = doorPieces.get(RoomDoorPieces.key(x, y, z));
                        if (piece != null) {
                            rotated = piece.rotate(vanillaRotation);
                        }
                    }
                    if (rotated != null) {
                        int lx = rotatedX(x, z, room.sizeX, room.sizeZ, rotation);
                        int lz = rotatedZ(x, z, room.sizeX, room.sizeZ, rotation);
                        writer.set(worldX0 + lx, y, worldZ0 + lz, rotated);
                        SimBuildQueue.touched(worldX0 + lx, worldZ0 + lz);
                        placed++;
                    }
                }
                // z fastest, then x, then y.
                if (++z >= room.sizeZ) {
                    z = 0;
                    if (++x >= room.sizeX) {
                        x = 0;
                        y++;
                    }
                }
            }
            return placed;
        }
    }

    /**
     * Capture-frame blocks pasted instead of the capture's: Hypixel's door piece over each standard doorway for the side
     * it faces at this turn ({@link RoomDoorPieces}), then Deuces' own chest doorway ({@link DeucesChestDoorway}), which
     * wins where they meet (they do not: the door pieces skip it).
     */
    static java.util.Map<Long, BlockState> doorOverrides(RoomLibrary.Room room, int rotation) {
        java.util.Map<Long, BlockState> pieces = RoomDoorPieces.overrides(room, rotation);
        java.util.Map<Long, BlockState> deuces = DeucesChestDoorway.overrides(room);
        if (deuces.isEmpty()) return pieces;
        java.util.Map<Long, BlockState> out = new java.util.HashMap<>(pieces);
        out.putAll(deuces);
        return out;
    }

    private static int pieceMinY(RoomLibrary.Room room) {
        return DeucesChestDoorway.isRoom(room)
                ? Math.min(RoomDoorPieces.Y_LOW, DeucesChestDoorway.minY()) : RoomDoorPieces.Y_LOW;
    }

    private static int pieceMaxY(RoomLibrary.Room room) {
        return DeucesChestDoorway.isRoom(room)
                ? Math.max(RoomDoorPieces.Y_HIGH, DeucesChestDoorway.maxY()) : RoomDoorPieces.Y_HIGH;
    }

    /** Tells {@link DeucesChestDoorway} where this paste puts its blocks in the world, so the doorway carve skips them. */
    private static void markDeucesDoorway(RoomLibrary.Room room, int rotation, int worldX0, int worldZ0) {
        for (long key : DeucesChestDoorway.overrides(room).keySet()) {
            int y = (int) (key >> 32);
            int x = (int) ((key >> 16) & 0xFFFF);
            int z = (int) (key & 0xFFFF);
            DeucesChestDoorway.pastedAt(new BlockPos(worldX0 + rotatedX(x, z, room.sizeX, room.sizeZ, rotation),
                    SimAltitude.toWorld(y), worldZ0 + rotatedZ(x, z, room.sizeX, room.sizeZ, rotation)));
        }
    }

    /**
     * Resolves one palette string to a block state, or null (and one warning) if it no longer exists. Parses the FULL
     * state ({@code minecraft:stone_brick_stairs[facing=north,...]}) so stairs and doors keep their captured facing;
     * a bare id gives the default state.
     */
    static BlockState resolve(String paletteEntry) {
        try {
            return net.minecraft.commands.arguments.blocks.BlockStateParser
                    .parseForBlock(BuiltInRegistries.BLOCK, paletteEntry, false)
                    .blockState();
        } catch (Exception e) {
            // Once per entry: a renamed block appears thousands of times in a room.
            if (WARNED_UNRESOLVED.add(paletteEntry)) {
                LOGGER.warn("Room library palette entry \"{}\" no longer resolves - skipping every block that "
                        + "used it (renamed or removed since capture?)", paletteEntry);
            }
            return null;
        }
    }

    private static Rotation toVanillaRotation(int degrees) {
        return switch (degrees) {
            case 0 -> Rotation.NONE;
            case 90 -> Rotation.CLOCKWISE_90;
            case 180 -> Rotation.CLOCKWISE_180;
            case 270 -> Rotation.COUNTERCLOCKWISE_90;
            default -> throw new IllegalArgumentException(
                    "rotation must be 0, 90, 180 or 270 degrees, got " + degrees);
        };
    }

    /** {@code rotateLocal(...)[0]} without the array, for the per-block paste loop (fps-sim-1015). */
    static int rotatedX(int x, int z, int sizeX, int sizeZ, int degrees) {
        return switch (degrees) {
            case 0 -> x;
            case 90 -> sizeZ - 1 - z;
            case 180 -> sizeX - 1 - x;
            case 270 -> z;
            default -> throw new IllegalArgumentException(
                    "rotation must be 0, 90, 180 or 270 degrees, got " + degrees);
        };
    }

    /** {@code rotateLocal(...)[1]} without the array. */
    static int rotatedZ(int x, int z, int sizeX, int sizeZ, int degrees) {
        return switch (degrees) {
            case 0 -> z;
            case 90 -> x;
            case 180 -> sizeZ - 1 - z;
            case 270 -> sizeX - 1 - x;
            default -> throw new IllegalArgumentException(
                    "rotation must be 0, 90, 180 or 270 degrees, got " + degrees);
        };
    }

    /**
     * Rotates one local (x, z) about the room's center, clockwise by {@code degrees} (0/90/180/270), on plain ints:
     * <pre>
     *   0:   (x, z)
     *   90:  (sizeZ-1-z, x)          - new bounds are sizeZ x sizeX
     *   180: (sizeX-1-x, sizeZ-1-z)
     *   270: (z, sizeX-1-x)          - new bounds are sizeZ x sizeX
     * </pre>
     *
     * @return {@code {newX, newZ}} in the rotated room's own space, which is sizeZ by sizeX on a 90/270 turn
     */
    static int[] rotateLocal(int x, int z, int sizeX, int sizeZ, int degrees) {
        return RoomLibrary.rotateLocal(x, z, sizeX, sizeZ, degrees);
    }
}
