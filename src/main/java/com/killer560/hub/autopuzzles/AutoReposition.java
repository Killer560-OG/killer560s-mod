package com.killer560.hub.autopuzzles;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

/**
 * Etherwarp onto a standing spot: swap to Aspect of the Void/End, sneak, use the item aimed at the spot's visible face
 * ({@link AutoPuzzleUtil#etherwarpDirection}), wait for arrival, then swap to the shortbow (bow puzzles) or release
 * sneak. Callers gate it on "Etherwarp Reposition"; a 40-tick arrival timeout and a held-item recheck are added.
 * Every auto runs it with no fixed waits ({@link #nextTick}): only what a server must hear first is waited for.
 */
final class AutoReposition {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final int ARRIVE_TIMEOUT_TICKS = 40;

    /** True while sneak is being held down by an auto (released by {@link #releaseSneak}). */
    private static boolean sneakHeldByUs = false;

    private enum Stage { IDLE, SNEAK_DELAY, AWAIT_STAND, USE, AWAIT_ARRIVE, AFTER_BOW, RELEASE_DELAY }

    private final String tag;
    /** The owning auto's free camera, taken before the warp's aim turns him (see {@link FreeCam}). */
    private final FreeCam camera;
    private Stage stage = Stage.IDLE;
    /** What follows the landing is done sneaking (another warp, a shot): the sneak stays down through it. */
    boolean keepSneak;
    /** The caller's next warp may go in the landing tick itself, as Auto Clear's hops do (Beams' melee). */
    boolean chain;
    /** The next use follows the landing of the trip that brought him, as one more hop: no teleport settle for it. */
    boolean followsTrip;
    private BlockPos spot;
    private boolean bow;
    private boolean awaitStand;
    private int wait;
    /** util/ServerLag when the warp went out: a server stall since then extends the arrival timeout by its length. */
    private long warpLag;
    private boolean swapOk;
    /** The last "not started" reason logged, so a per-tick refusal is one line, not twenty a second. */
    private String lastRefusal;

    /**
     * No fixed waits: the tick a warp starts, the sneak goes down and the body turns to the warp's look, so both reach the
     * server with that tick's packets and the use goes the next tick. Arrival lets go of sneak and ends the warp in the same
     * tick. The default sequence is +2 ticks after the sneak, a turn-first tick, and 2 ticks after the landing.
     */
    private final boolean nextTick;
    /** Aim taken at {@link #start} in {@link #nextTick} mode, from {@link #aimFrom}: used for the use if he has not moved. */
    private float[] startAim;
    private net.minecraft.world.phys.Vec3 aimFrom;
    /** A look the caller chose ({@link #start(Minecraft, BlockPos, boolean, boolean, boolean, float[])}), good from {@link #fixedFrom}. */
    private float[] fixedAim;
    private net.minecraft.world.phys.Vec3 fixedFrom;
    /** Client tick the use went out, and how many ticks the last warp took from the use to the client seeing him land. */
    private long useTick = -1;
    private int lastTravelTicks = -1;
    /** Where he stood when the use went out, and whether this warp's use has been sent a second time. */
    private net.minecraft.world.phys.Vec3 usePos;
    private boolean resent;
    private static int resends;
    /** {@link AutoPuzzleUtil#serverPositions()} when the use went out. */
    private long usePositions;

    /**
     * No landing has come: he is where he used it or straight below it (falling), whatever position the server sent meanwhile (a
     * refusal puts him back there). A "has not moved at all" rule never resent a warp used in the air while he fell.
     */
    private boolean onlyFell(LocalPlayer player) {
        net.minecraft.world.phys.Vec3 p = player.position();
        return Math.abs(p.x - usePos.x) < 1.0e-6 && Math.abs(p.z - usePos.z) < 1.0e-6 && p.y <= usePos.y + 1.0e-6;
    }

    /** The server has moved him since the use, and not onto the spot (asked for first): the warp was cast from the eye he
     *  stands with and flew over the block's edge, so no other landing comes. */
    private boolean landedElsewhere(LocalPlayer player) {
        return usePos != null && AutoPuzzleUtil.serverPositions() != usePositions
                && Math.hypot(player.getX() - usePos.x, player.getZ() - usePos.z) > 0.5;
    }

    /** Ticks after a use with no landing before it is sent again: the last measured landing time and three, or
     *  {@code RightClick.eatenRetryTicks} (the round trip and half again, plus 2) when that is longer. */
    private int resendTicks() {
        int travel = lastTravelTicks >= 0 ? lastTravelTicks : 7;
        return Math.max(com.killer560.hub.util.RightClick.eatenRetryTicks(), travel + 3);
    }

