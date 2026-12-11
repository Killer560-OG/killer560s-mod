package com.killer560.hub.roomsim.puzzles;

import com.killer560.hub.roomsim.SimRoomPuzzles;
import com.killer560.hub.roomsim.SimState;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Hypixel "Ice Fill" puzzle, playable inside the room sim: cross the three sheets of ice without stepping on a
 * block already used. Every tile starts as {@code minecraft:ice}; standing on one turns it to packed ice (the "used"
 * mark); standing on a packed tile fails the SECTION, which goes to air and comes back as fresh ice
 * {@link #REGEN_TICKS} ticks later. Nothing ever teleports the player.
 *
 * <ul>
 *   <li>One section is live at a time ({@link #activeSection}): earlier ones are finished and inert, later ones not live yet.</li>
 *   <li>Jumping fails it ({@link #AIRBORNE_FAIL_TICKS} airborne ticks); a warp to a block touching the current one does
 *       not ({@link #touching}, one rule for a walked step, a short warp and a warp off the fill).</li>
 *   <li>The water goes at arm time and the iron bars when the fill is crossed, see {@link #bindAt} and {@link #openChests}.</li>
 * </ul>
 *
 * <p>A section is one of the three bundled FLOORS ({@code ice-fill-floors.json}, {@code [floor][pattern][waypoint]}),
 * which is also one physical slab of ice in the room capture; every pattern of a floor shares its entry and exit tile.
 * The route is never written into a bound room: arming only resets the slabs to regular ice. The bundled waypoints
 * identify the anchor (see {@link SimRoomPuzzles#bestAnchor}) and give each section its bounding box and exit tile.
 * The only trigger is the block under the player being one of this fill's own blocks, so it cannot fire outside the room.
 *
 * <p>Gated on {@link SimState#canAct}; world writes run on the server thread, as in the rest of {@code roomsim}.
 */
public final class SimIceFillPuzzle {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /** How long a broken section stays broken: 2 s at 20 tps. */
    private static final int REGEN_TICKS = 40;

    /**
     * Consecutive airborne ticks on the active section that count as a jump. A jump is airborne for ten or more ticks, so
     * four is unambiguous while a one-tick blip (a step up, the frame after an etherwarp) is not punished.
     */
    private static final int AIRBORNE_FAIL_TICKS = 4;

    private record Pt(int x, int y, int z) {
    }

    // Copied verbatim from ice-fill-floors.json, easy[floor][pattern 0]: a bind needs no pattern (the whole slab is
    // live) and the standalone arena has nothing to identify one from.
    private static final Pt[] FLOOR_0 = {
            new Pt(15, 70, 7), new Pt(16, 70, 7), new Pt(16, 70, 8), new Pt(14, 70, 8),
            new Pt(14, 70, 9), new Pt(15, 70, 9), new Pt(15, 70, 10),
    };
    private static final Pt[] FLOOR_1 = {
            new Pt(15, 71, 12), new Pt(17, 71, 12), new Pt(17, 71, 15), new Pt(16, 71, 15),
            new Pt(16, 71, 14), new Pt(15, 71, 14), new Pt(15, 71, 13), new Pt(14, 71, 13),
            new Pt(14, 71, 12), new Pt(13, 71, 12), new Pt(13, 71, 16), new Pt(14, 71, 16),
            new Pt(14, 71, 15), new Pt(15, 71, 15), new Pt(15, 71, 17),
    };
    private static final Pt[] FLOOR_2 = {
            new Pt(15, 72, 19), new Pt(15, 72, 22), new Pt(16, 72, 22), new Pt(16, 72, 19),
            new Pt(17, 72, 19), new Pt(17, 72, 20), new Pt(18, 72, 20), new Pt(18, 72, 21),
            new Pt(17, 72, 21), new Pt(17, 72, 22), new Pt(18, 72, 22), new Pt(18, 72, 25),
            new Pt(17, 72, 25), new Pt(17, 72, 23), new Pt(16, 72, 23), new Pt(16, 72, 24),
            new Pt(13, 72, 24), new Pt(13, 72, 22), new Pt(14, 72, 22), new Pt(14, 72, 19),
            new Pt(12, 72, 19), new Pt(12, 72, 20), new Pt(13, 72, 20), new Pt(13, 72, 21),
            new Pt(12, 72, 21), new Pt(12, 72, 25), new Pt(15, 72, 25), new Pt(15, 72, 26),
    };

    /** The three floors, in crossing order. One entry here is one SECTION. */
    private static final Pt[][] FLOORS = {FLOOR_0, FLOOR_1, FLOOR_2};

    /** All three floors' waypoints in real order - the anchor ({@link #ANCHOR}) is the very first one. */
    private static final Pt[] WAYPOINTS = concat(FLOOR_0, FLOOR_1, FLOOR_2);
    private static final Pt ANCHOR = WAYPOINTS[0];

    private static Pt[] concat(Pt[] a, Pt[] b, Pt[] c) {
        List<Pt> out = new ArrayList<>(a.length + b.length + c.length);
        out.addAll(List.of(a));
        out.addAll(List.of(b));
        out.addAll(List.of(c));
        return out.toArray(new Pt[0]);
    }

    /** Each section's own blocks, world positions, in crossing order. Empty until built or bound. */
    private static volatile List<Set<BlockPos>> sections = List.of();

    /** Which section a tile belongs to. Written on the server thread, read on the client thread. */
    private static final Map<BlockPos, Integer> TILE_SECTION = new ConcurrentHashMap<>();

    /** Each section's exit tile - the last waypoint of that bundled floor, which every pattern shares. */
    private static volatile List<BlockPos> exitTiles = List.of();

    /** Each section's entry tile - the first waypoint of that bundled floor, which every pattern shares. */
    private static volatile List<BlockPos> entryTiles = List.of();

    // What happened, for a scenario to read back (the judge, not the auto's own log, is the source of truth).
    private static volatile int breakCount = 0;
    private static volatile int lastBrokenSection = -1;
    private static volatile int landingCount = 0;
    private static volatile BlockPos lastLandingTile = null;

    /** Blocks this class PLACED, for a standalone arena's {@link #reset} to take away again. */
    private static volatile List<BlockPos> placedBlocks = List.of();

    /** The iron bars the capture holds, so finishing the fill can take them away. World positions. */
    private static volatile List<BlockPos> ironBars = List.of();

    /** The tile the player is already standing on, so marking it does not immediately read as a repeat. */
    private static volatile BlockPos currentTile = null;

    /** Which section {@link #currentTile} belongs to, or -1 when the player is not on the fill. */
    private static volatile int currentSection = -1;

    /**
     * The one section that is live. A section below it is finished and inert (its packed ice is walked back over to reach
     * the next one); a section above it is not live yet.
     */
    private static volatile int activeSection = 0;

    /** Consecutive ticks the player has been off the ground while on the active section - see {@link #tick}. */
    private static volatile int airborneTicks = 0;

    private static volatile boolean complete = false;
    private static volatile int brokenSection = -1;
    private static volatile int regenCountdown = 0;
    private static volatile BlockPos storedOrigin = null;

    /** Non-null while this puzzle is bound to a real captured room rather than a standalone arena. */
    private static volatile SimRoomPuzzles.Anchor boundAnchor = null;

    private static boolean registered = false;

    private SimIceFillPuzzle() {
    }

    /** Registers the progress-polling tick hook. */
    public static void register() {
        if (registered) return;
        registered = true;
        // The server's tick, not the client's - see serverTick. Every landing of a sim teleport is judged too,
        // from SimAbilities.teleport (onTeleport).
        ServerTickEvents.END_SERVER_TICK.register(SimIceFillPuzzle::serverTick);
    }

    /**
     * Clears any previous arena and lays a fresh ice path anchored so {@code origin} is the first tile. A standalone
     * arena is the bundled route alone, with the same rules as a bound room.
     */
    public static void build(Minecraft client, BlockPos origin) {
        if (!SimState.canAct(client) || origin == null) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        clearPlaced(client);
        forget();
        storedOrigin = origin;
        BlockPos anchorBlock = origin.below(); // the player's feet sit at origin, the ice tile sits below

        List<int[]> rel = relativePath();
        List<Set<BlockPos>> built = newSectionList();
        // Pre-filled so a section's exit can be overwritten as the walk passes it; relativePath() covers all three floors.
        List<BlockPos> exits = new ArrayList<>(FLOORS.length);
        List<BlockPos> entries = new ArrayList<>(FLOORS.length);
        for (int i = 0; i < FLOORS.length; i++) {
            exits.add(anchorBlock);
            entries.add(null);
        }
        List<BlockPos> all = new ArrayList<>(rel.size());
        for (int[] step : rel) {
            BlockPos pos = offsetFromAnchor(anchorBlock, step[0], step[1], step[2]);
            int section = sectionOfRelativeY(step[1]);
            if (entries.get(section) == null) {
                entries.set(section, pos);
            }
            built.get(section).add(pos);
            TILE_SECTION.put(pos, section);
            exits.set(section, pos);   // the last tile of a section, in path order, is that section's exit
            all.add(pos);
        }
        sections = List.copyOf(built);
        exitTiles = List.copyOf(exits);
        entryTiles = List.copyOf(entries);
        placedBlocks = List.copyOf(all);
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (BlockPos tile : all) {
                level.setBlockAndUpdate(tile, Blocks.ICE.defaultBlockState());
            }
        });
        ModChat.send("Sim", ModChat.text("Ice Fill built - "), ModChat.value(all.size() + " tiles"),
                ModChat.text(", don't step on ice you have already used."));
    }

    /**
     * Arms this puzzle on a real captured Ice Fill room, on the room's own ice. The anchor is searched by
     * {@link SimRoomPuzzles#bestAnchor} (the capture holds ice at the bundled waypoints one block lower than the solver's y).
     * Nothing is carved: each section is every ice block inside that floor's bounding box (grown a block) at its height,
     * and the only write sets them back to plain ice. Server thread only; called from {@code SimBuilder}'s post-build block.
     *
     * @return whether the puzzle was armed
     */
    public static boolean bindAt(ServerLevel level, SimRoomPuzzles.Placement p) {
        List<int[]> rels = new ArrayList<>(WAYPOINTS.length);
        // The ice is under the waypoint: the bundled path is FEET positions, so the ice is one block below with no nudge.
        for (Pt pt : WAYPOINTS) {
            rels.add(new int[]{pt.x(), pt.y() - 1, pt.z()});
        }
        java.util.function.Predicate<BlockState> isIce =
                SimRoomPuzzles.is(Blocks.ICE, Blocks.PACKED_ICE, Blocks.BLUE_ICE);
        SimRoomPuzzles.Anchor anchor = SimRoomPuzzles.bestAnchor(level, p, rels, isIce,
                new int[]{0, -1, 1, -2, 2}, rels.size() * 3 / 4);
        if (anchor == null) return false;
        // In-memory only: clearPlaced() would queue air writes at the previous arena's positions, inside the room just pasted.
        placedBlocks = List.of();
        forget();

        List<Set<BlockPos>> found = newSectionList();
        List<BlockPos> exits = new ArrayList<>(FLOORS.length);
        List<BlockPos> entries = new ArrayList<>(FLOORS.length);
        for (int f = 0; f < FLOORS.length; f++) {
            Pt[] floor = FLOORS[f];
            entries.add(anchor.world(floor[0].x(), floor[0].y() - 1, floor[0].z()));
            int minX = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxZ = Integer.MIN_VALUE;
            int y = floor[0].y() - 1;   // the ice, one under the feet - see above
            for (Pt pt : floor) {
                minX = Math.min(minX, pt.x());
                maxX = Math.max(maxX, pt.x());
                minZ = Math.min(minZ, pt.z());
                maxZ = Math.max(maxZ, pt.z());
            }
            Set<BlockPos> tiles = found.get(f);
            for (int x = minX - 1; x <= maxX + 1; x++) {
                for (int z = minZ - 1; z <= maxZ + 1; z++) {
                    BlockPos pos = anchor.world(x, y, z);
                    if (isIce.test(level.getBlockState(pos))) {
                        tiles.add(pos);
                    }
                }
            }
            if (tiles.isEmpty()) {
                LOGGER.warn("Sim ice fill: section {} of {} holds no ice at the chosen anchor - not armed",
                        f, p.room().name);
                forget();
                return false;
            }
            Pt last = floor[floor.length - 1];
            exits.add(anchor.world(last.x(), last.y() - 1, last.z()));
        }
        for (Set<BlockPos> tiles : found) {
            for (BlockPos pos : tiles) {
                level.setBlockAndUpdate(pos, Blocks.ICE.defaultBlockState());
            }
        }
        for (int f = 0; f < found.size(); f++) {
            for (BlockPos pos : found.get(f)) {
                TILE_SECTION.put(pos, f);
            }
        }
        sections = List.copyOf(found);
        exitTiles = List.copyOf(exits);
        entryTiles = List.copyOf(entries);
        storedOrigin = null;
        boundAnchor = anchor;
        activeSection = 0;

        // The water goes: the capture holds 143 water blocks under and around the slabs. Read from the capture through
        // SimRoomPuzzles#capturedBlocks, so only the room's own water is touched (a waterlogged stair or fence is left alone).
        int drained = 0;
        for (BlockPos pos : SimRoomPuzzles.capturedBlocks(p, Blocks.WATER)) {
            if (level.getBlockState(pos).is(Blocks.WATER)) {
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                drained++;
            }
        }

        // The bars in front of the reward chests, remembered now and removed when the fill is crossed (see openChests).
        ironBars = List.copyOf(SimRoomPuzzles.capturedBlocks(p, Blocks.IRON_BARS));

        // The two reward chests: the capture holds the alcove but no chests. They go on the two polished andesite
        // pedestals inside the torches (capture x 30, z 15 and 17), each written only if that spot is air, and the count
        // is logged, so a shifted capture reports zero chests rather than burying two in a wall.
        int rewards = 0;
        for (int cz : new int[]{15, 17}) {
            BlockPos spot = SimRoomPuzzles.capturedPos(p, 30, 75, cz);
            if (level.getBlockState(spot).isAir()) {
                placeReward(level, spot);
                rewards++;
            } else {
                LOGGER.warn("Sim ice fill: no air at the reward-chest spot {} (capture 30,75,{}) - holds {}. "
                                + "If Ice Fill has been re-captured these two coordinates need re-measuring.",
                        spot, cz, level.getBlockState(spot).getBlock());
            }
        }

        if (rewards == 0 && !ironBars.isEmpty()) {
            // Those coordinates fit one capture only: otherwise find the pocket from the room itself (a polished
            // andesite pedestal with air over it and a torch beside it, within 4 blocks of the iron-bar wall).
            double cx = 0;
            double cy = 0;
            double cz = 0;
            for (BlockPos b : ironBars) {
                cx += b.getX();
                cy += b.getY();
                cz += b.getZ();
            }
            BlockPos centre = BlockPos.containing(cx / ironBars.size(), cy / ironBars.size(), cz / ironBars.size());
            for (BlockPos b : BlockPos.betweenClosed(centre.offset(-4, -4, -4), centre.offset(4, 4, 4))) {
                if (rewards >= 2 || !level.getBlockState(b).is(Blocks.POLISHED_ANDESITE)
                        || !level.getBlockState(b.above()).isAir()) {
                    continue;
                }
                boolean torch = false;
                for (BlockPos t : BlockPos.betweenClosed(b.offset(-1, 1, -1), b.offset(1, 1, 1))) {
                    torch |= level.getBlockState(t).is(Blocks.TORCH) || level.getBlockState(t).is(Blocks.WALL_TORCH);
                }
                if (torch) {
                    placeReward(level, b.above());
                    rewards++;
                    LOGGER.info("Sim ice fill: reward chest on the pedestal at {}", b);
                }
            }
        }
        LOGGER.info("Sim ice fill: armed in {} - section sizes {}/{}/{}, exits {}, {} water block(s) drained, "
                        + "{} iron bar(s) held for the finish, {} of 2 reward chest(s) placed", p.room().name,
                found.get(0).size(), found.get(1).size(), found.get(2).size(), exits, drained, ironBars.size(),
                rewards);
        return true;
    }

    /** Reward chests, which are not secrets. A reset leaves them standing, so only {@link #forget} unmarks them. */
    private static final List<BlockPos> REWARDS = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static void placeReward(ServerLevel level, BlockPos at) {
        BlockPos pos = at.immutable();
        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
        com.killer560.hub.roomsim.SimMimic.markPuzzleReward(pos);
        REWARDS.add(pos);
    }

    private static List<Set<BlockPos>> newSectionList() {
        List<Set<BlockPos>> out = new ArrayList<>(FLOORS.length);
        for (int i = 0; i < FLOORS.length; i++) {
            out.add(new LinkedHashSet<>());
        }
        return out;
    }

    /** Which section a bundled relative Y belongs to. The three floors are at three distinct heights. */
    private static int sectionOfRelativeY(int relY) {
        for (int f = FLOORS.length - 1; f >= 0; f--) {
            if (relY >= FLOORS[f][0].y()) return f;
        }
        return 0;
    }

    /** The unit-step tile path of the bundled route, in ROOM-RELATIVE coordinates. Standalone arena only. */
    private static List<int[]> relativePath() {
        List<int[]> path = new ArrayList<>();
        int curX = ANCHOR.x();
        int curY = ANCHOR.y();
        int curZ = ANCHOR.z();
        path.add(new int[]{curX, curY, curZ});
        for (int i = 1; i < WAYPOINTS.length; i++) {
            Pt target = WAYPOINTS[i];
            while (curY != target.y()) {
                curY += Integer.signum(target.y() - curY);
                path.add(new int[]{curX, curY, curZ});
            }
            while (curX != target.x()) {
                curX += Integer.signum(target.x() - curX);
                path.add(new int[]{curX, curY, curZ});
            }
            while (curZ != target.z()) {
                curZ += Integer.signum(target.z() - curZ);
                path.add(new int[]{curX, curY, curZ});
            }
        }
        return path;
    }

    private static BlockPos offsetFromAnchor(BlockPos anchorBlock, int x, int y, int z) {
        return anchorBlock.offset(x - ANCHOR.x(), y - ANCHOR.y(), z - ANCHOR.z()).immutable();
    }

    /** True once the last section's exit tile has been reached. */
    public static boolean isComplete() { return complete; }

    /** How many times a section has broken since the puzzle was armed. */
    public static int breaks() { return breakCount; }

    /** The section (0-based) that broke last, or -1 if none has. */
    public static int lastBrokenSection() { return lastBrokenSection; }

    /** True while a section is broken and waiting to regenerate. */
    public static boolean isBroken() { return regenCountdown > 0; }

    /** The section (0-based) that is live - the one a mistake breaks. */
    public static int activeSection() { return activeSection; }

    /** Every landing of a sim ability teleport since the puzzle was armed, broken section or not. */
    public static int landings() { return landingCount; }

    /** The block under the last sim teleport's landing, or null. */
    public static BlockPos lastLandingTile() { return lastLandingTile; }

    /** Section {@code s}'s entry tile (the ice block, not the feet), or null when not armed. */
    public static BlockPos entryTile(int s) {
        List<BlockPos> e = entryTiles;
        return s >= 0 && s < e.size() ? e.get(s) : null;
    }

    private static void clearHistory() {
        entryTiles = List.of();
        breakCount = 0;
        lastBrokenSection = -1;
        landingCount = 0;
        lastLandingTile = null;
    }

    /**
     * Drops this puzzle's bookkeeping WITHOUT touching the world, for a floor about to be rebuilt: held positions are
     * absolute, so a queued write would land inside the new floor. {@link #placedBlocks} is dropped too; a caller that
     * still wants those blocks taken away calls {@link #clearPlaced} first.
     */
    public static void forget() {
        REWARDS.forEach(com.killer560.hub.roomsim.SimMimic::unmarkPuzzleReward);
        REWARDS.clear();
        placedBlocks = List.of();
        sections = List.of();
        exitTiles = List.of();
        clearHistory();
        TILE_SECTION.clear();
        ironBars = List.of();
        currentTile = null;
        currentSection = -1;
        activeSection = 0;
        airborneTicks = 0;
        complete = false;
        brokenSection = -1;
        regenCountdown = 0;
        storedOrigin = null;
        boundAnchor = null;
    }

    /** Puts the fill back the way arming left it - all plain ice - and clears progress. */
    public static void reset() {
        Minecraft client = Minecraft.getInstance();
        clearPlaced(client);
        restoreAll(client);
        sections = List.of();
        exitTiles = List.of();
        clearHistory();
        TILE_SECTION.clear();
        ironBars = List.of();
        currentTile = null;
        currentSection = -1;
        activeSection = 0;
        airborneTicks = 0;
        complete = false;
        brokenSection = -1;
        regenCountdown = 0;
        boundAnchor = null;
    }

    /** Takes away the blocks a STANDALONE arena placed. A bound room's ice is the room's, and is left alone. */
    private static void clearPlaced(Minecraft client) {
        List<BlockPos> old = placedBlocks;
        placedBlocks = List.of();
        if (old.isEmpty() || !SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (BlockPos tile : old) {
                level.setBlockAndUpdate(tile, Blocks.AIR.defaultBlockState());
            }
        });
    }

    /** The last few moves this puzzle judged, printed when a section breaks so the break names the move before it. */
    private static final int TRACE_SIZE = 12;
    private static final String[] TRACE = new String[TRACE_SIZE];
    private static int traceNext = 0;
    private static long traceTick = 0;

    private static void trace(ServerPlayer p, String what) {
        TRACE[traceNext] = String.format(java.util.Locale.ROOT,
                "t%d pos (%.3f, %.3f, %.3f) ground=%s tile %s current %s/%d active %d: %s", traceTick,
                p.getX(), p.getY(), p.getZ(), p.onGround(), p.blockPosition().below().toShortString(),
                currentTile == null ? "none" : currentTile.toShortString(), currentSection, activeSection, what);
        traceNext = (traceNext + 1) % TRACE_SIZE;
    }

    private static void dumpTrace() {
        StringBuilder sb = new StringBuilder("Sim ice fill: the moves before that break, oldest first:");
        for (int i = 0; i < TRACE_SIZE; i++) {
            String line = TRACE[(traceNext + i) % TRACE_SIZE];
            if (line != null) {
                sb.append("\n    ").append(line);
            }
        }
        LOGGER.info(sb.toString());
    }

    /**
     * How far above standing height the feet must be before an airborne tick counts toward a jump: a real jump clears it
     * on its first tick (0.42), an etherwarp landing (0.05 over) and the tick after a teleport do not.
     */
    private static final double JUMP_HEIGHT = 0.2;

    /**
     * Judged on the server, once per server tick, for walking and jumping: the client can go from tile 9 to 11 without
     * standing on 10 when two teleports arrive between client ticks. Two landings in one server tick are one two-tile
     * move, as on Hypixel ({@link #onTeleport} only counts landings).
     */
    private static void serverTick(MinecraftServer server) {
        if (!SimState.canAct(Minecraft.getInstance())) return;
        traceTick++;
        if (regenCountdown > 0) {
            regenCountdown--;
            if (regenCountdown == 0) {
                regenerate(server.overworld());
            }
            return;
        }
        if (TILE_SECTION.isEmpty() || complete) return;
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        ServerPlayer sp = solver(players);
        // A jump is a fail: airborne AND above standing height (a teleport's landing reads not-on-ground for a tick or two).
        boolean onActive = currentTile != null && currentSection == activeSection;
        if (onActive && !sp.onGround() && sp.getY() > currentTile.getY() + 1 + JUMP_HEIGHT) {
            airborneTicks++;
            trace(sp, "airborne " + airborneTicks);
            if (airborneTicks >= AIRBORNE_FAIL_TICKS) {
                breakSection(sp, activeSection, "jumped off the ice");
            }
            return;
        }
        airborneTicks = 0;
        judge(sp, sp.blockPosition().below(), "walk");
    }

    /** Who is doing the fill: whoever last stood on one of its tiles while still here, else whoever stands on one now, else the first player. */
    private static java.util.UUID solverId;

    private static ServerPlayer solver(List<ServerPlayer> players) {
        if (players.size() == 1) return players.get(0);
        for (ServerPlayer p : players) {
            if (TILE_SECTION.containsKey(p.blockPosition().below())) {
                solverId = p.getUUID();
                return p;
            }
        }
        for (ServerPlayer p : players) {
            if (p.getUUID().equals(solverId)) return p;
        }
        return players.get(0);
    }

    /**
     * Every teleport the sim's abilities make, counted the moment it lands (called by {@code SimAbilities}). Not judged
     * here: Hypixel judges once per server tick, so two uses in one tick are one move of two tiles ("Don't move diagonally!").
     */
    public static void onTeleport(ServerPlayer sp) {
        if (!SimState.canAct(Minecraft.getInstance()) || TILE_SECTION.isEmpty()) return;
        landingCount++;
        lastLandingTile = sp.blockPosition().below();
        trace(sp, "teleport landing");
        if (regenCountdown > 0 || complete) return;
        airborneTicks = 0;
    }

    /** The testkit's forced mistake (a plain server teleport, 93-solve-icefill -PicefillControl): judged at once. */
    public static void judgeNow(ServerPlayer sp) {
        if (!SimState.canAct(Minecraft.getInstance()) || TILE_SECTION.isEmpty() || regenCountdown > 0 || complete) return;
        judge(sp, sp.blockPosition().below(), "forced");
    }

    /** One position, on the server thread. */
    private static void judge(ServerPlayer sp, BlockPos tile, String how) {
        boolean onActive = currentTile != null && currentSection == activeSection;
        // The only trigger: the block under the player is one of this fill's own blocks, which confines it to its room.
        Integer section = TILE_SECTION.get(tile);
        if (currentTile != null || section != null) {
            trace(sp, how + ", section " + section);
        }
        if (section == null) {
            // Off the fill. Walking a single block off the edge is allowed - it is a dead end and nothing more.
            // Arriving somewhere that is NOT touching the tile just left is a teleport, and that fails.
            if (onActive && !touching(currentTile, tile)) {
                breakSection(sp, activeSection, "teleported off the ice");
                return;
            }
            currentTile = null;
            currentSection = -1;
            return;
        }
        if (tile.equals(currentTile)) {
            return;   // already judged; marking it packed must not read as stepping on packed ice
        }
        // The etherwarp exception: adjacency is the whole test, so one rule covers a walked step and a short or long warp.
        // Touching includes diagonals and one block of height (section 1's exit and section 2's entry are a block apart).
        if (onActive && !touching(currentTile, tile)) {
            breakSection(sp, activeSection, "teleported off the ice");
            return;
        }
        // Hypixel: "Don't move diagonally! Bad!" - a corner step on one level; a step between sections may be diagonal.
        if (onActive && tile.getY() == currentTile.getY() && tile.getX() != currentTile.getX()
                && tile.getZ() != currentTile.getZ()) {
            breakSection(sp, activeSection, "moved diagonally");
            return;
        }
        currentTile = tile;
        currentSection = section;
        if (section != activeSection) {
            // A finished section cannot be broken, and one not reached yet is not live. Either way: nothing.
            return;
        }
        ServerLevel level = (ServerLevel) sp.level();
        BlockState state = level.getBlockState(tile);
        if (state.is(Blocks.PACKED_ICE)) {
            breakSection(sp, section, "stepped on ice you had already used");
            return;
        }
        if (!state.is(Blocks.ICE)) {
            return;   // air (a section mid-break) or the solid step between two slabs
        }
        // The "you have used this one" mark: regular ice becomes packed ice under the player's feet.
        level.setBlockAndUpdate(tile, Blocks.PACKED_ICE.defaultBlockState());
        List<BlockPos> exits = exitTiles;
        if (exits.size() == FLOORS.length && tile.equals(exits.get(section))) {
            if (section + 1 < FLOORS.length) {
                activeSection = section + 1;
                chat(() -> ModChat.send("Sim", ModChat.good("Ice Fill - section " + (section + 1) + " done, "),
                        ModChat.text("section "), ModChat.value((section + 2) + " of " + FLOORS.length),
                        ModChat.text(" is live.")));
            } else {
                complete = true;
                chat(() -> ModChat.send("Sim", ModChat.good("Ice Fill crossed!")));
                openChests(level);
            }
        }
    }

    /** Chat belongs on the client thread; the judge runs on the server's. */
    private static void chat(Runnable r) { Minecraft.getInstance().execute(r); }

    /** Whether two tiles touch - the eight neighbors and one block of height, as a walked step does. */
    private static boolean touching(BlockPos a, BlockPos b) {
        return a != null && b != null
                && Math.abs(a.getX() - b.getX()) <= 1
                && Math.abs(a.getY() - b.getY()) <= 1
                && Math.abs(a.getZ() - b.getZ()) <= 1;
    }

    /**
     * Takes away the iron bars the capture holds in front of the reward chests. The positions were taken at arm time, so
     * a bar elsewhere in the room is not swept up. Server thread.
     */
    private static void openChests(ServerLevel level) {
        List<BlockPos> bars = ironBars;
        if (bars.isEmpty()) {
            return;   // a standalone arena has none, and that is not a fault
        }
        int removed = 0;
        for (BlockPos pos : bars) {
            if (level.getBlockState(pos).is(Blocks.IRON_BARS)) {
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                removed++;
            }
        }
        LOGGER.info("Sim ice fill: fill crossed - {} of {} iron bar(s) cleared from the chests",
                removed, bars.size());
    }

    /**
     * Stepped on ice already used: that section breaks now and comes back in {@link #REGEN_TICKS} ticks. Only the failed
     * section is aired out and restored; finished ones are inert and can be walked back over. {@code why} names the
     * mistake (repeat, jump or too-far warp). Server thread.
     */
    private static void breakSection(ServerPlayer sp, int section, String why) {
        List<Set<BlockPos>> all = sections;
        if (section < 0 || section >= all.size()) return;
        // Not a puzzle failure, so no SimPuzzles.reportFail: a broken section regenerates in two seconds and the room
        // must never turn red on the map.
        chat(() -> ModChat.send("Sim", ModChat.bad("Ice Fill - " + why + ": section "),
                ModChat.value(String.valueOf(section + 1)), ModChat.bad(" breaks, back in 2s.")));
        dumpTrace();
        LOGGER.info("Sim ice fill: section {} broke ({}) - only it comes back, in {} ticks", section + 1, why,
                REGEN_TICKS);
        breakCount++;
        lastBrokenSection = section;
        brokenSection = section;
        regenCountdown = REGEN_TICKS;
        currentTile = null;
        currentSection = -1;
        airborneTicks = 0;
        ServerLevel level = (ServerLevel) sp.level();
        for (BlockPos pos : all.get(section)) {
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
    }

    /** The broken section comes back as fresh ice. {@link #activeSection} is NOT moved: the failed section is retried. Server thread. */
    private static void regenerate(ServerLevel level) {
        int section = brokenSection;
        brokenSection = -1;
        currentTile = null;
        currentSection = -1;
        airborneTicks = 0;
        complete = false;
        List<Set<BlockPos>> all = sections;
        if (section >= 0 && section < all.size()) {
            for (BlockPos pos : all.get(section)) {
                level.setBlockAndUpdate(pos, Blocks.ICE.defaultBlockState());
            }
        }
        LOGGER.info("Sim ice fill: section {} regenerated (finished sections untouched, {} is live)", section + 1,
                activeSection + 1);
        chat(() -> ModChat.send("Sim", ModChat.text("Ice Fill - section "),
                ModChat.value(String.valueOf(section + 1)), ModChat.text(" regenerated, try again.")));
    }

    /** Every section back to plain, unwalked ice. */
    private static void restoreAll(Minecraft client) {
        List<Set<BlockPos>> all = sections;
        if (all.isEmpty() || !SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        List<BlockPos> every = new ArrayList<>();
        for (Set<BlockPos> tiles : all) {
            every.addAll(tiles);
        }
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (BlockPos pos : every) {
                level.setBlockAndUpdate(pos, Blocks.ICE.defaultBlockState());
            }
        });
    }
}
