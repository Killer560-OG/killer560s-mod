package com.killer560.hub.autopuzzles;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.puzzlesolvers.WeirdosSolverConfig;
import com.killer560.hub.puzzlesolvers.WeirdosSolverFeature;
import com.killer560.hub.util.BlockHits;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Auto Three Weirdos: talks to each weirdo's "CLICK" stand (with Talk To NPCs on), then opens the chest the solver names.
 * Talking is an ENTITY interaction (3.0 blocks eye to box), so when no un-talked weirdo is in reach the auto moves onto
 * the spot that reaches the most of them (and their chests): an etherwarp ({@link AutoReposition}) or a walk
 * ({@link MazeWalk}). The body is turned toward a weirdo's spot before the server sends it ({@link #preAim}), and talks
 * go one a tick, the body turning onto the next target in the same tick as each talk, so the chest is clicked the tick after the third talk when the lines heard by then prove it.
 */
final class AutoWeirdos {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final String TAG = "Weirdos";

    /** Measured ENTITY reach (3.0), eye to the stand's box: the anticheat names the distance past it. */
    static final double NPC_REACH = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_ENTITY_REACH;
    /** A standing spot must have a weirdo this close, a little inside {@link #NPC_REACH}, so overshoot still leaves it in reach. */
    static final double SPOT_NPC_REACH = 2.8;
    /** Standing eye to a chest's box from a spot, a little inside the 4.5 the server enforces. */
    static final double SPOT_CHEST_REACH = 4.3;
    /** How far (eye to box) a CLICK stand may be and still count as this room's when the live map has no bounds. */
    private static final double NPC_SCAN = 16.0;
    private static final double NPC_SCAN_IN_ROOM = 48.0;
    /** Moves tried for one set of weirdos (or the chest) before the auto gives up and says so. */
    private static final int MAX_MOVES = 3;

    private static final FreeCam CAMERA = new FreeCam(TAG);
    private static final AutoReposition WARP = new AutoReposition(TAG, CAMERA, true);
    private static final MazeWalk WALK = new MazeWalk();

    private static BlockPos actedPos = null;
    private static BlockPos pendingPos = null;
    private static long pendingSinceMs = 0L;
    private static boolean predatesLogged = false;
    private static boolean solverOffWarned = false;
    /** The solver was seen empty in this world (see AutoPuzzlesFeature's review fix): its chest is this instance's. */
    private static boolean solverClearedThisLevel = false;
    private static com.killer560.hub.roomdatabase.RoomEntry lastRoom;
    private static final Set<Integer> talked = new HashSet<>();
    /** The solver held a chest or a wrong chest last tick (its going empty again is a new round). */
    private static boolean solverHadAnswer = false;

    /** Walking toward a spot: what it was for, when it started, how long it may take. */
    private static boolean walking = false;
    private static long walkStartMs = 0L;
    private static long walkTimeoutMs = 0L;
    /** The weirdos (entity ids) or the chest the current move is for; a different set is a new problem. */
    private static String moveFor = null;
    private static int moves = 0;
    /** How many weirdos the current walk must have in reach before it stops (as many as its spot reaches). */
    private static int walkGoal = 0;

    private static String loggedWait = null;

    /** Refusals ("Talk to all of us first!") already acted on, and how many re-tries that has cost in this room. */
    private static int seenRefusals = 0;
    private static int retries = 0;
    /** The crouch he arrived with is ours to let go of, and the ticks it has waited for the warp out to take it. */
    private static boolean crouchKept;
    private static int handOverTicks;
    private static final int HAND_OVER_TICKS = 10;
    private static final int MAX_REFUSED_RETRIES = 2;
    /** Ticks without a third line after all three talks before one is taken as dropped and they are talked to again. */
    private static final int LINES_TIMEOUT = 40;
    private static int lastTalkTick = 0;
    /** The tick the body was first turned toward a weirdo not sent yet; -1 before. */
    private static int preAimTick = -1;
    /** Ticks it stays turned there with none sent (they come within 10 of his arrival) before the camera is given back. */
    private static final int PRE_AIM_TICKS = 20;

    // Logging only: when this room (or round) began, and the last answer state logged.
    private static long roomStartTick = 0L;
    private static long walkStartTick = 0L;
    private static String loggedAnswer = null;

    private static long nowTick() {
        return com.killer560.hub.util.SessionRecorderSink.tick();
    }

    private AutoWeirdos() {
    }

    /** Every tick, whatever the toggles, so the solver's empty state is seen (the predates-this-world guard). */
    static void observeSolver() {
        // A latch: once set it stays set until the next world, so the solver is only asked while it is not.
        if (!solverClearedThisLevel && WeirdosSolverFeature.getCorrectChestPos() == null
                && WeirdosSolverFeature.getWrongChestCount() == 0) {
            LOGGER.info("[AutoPuzzles] Weirdos: solver seen empty in this world - its answers are safe to act on, tick={}",
                    nowTick());
            solverClearedThisLevel = true;
        }
    }

    static void levelChanged(Minecraft client) {
        reset(client);
        solverOffWarned = false;
        solverClearedThisLevel = false;
        CAMERA.drop();
    }

