package com.killer560.hub.autopuzzles;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

/**
 * Java port of: etherwarp onto a standing spot. Sequence:
 * swap to Aspect of the Void/End, hold sneak (+2 tick delay if it wasn't held), optionally wait until standing still,
 * use the item aimed at the spot's visible face ({@link AutoPuzzleUtil#etherwarpDirection}), wait until
 * {@code player.at(spot)}, then either swap to the shortbow (bow puzzles - sneak stays held) or release
 * sneak and wait 2 ticks. Additions for safety: gated on the "Etherwarp Reposition" toggle by callers, a 40-tick
 * arrival timeout, and the held item is re-checked to be the AOTV right before use.
 * <p>
 * Since 2026-10-15 every auto runs it with no fixed waits ({@link #nextTick}, killer560: automation acts the very next
 * tick and matches a human's packets): the 2-tick sneak wait, the 2 ticks after a landing and the gate's 6-tick
 * teleport settle are gone, and only what a server must have heard first is waited for - one tick.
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
    /** Water's lever warps keep the sneak down through the landing: the lever click that follows goes between an unshift
     *  and a reshift packet, so the server's eye never stands up and the next warp needs no sneak-age wait. */
    boolean keepSneak;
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
     * No fixed waits (Auto Water, killer560 2026-10-15: "it flicks the levers very late"): the tick a warp is started the
     * sneak goes down AND the body turns to the warp's look, so that tick's own input and movement packets tell the server
     * both, and the use goes the very next tick - the least a server needs to hear a sneak before a use, and the look
     * before a use that follows a block click ({@code util/RightClick}). Arrival lets go of sneak and ends the warp in the
     * same tick; the caller's own "not while sneaking" check covers the one tick the release takes to be heard.
     * The default (the sequence) is +2 ticks after the sneak, a turn-first tick, and 2 ticks after the landing.
     */
    private final boolean nextTick;
    /** Aim taken at {@link #start} in {@link #nextTick} mode, from {@link #aimFrom}: used for the use if he has not moved. */
    private float[] startAim;
    private net.minecraft.world.phys.Vec3 aimFrom;
    /** A look the caller chose ({@link #start(Minecraft, BlockPos, boolean, boolean, boolean, float[])}), good from {@link #fixedFrom}. */
    private float[] fixedAim;
    private net.minecraft.world.phys.Vec3 fixedFrom;
    /** Client tick of the last landing any reposition saw (see {@link #landedThisTick}). */
    private static long landingTick = Long.MIN_VALUE;
    /** Client tick the use went out, and how many ticks the last warp took from the use to the client seeing him land. */
    private long useTick = -1;
    private int lastTravelTicks = -1;
    /** Where he stood when the use went out, and whether this warp's use has been sent a second time. */
    private net.minecraft.world.phys.Vec3 usePos;
    private boolean resent;
    private static int resends;
    /** {@link AutoPuzzleUtil#serverPositions()} when the use went out. */
    private long usePositions;
    /** No use before this client tick ({@link #useNotBefore}). */
    private long useNotBefore = Long.MIN_VALUE;

    /**
     * Holds the next use until this ActionGate tick. Auto Water's lever click goes between an unshift and a reshift, and
     * a warp used the very next tick was dropped by Hypixel 83-87% of the time on killer560's 2026-11-30 runs (each one
     * resent 6-10 ticks later); two ticks after the click every one landed (puzzle-audit-1130).
     */
    void useNotBefore(long tick) {
        useNotBefore = tick;
    }

    /**
     * No landing can have come yet: the server has sent no position since the use, and he is where he used it or straight
     * below it (falling). His Hypixel run 2026-11-18 17:25:05 (Creeper Beams melee): a warp used in the air after a hit got
     * no landing, and the old "has not moved at all" rule never resent it while he fell, so it waited the 40-tick timeout.
     */
    private boolean onlyFell(LocalPlayer player) {
        net.minecraft.world.phys.Vec3 p = player.position();
        return AutoPuzzleUtil.serverPositions() == usePositions && Math.abs(p.x - usePos.x) < 1.0e-6
                && Math.abs(p.z - usePos.z) < 1.0e-6 && p.y <= usePos.y + 1.0e-6;
    }

    /** Ticks after a use with no landing before it is sent again: twice the last measured landing time and two, or
     *  {@code RightClick.eatenRetryTicks} (the round trip and half again, plus 2) when that is longer. */
    private int resendTicks() {
        int travel = lastTravelTicks >= 0 ? lastTravelTicks : 4;
        return Math.max(com.killer560.hub.util.RightClick.eatenRetryTicks(), 2 * travel + 2);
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
        return landingTick == com.killer560.hub.util.ActionGate.currentTick();
    }

    /** True from the tick a use went out until the landing (or the warp's end). */
    boolean inFlight() {
        return stage == Stage.AWAIT_ARRIVE;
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
     * The same with the look given by the caller ({@code aim} = {yaw, pitch}), used for the use as long as he has not
     * moved since this call; null computes it as above. Auto Ice Fill passes a look that lands on its tile from every eye
     * height Hypixel's etherwarp was seen casting from (icefillbugs-1118).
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
            if (sneaking && !landedThisTick() && !(awaitStand && AutoPuzzleUtil.isMoving(player))) {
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
            if (!client.options.keyShift.isDown()) {
                sneakHeldByUs = true; // ours to let go of on the landing (a key he holds himself is never touched)
            }
            client.options.keyShift.setDown(true);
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
            client.options.keyShift.setDown(true);
            sneakHeldByUs = true;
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
                client.options.keyShift.setDown(true);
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
                if (com.killer560.hub.util.ActionGate.currentTick() < useNotBefore) {
                    return; // stay in USE: the use goes on the tick it is allowed
                }
                if (!swapOk) {
                    swapOk = AutoPuzzleUtil.swapTo(client, player, AutoPuzzleUtil::isAotv);
                }
                float[] dir = fixedAim != null && player.position().distanceToSqr(fixedFrom) < 1.0e-6 ? fixedAim
                        : startAim != null && aimFrom != null && player.position().distanceToSqr(aimFrom) < 1.0e-6
                        ? startAim : AutoPuzzleUtil.etherwarpAim(client.level, player, spot);
                if (!swapOk || dir == null || !AutoPuzzleUtil.isAotv(player.getMainHandItem())) {
                    LOGGER.info("[AutoPuzzles] {}: reposition canceled (swapOk={} dir={} held={})", tag, swapOk,
                            dir != null, AutoPuzzleUtil.skyblockId(player.getMainHandItem()));
                    cancel(client);
                    return;
                }
                // A warp sent while the sneak is fresh is cast from his standing eye (1.62): aim where both eyes land on the
                // spot, or wait one tick for the sneak to age (playtest-1127am: Creeper Beams' misses, each resent 6-11
                // ticks later, all went the tick after the sneak; zpew-standeye-senders' rule, as in ClearExecutor).
                if (com.killer560.hub.zpew.ZeroPingEtherwarp.sneakFresh(2)) {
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
                    landingTick = com.killer560.hub.util.ActionGate.currentTick();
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
                } else if (nextTick && !resent && usePos != null && onlyFell(player)
                        && com.killer560.hub.util.ActionGate.currentTick() - useTick
                        >= resendTicks() + com.killer560.hub.util.ServerLag.ticksSince(warpLag)) {
                    // No landing by the time one is due (the measured round trip, doubled, and any server stall since):
                    // the use was dropped, so it goes again now rather than after the 40-tick timeout and a fresh start.
                    // His Hypixel run 2026-10-18 19:25:14 and 19:25:17: two warps a tick after a lever click got no
                    // landing, each was resent 42 ticks later with the same look and landed 2 ticks after, and the levers
                    // they were for went 22 and 43 ticks late - the water's timing was gone. Once only per warp; still
                    // nothing after that and the full timeout applies. No server position came (onlyFell), so a late
                    // landing of the first use cannot have happened yet; the second is aimed from where he is now.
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

    /** Releases sneak only if an auto pressed it (the reference {@code mc.options.keyShift.isDown = false} on finish). */
    static void releaseSneak(Minecraft client) {
        if (sneakHeldByUs) {
            LOGGER.debug("[AutoPuzzles] Reposition: sneak key let go (it was held by an auto)");
            sneakHeldByUs = false;
            client.options.keyShift.setDown(false);
        }
    }
}
