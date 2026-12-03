package com.killer560.hub.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Turn-then-act for an aura whose target the reported look does not reach: Terminal Aura's Turn To Terminal
 * (2026-10-07), made shareable.
 * <p>
 * Why: an interaction aimed at something the rotation in the movement packets does not point at is not something a
 * vanilla client sends. Measured against GrimAC (testkit, 2026-10-07): Secret Aura clicking a lever directly behind the
 * player drew {@code RotationPlace post-flying} (419); a terminal stand behind drew {@code Hitboxes type=armor_stand}
 * (415, 418). With the body turned the same clicks are clean.
 * <p>
 * How: {@link #readyBlock}/{@link #readyBox} answer whether the look the server was last told about (the body's, never
 * the camera's) already reaches the target. When it does, act now. When it does not, the BODY is turned to the target -
 * camera held by {@link ViewFreeze}, yaw a wrapped delta on the running value, pitch within +-90 - and the owner acts on
 * a later tick, once that tick's movement packet has reported the turn; the body is given back the tick after it acted.
 * <p>
 * Given back to WHAT depends on who held the camera. Nobody: this took the hold, so the body joins the held view (where
 * his mouse steered it) and the hold is released - {@link BodyAim}'s hand-back. Somebody else (an auto puzzle shooting,
 * Auto Boulder walking): their hold is left alone and the body goes back to the rotation it had before this turn, which
 * is theirs. Releasing a hold this did not take let the camera fall onto the body mid-puzzle (testkit 93-solve-
 * blazemiss-lower and -boulder-aura, 2026-10-07, on the first cut, which used BodyAim). One instance per owner. Nothing
 * here sends a packet or touches position or velocity.
 */
public final class TurnFirst {

    /** Ticks a turn waits for its owner to act before it is given up (and the body given back). */
    private static final int MAX_WAIT = 5;
    /** Ticks a turn waits while somebody else holds the camera (and is therefore turning him) before turning anyway. */
    private static final int FOREIGN_WAIT = 10;

    /** The one owner with a turn out, mod-wide: a second aura waits for it rather than turning the body under it. */
    private static TurnFirst current;

    /**
     * Something that is steering the body itself right now and must not have it turned under it: AP3 while an align
     * plans its key presses against the body's yaw, and while a Boom / Use / Block is aimed (killer560, 2026-10-26: Lights
     * Device's pre-flick turned him mid-align and walked him off the ledge; "if boom is actively looking dont let other
     * nodes override it"). An aura asked to turn while any of these answers true waits (asks again next tick) instead.
     */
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
     * The yaws the body may be turned to right now without changing where he is being walked, or null for any yaw
     * (killer560, 2026-10-27: "when it looks at stuff like levers and things it can mess with where my ap3 is going").
     * An AP3 held walk (and Auto Routes walking) moves him along a fixed world direction with one of the eight key
     * combinations, and each combination points exactly along that direction at one yaw - so a turn to one of those
     * yaws, with the keys re-picked for it, leaves the path exactly as it was. Pitch never affects movement and is free.
     * The provider returns them in preference order (the ones that keep sprint - W, W+A, W+D - first).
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