    /** Uses any reposition sent a second time for want of a landing - read by the testkit. */
    static int resends() {
        return resends;
    }

    AutoReposition(String tag, FreeCam camera) {
        this(tag, camera, true);
    }

    AutoReposition(String tag, FreeCam camera, boolean nextTick) {
        this.tag = tag;
        this.camera = camera;
        this.nextTick = nextTick;
    }

    /** Ticks the last warp took from its use packet to the client seeing the landing (-1 before the first): the server
     *  round trip plus its tick, measured, for a caller that must plan a warp ahead of a deadline. */
    int lastTravelTicks() {
        return lastTravelTicks;
    }

    /**
     * True in the tick a reposition saw its landing. That tick only gets ready for what comes next (the body turned, sneak
     * let go or kept); what comes next goes the tick after, as a player who lands and then acts: a shot, a click or a warp
     * in the landing tick itself would be 0 ticks after it.
     */
    static boolean landedThisTick() {
        return AutoPuzzleUtil.landingTick == com.killer560.hub.util.ActionGate.currentTick();
    }

    /** True from the tick a use went out until the landing (or the warp's end). */
    boolean inFlight() {
        return stage == Stage.AWAIT_ARRIVE;
    }

    /** The use of the warp in flight went out before {@code now}: from then on the body may turn to what the landing needs
     *  (in the use's own tick the movement packet must still report the use's look). -1: nothing in flight, or only just. */
    long flownSince(long now) {
        return stage == Stage.AWAIT_ARRIVE && useTick < now ? useTick : -1L;
    }

    BlockPos spot() {
        return spot;
    }

    boolean isActive() {
        return stage != Stage.IDLE;
    }

    /** Where he stood when the use went out (null before it): a landing anywhere else moves him away from it. */
    net.minecraft.world.phys.Vec3 usePos() {
        return usePos;
    }

    /** The reference {@code reposition(spot, bow, stand, awaitStand)}. No-op if already running / no direction.
     *  @return true if a reposition is now running (started now or already was) */
    boolean start(Minecraft client, BlockPos target, boolean bowAfter, boolean stand, boolean awaitStandStill) {
        return start(client, target, bowAfter, stand, awaitStandStill, null);
    }

