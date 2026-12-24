package com.killer560.hub.roomsim.puzzles;

import com.killer560.hub.compat.McBlocks;
import com.killer560.hub.dungeon.SimHost;
import com.killer560.hub.puzzlesolvers.WaterBoards;
import com.killer560.hub.puzzlesolvers.WaterBoards.LeverBlock;
import com.killer560.hub.puzzlesolvers.WaterBoards.WoolColor;
import com.killer560.hub.roomsim.SimRoomPuzzles;
import com.killer560.hub.roomsim.SimState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.PistonType;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The dungeon "Water Board" puzzle for the room sim: the real mechanic. Each of the six ore levers owns slots on the
 * piston board at the back wall and every flip moves them in or out ({@link #setSlot}); the back lever starts or stops
 * the water by moving the lapis slot ({@link #WATER_GATE}); water reaching a color's column moves that color's whole layer
 * of pistons and wool ({@link LayerPiston}), and the upper wool block is what {@code WaterSolverFeature.scan} reads.
 * Solving it places the reward chest ({@link #CHEST_SPOT}). It cannot be failed: an unasked-for click still moves its
 * blocks and is named in chat, but nothing is counted and the room never goes red.
 *
 * <p>The board comes from the live solver, not a second copy here: the lever positions ({@link LeverBlock#relX()}), the
 * color columns ({@link WoolColor#relZ()}), the identifying marker blocks ({@link WaterBoards#IDENTIFIER_MARKERS})
 * and which colors start closed (a board the bundled file has). A captured room has every color retracted, so binding
 * pushes three out. The doors follow Hypixel's rule: a color's door opens or closes each time water enters its outlet,
 * and water stopping changes nothing ({@link #judgeWater}).
 *
 * <p>Gated on {@link SimState#canAct}; world writes run on the server thread. Piston, power and wall-face writes use
 * {@link #WRITE_FLAGS} (no neighbor updates); only the cell in the water's plane uses {@link Block#UPDATE_ALL}, see {@link #setSlot}.
 */
public final class SimWaterPuzzle {

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /**
     * Block-write flags: {@link Block#UPDATE_CLIENTS} so the player sees the change, {@link Block#UPDATE_SKIP_ALL_SIDEEFFECTS}
     * so nothing schedules a fluid or neighbor tick (the water is a sealed column, and one stray tick floods the floor).
     */
    private static final int WRITE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS;

    /** The color wool's two positions: retracted, and pushed up into the walkway where the solver reads it. */
    private static final int WOOL_IN_Y = 55;
    private static final int WOOL_OUT_Y = 56;

    /**
     * The bottom path: a color that is out fills its whole layer. Under the glass floor a walkway runs from the stairs at
     * relative z 9..11 to z 23, three wide (x 14..16), and each color owns one layer at its own z (red 15 .. purple 19).
     * A layer has FIVE sticky pistons: one up-facing under the middle at {@code (15, 54, z)} and two facing in from each
     * side at {@code (12|18, 56|57, z)}, each with its color's wool in front. Out, the layer is wool from x 14 to 16,
     * blocking the path to the reward chest. The pistons are read off the room at arm time, facing and all; each has a
     * power cell behind it swapped to a redstone block while out (see {@link #setSlot}).
     */
    private record LayerPiston(BlockPos piston, BlockPos head, BlockPos push, BlockPos power,
                               BlockState retracted, BlockState extended, BlockState headState, BlockState wool,
                               BlockState powerOff) {
    }

    /** Room-relative cells that may hold one of a color layer's pistons; z is the color's own. */
    private static final int[][] LAYER_PISTONS = {{15, 54}, {12, 56}, {12, 57}, {18, 56}, {18, 57}};

    /** Each color's layer pistons, read at arm time; a color with none uses its middle column. */
    private static final Map<WoolColor, List<LayerPiston>> LAYERS = new ConcurrentHashMap<>();

    /**
     * The reward chest, standing from the start and locked until the board is solved ("That chest is locked!" until the
     * last layer is down). It stands on the walkway floor at {@code (15, 56, 22)}, facing back up the walkway, between the
     * gray carpets near the exit and not touching the end wall; that is the block under the chest spot {@code (15, 58, 22)}
     * {@code AutoWater} warps onto, so Secret Aura reaches it. Not a secret ({@code SimMimic.markPuzzleReward}).
     */
    private static final int[] CHEST_SPOT = {15, 56, 22};
    private static final int[] CHEST_FRONT = {15, 56, 21};
    private static volatile BlockPos rewardChest = null;
    private static volatile boolean rewardOpened = false;
    /** Test hook: uses of the reward chest the server took, and a lock that makes them open nothing. */
    private static volatile int rewardUses = 0;
    private static volatile boolean rewardLockedForTest = false;
    private static volatile int refuseUses = 0;

    /**
     * The back lever is the lapis slot: the top water runs all the time down the board's water plane (relative
     * {@code z 26}, {@code x 14..16}) and stops on ONE {@code lapis_block} at {@code (15, 82, 26)}, pushed by an extended
     * sticky piston at {@code (15, 82, 28)}. It is the one board slot no ore lever owns; pulling it back lets the water fall
     * through the shaft at {@code x 15, y 78..81} into the maze.
     */
    private static final List<Slot> WATER_GATE = new ArrayList<>();

    /** The room-relative z of the block that powers each slot's piston - a redstone block when it is out. */
    private static final int BOARD_POWER_Z = 29;
    /** The power cell's two states, copied off the room: behind an extended piston, and behind a retracted one. */
    private static volatile BlockState powerOn = null;
    private static volatile BlockState powerOff = null;


    /** Non-null while bound to a real captured room. */
    private static volatile SimRoomPuzzles.Anchor anchor = null;
    /** Non-null while standing in a {@code /simpuzzle water} arena instead. */
    private static volatile BlockPos standaloneOrigin = null;
    /** That arena has no water, so its doors open once these bundled clicks are done on time. Server thread. */
    private static final List<Map.Entry<LeverBlock, Double>> practice = new ArrayList<>();
    private static long practiceOpened = -1;
    /** The bound room's name, for the chat label and the red square on the map. */
    private static volatile String boundRoom = null;

    private static final Map<LeverBlock, BlockPos> POSITIONS = new EnumMap<>(LeverBlock.class);
    private static final Map<BlockPos, LeverBlock> BLOCK_INDEX = new ConcurrentHashMap<>();

    /**
     * The back wall, where the blocks a lever moves are: twenty-seven sticky pistons at room-relative {@code z=28}, each
     * pushing an ore block that says which lever owns it. Retracted, the ore sits at {@code z=27}; extended, the head is at
     * {@code z=27} and the ore at {@code z=26}, so the wall's pattern IS the board's state. Coal 4, gold 3, quartz 5,
     * diamond 6, emerald 4, clay 4 and one lapis slot that belongs to no lever; thirteen start extended, the room's own pattern.
     */
    private record Slot(BlockPos piston, BlockPos face, BlockPos behind, BlockPos power, BlockState ore) {
    }

    private static final Map<LeverBlock, List<Slot>> GATES = new EnumMap<>(LeverBlock.class);
    /** Whether each slot is currently pushed out. */
    private static final Map<BlockPos, Boolean> SLOT_OUT = new ConcurrentHashMap<>();
    /** How the room had each slot when it was armed, so a reset restores the board rather than flattening it. */
    private static final Map<BlockPos, Boolean> STARTED_OUT = new ConcurrentHashMap<>();
    /** Copied from the room rather than built from a literal: a piston head and the two piston states. */
    private static volatile BlockState headState = null;
    private static volatile BlockState pistonOut = null;
    private static volatile BlockState pistonIn = null;
    private static final Set<LeverBlock> GATES_OPEN = EnumSet.noneOf(LeverBlock.class);

    /** Where the piston board stands, room-relative: the pistons, their faces and the cell behind. */
    private static final int BOARD_PISTON_Z = 28;
    private static final int BOARD_FACE_Z = 27;
    private static final int BOARD_BEHIND_Z = 26;
    private static final int BOARD_MIN_X = 4;
    private static final int BOARD_MAX_X = 28;
    private static final int BOARD_MIN_Y = 58;
    private static final int BOARD_MAX_Y = 90;

    /** Reads the room's piston board into {@link #GATES}. Server thread, at arm time. */
    private static void readBoard(ServerLevel level) {
        GATES.clear();
        WATER_GATE.clear();
        SLOT_OUT.clear();
        STARTED_OUT.clear();
        headState = null;
        pistonOut = null;
        pistonIn = null;
        powerOn = null;
        powerOff = null;
        int found = 0;
        for (int x = BOARD_MIN_X; x <= BOARD_MAX_X; x++) {
            for (int y = BOARD_MIN_Y; y <= BOARD_MAX_Y; y++) {
                BlockPos piston = at(x, y, BOARD_PISTON_Z);
                if (piston == null || !level.getBlockState(piston).is(Blocks.STICKY_PISTON)) continue;
                BlockPos face = at(x, y, BOARD_FACE_Z);
                BlockPos behind = at(x, y, BOARD_BEHIND_Z);
                BlockState atFace = level.getBlockState(face);
                boolean out = atFace.is(Blocks.PISTON_HEAD);
                BlockState ore = out ? level.getBlockState(behind) : atFace;
                BlockPos power = at(x, y, BOARD_POWER_Z);
                LeverBlock lever = WaterBoards.leverForOre(ore);
                boolean waterGate = lever == null && ore.is(Blocks.LAPIS_BLOCK);
                if (lever == null && !waterGate) {
                    continue;   // a cell the capture never read
                }
                if (out && headState == null) {
                    headState = atFace;
                    pistonOut = level.getBlockState(piston);
                } else if (!out && pistonIn == null) {
                    pistonIn = level.getBlockState(piston);
                }
                if (out && powerOn == null) {
                    powerOn = level.getBlockState(power);
                } else if (!out && powerOff == null) {
                    powerOff = level.getBlockState(power);
                }
                Slot slot = new Slot(piston, face, behind, power, ore);
                SLOT_OUT.put(face, out);
                STARTED_OUT.put(face, out);
                if (waterGate) {
                    WATER_GATE.add(slot);
                    continue;
                }
                GATES.computeIfAbsent(lever, k -> new ArrayList<>()).add(slot);
                found++;
            }
        }
        LOGGER.info("Sim Water Board: back wall read - {} slot(s) over {} lever(s), {} starting out; {} water"
                        + " gate (lapis) slot(s), power {} / {}", found, GATES.size(),
                SLOT_OUT.values().stream().filter(Boolean::booleanValue).count(), WATER_GATE.size(),
                powerOn == null ? "none" : powerOn.getBlock(), powerOff == null ? "none" : powerOff.getBlock());
    }

    /**
     * Reads every color layer's pistons into {@link #LAYERS} (see {@link LayerPiston}). Server thread, at arm time. A cell
     * that is not a sticky piston with this color's wool in front is skipped and the count logged.
     */
    private static void readLayers(ServerLevel level) {
        LAYERS.clear();
        int found = 0;
        for (WoolColor colour : WoolColor.values()) {
            BlockState wool = woolFor(colour).defaultBlockState();
            List<LayerPiston> list = new ArrayList<>();
            for (int[] xy : LAYER_PISTONS) {
                BlockPos piston = at(xy[0], xy[1], colour.relZ());
                if (piston == null) continue;
                BlockState state = level.getBlockState(piston);
                if (!state.is(Blocks.STICKY_PISTON)) continue;
                Direction facing = state.getValue(DirectionalBlock.FACING);
                BlockPos head = piston.relative(facing);
                BlockPos push = head.relative(facing);
                BlockPos power = piston.relative(facing.getOpposite());
                boolean out = state.getValue(PistonBaseBlock.EXTENDED);
                if (!level.getBlockState(out ? push : head).is(wool.getBlock())) {
                    continue;   // not this color's piston
                }
                BlockState powerOff = level.getBlockState(power);
                if (powerOff.is(Blocks.REDSTONE_BLOCK)) {
                    powerOff = Blocks.STONE.defaultBlockState();
                }
                BlockState headState = Blocks.PISTON_HEAD.defaultBlockState()
                        .setValue(DirectionalBlock.FACING, facing)
                        .setValue(PistonHeadBlock.TYPE, PistonType.STICKY);
                list.add(new LayerPiston(piston, head, push, power,
                        state.setValue(PistonBaseBlock.EXTENDED, Boolean.FALSE),
                        state.setValue(PistonBaseBlock.EXTENDED, Boolean.TRUE), headState, wool, powerOff));
            }
            if (!list.isEmpty()) {
                LAYERS.put(colour, List.copyOf(list));
                found += list.size();
            }
        }
        LOGGER.info("Sim Water Board: bottom path read - {} layer piston(s) over {} color(s)", found, LAYERS.size());
    }


    /** The three colors this board starts with pushed out. */
    private static volatile List<WoolColor> board = List.of();
    /** The colors whose door is closed (wool out), and those with water in their outlet. Server thread. */
    private static final Set<WoolColor> closed = EnumSet.noneOf(WoolColor.class);
    private static final Set<WoolColor> wet = EnumSet.noneOf(WoolColor.class);

    private static volatile boolean complete = false;
    private static int armedIdentifier;
    private static String armedSlots;
    private static volatile boolean flowing = false;

    private SimWaterPuzzle() {
    }

    /** Hooks the lever right-click and the water watch; call once from mod init. */
    public static void register() {
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            Minecraft client = Minecraft.getInstance();
            // level.isClientSide(): this event also fires server-side, so without it a click is evaluated twice.
            boolean guest = com.killer560.hub.roomsim.SimCoop.isGuestUse(player, level);
            if (!guest && (!level.isClientSide() || !SimState.canAct(client) || player != client.player) || !isArmed()) {
                return InteractionResult.PASS;
            }
            LeverBlock lever = BLOCK_INDEX.get(hitResult.getBlockPos());
            if (lever == null) return InteractionResult.PASS;
            // A co-op guest's lever runs on his client thread, as his own click does.
            if (guest) client.execute(() -> onLeverClicked(client, lever)); else onLeverClicked(client, lever);
            // PASS, not SUCCESS: vanilla's own lever toggle (sound, redstone, animation) makes it read as a real lever.
            return InteractionResult.PASS;
        });
        // The reward chest is opened on the server from the use-on packet, so a real click, Secret Aura and a raw packet all land here. PASS: the chest opens.
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            BlockPos chest = rewardChest;
            if (level.isClientSide() || chest == null || !SimState.isActive()
                    || !chest.equals(hitResult.getBlockPos())) {
                return InteractionResult.PASS;
            }
            rewardUses++;
            if (rewardLockedForTest || !complete || (refuseUses > 0 && refuseUses-- > 0)) {
                // Hypixel keeps it locked until the last gate is down, and says so.
                if (player instanceof net.minecraft.server.level.ServerPlayer sp) {
                    sp.sendSystemMessage(net.minecraft.network.chat.Component.literal(com.killer560.hub.util.ChestWindows.LOCKED_LINE)
                            .withStyle(net.minecraft.ChatFormatting.RED));
                }
                return InteractionResult.FAIL;
            }
            if (!rewardOpened) {
                rewardOpened = true;
                LOGGER.info("Sim Water Board: reward chest {} opened", chest);
            }
            return InteractionResult.PASS;
        });
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("SimWaterPuzzle.tick", SimWaterPuzzle::tick));
    }

    /** The water runs on SERVER ticks: a stall ({@link com.killer560.hub.util.PerTickServerClock#holdForTest}) holds it. */
    private static final com.killer560.hub.util.PerTickServerClock.Step JUDGE_STEP =
            new com.killer560.hub.util.PerTickServerClock.Step();

    private static void tick(Minecraft client) {
        int step = JUDGE_STEP.take();
        if (step == 0 || !isArmed() || !SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server != null) server.execute(() -> judgeWater(server.overworld()));
    }

    private static boolean isArmed() { return anchor != null || standaloneOrigin != null; }

    /** A room-relative position in the world: through the anchor when bound, else measured off the standalone back lever. */
    private static BlockPos at(int rx, int ry, int rz) {
        SimRoomPuzzles.Anchor a = anchor;
        if (a != null) return a.world(rx, ry, rz);
        BlockPos o = standaloneOrigin;
        return o == null ? null : o.offset(rx - LeverBlock.WATER.relX(), ry - LeverBlock.WATER.relY(),
                rz - LeverBlock.WATER.relZ());
    }


    /**
     * Arms this puzzle on a real captured Water Board room the sim has just pasted. The seven relative offsets are the live
     * solver's own and the capture holds a lever at every one (7 of 7 at database rotation 270), so none is placed.
     * {@link SimRoomPuzzles#bestAnchor} decides the rotation by scoring them and refuses a room whose levers are missing.
     * Server thread only; called from {@code SimBuilder}'s post-build block.
     *
     * @return whether the puzzle was armed
     */
    public static boolean bindAt(ServerLevel level, SimRoomPuzzles.Placement p) {
        List<int[]> rels = new ArrayList<>();
        for (LeverBlock lever : LeverBlock.values()) {
            rels.add(new int[]{lever.relX(), lever.relY(), lever.relZ()});
        }
        SimRoomPuzzles.Anchor found = SimRoomPuzzles.bestAnchor(level, p, rels,
                SimRoomPuzzles.is(Blocks.LEVER), new int[]{0}, 5);
        if (found == null) return false;
        forget();
        anchor = found;
        boundRoom = p.room().name;
        return arm(level);
    }

    /**
     * Builds a practice arena where the player stands, for {@code /simpuzzle water}: levers and the five color columns. No
     * water column (no sealed shaft, it would flood the floor) and no gates.
     */
    public static void build(Minecraft client, BlockPos origin) {
        if (!SimState.canAct(client) || origin == null) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            forget();
            standaloneOrigin = origin;
            for (LeverBlock lever : LeverBlock.values()) {
                BlockPos pos = at(lever.relX(), lever.relY(), lever.relZ());
                level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), WRITE_FLAGS);
                level.setBlock(pos, Blocks.LEVER.defaultBlockState()
                        .setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH)
                        .setValue(FaceAttachedHorizontalDirectionalBlock.FACE, AttachFace.FLOOR)
                        .setValue(net.minecraft.world.level.block.LeverBlock.POWERED, Boolean.FALSE), WRITE_FLAGS);
            }
            for (WoolColor colour : WoolColor.values()) {
                level.setBlock(at(15, WOOL_IN_Y - 1, colour.relZ()), Blocks.STONE.defaultBlockState(), WRITE_FLAGS);
            }
            if (!arm(level)) {
                ModChat.send("Sim", ModChat.bad("Water Board"),
                        ModChat.text(" could not be set up - no bundled board matched."));
            }
        });
    }

    private static void resetPractice() {
        practice.clear();
        practiceOpened = -1;
        if (standaloneOrigin != null) {
            practice.addAll(WaterBoards.bundledClickOrder(SimHost.solvers.waterOptimizedPath(), SimHost.solvers.waterTolerance(), armedIdentifier, armedSlots));
        }
    }

    /** The zero-time clicks in any order, then the timed ones in order, each within a second of its time. */
    private static void practiceClick(ServerLevel level, LeverBlock lever) {
        if (complete || practice.isEmpty()) return;
        long now = level.getGameTime();
        if (lever == LeverBlock.WATER && practiceOpened < 0) practiceOpened = now;
        for (Map.Entry<LeverBlock, Double> due : practice) {
            double t = due.getValue();
            if (due.getKey() == lever && (t == 0
                    || practiceOpened >= 0 && Math.abs(now - practiceOpened - t * 20) <= 20)) {
                practice.remove(due);
                break;
            }
            if (t != 0) break;
        }
        if (!practice.isEmpty()) return;
        closed.clear();
        for (WoolColor colour : WoolColor.values()) setWool(level, colour, false);
        complete = true;
        ModChat.send("Sim", ModChat.good("Water Board"), ModChat.text(" solved."));
    }

    /** Resolves every position, picks a board and sets the room to its starting state. Server thread only. */
    private static boolean arm(ServerLevel level) {
        POSITIONS.clear();
        BLOCK_INDEX.clear();
        GATES_OPEN.clear();
        for (LeverBlock lever : LeverBlock.values()) {
            BlockPos pos = at(lever.relX(), lever.relY(), lever.relZ());
            POSITIONS.put(lever, pos);
            BLOCK_INDEX.put(pos, lever);
        }
        if (forcedBoard >= 0) {
            // Testkit: the markers say the forced board (the four share three cells: all cleared, then its own set).
            // Before the gates are read: board 0's marker is a clay gate's face, so a board without it has no gate there.
            for (WaterBoards.IdentifierMarker marker : WaterBoards.IDENTIFIER_MARKERS) {
                BlockPos pos = at(marker.x(), marker.y(), marker.z());
                if (pos != null) level.setBlock(pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), WRITE_FLAGS);
            }
            for (WaterBoards.IdentifierMarker marker : WaterBoards.IDENTIFIER_MARKERS) {
                BlockPos pos = at(marker.x(), marker.y(), marker.z());
                if (pos != null && marker.identifier() == forcedBoard) {
                    level.setBlock(pos, marker.block().defaultBlockState(), WRITE_FLAGS);
                }
            }
        }
        // The back wall IS the gates (see Slot).
        readBoard(level);
        readLayers(level);
        removeRewardChest(level);

        SimHost.solvers.waterForgetBoard();
        int identifier = identifierAt(level);
        if (identifier < 0) {
            // The capture's own marker is the terracotta one, so board 0 is the fallback; better than refusing a room that is a Water Board.
            LOGGER.warn("Sim Water Board: none of the four identifier markers is in the room - assuming board 0");
            identifier = 0;
        }
        boolean optimized = SimHost.solvers.waterOptimizedPath();
        String slots = forcedSlots != null ? forcedSlots : pickBoard(optimized, identifier);
        if (slots == null) {
            LOGGER.warn("Sim Water Board: water-solutions.json has no board for identifier {} with optimizedPath"
                    + " {} - not armed", identifier, optimized);
            forget();
            return false;
        }
        complete = false;

        List<WoolColor> chosen = new ArrayList<>();
        for (int i = 0; i < slots.length(); i++) {
            chosen.add(WoolColor.values()[slots.charAt(i) - '0']);
        }
        board = List.copyOf(chosen);
        closed.clear();
        closed.addAll(board);
        wet.clear();

        for (WoolColor colour : WoolColor.values()) {
            setWool(level, colour, board.contains(colour));
        }
        for (LeverBlock lever : LeverBlock.values()) {
            BlockState current = level.getBlockState(POSITIONS.get(lever));
            if (current.hasProperty(net.minecraft.world.level.block.LeverBlock.POWERED)
                    && current.getValue(net.minecraft.world.level.block.LeverBlock.POWERED)) {
                // A room captured with a lever already flipped reads as a puzzle that ignored a click.
                level.setBlock(POSITIONS.get(lever),
                        current.setValue(net.minecraft.world.level.block.LeverBlock.POWERED, Boolean.FALSE),
                        WRITE_FLAGS);
            }
        }
        jammed = false;
        armedIdentifier = identifier;
        armedSlots = slots;
        resetPractice();
        setFlowing(level, false);
        placeRewardChest(level);
        LOGGER.info("Sim Water Board: armed on board {} (identifier {}, optimizedPath {}), colors out: {}",
                slots, identifier, optimized, board);
        return true;
    }

    /**
     * Which three colors to push out: a board the bundled file has a solution for. {@code "012"} first (every identifier
     * carries it), then every other three-of-five combination in the file's own ascending-index spelling.
     */
    private static String pickBoard(boolean optimized, int identifier) {
        List<String> candidates = new ArrayList<>();
        candidates.add("012");
        for (int a = 0; a < 5; a++) {
            for (int b = a + 1; b < 5; b++) {
                for (int c = b + 1; c < 5; c++) {
                    String key = "" + a + b + c;
                    if (!candidates.contains(key)) {
                        candidates.add(key);
                    }
                }
            }
        }
        for (String key : candidates) {
            if (WaterBoards.bundledSolution(optimized, identifier, key) != null) return key;
        }
        return null;
    }

    /** The board identifier this room's own marker blocks say, or -1 (the solver's list read through our anchor, see {@link WaterBoards#IDENTIFIER_MARKERS}). */
    private static int identifierAt(ServerLevel level) {
        for (WaterBoards.IdentifierMarker marker : WaterBoards.IDENTIFIER_MARKERS) {
            BlockPos pos = at(marker.x(), marker.y(), marker.z());
            if (pos != null && level.getBlockState(pos).is(marker.block())) return marker.identifier();
        }
        return -1;
    }

    /** The back lever starts or stops the water; every other lever moves its blocks, also after the board is solved. */
    private static void onLeverClicked(Minecraft client, LeverBlock lever) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        if (standaloneOrigin != null) server.execute(() -> practiceClick(server.overworld(), lever));
        if (lever != LeverBlock.WATER) {
            toggleGate(server, lever);
            return;
        }
        // Flipped here on the click's thread, not only when the server gets round to setFlowing: a second pull before the queue drained read the old value.
        flowing = !flowing;
        if (flowing) {
            jammed = spoilLeft > 0;
            if (jammed) spoilLeft--;
        }
        boolean on = flowing;
        server.execute(() -> setFlowing(server.overworld(), on));
    }

    /**
     * Moves every slot this lever owns, in or out. A real piston move, both cells: out puts the head on the wall face and
     * the ore behind it, in puts the ore back and clears the cell behind, swapping the piston between the two states
     * copied off the room at arm time. Each slot flips from where IT is, so a board that starts half out stays meaningful.
     */
    private static void toggleGate(MinecraftServer server, LeverBlock lever) {
        List<Slot> gate = GATES.get(lever);
        if (gate == null || gate.isEmpty()) return;
        if (!GATES_OPEN.add(lever)) {
            GATES_OPEN.remove(lever);
        }
        List<Slot> slots = List.copyOf(gate);
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (Slot slot : slots) {
                boolean wasOut = Boolean.TRUE.equals(SLOT_OUT.get(slot.face()));
                setSlot(level, slot, !wasOut);
            }
        });
    }

    /**
     * One slot pushed out or pulled in. Server thread. The power goes with it: the block at {@link #BOARD_POWER_Z} is a
     * redstone block behind an extended piston and polished andesite behind a retracted one, since a base whose power
     * disagrees with its state would move itself and undo the lever. Only the cell in the water's plane is written with
     * updates ({@link Block#UPDATE_ALL}), last, so the water beside it re-ticks; everything else keeps {@link #WRITE_FLAGS}.
     */
    private static void setSlot(ServerLevel level, Slot slot, boolean out) {
        BlockState head = headState;
        BlockState pistonState = out ? pistonOut : pistonIn;
        if (head == null || pistonState == null) {
            return;   // the room showed neither an extended nor a retracted slot to copy from
        }
        BlockState power = out ? powerOn : powerOff;
        if (power != null) {
            level.setBlock(slot.power(), power, WRITE_FLAGS);
        }
        level.setBlock(slot.piston(), pistonState, WRITE_FLAGS);
        level.setBlock(slot.face(), out ? head : slot.ore(), WRITE_FLAGS);
        level.setBlock(slot.behind(), out ? slot.ore() : Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        SLOT_OUT.put(slot.face(), out);
    }

    /** Opens or shuts the lapis gate ({@link #WATER_GATE}): open lets the top water fall into the maze and vanilla water does the rest. */
    private static void setFlowing(ServerLevel level, boolean on) {
        flowing = on;
        for (Slot slot : WATER_GATE) {
            setSlot(level, slot, !on);   // the lapis OUT is the water stopped
        }
        LOGGER.info("Sim Water Board: water {} ({} gate slot(s) moved)", on ? "released" : "stopped",
                WATER_GATE.size());
    }

    /** A color's door opens or closes each time water enters its outlet; the board is solved when all five are open. */
    private static void judgeWater(ServerLevel level) {
        if (anchor == null) return;
        for (WoolColor colour : WoolColor.values()) {
            BlockPos outlet = at(colour.outletX, 58, BOARD_BEHIND_Z);
            boolean now = level.getFluidState(outlet).is(net.minecraft.tags.FluidTags.WATER);
            if (!now) {
                wet.remove(colour);
                continue;
            }
            if (!wet.add(colour) || jammed) continue;
            boolean shut = !closed.remove(colour);
            if (shut) closed.add(colour);
            setWool(level, colour, shut);
            LOGGER.info("Sim Water Board: water entered the {} outlet, door {}", colour, shut ? "closed" : "opened");
        }
        if (!complete && closed.isEmpty()) {
            complete = true;
            ModChat.send("Sim", ModChat.good("Water Board"), ModChat.text(" solved."));
        }
    }

    /**
     * Places the reward chest ({@link #CHEST_SPOT}). Server thread. Only in a captured room and only into air, and the
     * outcome is logged either way so a moved walkway is reported instead of burying a chest in a wall.
     */
    private static void placeRewardChest(ServerLevel level) {
        SimRoomPuzzles.Anchor a = anchor;
        if (a == null || rewardChest != null) return;
        BlockPos spot = a.world(CHEST_SPOT);
        BlockPos front = a.world(CHEST_FRONT);
        Direction facing = null;
        for (Direction d : Direction.values()) {
            if (d.getStepY() == 0 && spot.relative(d).equals(front)) {
                facing = d;
            }
        }
        if (!level.getBlockState(spot).isAir() || facing == null) {
            LOGGER.warn("Sim Water Board: no reward chest - the spot {} (relative 15,56,22) holds {}. If Water Board"
                    + " has been re-captured that coordinate needs re-measuring.", spot,
                    level.getBlockState(spot).getBlock());
            return;
        }
        level.setBlockAndUpdate(spot, Blocks.CHEST.defaultBlockState()
                .setValue(net.minecraft.world.level.block.ChestBlock.FACING, facing));
        rewardChest = spot.immutable();
        rewardOpened = false;
        com.killer560.hub.roomsim.SimMimic.markPuzzleReward(rewardChest);
        LOGGER.info("Sim Water Board: reward chest at {} facing {} (relative 15,56,22, database rotation {})",
                spot, facing, a.rotation());
    }

    /** Takes the reward chest away again, for a reset. Server thread; only ever removes a chest it placed. */
    private static void removeRewardChest(ServerLevel level) {
        BlockPos chest = rewardChest;
        rewardChest = null;
        rewardOpened = false;
        if (chest == null) return;
        com.killer560.hub.roomsim.SimMimic.unmarkPuzzleReward(chest);
        if (level.getBlockState(chest).is(Blocks.CHEST)) {
            level.setBlockAndUpdate(chest, Blocks.AIR.defaultBlockState());
        }
        LOGGER.info("Sim Water Board: reward chest at {} removed", chest);
    }

    /**
     * Pushes one color's wool out, or pulls it in: out is {@code (15, 56, z)}, the block {@code WaterSolverFeature.scan}
     * tests, in is one lower.
     */
    private static void setWool(ServerLevel level, WoolColor colour, boolean out) {
        List<LayerPiston> layer = LAYERS.get(colour);
        if (layer != null && !layer.isEmpty()) {
            // The whole layer (see LayerPiston); the middle piston is one of them, so (15, 56, z) holds the wool exactly when the color is out.
            for (LayerPiston p : layer) {
                level.setBlock(p.power(), out ? Blocks.REDSTONE_BLOCK.defaultBlockState() : p.powerOff(), WRITE_FLAGS);
                level.setBlock(p.piston(), out ? p.extended() : p.retracted(), WRITE_FLAGS);
                level.setBlock(p.head(), out ? p.headState() : p.wool(), WRITE_FLAGS);
                level.setBlock(p.push(), out ? p.wool() : Blocks.AIR.defaultBlockState(), WRITE_FLAGS);
            }
            // The five pistons leave the top-middle cell (15, 57, z) open and a real blocker is solid there too: fill it
            // with the wool while out, and clear it only if it is still that wool.
            BlockPos topMiddle = at(15, WOOL_OUT_Y + 1, colour.relZ());
            if (topMiddle != null) {
                BlockState wool = layer.get(0).wool();
                if (out) {
                    if (level.getBlockState(topMiddle).isAir()) {
                        level.setBlock(topMiddle, wool, WRITE_FLAGS);
                    }
                } else if (level.getBlockState(topMiddle).is(wool.getBlock())) {
                    level.setBlock(topMiddle, Blocks.AIR.defaultBlockState(), WRITE_FLAGS);
                }
            }
            return;
        }
        BlockPos inPos = at(15, WOOL_IN_Y, colour.relZ());
        BlockPos outPos = at(15, WOOL_OUT_Y, colour.relZ());
        if (inPos == null || outPos == null) return;
        BlockState wool = woolFor(colour).defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        level.setBlock(outPos, out ? wool : air, WRITE_FLAGS);
        level.setBlock(inPos, out ? air : wool, WRITE_FLAGS);
    }

    /** The capture's own block for each color - note the "green" slot is LIME wool in the real room. */
    private static Block woolFor(WoolColor colour) {
        return switch (colour) {
            case PURPLE -> McBlocks.PURPLE_WOOL;
            case ORANGE -> McBlocks.ORANGE_WOOL;
            case BLUE -> McBlocks.BLUE_WOOL;
            case GREEN -> McBlocks.LIME_WOOL;
            case RED -> McBlocks.RED_WOOL;
        };
    }

    /** Back to the starting state without rebuilding: levers down, gates closed, water off, wool out. */
    private static void restart(MinecraftServer server) {
        complete = false;
        jammed = true;
        // A plain copy, not EnumSet.copyOf, which throws on an empty collection (the normal case the first time).
        Set<LeverBlock> toClose = EnumSet.noneOf(LeverBlock.class);
        toClose.addAll(GATES_OPEN);
        GATES_OPEN.clear();
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (LeverBlock lever : toClose) {
                for (Slot slot : GATES.getOrDefault(lever, List.of())) {
                    // Back to the way the room had it (startedOut), not all the way in: half of the board starts out.
                    setSlot(level, slot, Boolean.TRUE.equals(STARTED_OUT.get(slot.face())));
                }
            }
            resetPractice();
            closed.clear();
            closed.addAll(board);
            for (WoolColor colour : WoolColor.values()) {
                setWool(level, colour, closed.contains(colour));
            }
            for (BlockPos pos : POSITIONS.values()) {
                BlockState current = level.getBlockState(pos);
                if (current.hasProperty(net.minecraft.world.level.block.LeverBlock.POWERED)
                        && current.getValue(net.minecraft.world.level.block.LeverBlock.POWERED)) {
                    level.setBlock(pos,
                            current.setValue(net.minecraft.world.level.block.LeverBlock.POWERED, Boolean.FALSE),
                            WRITE_FLAGS);
                }
            }
            setFlowing(level, false);
            removeRewardChest(level);
            placeRewardChest(level); // locked again
        });
    }

    public static boolean isComplete() { return complete; }

    /** Whether the room counts as done: Hypixel checks it off when its chest is opened, not at the last gate. */
    static boolean isRoomDone() { return complete && (rewardChest == null || rewardOpened); }

    public static int rewardUsesForTest() { return rewardUses; }
    public static void lockRewardForTest(boolean locked) { rewardLockedForTest = locked; }
    /** Testkit: answer the next {@code n} uses of the unlocked chest "locked" too (a server a tick behind the gate). */
    public static void refuseUsesForTest(int n) { refuseUses = n; }

    private static volatile int forcedBoard = -1;
    private static volatile String forcedSlots;
    private static volatile int spoilLeft;
    /** No door moves until the water is let in again: a spoiled run (testkit), or the water still draining after a reset. */
    private static volatile boolean jammed;

    /** Testkit: the next arm uses board {@code identifier} with wool {@code slots} ("014"); -1 / null for the room's own. */
    public static void forceBoardForTest(int identifier, String slots) {
        forcedBoard = identifier;
        forcedSlots = slots;
    }

    /** Testkit: back to the room's own board, nothing spoiled. */
    public static void clearForTest() {
        forcedBoard = -1;
        forcedSlots = null;
        spoilLeft = 0;
    }

    /** Testkit: the next {@code n} water runs move no door, so those runs cannot finish. */
    public static void spoilRunsForTest(int n) {
        spoilLeft = n;
    }

    /** Where the reward chest stands (from arm time, locked until solved), or null. For the testkit's 93-solve-waterboard. */
    public static BlockPos rewardChestPos() { return rewardChest; }

    /** Whether the reward chest has been opened (right-clicked) since it appeared. */
    public static boolean isRewardChestOpened() { return rewardOpened; }

    /** Drops this puzzle's bookkeeping WITHOUT touching the world, for a floor about to be rebuilt (held positions are absolute). */
    public static void forget() {
        anchor = null;
        standaloneOrigin = null;
        practice.clear();
        boundRoom = null;
        flowing = false;
        WATER_GATE.clear();
        powerOn = null;
        powerOff = null;
        POSITIONS.clear();
        BLOCK_INDEX.clear();
        GATES.clear();
        SLOT_OUT.clear();
        STARTED_OUT.clear();
        headState = null;
        pistonOut = null;
        pistonIn = null;
        GATES_OPEN.clear();
        LAYERS.clear();
        BlockPos chest = rewardChest;
        if (chest != null) {
            com.killer560.hub.roomsim.SimMimic.unmarkPuzzleReward(chest);
        }
        rewardChest = null;
        rewardOpened = false;
        board = List.of();
        closed.clear();
        wet.clear();
        complete = false;
        jammed = false;
    }

    /** Puts the arena back to its starting state, for an Architect's First Draft or {@code /simpuzzle reset}. */
    public static void reset() {
        Minecraft client = Minecraft.getInstance();
        if (!isArmed() || !SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server != null) {
            restart(server);
        }
    }
}