    /**
     * A clicking aura (levers, secret levers, Lights): on a tick he holds a movement key or jump it never turns the body
     * and never waits for a key-free tick (owner 2026-11-16, {@link PacketLook#whileMoving}).
     */
    public TurnFirst aura() {
        aura = true;
        return this;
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
    /** A no-look click is being held for GrimAC RotationPlace's buffer (logged once per hold). */
    private boolean placeHeld;
    /** This ask (not an earlier one) held a no-look click and moved no look. */
    private boolean heldNow;

    public TurnFirst() { this(() -> { }); }

    /** {@code onWrite}: run after every write to his rotation (an owner with a camera-turn detector rebases it). */
    public TurnFirst(Runnable onWrite) { this(onWrite, () -> false); }

    /**
     * {@code ownHold}: true while a held camera belongs to this owner's own run - an auto puzzle that holds its free camera
     * for the whole room and asks for its clicks through this. Then the hold is not "somebody else turning him" and the
     * turn goes at once: the {@link #FOREIGN_WAIT} that waited on it held every Auto Water lever 11 ticks late (killer560,
     * 2026-10-15) and any other puzzle click made under the auto's own camera (a reward chest) the same.
     */
    public TurnFirst(Runnable onWrite, java.util.function.BooleanSupplier ownHold) {
        this.onWrite = onWrite;
        this.ownHold = ownHold;
    }

    /**
     * Every client tick of the owner, FIRST, whether it is enabled or not: keeps the body held while a turned-for action
     * is still to go out, and gives it back the tick after.
     */
    public void tick(LocalPlayer player) {
        if (pending && ++pendingAge > MAX_WAIT) {
            pending = false;
        }
        if (!turned) return;
        if (pending && !java.util.Arrays.equals(turnWalk, yawConstraint())) {
            // The walk the turn was keyed to has changed (an AP3 node fired, a jump came due) while the click still waited:
            // the turned yaw is not the new walk's, and keys re-picked there drop W and the sprint (ap3auralook-1116: Arrow
            // Align held -202.5 for six ticks while the route ran -112.5 on D alone and left the line). Give the body back.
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
        // His attack goes out this tick: the body is given back in this tick's movement packet, which GrimAC judges his
        // hit by (Hitboxes on a turned body, testkit 62-argrim-1105-same-secretaura-attack); the turned click waits.
        boolean hisAttack = hisAttackThisTick();
        if (hisAttack) {
            pending = false;
        }
        if (!hisAttack && (pending || ticksSinceTurn < 1)) {
            ViewFreeze.hold(player.getYRot(), player.getXRot()); // renew the lease; keeps the first view
            myLastHold = ViewFreeze.holdCount();
            return;
        }
        turned = false;
        release();
        if (ViewFreeze.holdCount() != myLastHold) {
            // Somebody else (an auto puzzle, Auto Boulder's walk) has held the camera since: they are driving the body
            // now and their own hand-back puts it under the view. Releasing their hold, or writing the body under them,
            // is what made the camera jump in 93-solve-boulder-aura on the first cut. Leave both alone.
            return;
        }
        float toYaw = prevYaw;
        float toPitch = prevPitch;
        if (ownsHold || !ViewFreeze.isHeld()) {
            // Our own hold: back under the view he steered. A hold we only joined that has ENDED since (Auto Routes or Auto
            // Clear gave the body back under the view and let go): the body before our turn was that owner's turned aim,
            // so it goes to the view the hold ended on, or the camera fell onto the stale aim (viewback-1201).
            float vy = ViewFreeze.lastViewYaw();
            if (!Float.isNaN(vy)) {
                toYaw = vy;
                toPitch = ViewFreeze.lastViewPitch();
            }
        }
        // A held walk drives (AP3): the yaw from before the turn (or the view's) is the OLD walk's when a node changed
        // the walk under the turn, and keys re-picked there drop W and the sprint, on a tick his use may share where the
        // walk cannot re-face (ap3holddig-1110: boom #26 into the lava). Hand back to the yaw the walk faces now instead.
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
        return ActionGate.hisClickQueued(net.minecraft.client.Minecraft.getInstance().options.keyAttack);
    }

    private void release() {
        if (current == this) {
            current = null;
        }
    }

    /** Whether a turn is still out (the body is turned away from where it was). */
    /** Whether any aura's turn is out (turned, not yet given back) - Kill Mimic waits for the hand-back. */
    public static boolean anyTurnOut() { return current != null; }

    public boolean isTurned() { return turned; }

    /** The last ask held a no-look click (GrimAC's place buffer is up) and moved no look: nothing went out for it. */
    public boolean clickHeld() { return heldNow; }

    /** The turned-for action will not go out (its target left reach): the next {@link #tick} gives the body back. */
    public void drop() { pending = false; }

    /**
     * A block: true when its outline is on the reported look within {@code reach} - act now. Otherwise turns the body to
     * {@code aimPoint} (a point on the block, e.g. {@link BlockHits#surface}'s) and returns false: ask again next tick.
     */
    public boolean readyBlock(LocalPlayer player, BlockGetter level, BlockPos pos, Vec3 aimPoint, double reach) {
        VoxelShape shape = level.getBlockState(pos).getShape(level, pos);
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(look(player).scale(reach));
        AABB cube = new AABB(pos);
        double range = player.blockInteractionRange();
        // Every block click (readyBlock): the look must also meet the block's full cube within the interaction range, which is how GrimAC's
        // RotationPlace judges a block click; a lever hit 4.85-5.0 away drew it (leverap3-1109).
        java.util.function.BiPredicate<Vec3, Vec3> ray = (a, b) -> (shape.isEmpty() ? cube.clip(a, b).isPresent()
                : shape.clip(a, b, pos) != null)
                && (cube.contains(a) || cube.clip(a, a.add(b.subtract(a).normalize().scale(range))).isPresent());
        // With keys held only the pitch may move, so the look is judged as GrimAC RotationPlace judges it: the full cube
        // within the interaction range, outline or not (the click's hit point is the outline's either way). A lever whose
        // outline lies off the walk's plane but whose cube does not then gets a flag-free pitch-only click instead of a
        // no-look one (leverplace0-1117: the no-look click arms Grim's place buffer and the next lever is then canceled).
        return settle(player, ray.test(eye, end), aimPoint, ray, cubeRay(cube, range), cube, reach, pos.toShortString());
    }

    /** The turn of {@link #readyBlock} alone, a tick before its click is asked for: nothing is claimed ready by it. */
    public void turnAhead(LocalPlayer player, BlockGetter level, BlockPos pos, Vec3 aimPoint, double reach) {
        ahead = true;
        try {
            readyBlock(player, level, pos, aimPoint, reach);
        } finally {
            ahead = false;
        }
    }

    private boolean ahead;

    private static java.util.function.BiPredicate<Vec3, Vec3> cubeRay(AABB cube, double range) {
        return (a, b) -> cube.contains(a) || cube.clip(a, a.add(b.subtract(a).normalize().scale(range))).isPresent();
    }

    /**
     * A block in reach only from next tick's eye while the walk owns the body (keys held or AP3 running): asks THIS tick's
     * movement packet for the look (pitch-only with keys held), so the click goes at the start of the next tick. A lever
     * a walk passes can be in reach for that one tick only; asked in it, the look came a tick late (leverplace0-1117, the
     * EE3 high lever). Never turns the body.
     */
    public void preLook(LocalPlayer player, BlockPos pos, Vec3 aimPoint, Vec3 eyeNext, double reach) {
        if ((current != null && current != this) || hisAttackThisTick()) {
            return;
        }
        if (aura && PacketLook.keysHeld(player)) {
            AABB cube = new AABB(pos);
            PacketLook.whileMoving(player, aimPoint, cubeRay(cube, player.blockInteractionRange()), reach, cube, eyeNext);
            return;
        }
        Vec3 d = aimPoint.subtract(eyeNext);
        PacketLook.request(player, (float) Math.toDegrees(Math.atan2(-d.x, d.z)),
                (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))));
    }