    /**
     * The same with the look given by the caller ({@code aim} = {yaw, pitch}), used as long as he has not moved since this
     * call; null computes it as above. Auto Ice Fill passes a look that lands on its tile from every eye height.
     */
    boolean start(Minecraft client, BlockPos target, boolean bowAfter, boolean stand, boolean awaitStandStill, float[] aim) {
        LocalPlayer player = client.player;
        if (isActive()) {
            return true;
        }
        fixedAim = aim;
        fixedFrom = aim == null || player == null ? null : player.position();
        if (player == null || client.level == null) {
            LOGGER.debug("[AutoPuzzles] {}: reposition not started - no player or world", tag);
            return false;
        }
        if (stand && AutoPuzzleUtil.isMoving(player)) {
            String why = "waiting to stand still before warping onto " + AutoPuzzleUtil.fmt(target);
            if (!why.equals(lastRefusal)) {
                lastRefusal = why;
                LOGGER.info("[AutoPuzzles] {}: reposition not started - {}", tag, why);
            }
            return false;
        }
        if (AutoPuzzleUtil.etherwarpAim(client.level, player, target) == null) {
            // Was silent: an auto whose reposition target cannot be seen just sat there with nothing in the log.
            String why = "no etherwarp aim onto " + AutoPuzzleUtil.fmt(target) + " from where you stand";
            if (!why.equals(lastRefusal)) {
                lastRefusal = why;
                LOGGER.info("[AutoPuzzles] {}: reposition not started - {}", tag, why);
            }
            return false;
        }
        lastRefusal = null;
        resent = false;
        usePos = null;
        spot = target;
        bow = bowAfter;
        awaitStand = awaitStandStill;
        swapOk = AutoPuzzleUtil.swapTo(client, player, AutoPuzzleUtil::isAotv);
        startAim = null;
        if (nextTick) {
            boolean sneaking = client.options.keyShift.isDown() && player.isShiftKeyDown();
            if (sneaking && (chain || !landedThisTick()) && !(awaitStand && AutoPuzzleUtil.isMoving(player))) {
                // The sneak is down and the server has heard it (a bow puzzle keeps it held from warp to warp): nothing
                // to wait for, so the use goes now, its look in the use packet as every puzzle shot's is
                // (AutoPuzzleUtil.useItemRotated, which also turns first on its own when a block click is unpaired).
                stage = Stage.USE;
                LOGGER.info("[AutoPuzzles] {}: repositioning onto {} (swap to AOTV {}; already sneaking, the use now)",
                        tag, AutoPuzzleUtil.fmt(target), swapOk ? "ok" : "pending");
                tick(client);
                return true;
            }
            float[] dir = awaitStand ? null : AutoPuzzleUtil.etherwarpAim(client.level, player, target);
            if (dir != null) {
                // The turn goes now, with the sneak: this tick's movement packet carries the warp's look, so the use next
                // tick is not taken as the tail of a block click just made (util/RightClick) and needs no turn tick.
                camera.engage(player);
                AutoPuzzleUtil.rotateCamera(player, dir[0], dir[1]);
                startAim = dir;
                aimFrom = player.position();
            }
            holdSneak(client);
            // Already sneaking as far as the server knows (his key, or ours let go of in this very landing tick and taken
            // straight back, so this tick's input packet still says sneaking): the use goes next tick. Otherwise the
            // sneak is heard in this tick's input packet and the use goes next tick all the same.
            stage = player.isShiftKeyDown() ? (awaitStand ? Stage.AWAIT_STAND : Stage.USE) : Stage.SNEAK_DELAY;
            wait = 1;
            LOGGER.info("[AutoPuzzles] {}: repositioning onto {} (swap to AOTV {}; sneak{} now, the use next tick)",
                    tag, AutoPuzzleUtil.fmt(target), swapOk ? "ok" : "pending", dir != null ? " and look" : "");
            return true; // nothing more this tick: the use goes once both are heard
        }
        if (!client.options.keyShift.isDown()) {
            holdSneak(client);
            wait = 2;
            stage = Stage.SNEAK_DELAY;
        } else {
            stage = awaitStand ? Stage.AWAIT_STAND : Stage.USE;
        }
        LOGGER.info("[AutoPuzzles] {}: repositioning onto {} (swap to AOTV {})", tag, AutoPuzzleUtil.fmt(target),
                swapOk ? "ok" : "pending");
        tick(client);
        return true;
    }