    /**
     * A crouch an automation landed him in stays down through the talks and the chest: Hypixel takes both crouched, so he is not
     * stood up only to crouch again for the warp out. After the chest it is held until that warp's own sneak is down.
     */
    private static void keepCrouch(Minecraft client, LocalPlayer player) {
        if (actedPos == null) {
            if (!walking && !WARP.isActive()) {
                if (player.getLastSentInput().shift() && ClearExecutor.sneakIsOurs()) {
                    crouchKept = true;
                    handOverTicks = 0;
                }
                if (crouchKept && com.killer560.hub.util.ModScreens.automationMayRun(client)) {
                    AutoReposition.holdSneak(client); // every tick: a screen lets every key go; none under one that holds automation
                }
            }
        } else if (!AutoPuzzleUtil.tripFollows() || ClearExecutor.sneakIsOurs() || ++handOverTicks > HAND_OVER_TICKS) {
            letCrouchGo(client);
        }
    }

    private static void letCrouchGo(Minecraft client) {
        if (crouchKept) {
            crouchKept = false;
            AutoReposition.releaseSneak(client);
        }
    }

    static void tick(Minecraft client, boolean inRoom) {
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        LocalPlayer player = client.player;
        if (!cfg.isAutoWeirdosEnabled() || !inRoom) {
            if (WARP.isActive() || walking || CAMERA.isEngaged()) {
                stopEverything(client, inRoom ? "Auto Three Weirdos switched off" : "left the room");
            }
            letCrouchGo(client);
            pendingPos = null;
            predatesLogged = false;
            if (!inRoom) {
                solverOffWarned = false;
            }
            return;
        }
        if (!WeirdosSolverConfig.getInstance().isEnabled()) {
            if (!solverOffWarned) {
                solverOffWarned = true;
                LOGGER.info("[AutoPuzzles] Weirdos: not acting - Weirdos Solver is off (warned once) tick={}", nowTick());
                ModChat.send(AutoPuzzlesFeature.CHAT, ModChat.text("Auto Three Weirdos needs "),
                        ModChat.value("Weirdos Solver"), ModChat.text(" turned on."));
            }
            return;
        }
        com.killer560.hub.roomdatabase.RoomEntry room = DungeonModel.currentRoomEntry();
        if (room != lastRoom) {
            // The weirdos talked to belong to ONE room: entity ids are not reused across rooms.
            LOGGER.info("[AutoPuzzles] Weirdos: room changed to {} - talked set ({}) cleared, tick={}",
                    room == null ? "none" : room.name, talked.size(), nowTick());
            roomStartTick = nowTick();
            loggedAnswer = null;
            lastRoom = room;
            talked.clear();
            moveFor = null;
            moves = 0;
            retries = 0;
            preAimTick = -1;
        }
        CAMERA.keep(player);
        keepCrouch(client, player);

        BlockPos chest = WeirdosSolverFeature.getCorrectChestPos();
        boolean solverEmpty = chest == null && WeirdosSolverFeature.getWrongChestCount() == 0;
        if (solverEmpty && solverHadAnswer) {
            // The solver forgot this room's answer: a new round, so the weirdos are talked to again.
            LOGGER.info("[AutoPuzzles] Weirdos: the solver forgot its answer - new round, talking to all three again"
                    + " ({} were talked to) elapsedTicks={}", talked.size(), nowTick() - roomStartTick);
            roomStartTick = nowTick();
            loggedAnswer = null;
            talked.clear();
            moveFor = null;
            moves = 0;
            preAimTick = -1;
        }
        solverHadAnswer = !solverEmpty;
        // A weirdo no longer in the world (room rebuilt, out of range) is not one talked to.
        if (LOGGER.isInfoEnabled()) {
            int before = talked.size();
            for (int id : talked) {
                if (client.level.getEntity(id) == null) {
                    LOGGER.info("[AutoPuzzles] Weirdos: weirdo entity {} left the world - no longer counted as talked to"
                            + " ({} talked before)", id, before);
                }
            }
        }
        talked.removeIf(id -> client.level.getEntity(id) == null);
        if (chest == null && talked.size() >= 3) {
            WeirdosSolverFeature.deduceAllTalked();
            chest = WeirdosSolverFeature.getCorrectChestPos();
        }
        if (chest == null) {
            // Solver reset (dungeon left / boss / world change) - a later correct chest is a new room.
            actedPos = null;
            pendingPos = null;
        }
        int refusalCount = WeirdosSolverFeature.getRefusalCount();
        if (refusalCount < seenRefusals) {
            seenRefusals = refusalCount; // the solver reset (new room or round)
        }
        if (refusalCount > seenRefusals) {
            seenRefusals = refusalCount;
            if (actedPos != null) {
                // Hypixel answered "Talk to all of us first!": nothing opened. Talk to all three again, then open it.
                retries++;
                LOGGER.info("[AutoPuzzles] Weirdos: chest {} refused - not every weirdo has spoken ({} of 3 heard, {} of 3"
                        + " talked to); talking to all three again (retry {}/{})", AutoPuzzleUtil.fmt(actedPos),
                        WeirdosSolverFeature.getHeardCount(), talked.size(), retries, MAX_REFUSED_RETRIES);
                if (retries <= MAX_REFUSED_RETRIES) {
                    actedPos = null;
                    pendingPos = null;
                    talked.clear();
                    moveFor = null;
                    moves = 0;
                } else {
                    LOGGER.info("[AutoPuzzles] Weirdos: refused {} times - giving up on this room (chest {} stays marked"
                                    + " acted) elapsedTicks={}", retries, AutoPuzzleUtil.fmt(actedPos),
                            nowTick() - roomStartTick);
                    AutoPuzzleActivity.gaveUp(AutoPuzzlesFeature.WEIRDOS_ROOM);
                }
            } else {
                LOGGER.info("[AutoPuzzles] Weirdos: a 'talk to all of us first' refusal came with no click of ours"
                        + " pending (refusals {}) - ignored", refusalCount);
            }
        }
        if (actedPos != null) {
            return; // once per room
        }
        if (WARP.isActive()) {
            WARP.tick(client);
            if (WARP.isActive()) {
                AutoPuzzleActivity.note(TAG);
                return;
            }
            // Landed this tick: only get ready for what comes next; the body turns onto it now so its use goes next tick.
            readyBody(client, player, chest);
            return;
        }
        // A correct chest IS the answer (from a solution line, or two wrong ones ruling the rest out), but it is not the
        // go-ahead: Hypixel opens no chest until all three weirdos have spoken, so keep talking until they have.
        boolean solved = chest != null && allSpoken();
        {
            String answer = "chest=" + AutoPuzzleUtil.fmt(chest) + " wrong=" + WeirdosSolverFeature.getWrongChestCount()
                    + " heard=" + WeirdosSolverFeature.getHeardCount() + " talked=" + talked.size() + " solved=" + solved;
            if (!answer.equals(loggedAnswer)) {
                loggedAnswer = answer;
                LOGGER.info("[AutoPuzzles] Weirdos: answer state: {} - {} elapsedTicks={}", answer, solved
                        ? "the solver has the correct chest and all three have spoken: opening it"
                        : chest == null ? "no correct chest from the solver yet: keep talking"
                        : "correct chest known but not all three have spoken (Hypixel refuses before): keep talking",
                        nowTick() - roomStartTick);
            }
        }
        if (!solved) {
            if (!cfg.isWeirdosTalkToNpcs()) {
                stopWalking(client, "talk to NPCs is off");
                waitFor(chest == null
                        ? "the solver has no correct chest yet (" + WeirdosSolverFeature.getWrongChestCount()
                                + " wrong chest(s) known, talk to NPCs is off)"
                        : "correct chest " + AutoPuzzleUtil.fmt(chest) + " known, but only "
                                + WeirdosSolverFeature.getHeardCount() + " of 3 weirdos have spoken (talk to NPCs is off)");
                return;
            }
            if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
                stopWalking(client, "a screen opened");
                waitFor("a screen is open - not talking");
                return;
            }
            talk(client, player);
            return;
        }
        if (!solverClearedThisLevel) {
            if (!predatesLogged) {
                predatesLogged = true;
                LOGGER.info("[AutoPuzzles] Weirdos: chest {} predates this world - not opening until the solver resets", chest);
            }
            return;
        }
        openChest(client, player, chest, cfg);
    }

    /** Every weirdo has spoken: all three talked to by the auto, or three different lines heard (he talked to some). */
    private static boolean allSpoken() {
        return talked.size() >= 3 || WeirdosSolverFeature.getHeardCount() >= 3;
    }

    private static void talk(Minecraft client, LocalPlayer player) {
        if (talked.size() >= 3) {
            if (WeirdosSolverFeature.getHeardCount() < 3 && player.tickCount - lastTalkTick > LINES_TIMEOUT
                    && retries < MAX_REFUSED_RETRIES) {
                retries++;
                LOGGER.info("[AutoPuzzles] Weirdos: only {} of 3 lines {} ticks after the third talk - a talk was lost, talking"
                        + " again (retry {}/{})", WeirdosSolverFeature.getHeardCount(), LINES_TIMEOUT, retries, MAX_REFUSED_RETRIES);
                talked.clear();
                return;
            }
            readyChest(client, player);
            stopWalking(client, "all three talked to");
            waitFor("all three talked to - the solver has " + WeirdosSolverFeature.getWrongChestCount()
                    + " of 2 wrong chests" + (WeirdosSolverFeature.getCorrectChestPos() == null ? " and no correct chest yet" : ""));
            return;
        }
        List<Entity> left = untalkedStands(client, player);
        if (left.isEmpty()) {
            preAim(client, player);
            stopWalking(client, "no weirdo left to talk to");
            waitFor("no un-talked CLICK stand in the room (" + talked.size() + " of 3 talked to)");
            return;
        }
        Vec3 eye = player.getEyePosition();
        List<Entity> inReach = new ArrayList<>();
        for (Entity e : left) {
            if (BlockHits.boxDistanceSq(eye, e.getBoundingBox()) <= NPC_REACH * NPC_REACH) {
                inReach.add(e);
            }
        }
        if (walking) {
            // Walk until as many weirdos as the spot was chosen for are in reach, then talk from there, one a tick.
            if (inReach.size() < walkGoal && !inReach.containsAll(left)) {
                tickWalk(client, player, "talking to the weirdos");
                return;
            }
            stopWalking(client, inReach.size() + " weirdo(s) in reach");
        }
        if (!inReach.isEmpty()) {
            Entity best = next(player, eye, inReach);
            if (!AutoPuzzleUtil.gateWorldClick(client, best)) {
                return;
            }
            // A point ON the stand's box: the server measures the reported hit, and the entity origin is below that box.
            AABB box = best.getBoundingBox();
            Vec3 aim = box.clip(eye, box.getCenter()).orElse(box.getCenter());
            client.gameMode.interact(player, best, new EntityHitResult(best, aim), InteractionHand.MAIN_HAND);
            com.killer560.hub.compat.McCompat.swingUse(player);
            talked.add(best.getId());
            lastTalkTick = player.tickCount;
            loggedWait = null;
            LOGGER.info("[AutoPuzzles] Weirdos: talked to '{}' (entity {}) at {} ({} of 3, {} blocks eye to box, reach {};"
                            + " nearest of {} in reach, {} un-talked in the room) aim={} elapsedTicks={} tick={}",
                    ChatFormatting.stripFormatting(best.getName().getString()), best.getId(),
                    best.blockPosition().toShortString(), talked.size(), String.format(java.util.Locale.ROOT, "%.2f",
                            Math.sqrt(BlockHits.boxDistanceSq(eye, box))), NPC_REACH, inReach.size(), left.size(),
                    String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", aim.x, aim.y, aim.z),
                    nowTick() - roomStartTick, nowTick());
            // No gap: this same tick the body turns onto the next weirdo in reach, or the move toward those out of reach starts.
            inReach.remove(best);
            left.remove(best);
            if (!inReach.isEmpty()) {
                LOGGER.info("[AutoPuzzles] Weirdos: next talk: entity {} in reach - body turned onto it now",
                        nearest(eye, inReach).getId());
                AutoPuzzleUtil.aimBodyAt(player, nearest(eye, inReach).getBoundingBox(), CAMERA);
            } else if (left.isEmpty() && talked.size() >= 3) {
                readyChest(client, player);
            } else if (!left.isEmpty()) {
                LOGGER.info("[AutoPuzzles] Weirdos: next talk: {} weirdo(s) left, none in reach - moving toward them",
                        left.size());
                moveToWeirdos(client, player, left);
            }
            return;
        }
        if (LOGGER.isDebugEnabled()) {
            StringBuilder far = new StringBuilder();
            for (Entity e : left) {
                far.append(' ').append(e.getId()).append('@').append(String.format(java.util.Locale.ROOT, "%.2f",
                        Math.sqrt(BlockHits.boxDistanceSq(eye, e.getBoundingBox()))));
            }
            LOGGER.debug("[AutoPuzzles] Weirdos: none in reach ({}):{}", NPC_REACH, far);
        }
        moveToWeirdos(client, player, left);
    }

    /**
     * The weirdos stand on fixed spots and are sent a few ticks after he arrives: the body turns toward the nearest one in
     * reach before it is there, so its talk goes in the tick it appears. Only a turn, given back if none comes.
     */
    private static void preAim(Minecraft client, LocalPlayer player) {
        if (!talked.isEmpty() || WeirdosSolverFeature.getHeardCount() > 0) {
            return;
        }
        if (AutoPuzzleUtil.userMoving(client) || preAimTick >= 0 && player.tickCount - preAimTick > PRE_AIM_TICKS) {
            if (preAimTick >= 0) {
                CAMERA.release(player);
            }
            return;
        }
        Vec3 eye = AutoPuzzleUtil.settledEye(player);
        AABB best = null;
        double bestSq = NPC_REACH * NPC_REACH;
        for (AABB box : WeirdosSolverFeature.standSpots()) {
            double d = BlockHits.boxDistanceSq(eye, box);
            if (d < bestSq) {
                bestSq = d;
                best = box;
            }
        }
        if (best != null && AutoPuzzleUtil.aimBodyAt(player, best, CAMERA)) {
            preAimTick = player.tickCount;
            LOGGER.info("[AutoPuzzles] Weirdos: no weirdo sent yet - body turned toward where one stands, tick={}", nowTick());
        }
    }

    /**
     * All three talked to: the body goes onto the chest now, so its click needs no turn tick. Before the lines prove one,
     * onto a chest not yet ruled out (only the look: nothing is clicked on a guess).
     */
    private static void readyChest(Minecraft client, LocalPlayer player) {
        WeirdosSolverFeature.deduceAllTalked();
        BlockPos chest = WeirdosSolverFeature.getCorrectChestPos();
        if (chest == null) {
            List<Entity> stands = new ArrayList<>();
            for (int id : talked) {
                Entity e = client.level.getEntity(id);
                if (e != null) {
                    stands.add(e);
                }
            }
            for (BlockPos p : chestsBeside(client, stands)) {
                if (!WeirdosSolverFeature.isRuledOut(p)) {
                    chest = p;
                    break;
                }
            }
        }
        if (chest != null && BlockHits.boxDistanceSq(player.getEyePosition(), chest) <= AutoPuzzleUtil.BLOCK_REACH_SQ) {
            AutoPuzzleUtil.aimBodyAt(player, chest, CAMERA);
        }
    }

    /** Every un-talked "CLICK" stand of this room: inside the live map's bounds for it, or within {@link #NPC_SCAN}. */
    private static List<Entity> untalkedStands(Minecraft client, LocalPlayer player) {
        int idx = DungeonModel.currentRoomIndex();
        int[] bounds = idx < 0 ? null : DungeonModel.roomWorldBounds(idx);
        Vec3 eye = player.getEyePosition();
        List<Entity> out = new ArrayList<>();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (!(entity instanceof ArmorStand) || talked.contains(entity.getId())) {
                continue;
            }
            double scan = bounds == null ? NPC_SCAN : NPC_SCAN_IN_ROOM;
            if (BlockHits.boxDistanceSq(eye, entity.getBoundingBox()) > scan * scan) {
                continue;
            }
            if (bounds != null && (entity.getX() < bounds[0] || entity.getX() > bounds[2] + 1
                    || entity.getZ() < bounds[1] || entity.getZ() > bounds[3] + 1)) {
                continue;
            }
            String stripped = ChatFormatting.stripFormatting(entity.getName().getString());
            if (stripped != null && stripped.contains("CLICK")) {
                out.add(entity);
            }
        }
        return out;
    }

    /** The nearest of those the server already heard him look at (no turn tick), else the nearest. */
    private static Entity next(LocalPlayer player, Vec3 eye, List<Entity> inReach) {
        Vec3 ray = eye.add(AutoPuzzleUtil.heardLook(player).scale(NPC_REACH + 1.0));
        List<Entity> faced = new ArrayList<>(inReach);
        faced.removeIf(e -> e.getBoundingBox().clip(eye, ray).isEmpty());
        return nearest(eye, faced.isEmpty() ? inReach : faced);
    }

    private static Entity nearest(Vec3 eye, List<Entity> list) {
        Entity best = null;
        double bestSq = Double.MAX_VALUE;
        for (Entity e : list) {
            double d = BlockHits.boxDistanceSq(eye, e.getBoundingBox());
            if (d < bestSq) {
                bestSq = d;
                best = e;
            }
        }
        return best;
    }

    /**
     * None of {@code left} is in reach: onto the spot that reaches the most of them (and their chests), by one etherwarp
     * or a walk. Asked every tick while that holds; a running walk is carried on by {@link #talk}.
     */
    private static void moveToWeirdos(Minecraft client, LocalPlayer player, List<Entity> left) {
        StringBuilder key = new StringBuilder("npc");
        List<Integer> ids = new ArrayList<>();
        for (Entity e : left) {
            ids.add(e.getId());
        }
        java.util.Collections.sort(ids);
        for (int id : ids) {
            key.append(':').append(id);
        }
        List<AABB> boxes = new ArrayList<>();
        for (Entity e : left) {
            boxes.add(e.getBoundingBox());
        }
        List<BlockPos> chests = chestsBeside(client, left);
        String what = left.size() + " weirdo(s) left to talk to, none within " + NPC_REACH + " blocks";
        List<Spot> found = spots(client, player, boxes, chests, SPOT_NPC_REACH);
        Spot spot = found.isEmpty() ? null : found.get(0);
        if (spot == null) {
            waitFor(what + " - and no standable spot in the room has any of them within " + SPOT_NPC_REACH);
            return;
        }
        walkGoal = spot.reached;
        move(client, player, key.toString(), found, what, left.size(), chests.size());
    }

    /** The chests next to these weirdos (the solver's answer is one of them): a spot reaching them saves a second move. */
    private static List<BlockPos> chestsBeside(Minecraft client, List<Entity> stands) {
        List<BlockPos> out = new ArrayList<>();
        for (Entity e : stands) {
            BlockPos at = e.blockPosition();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        BlockPos p = at.offset(dx, dy, dz);
                        BlockState s = client.level.getBlockState(p);
                        if ((s.is(Blocks.CHEST) || s.is(Blocks.TRAPPED_CHEST)) && !out.contains(p)) {
                            out.add(p.immutable());
                        }
                    }
                }
            }
        }
        return out;
    }

    /** A standing spot: the block stood on, his standing eye there, and how many targets it reaches. */
    private record Spot(BlockPos floor, Vec3 eye, int reached, int chests, double distSq) {
    }

    /**
     * Blocks to stand on with at least one of {@code boxes} within {@code reach} of the standing eye, best first (most boxes,
     * then most {@code chests}, then nearest); inside the room, never inside a weirdo. Read off the world.
     */
    private static List<Spot> spots(Minecraft client, LocalPlayer player, List<AABB> boxes, List<BlockPos> chests,
                                    double reach) {
        List<Spot> out = new ArrayList<>();
        if (boxes.isEmpty()) {
            return out;
        }
        int idx = DungeonModel.currentRoomIndex();
        int[] bounds = idx < 0 ? null : DungeonModel.roomWorldBounds(idx);
        AABB all = boxes.get(0);
        for (AABB b : boxes) {
            all = all.minmax(b);
        }
        int r = (int) Math.ceil(reach) + 1;
        int minX = (int) Math.floor(all.minX) - r;
        int maxX = (int) Math.floor(all.maxX) + r;
        int minZ = (int) Math.floor(all.minZ) - r;
        int maxZ = (int) Math.floor(all.maxZ) + r;
        int minY = (int) Math.floor(all.minY) - 4;
        int maxY = (int) Math.floor(all.maxY) + 1;
        double reachSq = reach * reach;
        double chestSq = SPOT_CHEST_REACH * SPOT_CHEST_REACH;
        Vec3 me = player.position();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (bounds != null && (x < bounds[0] || x > bounds[2] || z < bounds[1] || z > bounds[3])) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    double stand = MazeWalk.standHeight(client.level, x, y + 1, z);
                    if (Double.isNaN(stand) || stand < y + 1 - 1.0e-6 || stand > y + 1.5) {
                        continue; // his feet in the block over this one: a floor, a slab or carpet on it, nothing taller
                    }
                    AABB body = new AABB(x + 0.2, stand, z + 0.2, x + 0.8, stand + 1.8, z + 0.8);
                    boolean inStand = false;
                    for (AABB b : boxes) {
                        inStand |= b.intersects(body);
                    }
                    if (inStand) {
                        continue; // not standing inside a weirdo
                    }
                    Vec3 eye = new Vec3(x + 0.5, stand + AutoPuzzleUtil.EYE_STANDING, z + 0.5);
                    int reached = 0;
                    for (AABB b : boxes) {
                        if (BlockHits.boxDistanceSq(eye, b) <= reachSq) {
                            reached++;
                        }
                    }
                    if (reached == 0) {
                        continue;
                    }
                    int chestCount = 0;
                    for (BlockPos c : chests) {
                        if (BlockHits.boxDistanceSq(eye, c) <= chestSq) {
                            chestCount++;
                        }
                    }
                    out.add(new Spot(new BlockPos(x, y, z), eye, reached, chestCount,
                            me.distanceToSqr(x + 0.5, stand, z + 0.5)));
                }
            }
        }
        out.sort((a, b) -> a.reached != b.reached ? Integer.compare(b.reached, a.reached)
                : a.chests != b.chests ? Integer.compare(b.chests, a.chests) : Double.compare(a.distSq, b.distSq));
        return out;
    }

    /**
     * Starts the move onto the best of {@code found}: an own etherwarp (Etherwarp Reposition on, AOTV in the hotbar, a
     * warp spot as good as the best), else a walk when auto-puzzle pathing is on. At most {@link #MAX_MOVES} per {@code key}.
     */
    private static void move(Minecraft client, LocalPlayer player, String key, List<Spot> found, String what,
                             int targets, int chestCount) {
        Spot spot = found.get(0);
        if (!key.equals(moveFor)) {
            moveFor = key;
            moves = 0;
        }
        if (Activities.isRunning("mapwarps")) {
            waitFor(what + " - the Interactive Map is still moving him");
            return;
        }
        if (moves >= MAX_MOVES) {
            waitFor(what + " - gave up after " + MAX_MOVES + " moves");
            if (moves++ == MAX_MOVES) { // told once
                AutoPuzzleActivity.gaveUp(AutoPuzzlesFeature.WEIRDOS_ROOM);
            }
            return;
        }
        if (!player.onGround()) {
            waitFor(what + " - not on the ground yet");
            return;
        }
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        boolean canWarp = cfg.isEtherwarpReposition() && hasAotv(player);
        if (canWarp) {
            // The best spot a warp can land on: as good as the best of all, else the best that can be warped onto.
            Spot target = null;
            Spot fallback = null;
            for (Spot s : found) {
                if (canWarpOnto(client, player, s.floor)) {
                    if (s.reached >= spot.reached && s.chests >= spot.chests) {
                        target = s;
                    } else if (fallback == null) {
                        fallback = s;
                    }
                    if (target != null) {
                        break;
                    }
                }
            }
            if (target == null) {
                target = fallback;
            }
            if (target != null && WARP.start(client, target.floor, false, false, false)) {
                moves++;
                loggedWait = null;
                LOGGER.info("[AutoPuzzles] Weirdos: {} - etherwarping onto {} (reaches {}, move {}/{})", what,
                        AutoPuzzleUtil.fmt(target.floor), reaches(target, targets, chestCount), moves, MAX_MOVES);
                return;
            }
            // No line onto any of them from here: a first warp onto a block from which one can be aimed at (AutoPuzzleUtil.hopToward).
            List<BlockPos> goals = new ArrayList<>();
            for (Spot s : found) {
                if (goals.size() >= 6) {
                    break;
                }
                goals.add(s.floor);
            }
            BlockPos hop = AutoPuzzleUtil.hopToward(client, player, goals);
            if (hop != null && !AutoPuzzleUtil.at(player, hop) && WARP.start(client, hop, false, false, false)) {
                moves++;
                loggedWait = null;
                LOGGER.info("[AutoPuzzles] Weirdos: {} - no warp line onto a spot in reach; etherwarping onto {} first "
                        + "(move {}/{})", what, AutoPuzzleUtil.fmt(hop), moves, MAX_MOVES);
                return;
            }
        }
        if (!cfg.isAutoPuzzlePathingEnabled()) {
            waitFor(what + " - no warp onto a spot in reach (Etherwarp Reposition " + (cfg.isEtherwarpReposition()
                    ? "on" : "off") + ", AOTV " + (hasAotv(player) ? "in the hotbar" : "not in the hotbar")
                    + ") and auto-puzzle pathing is off");
            AutoPuzzleActivity.waitsForHim(CAMERA);
            return;
        }
        // A walk: straight to the best spot on one level, else the nearest spot by walking (MazeWalk.planToSpot), else the Interactive Map.
        BlockPos planned = null;
        if (WALK.plan(client.level, player.position(), spot.floor.above())) {
            planned = spot.floor;
        } else {
            final Spot best = spot;
            final List<Spot> all = found;
            BlockPos around = spot.floor;
            BlockPos feet = MazeWalk.planToSpot(client.level, player.position(), around, 8, eye -> {
                for (Spot s : all) {
                    if (s.reached < best.reached) {
                        break;
                    }
                    if (s.eye.distanceToSqr(eye) < 0.36) {
                        return true;
                    }
                }
                return false;
            }, WALK);
            planned = feet == null ? null : feet.below();
        }
        if (planned == null) {
            if (AutoPuzzleUtil.pathIfMapOn(spot.floor, null, true)) {
                moves++;
                loggedWait = null;
                LOGGER.info("[AutoPuzzles] Weirdos: {} - no walk and no warp line; Interactive Map to {} (move {}/{})",
                        what, AutoPuzzleUtil.fmt(spot.floor), moves, MAX_MOVES);
                return;
            }
            waitFor(what + " - no warp line, no walkable way and no Interactive Map trip to " + AutoPuzzleUtil.fmt(spot.floor));
            return;
        }
        moves++;
        walking = true;
        walkStartTick = nowTick();
        walkStartMs = System.currentTimeMillis();
        walkTimeoutMs = 2000L + (long) (WALK.length(player.position()) / 3.5 * 1000.0);
        loggedWait = null;
        CAMERA.engage(player);
        LOGGER.info("[AutoPuzzles] Weirdos: {} - walking to {} ({} leg(s), {} blocks, move {}/{})", what,
                AutoPuzzleUtil.fmt(planned), WALK.legs(),
                String.format(java.util.Locale.ROOT, "%.1f", WALK.length(player.position())), moves, MAX_MOVES);
        tickWalk(client, player, what);
    }

    private static String reaches(Spot s, int targets, int chestCount) {
        return s.reached + " of " + targets + (chestCount == 0 ? "" : " and " + s.chests + " of " + chestCount
                + " chest(s)");
    }

    private static boolean canWarpOnto(Minecraft client, LocalPlayer player, BlockPos floor) {
        return !AutoPuzzleUtil.at(player, floor)
                && com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.isEtherwarpable(floor)
                && AutoPuzzleUtil.etherwarpAim(client.level, player, floor) != null;
    }

    private static boolean hasAotv(LocalPlayer player) {
        for (int i = 0; i < 9; i++) {
            if (AutoPuzzleUtil.isAotv(player.getInventory().getItem(i))) {
                return true;
            }
        }
        return false;
    }

    private static void tickWalk(Minecraft client, LocalPlayer player, String what) {
        if (System.currentTimeMillis() - walkStartMs > walkTimeoutMs) {
            stopWalking(client, "timed out after " + walkTimeoutMs + " ms");
            return;
        }
        AutoPuzzleActivity.note(TAG);
        letCrouchGo(client); // a crouched walk is slow
        if (AutoPuzzleUtil.userMoving(client)) { // puzzle-walks-takeover-1202: his own movement key ends the walk for good
            moves = MAX_MOVES;
            stopWalking(client, "he pressed a movement key");
            return;
        }
        if (!WALK.tick(client)) {
            stopWalking(client, "walk finished");
        }
    }

    private static void stopWalking(Minecraft client, String why) {
        if (!walking) {
            return;
        }
        walking = false;
        walkGoal = 0;
        client.options.keyUp.setDown(false);
        LOGGER.info("[AutoPuzzles] Weirdos: stopped walking - {} (at {}, elapsedTicks={})", why,
                client.player == null ? "null" : client.player.blockPosition().toShortString(),
                nowTick() - walkStartTick);
    }

    /** On a landing: the body onto the next weirdo in reach, or onto the chest once all three have spoken. */
    private static void readyBody(Minecraft client, LocalPlayer player, BlockPos chest) {
        Vec3 eye = AutoPuzzleUtil.settledEye(player);
        if (!allSpoken()) {
            List<Entity> left = untalkedStands(client, player);
            if (left.isEmpty()) {
                preAim(client, player);
            }
            left.removeIf(e -> BlockHits.boxDistanceSq(eye, e.getBoundingBox()) > NPC_REACH * NPC_REACH);
            if (!left.isEmpty()) {
                AutoPuzzleUtil.aimBodyAt(player, next(player, eye, left).getBoundingBox(), CAMERA);
            }
        } else if (chest != null && BlockHits.boxDistanceSq(eye, chest) <= AutoPuzzleUtil.BLOCK_REACH_SQ) {
            AutoPuzzleUtil.aimBodyAt(player, chest, CAMERA);
        }
    }

    private static void openChest(Minecraft client, LocalPlayer player, BlockPos chest, AutoPuzzlesConfig cfg) {
        long now = System.currentTimeMillis();
        if (!chest.equals(pendingPos)) {
            pendingPos = chest;
            pendingSinceMs = now;
            LOGGER.info("[AutoPuzzles] Weirdos: chose the solver's correct chest {} ({} wrong chest(s) known, {} of 3"
                    + " talked to)", AutoPuzzleUtil.fmt(chest), WeirdosSolverFeature.getWrongChestCount(), talked.size());
        }
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            stopWalking(client, "a screen opened");
            return;
        }
        BlockState state = client.level.getBlockState(chest);
        if (!(state.getBlock() instanceof ChestBlock)) {
            stopWalking(client, "no chest");
            waitFor("not opening " + AutoPuzzleUtil.fmt(chest) + " - block there is not a chest (" + state + ")");
            return;
        }
        // To the BOX - see the note in AutoWater.
        double distSq = BlockHits.boxDistanceSq(player.getEyePosition(), chest);
        if (walking) {
            if (distSq > AutoPuzzleUtil.BLOCK_REACH_SQ) {
                tickWalk(client, player, "the chest");
                return;
            }
            stopWalking(client, "the chest is in reach");
        }
        if (distSq > AutoPuzzleUtil.BLOCK_REACH_SQ) {
            String what = String.format(java.util.Locale.US, "the chest %s is out of reach (%.2f blocks)",
                    AutoPuzzleUtil.fmt(chest), Math.sqrt(distSq));
            List<Spot> found = spots(client, player, List.of(new AABB(chest)), List.of(), SPOT_CHEST_REACH);
            if (found.isEmpty()) {
                waitFor(what + " - and no standable spot in the room has it within " + SPOT_CHEST_REACH);
                return;
            }
            move(client, player, "chest:" + chest.asLong(), found, what, 1, 0);
            return;
        }
        if (AutoReposition.mustStandFor(player)) {
            letCrouchGo(client);
            AutoPuzzleUtil.aimBodyAt(player, chest, CAMERA); // heard with the sneak's release
            waitFor("not opening " + AutoPuzzleUtil.fmt(chest) + " - sneaking");
            return;
        }
        if (now - pendingSinceMs < cfg.getWeirdosDelayMs()) {
            waitFor("Chest Open Delay of " + cfg.getWeirdosDelayMs() + " ms before clicking " + AutoPuzzleUtil.fmt(chest));
            // His own Chest Open Delay. The body goes onto the chest meanwhile, so the click needs no turn tick after it.
            AutoPuzzleUtil.aimBodyAt(player, chest, CAMERA);
            return;
        }
        if (!AutoPuzzleUtil.gateWorldClick(client, chest, AutoPuzzleUtil.freshClick())) {
            return;
        }
        actedPos = chest;
        if (AutoPuzzleUtil.tripFollows()) {
            AutoPuzzleUtil.handForLastClick(client, player);
        }
        int windowsBefore = com.killer560.hub.util.ChestWindows.count();
        if (!AutoPuzzleUtil.interactBlock(client, chest)) {
            LOGGER.warn("[AutoPuzzles] Weirdos: no clickable shape at {} (state={}) - not opening this room", chest, state);
            CAMERA.release(player);
            AutoPuzzleActivity.gaveUp(AutoPuzzlesFeature.WEIRDOS_ROOM);
            return;
        }
        LOGGER.info("[AutoPuzzles] Weirdos: click sent - opened the correct chest {} (chosen by the solver; {} wrong"
                        + " known, heard {} of 3, talked {} of 3) boxDist={} waitedMs={} elapsedTicks={} tick={}",
                AutoPuzzleUtil.fmt(chest), WeirdosSolverFeature.getWrongChestCount(), WeirdosSolverFeature.getHeardCount(),
                talked.size(), String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(distSq)), now - pendingSinceMs,
                nowTick() - roomStartTick, nowTick());
        com.killer560.hub.util.ChestWindows.armAutomation(client, chest, windowsBefore); // closed while Auto Clear etc. runs
        CAMERA.release(player);
        AutoPuzzleActivity.ended(); // the right chest is the solve: nothing follows
    }

    /** One INFO line per change of what the auto waits for, never one a tick. */
    private static void waitFor(String why) {
        if (!why.equals(loggedWait)) {
            loggedWait = why;
            LOGGER.info("[AutoPuzzles] Weirdos: waiting - {}", why);
        }
    }

    private static void stopEverything(Minecraft client, String why) {
        LOGGER.info("[AutoPuzzles] Weirdos: stopped - {} (warpActive={} walking={} camera={} talked={}) elapsedTicks={}",
                why, WARP.isActive(), walking, CAMERA.isEngaged(), talked.size(), nowTick() - roomStartTick);
        stopWalking(client, why);
        WARP.cancel(client);
        crouchKept = false;
        AutoReposition.releaseSneak(client);
        CAMERA.release(client.player);
    }

    static void reset(Minecraft client) {
        if (client != null) {
            letCrouchGo(client);
            stopWalking(client, "reset");
            WARP.cancel(client);
        }
        actedPos = null;
        pendingPos = null;
        pendingSinceMs = 0L;
        predatesLogged = false;
        talked.clear();
        loggedWait = null;
        moveFor = null;
        moves = 0;
        lastRoom = null;
        solverHadAnswer = false;
        seenRefusals = 0;
        retries = 0;
        preAimTick = -1;
    }
}