    /** As {@link #readyBlock}, for an entity (or any) box. */
    public boolean readyBox(LocalPlayer player, AABB box, Vec3 aimPoint, double reach) {
        Vec3 eye = player.getEyePosition();
        boolean hits = box.contains(eye) || box.clip(eye, eye.add(look(player).scale(reach))).isPresent();
        java.util.function.BiPredicate<Vec3, Vec3> ray = (a, b) -> box.contains(a) || box.clip(a, b).isPresent();
        return settle(player, hits, aimPoint, ray, ray, null, reach, String.format(java.util.Locale.US, "box at %.1f, %.1f, %.1f",
                box.getCenter().x, box.getCenter().y, box.getCenter().z));
    }

    private boolean settle(LocalPlayer player, boolean hits, Vec3 aimPoint, java.util.function.BiPredicate<Vec3, Vec3> ray,
                           java.util.function.BiPredicate<Vec3, Vec3> keysRay, AABB target,
                           double reach, String what) {
        heldNow = false;
        if (hits && ahead) {
            return true;
        }
        if (hits) {
            pending = false; // acting now; the body (if turned) is still held this tick and given back the next
            foreignWait = 0;
            LOGGER.info("[TurnFirst] click on {} with {}", what, turned ? method : "the look he already had");
            return true;
        }
        if ((current != null && current != this) || hisAttackThisTick()) {
            return false; // another aura's turn is out (wait for its hand-back), or his attack goes this tick (no turn under it)
        }
        if (!turned && bodyOwned()) {
            return false; // AP3 is aligning or aiming with this body: the turn waits for it to let go
        }
        if (!turned && ViewFreeze.isHeld() && !ownHold.getAsBoolean() && ++foreignWait <= FOREIGN_WAIT) {
            // Somebody else holds the camera, so somebody else is turning his body - Auto Boulder walks him to the bars
            // and turns him to the chest at a human pace for Secret Aura. A snap from here would cut across that turn
            // (93-solve-boulder-aura's camera check, 2026-10-07). Give them half a second to bring the look round.
            return false;
        }
        foreignWait = 0;
        Vec3 d = aimPoint.subtract(player.getEyePosition());
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        boolean keys = aura && PacketLook.keysHeld(player);
        if (keys || com.killer560.hub.ap3.Ap3Executor.isRunning()) {
            // An AP3 route walks this body, or he does: never turn it (ap3auralook-1116, his "the look towards stuff for
            // auras keeps messing things up" and "My auras can never affect my movement"). The look rides one movement
            // packet (util/PacketLook) and the click goes the tick after; with keys held an aura uses a pitch-only look or
            // clicks with no look at all.
            if (keys && keysRay != ray) {
                float[] heard = RightClick.heardLook(); // the packet the server judges this click by
                Vec3 eye = RightClick.heardFeet(player).add(0, player.getEyeHeight(), 0);
                if (heard != null && keysRay.test(eye, eye.add(Vec3.directionFromRotation(heard[1], heard[0]).scale(reach)))) {
                    pending = false;
                    foreignWait = 0;
                    placeHeld = false;
                    LOGGER.info("[TurnFirst] click on {} with the look he already had (its block, keys held)", what);
                    return true;
                }
            }
            if (PacketLook.struck(player, keys ? keysRay : ray, reach)) {
                pending = false;
                foreignWait = 0;
                placeHeld = false;
                LOGGER.info("[TurnFirst] click on {} with a one-packet look (body untouched)", what);
                return true;
            }
            if (!keys) {
                PacketLook.request(player, yaw, pitch);
                method = "deferred";
                return false;
            }
            PacketLook.Moving m = PacketLook.whileMoving(player, aimPoint, keysRay, reach, target);
            if (m == PacketLook.Moving.WAIT) {
                method = "deferred";
                return false;
            }
            if (m == PacketLook.Moving.NO_LOOK && !GrimHitBuffer.placeClear()) {
                // GrimAC RotationPlace cancels a missing block click while its buffer is up (one no-look click sets it):
                // never send a click the server throws away; wait for a pitch-only look or a key-free tick instead.
                if (!placeHeld) {
                    LOGGER.info("[TurnFirst] no-look click on {} held: it would be canceled (place buffer {})", what,
                            GrimHitBuffer.placeValue());
                }
                placeHeld = true;
                heldNow = true;
                method = "deferred";
                return false;
            }
            placeHeld = false;
            pending = false;
            foreignWait = 0;
            LOGGER.info("[TurnFirst] click on {} with {} (keys held, body untouched)", what,
                    m == PacketLook.Moving.CLICK ? "a pitch-only look" : "no look");
            return true;
        }
        float[] allowed = yawConstraint();
        if (allowed != null) {
            // A walk is steering him: only a yaw that some key combination walks exactly along the walk at, with a pitch
            // whose ray meets the target from where the click will be judged - the eye after this tick's move (the
            // click goes out at the next START, judged by the position and look of this tick's movement packet).
            Vec3 v = player.getDeltaMovement();
            // Falling counts: the eye drops about a block a tick late in a fall, and a look aimed from the eye before the
            // drop missed the low S2 lever every tick (leverap3-1109).
            Vec3 eyeNext = player.getEyePosition().add(v.x, player.onGround() ? 0.0 : v.y, v.z);
            float[] found = walkKeyedLook(allowed, eyeNext, pitch, ray, reach, 720);
            if (found == null) {
                method = "deferred";
                return false; // none this tick: no turn at all; the bearing moves as he walks, try again next tick
            }
            yaw = found[0];
            pitch = found[1];
            method = String.format(java.util.Locale.US,
                    "a walk-keyed look (yaw %.1f, pitch %.1f: the walk's path unchanged)", yaw, pitch);
        } else {
            Vec3 eye = player.getEyePosition();
            if (!ray.test(eye, eye.add(Vec3.directionFromRotation(pitch, yaw).scale(reach)))) {
                // That look would not pass this very test either, so the turn would be held and renewed every tick with no
                // click ever (ap-solo293-1122: a chest whose middle-aim entered its cube past 4.5 held him 166 ticks).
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
        // From the yaw the server last HEARD: a hand-back and the next turn in one tick never reach it, and turning from the
        // given-back yaw put a 327-degree step on the wire (GrimAC AimModulo360, testkit 422-boss-ss-autosolve-norotate-behind).
        float heard = player instanceof com.killer560.hub.blink.mixin.BlinkReminderAccessor a ? a.killer560$yRotLast() : player.getYRot();
        float run = heard + Mth.wrapDegrees(yaw - heard);
        player.setYRot(run);
        player.setYHeadRot(run);
        player.setXRot(Mth.clamp(pitch, -90f, 90f));
        onWrite.run();
        turned = true;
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