    /** Runs the sequence; call every tick while {@link #isActive()}. */
    void tick(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null || client.gameMode == null) {
            LOGGER.info("[AutoPuzzles] {}: reposition canceled - no player, world or game mode (stage {})", tag, stage);
            cancel(client);
            return;
        }
        switch (stage) {
            case SNEAK_DELAY -> {
                holdSneak(client);
                if (--wait <= 0) {
                    stage = awaitStand ? Stage.AWAIT_STAND : Stage.USE;
                    if (nextTick) {
                        tick(client); // the sneak was heard last tick: the use goes now, not a tick later
                    }
                }
            }
            case AWAIT_STAND -> {
                if (!AutoPuzzleUtil.isMoving(player)) {
                    stage = Stage.USE;
                    tick(client);
                }
            }
            case USE -> {
                if (nextTick && !player.isShiftKeyDown()) {
                    holdSneak(client); // let go of meanwhile (a menu he opened, his own key): down again, and the use goes next tick
                    return;
                }
                if (!swapOk) {
                    swapOk = AutoPuzzleUtil.swapTo(client, player, AutoPuzzleUtil::isAotv);
                }
                float[] dir = fixedAim != null && player.position().distanceToSqr(fixedFrom) < 1.0e-6 ? fixedAim
                        : startAim != null && aimFrom != null && player.position().distanceToSqr(aimFrom) < 1.0e-6
                        ? startAim : AutoPuzzleUtil.etherwarpAim(client.level, player, spot);
                if (!swapOk && com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
                    return; // the swap is held for this tick only (see AutoPuzzleUtil.swapTo): stay in USE
                }
                if (!swapOk || dir == null || !AutoPuzzleUtil.isAotv(player.getMainHandItem())) {
                    LOGGER.info("[AutoPuzzles] {}: reposition canceled (swapOk={} dir={} held={})", tag, swapOk,
                            dir != null, AutoPuzzleUtil.skyblockId(player.getMainHandItem()));
                    cancel(client);
                    return;
                }
                if (com.killer560.hub.util.ClickGap.pending(player)) {
                    // A lever or button was just clicked with this same item: Hypixel drops many uses sent sooner. The turn goes
                    // meanwhile, so the use needs no tick for it - not in the click's own tick, which still reports the click's look.
                    startAim = dir;
                    aimFrom = player.position();
                    if (com.killer560.hub.util.ClickGap.sinceClick() > 0) {
                        camera.engage(player);
                        AutoPuzzleUtil.rotateCamera(player, dir[0], dir[1]);
                    }
                    return; // stay in USE
                }
                // A warp sent while the sneak is fresh is cast from his standing eye (1.62): aim where both eyes land on the
                // spot, or wait one tick for the sneak to age (playtest-1127am: Creeper Beams' misses, each resent 6-11
                // ticks later, all went the tick after the sneak; zpew-standeye-senders' rule, as in ClearExecutor).
                if (com.killer560.hub.zpew.ZeroPingEtherwarp.sneakUnheard()) {
                    float[] both = com.killer560.hub.util.RightClick.aimForBothEyes(client, player, null, player.position(),
                            spot, 57.0, dir[0], dir[1]);
                    if (both == null && com.killer560.hub.zpew.ZeroPingEtherwarp.sneakFresh()) {
                        return; // stay in USE: the sneak reaches the server this tick
                    }
                    if (both != null) {
                        dir = both;
                    }
                }
                camera.engage(player); // before the aim turns him, so the held view is where he was looking
                if (followsTrip) {
                    com.killer560.hub.util.ActionGate.expectSelfTeleport(com.killer560.hub.util.ActionGate.Actor.PUZZLE_WORLD, 0);
                }
                if (!AutoPuzzleUtil.useItemRotated(client, player, dir[0], dir[1])) {
                    return; // gate held this tick back - stay in USE and warp on a later tick
                }
                LOGGER.info("[AutoPuzzles] {}: warp sent onto {} (yaw {} pitch {}, holding {}, sneaking {})", tag,
                        AutoPuzzleUtil.fmt(spot), String.format(java.util.Locale.ROOT, "%.1f", dir[0]),
                        String.format(java.util.Locale.ROOT, "%.1f", dir[1]),
                        AutoPuzzleUtil.skyblockId(player.getMainHandItem()), player.isShiftKeyDown());
                // Our own warp - waive the gate's teleport stand-down so the arrival step isn't held off too.
                com.killer560.hub.util.ActionGate.expectSelfTeleport(com.killer560.hub.util.ActionGate.Actor.PUZZLE_WORLD);
                if (!resent) {
                    wait = ARRIVE_TIMEOUT_TICKS; // a resend keeps the first use's timeout running
                }
                useTick = com.killer560.hub.util.ActionGate.currentTick();
                usePos = player.position();
                usePositions = AutoPuzzleUtil.serverPositions();
                warpLag = com.killer560.hub.util.ServerLag.mark();
                stage = Stage.AWAIT_ARRIVE;
            }
            case AWAIT_ARRIVE -> {
                if (AutoPuzzleUtil.at(player, spot)) {
                    lastTravelTicks = (int) Math.max(0, com.killer560.hub.util.ActionGate.currentTick() - useTick);
                    LOGGER.info("[AutoPuzzles] {}: arrived on {} ({} tick(s) after the use, resent={}) at {} tick={}", tag,
                            AutoPuzzleUtil.fmt(spot), lastTravelTicks, resent,
                            String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", player.getX(), player.getY(),
                                    player.getZ()), com.killer560.hub.util.ActionGate.currentTick());
                    AutoPuzzleUtil.landingTick = com.killer560.hub.util.ActionGate.currentTick();
                    if (nextTick) {
                        // The landing is our own: the gate's teleport settle must not hold the next action for 6 ticks
                        // (a Hypixel landing comes a round trip after the use, past the 3-tick waiver taken then).
                        com.killer560.hub.util.ActionGate.expectSelfTeleport(com.killer560.hub.util.ActionGate.Actor.PUZZLE_WORLD,
                                com.killer560.hub.util.ActionGate.TELEPORT_SETTLE_TICKS);
                        if (bow) {
                            // Sneak stays held; the bow goes back in hand now, so the shot can go next tick.
                            AutoPuzzleUtil.swapTo(client, player, AutoPuzzleUtil::isShortbow);
                        } else {
                            if (!keepSneak) {
                                releaseSneak(client); // heard in this tick's input packet; the caller waits out isShiftKeyDown
                            }
                        }
                        stage = Stage.IDLE;
                        return;
                    }
                    stage = bow ? Stage.AFTER_BOW : Stage.RELEASE_DELAY;
                    wait = 2;
                    if (!bow) {
                        releaseSneak(client);
                    }
                    tick(client);
                } else if (landedElsewhere(player)) {
                    LOGGER.info("[AutoPuzzles] {}: the warp onto {} landed at {} instead, {} tick(s) after the use - going on from there", tag,
                            AutoPuzzleUtil.fmt(spot), String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", player.getX(), player.getY(),
                                    player.getZ()), com.killer560.hub.util.ActionGate.currentTick() - useTick);
                    AutoPuzzleUtil.landingTick = com.killer560.hub.util.ActionGate.currentTick();
                    com.killer560.hub.util.ActionGate.expectSelfTeleport(com.killer560.hub.util.ActionGate.Actor.PUZZLE_WORLD,
                            com.killer560.hub.util.ActionGate.TELEPORT_SETTLE_TICKS);
                    cancel(client);
                } else if (nextTick && !resent && usePos != null && onlyFell(player)
                        && com.killer560.hub.util.ActionGate.currentTick() - useTick
                        >= resendTicks() + com.killer560.hub.util.ServerLag.ticksSince(warpLag)) {
                    // No landing by the time one is due (the measured landing time and a little, plus any server stall): the use was dropped, so
                    // it goes again now, once per warp, aimed from where he is now. After that the full timeout applies.
                    resent = true;
                    resends++;
                    LOGGER.info("[AutoPuzzles] {}: no landing on {} {} tick(s) after the use (landings take {}) - sending "
                                    + "the use again", tag, AutoPuzzleUtil.fmt(spot),
                            com.killer560.hub.util.ActionGate.currentTick() - useTick,
                            lastTravelTicks < 0 ? "unmeasured" : lastTravelTicks + " tick(s)");
                    stage = Stage.USE;
                    tick(client);
                } else if (--wait + com.killer560.hub.util.ServerLag.ticksSince(warpLag) <= 0) {
                    LOGGER.info("[AutoPuzzles] {}: reposition to {} timed out - {} tick(s) after the use (resent={}),"
                                    + " still at {}", tag, spot, com.killer560.hub.util.ActionGate.currentTick() - useTick,
                            resent, String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", player.getX(), player.getY(),
                                    player.getZ()));
                    cancel(client);
                }
            }
            case AFTER_BOW -> {
                if (AutoPuzzleUtil.swapTo(client, player, AutoPuzzleUtil::isShortbow) || --wait <= 0) {
                    stage = Stage.IDLE;
                }
            }
            case RELEASE_DELAY -> {
                if (--wait <= 0) {
                    stage = Stage.IDLE;
                }
            }
            default -> {
            }
        }
    }

    void cancel(Minecraft client) {
        if (stage != Stage.IDLE) {
            LOGGER.info("[AutoPuzzles] {}: reposition onto {} ended at stage {} (canceled)", tag, AutoPuzzleUtil.fmt(spot),
                    stage);
        }
        if (stage != Stage.IDLE && sneakHeldByUs) {
            releaseSneak(client);
        }
        stage = Stage.IDLE;
    }

    /** Whether a chest or lever click has to wait for him to stand: crouched, the hand would take it from the block. */
    static boolean mustStandFor(LocalPlayer player) {
        return player.isShiftKeyDown() && !com.killer560.hub.util.ItemNbt.takesCrouchedClick(player.getMainHandItem());
    }

    /** The sneak down, ours to let go of ({@link #releaseSneak}); a key he holds himself is never touched. */
    static void holdSneak(Minecraft client) {
        if (!client.options.keyShift.isDown()) {
            sneakHeldByUs = true;
            client.options.keyShift.setDown(true);
        }
    }

    /** Releases sneak only if an auto pressed it (the reference {@code mc.options.keyShift.isDown = false} on finish). */
    static void releaseSneak(Minecraft client) {
        if (sneakHeldByUs) {
            LOGGER.debug("[AutoPuzzles] Reposition: sneak key let go (it was held by an auto)");
            sneakUp(client);
        }
    }

    /** The sneak key up, whoever pressed it. With Toggle Sneak on, {@code setDown(false)} does nothing and another press lets go. */
    static void sneakUp(Minecraft client) {
        sneakHeldByUs = false;
        client.options.keyShift.setDown(false);
        if (client.options.keyShift.isDown()) {
            client.options.keyShift.setDown(true);
        }
    }
}
