package com.killer560.hub.autopuzzles;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Opens a puzzle's reward chest once the auto has solved it (Auto Water Board, Ice Path, Ice Fill): Secret Aura skips
 * those rooms, so the auto clicks the nearest chest to {@code anchorRel} itself, from where he stands or after one
 * etherwarp. Nothing waits on a clock: the chest is looked for every tick, the body turns onto it the tick it is
 * clickable and the click goes the next. A click worked when the chest WINDOW arrives ({@link com.killer560.hub.util.ChestWindows}),
 * screen or not; one with no answer is retried once the answer is overdue (round trip, server stall, click ack).
 * With Auto Secret running the first click on each chest is not waited for ({@link #sent}).
 */
public final class RewardChest {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final double REACH = 4.4;
    /** Ticks to keep looking for a chest after the solve before saying there is none. */
    private static final int LOOK_TICKS = 200;
    /** Ticks past the measured round trip before a click with no window counts as unanswered: the tick the click
     *  goes out and the tick the answer is read. */
    private static final int ANSWER_SLACK_TICKS = 2;
    /** Round trips a click is given when the server never acks it (every vanilla server does). */
    private static final int NO_ACK_ROUND_TRIPS = 4;
    private static final int MAX_CLICKS = 3;

    private final String tag;
    private final FreeCam camera;
    private final AutoReposition warp;
    private final int[] anchorRel;
    private final int[] boxRel;
    private final int maxChests;

    private boolean active = false;
    private boolean finished = false;
    private int ticks = 0;
    private int sinceClick = 0;
    private int clicks = 0;
    private BlockPos target = null;
    private final Set<BlockPos> opened = new HashSet<>();
    private final Set<BlockPos> warpTried = new HashSet<>();
    private boolean clickedAwaitingScreen = false;
    /** The window of the chest this step opened is on screen: closed next tick, never waited on. */
    private int ownWindow = 0;
    /** Ticks a window that arrived but is not on screen yet is waited for (Auto Close Chest off: the screen follows the packet). */
    private static final int OWN_WINDOW_WAIT = 10;
    /** {@link com.killer560.hub.util.ChestWindows#count} as the last click went out. */
    private int windowMark = 0;
    /** The last click's prediction sequence, which the server acks once it has handled it. */
    private int clickSeq = -1;
    /** A chest was found this run - so "no chest" from now on means none left, not "not there yet". */
    private boolean everFound = false;
    private int hops = 0;
    private String lastNote = "";
    /** The last {@link #pick} could not see the whole chest box: part of it is not loaded on the client. */
    private boolean unloaded = false;
    /** Chests clicked without waiting for the answer, in click order. Kept when he leaves the room, for {@link #answered}. */
    private final List<BlockPos> owed = new ArrayList<>(2);
    /** Those of {@link #owed} whose lid was seen up. */
    private final Set<BlockPos> lids = new HashSet<>();
    /** {@link com.killer560.hub.util.ChestWindows#count} before the first click of {@link #owed}. */
    private int owedMark = 0;
    /** The end went with the last chest's click: he may be on his way, and only the answer is watched. */
    private boolean left = false;
    /** A click of {@link #owed} got no answer: every click is waited for now. */
    private boolean careful = false;
    /** Logging only: the tick claiming began. */
    private long startTick = 0L;
    /** Logging only: the click count whose "clicking again" line went out. */
    private int retryLoggedFor = -1;

    private long elapsed() {
        return com.killer560.hub.util.SessionRecorderSink.tick() - startTick;
    }

    /**
     * @param anchorRel room-relative {x, y, z} of where the reward chest is (the nearest chest to it is taken first)
     * @param boxRel    room-relative {minX, minY, minZ, maxX, maxY, maxZ} searched for chests
     * @param maxChests chests to open, nearest the anchor first
     */
    public RewardChest(String tag, int[] anchorRel, int[] boxRel, int maxChests) {
        this(tag, anchorRel, boxRel, maxChests, null);
    }

    /**
     * A chest the server keeps locked until its puzzle is done (Water Board): TRUE it can be opened, FALSE not yet, null when
     * nothing can say or it is never locked. While FALSE nothing is clicked but the body stays on the chest, so the click goes
     * the tick it reads TRUE; after that a click repeats only on "That chest is locked!" or an overdue window, at most
     * {@link #MAX_UNLOCKED_CLICKS}. While nothing can say, a probe every {@link #LOCKED_PROBE_EVERY} ticks.
     */
    private final java.util.function.Supplier<Boolean> unlocked;
    private static final int LOCKED_PROBE_EVERY = 20;
    private static final int MAX_UNLOCKED_CLICKS = 100;
    /** Ticks the step waits for a locked chest's unlock before letting Autopilot go on. */
    private static final int LOCKED_GIVE_UP_TICKS = 1200;
    private boolean unlockSeen = false;
    /** The tick his own right click was last due beside this chest's click. */
    private long hisUseTick = Long.MIN_VALUE / 4;
    private int unlockedClicks = 0;
    /** {@link com.killer560.hub.util.ChestWindows#lockedCount} as the last click went out. */
    private int lockedMark = 0;
    /** A chest given directly ({@link #startAt}): no room frame, no search for another. */
    private boolean fixedTarget = false;
    /** Walks a given chest gets, and ticks with nothing left to try before {@link #noWay}. */
    private static final int MAX_WALKS = 4;
    private static final int NO_WAY_TICKS = 40;
    private int walks = 0;
    private int stuck = 0;

    /** Out of reach with no warp or walk left that gets there. */
    public boolean noWay() {
        return stuck > NO_WAY_TICKS;
    }

    RewardChest(String tag, int[] anchorRel, int[] boxRel, int maxChests,
                java.util.function.Supplier<Boolean> unlocked) {
        this.unlocked = unlocked;
        this.tag = tag;
        this.camera = new FreeCam(tag + " chest");
        this.warp = new AutoReposition(tag + " chest", camera);
        this.anchorRel = anchorRel;
        this.boxRel = boxRel;
        this.maxChests = maxChests;
    }

    boolean isActive() {
        return active && !finished;
    }

    public boolean isFinished() {
        return finished;
    }

    /** The puzzle is solved: start claiming. Idempotent. */
    void start() {
        if (active || finished) {
            return;
        }
        active = true;
        ticks = 0;
        startTick = com.killer560.hub.util.SessionRecorderSink.tick();
        LOGGER.info("[AutoPuzzles] {}: solved - claiming the reward chest (max {} chest(s){}) tick={}", tag,
                maxChests, unlocked == null ? "" : ", clicked the tick it unlocks", startTick);
        if (!owed.isEmpty()) {
            again(); // back for a chest whose click got no answer
        }
    }

    /** {@link #start()} with the body on the chest already ({@link #aimAhead}): {@code held} goes on as this step's camera, so nothing turns back. */
    void start(FreeCam held, LocalPlayer player) {
        held.handTo(camera, player);
        start();
    }

    /** The body onto the place the chest will stand on, under the auto's own camera, so that its click goes the tick the chest is there. */
    void aimAhead(LocalPlayer player, FreeCam held) {
        aimAhead(player, held, player.position());
    }

    /** The same for where he is about to land: {@code feet}. A chest standing already is the one aimed at, not the anchor. */
    void aimAhead(LocalPlayer player, FreeCam held, Vec3 feet) {
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (cr != null) {
            BlockPos chest = pick(Minecraft.getInstance(), cr);
            aimAt(player, held, feet, chest != null ? chest : PuzzleCoords.real(anchorRel[0], anchorRel[1], anchorRel[2], cr));
        }
    }

    static void aimAt(LocalPlayer player, FreeCam held, Vec3 feet, BlockPos chest) {
        AutoPuzzleUtil.aimBodyAt(player, AutoBlaze.CHEST_BOX.move(chest), held, feet.add(0.0, player.getEyeHeight(), 0.0));
    }

    /** A chest was clicked on the way out and never answered: the room was gone back to for it. */
    boolean isOwed() {
        return !owed.isEmpty() && !answered();
    }

    /** A new world: nothing of the last one is owed. */
    void levelChanged() {
        owed.clear();
        lids.clear();
    }

    /**
     * The first click on a chest went out with a trip to follow: the next chest, or out of the room, without waiting for the lid. None
     * of his chests ever refused one, and two chests take clicks two ticks apart; {@link AutoPuzzleActivity#endedPending} brings him
     * back for one that does not answer.
     */
    private void sent(Minecraft client, LocalPlayer player, int mark) {
        LOGGER.info("[AutoPuzzles] {}: clicked the reward chest at {} seq={} - not waiting for its lid elapsedTicks={}", tag,
                AutoPuzzleUtil.fmt(target), clickSeq, elapsed());
        if (owed.isEmpty()) {
            owedMark = mark;
        }
        owed.add(target);
        opened.add(target);
        com.killer560.hub.util.ChestWindows.armAutomation(client, target, mark);
        target = null;
        if (opened.size() >= maxChests) {
            leave(player);
        }
    }

    /** Every chest is clicked: the end goes now, and is taken back if one of {@link #owed} does not answer. */
    private void leave(LocalPlayer player) {
        left = true;
        camera.release(player);
        AutoPuzzleActivity.endedPending(this::answered, AutoPuzzleUtil.answerWindow());
    }

    /** Every chest of {@link #owed} answered. */
    private boolean answered() {
        boolean all = true;
        for (int i = 0; i < owed.size(); i++) {
            all &= answered(i);
        }
        return all;
    }

    /** Its lid was seen up (Hypixel's whole answer), or the chest windows that came since the first click reach it in click order. */
    private boolean answered(int i) {
        Minecraft client = Minecraft.getInstance();
        BlockPos chest = owed.get(i);
        if (client.level != null && isOpen(client, chest)) {
            lids.add(chest);
        }
        return lids.contains(chest) || com.killer560.hub.util.ChestWindows.count() - owedMark > i;
    }

    /** Whether {@code chest} was taken or shows its lid up: Auto Blaze leaves its secret chest on the click too. */
    static boolean taken(Minecraft client, BlockPos chest) {
        return isOpen(client, chest);
    }

    /**
     * What did not answer is clicked again and waited for, as without a trip to follow. It stays owed until this step is over:
     * a warp already under way may take him out before the click goes again.
     */
    private void again() {
        List<BlockPos> silent = new ArrayList<>(2);
        for (int i = 0; i < owed.size(); i++) {
            BlockPos chest = owed.get(i);
            if (answered(i)) {
                opened.add(chest);
            } else {
                opened.remove(chest);
                silent.add(chest);
                LOGGER.info("[AutoPuzzles] {}: the reward chest at {} never answered its click - clicking it again", tag,
                        AutoPuzzleUtil.fmt(chest));
            }
        }
        levelChanged();
        owed.addAll(silent);
        owedMark = com.killer560.hub.util.ChestWindows.count();
        left = false;
        careful = true;
    }

    public void reset(Minecraft client) {
        if (warp.isActive()) {
            warp.cancel(client);
        }
        camera.release(client.player);
        active = false;
        finished = false;
        ticks = 0;
        sinceClick = 0;
        clicks = 0;
        target = null;
        opened.clear();
        warpTried.clear();
        clickedAwaitingScreen = false;
        ownWindow = 0;
        windowMark = 0;
        everFound = false;
        hops = 0;
        lastNote = "";
        unloaded = false;
        retryLoggedFor = -1;
        unlockSeen = false;
        unlockedClicks = 0;
        fixedTarget = false;
        walks = 0;
        stuck = 0;
        left = false;
        careful = false;
    }

    int clicks() {
        return clicks;
    }

    /** Claim the chest at {@code pos}, whatever room this is (see {@link #fixedTarget}). */
    public void startAt(BlockPos pos) {
        reset(Minecraft.getInstance());
        start();
        target = pos;
        fixedTarget = true;
        everFound = true;
        sinceClick = Integer.MAX_VALUE / 2;
    }

    private void note(String what) {
        if (!what.equals(lastNote)) {
            lastNote = what;
            LOGGER.info("[AutoPuzzles] {}: {}", tag, what);
        }
    }

    /** One tick; call every tick while {@link #isActive()}. */
    public void tick(Minecraft client) {
        if (!isActive()) {
            return;
        }
        LocalPlayer player = client.player;
        ticks++;
        sinceClick++;
        boolean answered = answered(); // asked every tick: a lid may drop again
        if (left) {
            if (answered) {
                finished = true;
                return;
            }
            if (AutoPuzzleActivity.endPending()) {
                return;
            }
            again();
        }
        AutoPuzzleActivity.note(tag);
        if (clickedAwaitingScreen && target != null && com.killer560.hub.util.ChestWindows.since(windowMark)) {
            done(target, com.killer560.hub.util.ModScreens.blocksAutomation(client) ? "its window opened" : "its window arrived (not shown)");
            if (finished || ownWindow > 0) {
                return;
            }
        }
        if (ownWindow > 0) {
            // The chest window this step opened itself is not a screen to wait on: close it as Escape does. Only a player's screen is respected below.
            boolean closed = com.killer560.hub.util.ChestWindows.closeOwn(client);
            if (closed) {
                LOGGER.info("[AutoPuzzles] {}: closed the chest window it opened", tag);
            }
            ownWindow = closed || com.killer560.hub.util.ModScreens.blocksAutomation(client) ? 0 : ownWindow - 1;
            if (ownWindow > 0) {
                return; // its window has not come up yet
            }
            if (opened.size() >= maxChests) {
                finish("done");
                return;
            }
            if (closed) {
                return;
            }
        }
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            // Any other screen (map, chat, a menu) is not the chest's window: only a window that arrived after the click or its lid says it opened.
            note("a screen is open - waiting");
            return;
        }
        if (target != null && isOpen(client, target)) {
            done(target, "its lid is open");
            if (finished) {
                return;
            }
        }
        camera.keep(player);
        boolean landed = false;
        if (warp.isActive()) {
            warp.tick(client);
            if (warp.isActive()) {
                return;
            }
            // Landed this tick: the camera stays held while the body turns onto the chest; the click goes next tick.
            landed = true;
        }
        int[] cr = fixedTarget ? null : DungeonModel.currentRoomClayAndRotation();
        if ((cr == null && !fixedTarget) || client.level == null) {
            note("the room's rotation is not known - waiting");
            return;
        }
        if (target == null) {
            if (fixedTarget) {
                finish("the chest given is dealt with");
                return;
            }
            target = pick(client, cr);
            if (target == null) {
                if (unloaded) {
                    // Unknown, not "none": a chunk the client does not have reads as air. Never give up on that.
                    note("part of the chest area is not loaded yet - waiting for it");
                } else if (!careful && !owed.isEmpty()) {
                    leave(player);
                } else if (everFound || !opened.isEmpty()) {
                    // A chest was there and is dealt with (opened, or given up on): nothing more will appear.
                    finish("no other reward chest");
                } else if (ticks > LOOK_TICKS) {
                    finish("no reward chest appeared in the room in " + LOOK_TICKS / 20 + " s");
                } else {
                    note("waiting for the reward chest to appear");
                }
                return;
            }
            everFound = true;
            retryLoggedFor = -1;
            clicks = 0;
            hops = 0;
            sinceClick = Integer.MAX_VALUE / 2;
            warpTried.clear();
            LOGGER.info("[AutoPuzzles] {}: reward chest at {} (relative {}) - the unopened chest nearest the anchor"
                            + " (relative {}); {} already dealt with; boxDist={} elapsedTicks={}", tag,
                    AutoPuzzleUtil.fmt(target), AutoPuzzleUtil.fmt(PuzzleCoords.relative(target, cr)),
                    anchorRel[0] + ", " + anchorRel[1] + ", " + anchorRel[2], opened.size(),
                    String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(com.killer560.hub.util.BlockHits
                            .boxDistanceSq(player.getEyePosition(), target))), elapsed());
        }
        double distSq = com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), target);
        if (distSq > AutoPuzzleUtil.BLOCK_REACH_SQ) {
            if (!AutoPuzzlesConfig.getInstance().isAutoPuzzlePathingEnabled()) {
                note("the reward chest is out of reach and auto-puzzle pathing is off");
                return;
            }
            for (BlockPos spot : AutoPuzzleUtil.reachSpots(client, List.of(target), REACH, false, player.position())) {
                if (warpTried.contains(spot) || AutoPuzzleUtil.etherwarpAim(client.level, player, spot) == null) {
                    continue;
                }
                warpTried.add(spot);
                if (warp.start(client, spot, false, false, false)) {
                    note("warping onto " + AutoPuzzleUtil.fmt(spot) + " for the reward chest");
                    return;
                }
            }
            if (hops < 2) {
                BlockPos hop = AutoPuzzleUtil.hopToward(client, player,
                        AutoPuzzleUtil.reachSpots(client, List.of(target), REACH, false, player.position()));
                if (hop != null && !AutoPuzzleUtil.at(player, hop) && warp.start(client, hop, false, false, false)) {
                    hops++;
                    note("no warp line onto a spot by the reward chest - warping to " + AutoPuzzleUtil.fmt(hop) + " first");
                    return;
                }
            }
            if (!Activities.isRunning("mapwarps")) {
                List<BlockPos> spots = AutoPuzzleUtil.reachSpots(client, List.of(target), REACH, false, player.position());
                // Each walk takes the next spot: the floor graph may only land near the one before.
                BlockPos walk = spots.stream().filter(sp -> !fixedTarget || (unlocked != null || walks < MAX_WALKS) && !warpTried.contains(sp))
                        .findFirst().orElse(null);
                if (walk != null && AutoPuzzleUtil.pathIfMapOn(walk, null, true)) {
                    warpTried.add(walk);
                    walks++;
                    note("walking to " + AutoPuzzleUtil.fmt(walk) + " (of " + spots.size() + " spots) for the reward chest");
                    return;
                }
            }
            if (!Activities.isRunning("mapwarps")) {
                stuck++;
            }
            note("the reward chest is out of reach and no spot in reach of it can be got to");
            return;
        }
        stuck = 0;
        if (unlocked != null) {
            // Aimed BEFORE the wait for the unlock, so the click goes in the very tick the chest unlocks.
            if (aim(client, player, landed) || !lockedMayClick()) {
                return;
            }
        } else {
            if (clicks > 0 && !unanswered()) {
                if (LOGGER.isDebugEnabled()) {
                    LOGGER.debug("[AutoPuzzles] {}: click {} answer not due yet ({} tick(s) since, due after {})", tag,
                            clicks, sinceClick, answerTicks());
                }
                return;
            }
            if (clicks > 0 && retryLoggedFor != clicks) {
                retryLoggedFor = clicks;
                LOGGER.info("[AutoPuzzles] {}: click {} on {} unanswered after {} tick(s) (answer due {}, acked={}) -"
                                + " clicking again", tag, clicks, AutoPuzzleUtil.fmt(target), sinceClick, answerTicks(),
                        com.killer560.hub.util.ChestWindows.acked(clickSeq));
            }
            if (aim(client, player, landed)) {
                return;
            }
            if (clicks >= MAX_CLICKS) {
                LOGGER.info("[AutoPuzzles] {}: the reward chest at {} did not open after {} click(s) - giving up on it"
                        + " elapsedTicks={}", tag, AutoPuzzleUtil.fmt(target), clicks, elapsed());
                opened.add(target); // not again
                target = null;
                return;
            }
        }
        // A second click goes unsneaked whatever the hand: the next trip's sneak went down with the first.
        if (AutoReposition.mustStandFor(player) || clicks > 0 && player.isShiftKeyDown()) {
            AutoReposition.releaseSneak(client);
            if (client.options.keyShift.isDown()) {
                note("sneaking - a sneak-click would use the held item, not open the chest");
            } else {
                note("sneak let go before the click (click next tick)");
            }
            return;
        }
        // Clicking every other tick he would take the body back between the turn and the click for good: his waits one tick.
        if (com.killer560.hub.util.ActionGate.hisUseGoesThisTick(client)) {
            long now = com.killer560.hub.util.ActionGate.currentTick();
            if (now - hisUseTick <= 2) {
                com.killer560.hub.util.ActionGate.holdHisCast(client);
            }
            hisUseTick = now;
        }
        if (!AutoPuzzleUtil.gateWorldClick(client, target)) {
            return;
        }
        // Marked BEFORE the click goes: the integrated server can answer on its own thread before the next line runs.
        int mark = com.killer560.hub.util.ChestWindows.count();
        int lockedNow = com.killer560.hub.util.ChestWindows.lockedCount();
        // A locked chest is waited for, but its last click still goes from the hand the trip's first warp waits least after.
        boolean hand = !careful && (unlocked == null || unlockSeen && opened.size() + 1 >= maxChests) && AutoPuzzleUtil.tripFollows()
                && AutoPuzzleUtil.handForLastClick(client, player);
        boolean quick = unlocked == null && hand;
        if (!AutoPuzzleUtil.interactBlock(client, target)) {
            LOGGER.info("[AutoPuzzles] {}: the reward chest at {} has no clickable shape - skipped elapsedTicks={}", tag,
                    AutoPuzzleUtil.fmt(target), elapsed());
            opened.add(target);
            target = null;
            return;
        }
        clicks++;
        sinceClick = 0;
        clickedAwaitingScreen = true;
        windowMark = mark;
        lockedMark = lockedNow;
        if (unlockSeen) {
            unlockedClicks++;
        }
        clickSeq = com.killer560.hub.util.RightClick.lastUseOnSequence();
        if (quick) {
            clickedAwaitingScreen = false;
            sent(client, player, mark);
            return;
        }
        LOGGER.info("[AutoPuzzles] {}: clicked the reward chest at {} ({} from his eye, click {}{}) seq={}"
                        + " elapsedTicks={}", tag, AutoPuzzleUtil.fmt(target),
                String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(distSq)), clicks,
                unlocked == null ? "" : unlockSeen ? ", unlocked - again only if it answers locked or not at all"
                        : ", probe - nothing says whether it is locked", clickSeq, elapsed());
        if (opened.size() + 1 >= maxChests && (unlocked == null || unlockSeen)) {
            // A second click is due answerTicks() + 1 ticks from now and must go unsneaked, so the sneak is up a tick before
            // it (Auto Secret reads the window before this tick count moves on).
            AutoPuzzleActivity.lastClickSent(answerTicks() - 2);
        }
    }

    /**
     * Turns the body onto the chest in the tick it becomes clickable (landing or first tick in reach) under this step's free
     * camera; the click goes the next tick. True when this tick was spent on it.
     */
    private boolean aim(Minecraft client, LocalPlayer player, boolean landed) {
        if (!landed && AutoPuzzleUtil.aimedAt(player, target)) {
            return false;
        }
        if (!AutoPuzzleUtil.aimBodyAt(player, target, camera) && !landed) {
            return false;
        }
        if (AutoReposition.mustStandFor(player)) {
            AutoReposition.releaseSneak(client);
        }
        return true;
    }

    /** A chest that is locked until its puzzle is done (see {@link #unlocked}): whether a click goes this tick. */
    private boolean lockedMayClick() {
        Boolean open = unlocked.get();
        if (!Boolean.TRUE.equals(open)) {
            if (ticks > LOCKED_GIVE_UP_TICKS) {
                finish("the chest never read unlocked in " + LOCKED_GIVE_UP_TICKS / 20 + " s (" + clicks + " probe(s))");
                return false;
            }
            if (open != null) {
                note("the reward chest is still locked - clicking the tick it unlocks");
                return false;
            }
            return clicks == 0 || sinceClick >= LOCKED_PROBE_EVERY;
        }
        if (!unlockSeen) {
            unlockSeen = true;
            LOGGER.info("[AutoPuzzles] {}: the chest reads unlocked - clicking now (after {} probe(s)) elapsedTicks={}",
                    tag, clicks, elapsed());
            return true;
        }
        if (unlockedClicks == 0) {
            return true;
        }
        boolean refused = com.killer560.hub.util.ChestWindows.lockedSince(lockedMark);
        if (!refused && !unanswered()) {
            return false;
        }
        AutoPuzzleActivity.lastClickSent(-1);
        if (unlockedClicks >= MAX_UNLOCKED_CLICKS) {
            LOGGER.info("[AutoPuzzles] {}: the reward chest at {} did not open after {} click(s) since it read unlocked -"
                    + " giving up on it elapsedTicks={}", tag, AutoPuzzleUtil.fmt(target), unlockedClicks, elapsed());
            opened.add(target);
            target = null;
            return false;
        }
        if (retryLoggedFor != clicks) {
            retryLoggedFor = clicks;
            LOGGER.info("[AutoPuzzles] {}: click {} on {} {} after {} tick(s) - clicking again", tag, clicks,
                    AutoPuzzleUtil.fmt(target), refused ? "answered locked" : "unanswered (answer due " + answerTicks()
                            + ")", sinceClick);
        }
        return true;
    }

    /**
     * The last click went unanswered: its round trip is over ({@link #answerTicks}) AND the server has acked it with no window
     * since. The ack keeps a busy server from being clicked twice; a server that sends none is given {@link #NO_ACK_ROUND_TRIPS}.
     */
    private boolean unanswered() {
        return unanswered(clickSeq, sinceClick);
    }

    /** {@link #unanswered()} for the chest click sent {@code since} ticks ago with prediction sequence {@code seq}. */
    static boolean unanswered(int seq, int since) {
        int due = answerTicks();
        return since > due && (com.killer560.hub.util.ChestWindows.acked(seq) || since > due * NO_ACK_ROUND_TRIPS);
    }

    /** Ticks a click's window takes to come back: his measured round trip, any server stall in progress, and the slack. */
    private static int answerTicks() {
        int ping = Math.max(0, com.killer560.hub.util.PingTracker.automationMs());
        return (ping + 49) / 50 + com.killer560.hub.util.ServerLag.expectedDelayTicks() + ANSWER_SLACK_TICKS;
    }

    private void done(BlockPos chest, String why) {
        camera.release(Minecraft.getInstance().player);
        opened.add(chest);
        clickedAwaitingScreen = false;
        LOGGER.info("[AutoPuzzles] {}: reward chest at {} opened ({}) after {} click(s){};"
                        + " {} of {} done elapsedTicks={}", tag, AutoPuzzleUtil.fmt(chest), why, clicks,
                clicks == 0 ? "" : ", " + sinceClick + " tick(s) since the last",
                opened.size(), maxChests, elapsed());
        target = null;
        // Only Auto Close Chest's cheat Auto mode refuses the window; its plain mode waits for a key, so the window stays open.
        ownWindow = why.startsWith("its window") && !autoCloses() ? OWN_WINDOW_WAIT : 0;
        if (opened.size() >= maxChests && ownWindow == 0) {
            finish("done");
        }
    }

    private static boolean autoCloses() {
        if (!com.killer560.hub.modules.Modules.installed("autoclosechest")) {
            return false;
        }
        var acc = com.killer560.hub.autoclosechest.AutoCloseChestConfig.getInstance();
        return acc.isEnabled() && acc.isAuto();
    }

    private void finish(String why) {
        finished = true;
        if (careful) {
            levelChanged();
        }
        Minecraft client = Minecraft.getInstance();
        camera.release(client.player);
        AutoPuzzleActivity.ended();
        LOGGER.info("[AutoPuzzles] {}: reward chest step over - {} ({} opened) elapsedTicks={}", tag, why,
                opened.size(), elapsed());
    }

    private static boolean isOpen(Minecraft client, BlockPos pos) {
        return com.killer560.hub.cheatutils.SecretAuraFeature.isDone(pos)
                || com.killer560.hub.util.ChestWindows.lidOpen(client.level, pos);
    }

    /** The unopened chest nearest the anchor, or null. */
    private BlockPos pick(Minecraft client, int[] cr) {
        List<BlockPos> found = AutoPuzzleUtil.chestsInRoom(client.level, cr, boxRel[0], boxRel[1],
                boxRel[2], boxRel[3], boxRel[4], boxRel[5]);
        if (found == null) {
            unloaded = true;
            return null;
        }
        unloaded = false;
        List<BlockPos> chests = new ArrayList<>(found);
        Vec3 anchor = Vec3.atCenterOf(PuzzleCoords.real(anchorRel[0], anchorRel[1], anchorRel[2], cr));
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (BlockPos c : chests) {
            if (opened.contains(c) || isOpen(client, c)) {
                continue;
            }
            double d = Vec3.atCenterOf(c).distanceToSqr(anchor);
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        return best;
    }
}
