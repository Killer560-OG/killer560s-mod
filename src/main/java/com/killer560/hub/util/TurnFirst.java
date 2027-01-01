package com.killer560.hub.util;

import com.killer560.hub.modules.Activities;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Turn-then-act for an aura whose target the reported look does not reach: an interaction aimed away from the rotation
 * in the movement packets draws GrimAC flags (RotationPlace, Hitboxes).
 * <p>
 * {@link #readyBlock}/{@link #readyBox} answer whether the look the server was last told about (the body's, never the
 * camera's) reaches the target. If not, the BODY is turned to it (camera held by {@link ViewFreeze}), the owner acts on a
 * later tick once a movement packet has reported the turn, and the body is given back the tick after it acted.
 * <p>
 * Hand-back: if this took the camera hold, the body joins the held view and the hold is released ({@link BodyAim}); if
 * somebody else holds it (an auto puzzle, Auto Boulder), their hold is left alone and the body returns to its rotation
 * from before the turn. One instance per owner. Sends no packet and touches no position or velocity.
 */
public final class TurnFirst {

    /** 4.5 blocks to the block's box: the server refuses a click beyond it. */
    public static final double MAX_BLOCK_REACH = 4.5;
    /** The farthest edge distance a block click is SENT from: GrimAC's RotationPlace flagged one at exactly 4.50. */
    public static final double CLICK_REACH = MAX_BLOCK_REACH - 0.02;

    /** {@code range} held to {@link #CLICK_REACH}. */
    public static double clickRange(double range) {
        return Math.min(range, CLICK_REACH);
    }

    /** Ticks a turn waits for its owner to act before it is given up (and the body given back). */
    private static final int MAX_WAIT = 5;
    /** Ticks a turn waits while somebody else holds the camera (and is therefore turning him) before turning anyway. */
    private static final int FOREIGN_WAIT = 10;

    /** The one owner with a turn out, mod-wide: a second aura waits for it rather than turning the body under it. */
    private static TurnFirst current;

    /**
     * What a clicking aura asked for on the last tick free of his left click. Ten clicks a second and more leave single free
     * ticks, and a turn taken on one is given back to his next click before the aura's own: the look then rides the movement
     * packet of his last click before a free tick, and the aura clicks on that free tick ({@link #tick}).
     */
    private record Ask(TurnFirst owner, int tick, Vec3 aim, java.util.function.BiPredicate<Vec3, Vec3> keysRay, AABB target, double reach) { }
    private static Ask ask;

    /** His left clicks as runs of ticks with ({@link #clicked}) and without one: the run going on, and the last two of each, older first. */
    private static int rhythmTick;
    private static boolean clicked;
    private static int run;
    private static final int[] CLICK_RUNS = new int[2];
    private static final int[] FREE_RUNS = new int[2];

    private static void rhythm(LocalPlayer player) {
        if (rhythmTick == player.tickCount) return; // every owner calls it
        rhythmTick = player.tickCount;
        if (clicked == hisAttackThisTick()) {
            run++;
            return;
        }
        if (run <= 10) { // longer is a break between his clicks, not their rhythm
            int[] runs = clicked ? CLICK_RUNS : FREE_RUNS;
            runs[0] = runs[1];
            runs[1] = run;
        }
        clicked = !clicked;
        run = 1;
    }

    /** Whether the next tick should be free of his left click: a steady hand repeats its runs each time (10 or 13 clicks a second) or every other time (12). */
    private static boolean freeNext() {
        return clicked ? run >= CLICK_RUNS[0] : run != FREE_RUNS[0];
    }

    /** Something steering the body itself right now (AP3 aligning or aiming a Boom / Use / Block): an aura asked to turn
     *  while any answers true waits and asks again next tick. */
    private static final java.util.List<java.util.function.BooleanSupplier> BODY_OWNERS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Owners that let his own dig turn the body (util/HandDigAim); asked only when he digs, true = yielded. */
    private static final java.util.List<java.util.function.BooleanSupplier> HAND_YIELDS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void registerBodyOwner(java.util.function.BooleanSupplier owner, java.util.function.BooleanSupplier yieldsToHand) {
        BODY_OWNERS.add(owner);
        HAND_YIELDS.add(() -> !owner.getAsBoolean() || yieldsToHand.getAsBoolean());
    }

    /** Whether an owner that does not yield to his dig holds the body now. */
    static boolean bodyOwnedAgainstHand() {
        if (!bodyOwned()) return false;
        for (java.util.function.BooleanSupplier y : HAND_YIELDS) {
            if (!y.getAsBoolean()) return true;
        }
        return false;
    }

    /**
     * The yaws the body may be turned to without changing where he is walked, or null for any. A held walk (AP3, Auto
     * Routes) moves along a fixed world direction and each of the eight key combinations points along it at one yaw, so a
     * turn to one of those with the keys re-picked leaves the path unchanged. Providers list them in preference order
     * (sprint-keeping W, W+A, W+D first).
     */
    private static final java.util.List<java.util.function.Supplier<float[]>> YAW_CONSTRAINTS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void registerYawConstraint(java.util.function.Supplier<float[]> c) { YAW_CONSTRAINTS.add(c); }

    /** The yaws a held walk allows right now (see {@link #registerYawConstraint}), or null for any yaw. */
    public static float[] yawConstraint() {
        for (java.util.function.Supplier<float[]> c : YAW_CONSTRAINTS) {
            float[] y = c.get();
            if (y != null) return y;
        }
        return null;
    }


    /** The yaw a held walk faces now for a body that was at {@code from}, NaN when none drives: the hand-back goes there. */
    private static final java.util.List<java.util.function.UnaryOperator<Float>> HAND_BACK =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void registerHandBack(java.util.function.UnaryOperator<Float> h) { HAND_BACK.add(h); }

    private boolean aura;
    /** Never clicks with no look at all while keys are held (it draws RotationPlace): waits for a pitch-only look instead. */
    private boolean zeroFlags;

    /** A clicking aura (levers, Lights): on a tick he holds a movement key or jump it never turns the body ({@link PacketLook#whileMoving}). */
    public TurnFirst aura() {
        aura = true;
        return this;
    }

    /**
     * As {@link #aura()}, for Secret Aura and Lever Aura in their default Rotate mode (auradefault-flags-1202, killer560
     * 2026-11-30: "make the default rotate with zero flags"): with keys held and no pitch-only look that meets the block, the
     * click waits for one (or a key-free tick) and never goes with no look. No Rotate is the only no-look mode.
     */
    public TurnFirst zeroFlags() {
        zeroFlags = true;
        return aura();
    }

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-turnfirst");

    /** How the last click this owner was told to make got its look: for the log line at the click. */
    private String method = "already on the look";

    /** Whether some feature owns the body's rotation right now (see {@link #registerBodyOwner}). */
    public static boolean bodyOwned() {
        for (java.util.function.BooleanSupplier o : BODY_OWNERS) {
            if (o.getAsBoolean()) return true;
        }
        return false;
    }

    private final Runnable onWrite;
    /** True while the camera hold is this owner's own (an auto puzzle's free camera): no foreign wait then. */
    private final java.util.function.BooleanSupplier ownHold;
    /** True from a turn until the body has been given back. */
    private boolean turned;
    /** This turn took the camera hold itself (nobody held it), so the hand-back joins the view and releases it. */
    private boolean ownsHold;
    /** The body's rotation before the turn, for a hand-back under somebody else's hold. */
    private float prevYaw;
    private float prevPitch;
    private boolean pending;
    /** The walk-keyed yaws the turn was picked from (null = no walk steering then); a different set now = the walk changed. */
    private float[] turnWalk;
    private int pendingAge;
    private int ticksSinceTurn;
    /** {@link ViewFreeze#holdCount()} right after this owner's last hold: more since means somebody else holds too. */
    private long myLastHold;
    private int foreignWait;
    /** Ticks in a row his right click went first while this aura had a turn to make. */
    private int gaveWay;
    /** A no-look click is being held for GrimAC RotationPlace's buffer (logged once per hold). */
    private boolean placeHeld;
    /** This ask (not an earlier one) held its click back with nothing sent. */
    private boolean heldNow;

    public TurnFirst() { this(() -> { }); }

    /** {@code onWrite}: run after every write to his rotation (an owner with a camera-turn detector rebases it). */
    public TurnFirst(Runnable onWrite) { this(onWrite, () -> false); }

    /** {@code ownHold}: true while a held camera belongs to this owner's own run, so the turn skips {@link #FOREIGN_WAIT}. */
    public TurnFirst(Runnable onWrite, java.util.function.BooleanSupplier ownHold) {
        this.onWrite = onWrite;
        this.ownHold = ownHold;
    }

    /**
     * Every client tick of the owner, FIRST, whether it is enabled or not: keeps the body held while a turned-for action
     * is still to go out, and gives it back the tick after.
     */
    public void tick(LocalPlayer player) {
        boolean hisUse = hisUseThisTick();   // asked every tick: a free one ends the row it counts
        if (player != null) {
            rhythm(player);
        }
        if (ask != null && ask.owner == this) {
            if (player == null || !clicked) {
                ask = null; // asked again this tick when it is still wanted
            } else if (!turned && freeNext() && player.tickCount - ask.tick <= MAX_WAIT && !PacketLook.sentLast(player)
                    && !HandDigAim.offBody(player)) {
                // The packet before this one carried his own look: GrimAC judges his hit by either.
                packetLook(player, ask.aim, ask.keysRay, ask.target, ask.reach, null);
            }
        }
        if (pending && ++pendingAge > MAX_WAIT) {
            pending = false;
        }
        if (!turned) return;
        if (watching && ViewFreeze.holdCount() != myLastHold) {
            // Another owner turned the body since: it is theirs to give back.
            watching = pending = turned = false;
            release();
            return;
        }
        if (pending && !java.util.Arrays.equals(turnWalk, yawConstraint())) {
            // The walk the turn was keyed to changed while the click waited: the turned yaw is not the new walk's. Give back.
            pending = false;
            LOGGER.info("[TurnFirst] the walk changed under the turn: given back before the click");
        }
        if (player == null) {
            turned = false;
            release();
            if (ownsHold) {
                ViewFreeze.release();
            }
            return;
        }
        ticksSinceTurn++;
        // His attack goes out this tick: the body is given back in this tick's packet, which Grim judges his hit by. His
        // right click too: it would warp or shoot along the aura's aim, not his view.
        boolean hisAttack = hisAttackThisTick() || hisUse;
        if (hisAttack) {
            pending = false;
        }
        if (!hisAttack && (pending || ticksSinceTurn < 1)) {
            ViewFreeze.hold(player.getYRot(), player.getXRot()); // renew the lease; keeps the first view
            myLastHold = ViewFreeze.holdCount();
            return;
        }
        giveBack(player);
    }

    private void giveBack(LocalPlayer player) {
        turned = watching = false;
        release();
        if (ViewFreeze.holdCount() != myLastHold) {
            // Somebody else has held the camera since: they drive the body and hand it back themselves. Leave both alone.
            return;
        }
        float toYaw = prevYaw;
        float toPitch = prevPitch;
        if (ownsHold || !ViewFreeze.isHeld()) {
            // Our own hold, or one we joined that has since ended: the body goes to the view the hold ended on, not the stale aim.
            float vy = ViewFreeze.lastViewYaw();
            if (!Float.isNaN(vy)) {
                toYaw = vy;
                toPitch = ViewFreeze.lastViewPitch();
            }
        }
        // A held walk drives (AP3): hand back to the yaw the walk faces now, not the old walk's.
        for (java.util.function.UnaryOperator<Float> h : HAND_BACK) {
            Float y = h.apply(toYaw);
            if (!y.isNaN()) {
                if (Math.abs(Mth.wrapDegrees(y - toYaw)) > 0.5f) {
                    LOGGER.info("[TurnFirst] hand-back to the held walk's facing {} (not {})", String.format("%.2f", y), String.format("%.2f", toYaw));
                }
                toYaw = y;
                break;
            }
        }
        float yaw = player.getYRot() + Mth.wrapDegrees(toYaw - player.getYRot());
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        player.setXRot(Mth.clamp(toPitch, -90f, 90f));
        if (ownsHold) {
            ViewFreeze.release();
        }
        onWrite.run();
    }

    private static boolean hisAttackThisTick() {
        return ActionGate.hisActGoesThisTick(net.minecraft.client.Minecraft.getInstance());
    }

    /** His right click goes this tick, and before a turn: one in every tick holds an aura up for {@link #MAX_WAIT} ticks, no longer. */
    private boolean hisUseThisTick() {
        if (!aura || !ActionGate.hisUseGoesThisTick(net.minecraft.client.Minecraft.getInstance())) {
            gaveWay = 0;
            return false;
        }
        return gaveWay < MAX_WAIT;
    }

    /** The look the server heard last, the one it judges a click sent now by, meets the target. */
    private static boolean heardHits(LocalPlayer player, java.util.function.BiPredicate<Vec3, Vec3> ray, double reach) {
        float[] heard = RightClick.heardLook();
        Vec3 eye = RightClick.heardFeet(player).add(0, player.getEyeHeight(), 0);
        return heard != null && ray.test(eye, eye.add(Vec3.directionFromRotation(heard[1], heard[0]).scale(reach)));
    }

    private void release() {
        if (current == this) {
            current = null;
        }
    }

    /** Whether any aura's turn is out (turned, not yet given back) - Kill Mimic waits for the hand-back. */
    public static boolean anyTurnOut() { return current != null; }

    public boolean isTurned() { return turned; }

    /** The last ask held its click back (GrimAC's place buffer is up, or his menu packets go first): nothing went out for it. */
    public boolean clickHeld() { return heldNow; }

    /** This turn is only a look ({@link #watch}): any owner with something to send takes the body from it. */
    private boolean watching;

    /**
     * Keeps the body's look on a block with nothing to click yet, asked every tick and ended by {@link #endWatch}. Never
     * begun in a tick that sent a use or click, whose look its movement packet must report.
     */
    public void watch(LocalPlayer player, BlockGetter level, BlockPos pos, double reach, Vec3 eye) {
        if (!turned && (HotbarSelect.swapWouldFlag() || HotbarSelect.usesInWireTick() > 0)) return;
        turnAhead(player, level, pos, Vec3.atCenterOf(pos), reach, eye);
        if (turned) {
            watching = pending = true;
            pendingAge = 0;
        }
    }

    /** The {@link #watch} is over: the body is given back now, before this tick's owners act. */
    public void endWatch(LocalPlayer player) {
        if (!watching) return;
        pending = false;
        if (player != null && HotbarSelect.usesInWireTick() == 0) {
            giveBack(player);
        }
    }

    /** An owner about to turn the body takes it from a {@link #watch}; any other turn stays out. */
    public static void clearWatch(LocalPlayer player) {
        if (current != null) {
            current.endWatch(player);
        }
    }

    /** The turned-for action will not go out (its target left reach): the next {@link #tick} gives the body back. */
    public void drop() { pending = false; }

    /**
     * A block: true when its outline is on the reported look within {@code reach} - act now. Otherwise turns the body to
     * {@code aimPoint} (a point on the block, e.g. {@link BlockHits#surface}'s) and returns false: ask again next tick.
     */
    public boolean readyBlock(LocalPlayer player, BlockGetter level, BlockPos pos, Vec3 aimPoint, double reach) {
        if (com.killer560.hub.macrostop.MacroStop.movementHeld()) return false;
        VoxelShape shape = level.getBlockState(pos).getShape(level, pos);
        Vec3 eye = eye(player);
        Vec3 end = eye.add(look(player).scale(reach));
        AABB cube = new AABB(pos);
        double range = clickRange(player.blockInteractionRange());
        // The look must also meet the block's full cube within the interaction range, as GrimAC's RotationPlace judges it.
        java.util.function.BiPredicate<Vec3, Vec3> ray = (a, b) -> (shape.isEmpty() ? cube.clip(a, b).isPresent()
                : shape.clip(a, b, pos) != null)
                && (cube.contains(a) || cube.clip(a, a.add(b.subtract(a).normalize().scale(range))).isPresent());
        // With keys held only the pitch may move, so the keys ray is the full cube within range, outline or not.
        return settle(player, ray.test(eye, end), aimPoint, ray, cubeRay(cube, range), cube, reach, pos.toShortString());
    }

    /** The turn of {@link #readyBlock} alone, a tick before its click goes from {@code eye}: nothing is claimed ready by it.
     *  @return true when the body's look strikes the block from there already, so nothing was turned */
    public boolean turnAhead(LocalPlayer player, BlockGetter level, BlockPos pos, Vec3 aimPoint, double reach, Vec3 eye) {
        aheadEye = eye;
        try {
            return readyBlock(player, level, pos, aimPoint, reach);
        } finally {
            aheadEye = null;
        }
    }

    /** Set while {@link #turnAhead} asks. */
    private Vec3 aheadEye;

    private Vec3 eye(LocalPlayer player) { return aheadEye != null ? aheadEye : player.getEyePosition(); }

    private static java.util.function.BiPredicate<Vec3, Vec3> cubeRay(AABB cube, double range) {
        return (a, b) -> cube.contains(a) || cube.clip(a, a.add(b.subtract(a).normalize().scale(range))).isPresent();
    }

    /**
     * A block in reach only from next tick's eye while the walk owns the body: asks THIS tick's movement packet for the
     * look (pitch-only with keys held), so the click goes at the start of the next tick. Never turns the body.
     */
    public void preLook(LocalPlayer player, BlockPos pos, Vec3 aimPoint, Vec3 eyeNext, double reach) {
        if ((current != null && current != this) || hisAttackThisTick()) {
            return;
        }
        AABB cube = new AABB(pos);
        packetLook(player, aimPoint, cubeRay(cube, clickRange(player.blockInteractionRange())), cube, reach, eyeNext);
    }

    /** Asks this tick's movement packet for the look at {@code aim} (pitch-only with keys held), from {@code eyeNext} or (null) the eye now. */
    private void packetLook(LocalPlayer player, Vec3 aim, java.util.function.BiPredicate<Vec3, Vec3> keysRay, AABB target, double reach, Vec3 eyeNext) {
        if (aura && PacketLook.keysHeld(player)) {
            PacketLook.whileMoving(player, aim, keysRay, reach, target, eyeNext);
            return;
        }
        Vec3 d = aim.subtract(eyeNext == null ? player.getEyePosition() : eyeNext);
        PacketLook.request(player, (float) Math.toDegrees(Math.atan2(-d.x, d.z)),
                (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))));
    }

    /** As {@link #readyBlock}, for an entity (or any) box. */
    public boolean readyBox(LocalPlayer player, AABB box, Vec3 aimPoint, double reach) {
        if (com.killer560.hub.macrostop.MacroStop.movementHeld()) return false;
        Vec3 eye = player.getEyePosition();
        boolean hits = box.contains(eye) || box.clip(eye, eye.add(look(player).scale(reach))).isPresent();
        java.util.function.BiPredicate<Vec3, Vec3> ray = (a, b) -> box.contains(a) || box.clip(a, b).isPresent();
        return settle(player, hits, aimPoint, ray, ray, null, reach, String.format(java.util.Locale.US, "box at %.1f, %.1f, %.1f",
                box.getCenter().x, box.getCenter().y, box.getCenter().z));
    }

    /**
     * {@link #lookReady}, but not while Inventory Walk would queue the click behind his held menu packets: it would reach
     * the server ticks later, after the body has been given back (GrimAC RotationPlace). The turn is kept for it.
     */
    private boolean settle(LocalPlayer player, boolean hits, Vec3 aimPoint, java.util.function.BiPredicate<Vec3, Vec3> ray,
                           java.util.function.BiPredicate<Vec3, Vec3> keysRay, AABB target,
                           double reach, String what) {
        boolean ready = lookReady(player, hits, aimPoint, ray, keysRay, target, reach, what);
        if (!ready || aheadEye != null || !AutoHooks.usesWait.getAsBoolean()) {
            return ready;
        }
        LOGGER.info("[TurnFirst] click on {} held: his menu packets go first", what);
        pending = turned;
        pendingAge = 0;
        heldNow = true;
        return false;
    }

    private boolean lookReady(LocalPlayer player, boolean hits, Vec3 aimPoint, java.util.function.BiPredicate<Vec3, Vec3> ray,
                              java.util.function.BiPredicate<Vec3, Vec3> keysRay, AABB target,
                              double reach, String what) {
        heldNow = false;
        if (hits && aheadEye != null) {
            return true;
        }
        if (hits && !Activities.isRunning("ap3") && !heardHits(player, ray, reach) && RightClick.askForLook()) {
            watching = false;
            return false; // he is on it, but Blink Charge banked the turn: the look goes this tick, the action the next
        }
        if (hits) {
            watching = false;
            pending = false; // acting now; the body (if turned) is still held this tick and given back the next
            foreignWait = 0;
            gaveWay = 0;
            LOGGER.info("[TurnFirst] click on {} with {}", what, turned ? method : "the look he already had");
            return true;
        }
        if (current != this) {
            clearWatch(player);
        }
        if ((current != null && current != this) || hisAttackThisTick()) {
            return false; // another aura's turn is out, or his attack goes this tick
        }
        if (!turned && bodyOwned()) {
            return false;
        }
        if (!turned && ViewFreeze.isHeld() && !ownHold.getAsBoolean() && ++foreignWait <= FOREIGN_WAIT) {
            // Somebody else is turning his body (Auto Boulder): give them half a second instead of cutting across it.
            return false;
        }
        foreignWait = 0;
        Vec3 d = aimPoint.subtract(eye(player));
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        boolean keys = aura && PacketLook.keysHeld(player);
        // An AP3 route walks this body, or he does: never turn it. The look rides one movement packet (util/PacketLook);
        // with keys held an aura uses a pitch-only look or no look.
        boolean packet = keys || Activities.isRunning("ap3");
        if (keys && keysRay != ray && heardHits(player, keysRay, reach)) {
            pending = false;
            foreignWait = 0;
            placeHeld = false;
            LOGGER.info("[TurnFirst] click on {} with the look he already had (its block, keys held)", what);
            return true;
        }
        if ((packet || aura && aheadEye == null) && PacketLook.struck(player, keys ? keysRay : ray, reach)) {
            pending = false;
            foreignWait = 0;
            placeHeld = false;
            LOGGER.info("[TurnFirst] click on {} with a one-packet look (body untouched)", what);
            return true;
        }
        if (aura) {
            ask = new Ask(this, player.tickCount, aimPoint, keysRay, target, reach);
        }
        // His next left click would take a look asked for now: this packet stays his, his click's own carries it.
        boolean hisClickNext = aura && !turned && !freeNext() && !HandDigAim.offBody(player);
        if (packet) {
            if (!keys) {
                if (!hisClickNext) {
                    PacketLook.request(player, yaw, pitch);
                }
                method = "deferred";
                return false;
            }
            PacketLook.Moving m = PacketLook.whileMoving(player, aimPoint, keysRay, reach, target);
            if (m == PacketLook.Moving.WAIT) {
                if (hisClickNext) {
                    PacketLook.drop();
                }
                method = "deferred";
                return false;
            }
            if (m == PacketLook.Moving.NO_LOOK && (zeroFlags || !GrimHitBuffer.placeClear())) {
                // RotationPlace cancels a no-look block click while its buffer is up, and a zero-flag aura never sends one: wait.
                if (!placeHeld) {
                    LOGGER.info("[TurnFirst] no-look click on {} held: {} (place buffer {})", what,
                            zeroFlags ? "it would draw RotationPlace" : "it would be canceled", GrimHitBuffer.placeValue());
                }
                placeHeld = true;
                heldNow = true;
                method = "deferred";
                return false;
            }
            placeHeld = false;
            pending = false;
            LOGGER.info("[TurnFirst] click on {} with {} (keys held, body untouched)", what,
                    m == PacketLook.Moving.CLICK ? "a pitch-only look" : "no look");
            return true;
        }
        if (hisClickNext) {
            method = "deferred";
            return false;
        }
        if (hisUseThisTick()) {
            if (aheadEye == null && heardHits(player, ray, reach)) {
                LOGGER.info("[TurnFirst] click on {} with the look last tick's packet told (body back for his right click)", what);
                return true;
            }
            gaveWay += aheadEye != null ? 0 : 1;
            method = "deferred";
            return false;
        }
        float[] allowed = yawConstraint();
        if (allowed != null) {
            // A walk is steering him: only an allowed yaw, with a pitch whose ray meets the target from the eye after this
            // tick's move (falling counts: the eye drops a block a tick late).
            Vec3 v = player.getDeltaMovement();
            Vec3 eyeNext = eye(player).add(v.x, player.onGround() ? 0.0 : v.y, v.z);
            float[] found = walkKeyedLook(allowed, eyeNext, pitch, ray, reach, 720);
            if (found == null) {
                method = "deferred";
                return false; // none this tick: try again next tick
            }
            yaw = found[0];
            pitch = found[1];
            method = String.format(java.util.Locale.US,
                    "a walk-keyed look (yaw %.1f, pitch %.1f: the walk's path unchanged)", yaw, pitch);
        } else {
            Vec3 eye = eye(player);
            if (!ray.test(eye, eye.add(Vec3.directionFromRotation(pitch, yaw).scale(reach)))) {
                // That look would fail this test too: no turn, or it would be renewed every tick with no click.
                pending = false;
                method = "deferred";
                return false;
            }
            method = String.format(java.util.Locale.US, "a body turn (yaw %.1f, pitch %.1f)", yaw, pitch);
        }
        if (!turned) {
            ownsHold = !ViewFreeze.isHeld();
            prevYaw = player.getYRot();
            prevPitch = player.getXRot();
        }
        ViewFreeze.hold(player.getYRot(), player.getXRot());
        myLastHold = ViewFreeze.holdCount();
        // From the yaw the server last HEARD, else a hand-back plus the next turn in one tick puts a huge step on the wire (AimModulo360).
        float heard = player instanceof com.killer560.hub.util.mixin.BlinkReminderAccessor a ? a.killer560$yRotLast() : player.getYRot();
        float run = heard + Mth.wrapDegrees(yaw - heard);
        player.setYRot(run);
        player.setYHeadRot(run);
        player.setXRot(Mth.clamp(pitch, -90f, 90f));
        onWrite.run();
        turned = true;
        watching = false;
        current = this;
        turnWalk = allowed;
        ticksSinceTurn = 0;
        pending = true;
        pendingAge = 0;
        return false;
    }

    /** The first allowed yaw with a pitch (searched out from {@code pitch0} in quarter degrees) whose ray from {@code eye}
     *  meets the target within {@code reach}; null when none does. */
    static float[] walkKeyedLook(float[] yaws, Vec3 eye, float pitch0, java.util.function.BiPredicate<Vec3, Vec3> ray,
                                         double reach, int pitchSteps) {
        for (float yaw : yaws) {
            for (int i = 0; i <= pitchSteps; i++) {
                float step = (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * 0.25f;
                float pitch = pitch0 + step;
                if (pitch < -90f || pitch > 90f) continue;
                float yr = yaw * Mth.DEG_TO_RAD;
                float pr = pitch * Mth.DEG_TO_RAD;
                float cp = Mth.cos(pr);
                Vec3 dir = new Vec3(-Mth.sin(yr) * cp, -Mth.sin(pr), Mth.cos(yr) * cp);
                if (ray.test(eye, eye.add(dir.scale(reach)))) return new float[]{yaw, pitch};
            }
        }
        return null;
    }

    /** The look the movement packets report: the body's rotation, NOT getViewVector (which a held camera answers). */
    public static Vec3 look(LocalPlayer player) {
        float yaw = player.getYRot() * Mth.DEG_TO_RAD;
        float pitch = player.getXRot() * Mth.DEG_TO_RAD;
        float cp = Mth.cos(pitch);
        return new Vec3(-Mth.sin(yaw) * cp, -Mth.sin(pitch), Mth.cos(yaw) * cp);
    }
}
