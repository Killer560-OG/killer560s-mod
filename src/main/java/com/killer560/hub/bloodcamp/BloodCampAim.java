package com.killer560.hub.bloodcamp;

import com.killer560.hub.util.ViewFreeze;
import com.killer560.hub.util.aimbank.BankTurn;
import com.killer560.hub.util.aimbank.CountLook;
import com.killer560.hub.util.aimbank.TurnBank;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Blood Camp Aura's turn: a human mouse movement toward a point, applied every render frame and every tick.
 * <p>
 * It copies what is measured of a hand:
 * <ul>
 *   <li><b>Reaction</b> - nothing moves for 3-6 ticks after a new mob is picked (1-3 when going straight on from
 *   another one).</li>
 *   <li><b>A bell-shaped speed profile</b> - the primary movement follows the minimum-jerk curve
 *   {@code 10t^3 - 15t^4 + 6t^5}: it starts slowly, is fastest in the middle and slows into the target. Its duration
 *   follows Fitts' law ({@code 2.5 + 1.6 log2(1 + D / 2.5)} ticks, +-15%), so a small correction is quick and a big turn
 *   takes longer, and it is stretched whenever the peak speed would pass {@link #YAW_CAP}/{@link #PITCH_CAP} a tick.</li>
 *   <li><b>It rarely lands exactly</b> - 60% of turns stop a few percent short, 30% go a few percent past, and a short
 *   second movement (2-4 ticks, the same curve) corrects it.</li>
 *   <li><b>A slight arc</b> - up to 5% of the turn sideways, peaking mid-movement, never a detour.</li>
 *   <li><b>A resting hand drifts</b> - once on target, a slow wander of a tenth of a degree or so.</li>
 *   <li><b>Mouse counts</b> - every write is a whole number of mouse counts at his sensitivity (vanilla turns by
 *   {@code counts * (s*0.6+0.2)^3 * 8 * 0.15} degrees), so the rotations sit on the grid a real mouse leaves.</li>
 * </ul>
 * The target is a POINT (re-aimed from the eye every time), and the planned motion is an ERROR relative to it, so a
 * target that shifts mid-turn (the landing spot refining, the real mob appearing) is followed without a restart.
 * <p>
 * <b>His mouse wins.</b> Any movement of his - the body moved by something other than this class, or, in Freecam
 * Mode, the held view moved - stops the aura at once and for {@link #MOUSE_YIELD_TICKS} after his last movement; in
 * Freecam Mode the camera is handed straight back (body under the view). Then it starts over from where he left it,
 * with a fresh reaction time.
 * <p>
 * <b>Freecam Mode</b> holds the camera with {@link ViewFreeze} (the same free camera AP3 and the auto puzzles use) while
 * the body turns; when the aura has nothing left to aim at, the body is turned back under the camera with the same
 * human movement and the camera released, so nothing on screen jumps.
 * <p>
 * Safety rules: yaw is only ever {@code current + wrapDegrees(...)} - the running value is never wrapped or clamped;
 * pitch stays within -90..90; nothing here touches position or sends a packet.
 */
public final class BloodCampAim {

    /** Most a turn moves in one tick, degrees - a fast but ordinary flick (Auto Puzzles' HumanLook uses 28 / 14). */
    static final float YAW_CAP = 26f;
    static final float PITCH_CAP = 16f;
    /** Ticks his mouse must have been still before the aura takes over again. */
    static final int MOUSE_YIELD_TICKS = 10;
    /** Ticks with no target before Freecam Mode turns the body back and gives the camera back. */
    private static final int FREECAM_IDLE_TICKS = 6;
    /** A target that moves this far (degrees) while the aura rests on it gets a fresh (short) approach. */
    private static final float RETARGET_DEGREES = 6f;
    /** Below this movement (degrees) a body change is our own rounding, not his mouse. */
    private static final float MOUSE_EPSILON = 0.001f;

    /** Multiplies the planned turn time (Auto M5's Smoothing; Blood Camp keeps 1). The per-tick caps still bound a fast one. */
    private double slowness = 1.0;

    public void setSlowness(double v) { slowness = Math.max(0.3, Math.min(4.0, v)); }

    // Walking-camp model, with {@link #human} on (off for Auto M5):
    //  - the angle is taken from an eye that trails his by EYE_LAG_TAU ticks, and a resting aim wanders by a share of the
    //    mob's width while he or the mob moves;
    //  - no tick turns more than the cap, nor more than YAW_ACCEL / PITCH_ACCEL faster than the tick before;
    //  - a turn of FLICK_DEGREES or more is a flick: quick rise, long tail, mostly 3-9% short, a pause, then the correction;
    //  - a LOOSE target (nothing to click yet) is followed slowly with a wander of a few degrees.
    static final float FLICK_DEGREES = 90f;
    static final float FLICK_YAW_CAP = 40f;
    static final float FLICK_PITCH_CAP = 20f;
    static final float YAW_ACCEL = 15f;
    static final float PITCH_ACCEL = 9.5f;
    static final double EYE_LAG_TAU = 0.6;
    static final double MOVING_FOLLOW_TAU = 2.5;
    static final double LOOSE_FOLLOW_TAU = 7.0;
    private static final float LOOSE_RETARGET_DEGREES = 18f;
    private boolean human;
    private boolean loose;
    private boolean flick;
    private double tp;
    private double pitchK = 1.0;
    private float tickYawMoved;
    private float tickPitchMoved;
    private float prevTickYawMoved;
    private float prevTickPitchMoved;
    private Vec3 lagEye;
    private double lagEyeT;
    private Vec3 lastTickPos;
    private Vec3 lastTickPoint;
    private boolean moving;
    private float movingAmp;
    private float looseAmpYaw;
    private float looseAmpPitch;
    private double loosePeriodYaw = 60;
    private double loosePeriodPitch = 45;
    private double looseT0;
    private float errYaw;
    private float errPitch;
    /** Testkit: flicks planned, and the last one's planned length in ticks (primary movement, pause, correction). */
    int flicks;
    double lastFlickTicks;

    /** Blood Camp's instance: the walking-camp model above. */
    BloodCampAim humanMove() {
        human = true;
        return this;
    }

    /** Whether an approach (or its correction) is still in flight. */
    boolean inFlight() {
        return point != null && planned && lastT < t2;
    }

    /** Human Turn Paths (cheat, aimbank-player-1127): approaches play an aim-bank path instead of the formula. */
    private boolean humanPaths;

    public void setHumanPaths(boolean on) { humanPaths = on; }

    /** The current approach plays {@link #bankTurn} (from {@link #bankLook}'s start), not the formula. */
    private boolean bankActive;
    private BankTurn bankTurn;
    private final CountLook bankLook = new CountLook();
    /** The point the bank approach aims at, kept through a new pick until the path has slowed (retarget rule A). */
    private Vec3 bankAim;
    /** Testkit: bank approaches, frames that moved the look on one, those not a whole number of mouse counts, and turns
     *  that wanted a bank path but used the formula (no bank yet, or no path fits). */
    long bankTurns;
    long bankFrames;
    int bankOffGrid;
    long bankFallbacks;

    private Object key;
    private Vec3 point;
    private boolean freecam;
    /** Approach plan, in ticks of {@link #now}. */
    private boolean planned;
    private double reactionEnd;
    private double t0;
    private double t1;
    private double t2;
    private float e0Yaw;
    private float e0Pitch;
    private float endYaw;
    private float endPitch;
    private float arc;
    private double tremorPhaseA;
    private double tremorPhaseB;
    private double tremorPeriodA;
    private double tremorPeriodB;
    private float tremorAmp;

    /** Where the aim is actually going: {@link #point} followed with a lag ({@link #FOLLOW_TAU_TICKS}), never jumped to. */
    private Vec3 followPoint;
    private double followT;
    /** Time constant of that follow, ticks: a target that moves is chased like a hand tracks, in about three ticks. */
    static final double FOLLOW_TAU_TICKS = 1.5;
    /** Testkit: the biggest single-frame body turn while resting on a target that moved (the "snap"). */
    float maxRestingFrameYaw;

    private long ticks;
    private double lastT;

    private float lastAppliedYaw = Float.NaN;
    private float lastAppliedPitch = Float.NaN;
    private float lastViewYaw = Float.NaN;
    private float lastViewPitch = Float.NaN;
    private long yieldUntil = Long.MIN_VALUE;
    private boolean yielded;

    private boolean ownsHold;
    private int idleTicks;
    private boolean handingBack;

    int takeovers;
    long approaches;
    /** Ticks from picking a target to the first write of its approach, last approach. */
    int lastReactionTicks = -1;
    /** Biggest yaw / pitch change between two consecutive tick starts while this was turning. */
    float maxTickYaw;
    float maxTickPitch;
    private float prevTickYaw = Float.NaN;
    private float prevTickPitch = Float.NaN;
    private long pickedAtTick;
    private boolean wroteThisApproach;
    private boolean fromIdle;

    /** Every client tick (START), whatever the aura is doing. {@code point} null = nothing to aim at. */
    public void tick(Minecraft client, Object newKey, Vec3 newPoint, boolean freecamMode) {
        tick(client, newKey, newPoint, freecamMode, false);
    }

    /** {@code looseNow}: nothing to click on this target yet, so it is only followed loosely ({@link #human} only). */
    void tick(Minecraft client, Object newKey, Vec3 newPoint, boolean freecamMode, boolean looseNow) {
        LocalPlayer player = client.player;
        ticks++;
        if (player == null) {
            reset(null);
            return;
        }
        prevTickYawMoved = tickYawMoved;
        prevTickPitchMoved = tickPitchMoved;
        tickYawMoved = 0f;
        tickPitchMoved = 0f;
        if (human) {
            Vec3 pos = player.position();
            boolean was = moving;
            moving = lastTickPos != null && (pos.distanceToSqr(lastTickPos) > 9e-4
                    || newPoint != null && lastTickPoint != null && newPoint.distanceToSqr(lastTickPoint) > 9e-4);
            lastTickPos = pos;
            lastTickPoint = newPoint;
            // The wander while moving: a fifth of a mob's half width seen from here, never under a quarter of a degree.
            float want = 0f;
            if (moving && newPoint != null) {
                double dist = Math.max(0.5, newPoint.distanceTo(player.getEyePosition()));
                want = Mth.clamp((float) (0.22 * Math.toDegrees(Math.atan(0.3 / dist))), 0.25f, 1.0f);
            }
            movingAmp += Mth.clamp(want - movingAmp, -0.08f, 0.08f);
            if (was != moving && !moving) {
                lagEye = null; // standing again: the eye is his own
            }
            boolean wasLoose = loose;
            loose = looseNow && newPoint != null;
            if (loose != wasLoose) {
                looseT0 = ticks;
                if (loose) {
                    ThreadLocalRandom r = ThreadLocalRandom.current();
                    looseAmpYaw = 3f + 3f * r.nextFloat();
                    looseAmpPitch = 1.5f + 1.5f * r.nextFloat();
                    loosePeriodYaw = 43 + r.nextDouble() * 47;
                    loosePeriodPitch = 31 + r.nextDouble() * 40;
                } else if (planned && key != null && key.equals(newKey)) {
                    // Time to click: the hand comes in from wherever the wander left it.
                    planned = false;
                    reactionEnd = ticks + ThreadLocalRandom.current().nextInt(2);
                    pickedAtTick = ticks;
                    fromIdle = false;
                    wroteThisApproach = false;
                }
            }
        }
        float bodyYaw = player.getYRot();
        float bodyPitch = player.getXRot();
        // Per-tick motion (testkit): what the movement packets will show, frames included.
        if (!Float.isNaN(prevTickYaw) && (isTurning() || handingBack)) {
            maxTickYaw = Math.max(maxTickYaw, Math.abs(Mth.wrapDegrees(bodyYaw - prevTickYaw)));
            maxTickPitch = Math.max(maxTickPitch, Math.abs(bodyPitch - prevTickPitch));
        }
        prevTickYaw = bodyYaw;
        prevTickPitch = bodyPitch;

        if (detectMouse(player)) {
            onMouse(player);
        }
        if (ownsHold && !freecamMode) {
            giveBackCamera(player); // Freecam Mode switched off mid-run
        }
        freecam = freecamMode;
        if (ownsHold && ViewFreeze.isHeld()) {
            lastViewYaw = ViewFreeze.viewYaw();
            lastViewPitch = ViewFreeze.viewPitch();
        }

        if (ticks < yieldUntil) {
            // His mouse has it. Keep nothing held and remember nothing to fight over.
            point = null;
            key = null;
            planned = false;
            return;
        }
        if (yielded) {
            yielded = false;
            BloodCampFeature.LOGGER.info("[BloodCampAim] mouse still for {} ticks: aura may take over again", MOUSE_YIELD_TICKS);
        }

        if (newPoint == null) {
            point = null;
            key = null;
            if (!handingBack) {
                planned = false; // (the hand-back's own plan must survive from tick to tick)
            }
            if (ownsHold) {
                if (++idleTicks >= FREECAM_IDLE_TICKS) {
                    handBack(player);
                } else {
                    ViewFreeze.hold(bodyYaw, bodyPitch);
                }
            }
            return;
        }
        idleTicks = 0;
        handingBack = false;
        // Another owner (an auto puzzle, AP3) holds the camera and is turning him: never turn the body under it.
        if (ViewFreeze.isHeld() && !ownsHold) {
            if (key != null) {
                BloodCampFeature.LOGGER.info("[BloodCampAim] another feature holds the camera: aura not turning (target {})", key);
            }
            point = null;
            key = null;
            planned = false;
            return;
        }
        if (freecam && !ownsHold) {
            BloodCampFeature.LOGGER.info("[BloodCampAim] Freecam Mode: camera held at yaw={} pitch={}",
                    String.format(java.util.Locale.ROOT, "%.2f", bodyYaw), String.format(java.util.Locale.ROOT, "%.2f", bodyPitch));
            ViewFreeze.hold(bodyYaw, bodyPitch);
            ownsHold = true;
            lastViewYaw = ViewFreeze.viewYaw();
            lastViewPitch = ViewFreeze.viewPitch();
        } else if (ownsHold) {
            ViewFreeze.hold(bodyYaw, bodyPitch); // renew the lease
        }

        boolean newTarget = key == null || !key.equals(newKey);
        boolean straightOn = key != null && !(key instanceof BloodCampGaze.Idle); // going from one mob to the next, no idle in between
        key = newKey;
        point = newPoint;
        if (newTarget) {
            ThreadLocalRandom r = ThreadLocalRandom.current();
            planned = false;
            followPoint = null;
            reactionEnd = ticks + (straightOn ? 1 + r.nextInt(3) : 3 + r.nextInt(4));
            pickedAtTick = ticks;
            fromIdle = !straightOn;
            wroteThisApproach = false;
            BloodCampFeature.LOGGER.info("[BloodCampAim] new target {}: reaction={} ticks ({}) point={} body yaw={} pitch={}",
                    newKey, (long) (reactionEnd - ticks), straightOn ? "straight on" : "from rest", fmtVec(newPoint),
                    fmt(bodyYaw), fmt(bodyPitch));
        } else if (planned && now(client) >= t2) {
            float[] tgt = angles(player.getEyePosition(), point);
            float off = Math.max(Math.abs(Mth.wrapDegrees(bodyYaw - tgt[0])), Math.abs(bodyPitch - tgt[1]));
            if (off > (loose ? LOOSE_RETARGET_DEGREES : RETARGET_DEGREES)) {
                BloodCampFeature.LOGGER.info("[BloodCampAim] target {} moved {} deg while resting: fresh short approach",
                        key, fmt(off));
                planned = false;
                reactionEnd = ticks + 1 + ThreadLocalRandom.current().nextInt(2);
                pickedAtTick = ticks;
                fromIdle = false;
                wroteThisApproach = false;
            }
        }
        apply(client, now(client));
    }

    /** Every render frame: the same motion at the frame's time, so it is smooth on screen rather than 20 steps a second. */
    public void frame(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null || (point == null && !handingBack)) {
            return;
        }
        if (detectMouse(player)) {
            onMouse(player);
            return;
        }
        apply(client, now(client));
    }

    public boolean isTurning() {
        return point != null;
    }

    boolean ownsCamera() {
        return ownsHold;
    }

    /** World change, feature off, or he left the Blood Room: let go of everything (camera given back under the view). */
    public void reset(LocalPlayer player) {
        if (point != null || ownsHold || handingBack) {
            BloodCampFeature.LOGGER.info("[BloodCampAim] reset: target={} ownsCamera={} handingBack={}", key, ownsHold,
                    handingBack);
        }
        if (ownsHold) {
            if (player != null) {
                giveBackCamera(player);
            } else {
                ownsHold = false;
                ViewFreeze.release();
            }
        }
        point = null;
        key = null;
        planned = false;
        bankActive = false;
        handingBack = false;
        idleTicks = 0;
        followPoint = null;
        lastAppliedYaw = Float.NaN;
        lastAppliedPitch = Float.NaN;
        lagEye = null;
        lastTickPos = null;
        lastTickPoint = null;
        moving = false;
        movingAmp = 0f;
        loose = false;
        flick = false;
    }

    private double now(Minecraft client) {
        double partial = 0.0;
        try {
            partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        } catch (RuntimeException ignored) {
            // no partial tick available: whole ticks
        }
        double t = ticks + Mth.clamp(partial, 0.0, 0.999);
        if (t < lastT) {
            t = lastT; // never run time backward (partial resets at the tick)
        }
        lastT = t;
        return t;
    }

    /** True when something other than this class moved the body (his mouse), or his mouse moved the held view. */
    private boolean detectMouse(LocalPlayer player) {
        if (ownsHold && ViewFreeze.isHeld() && !Float.isNaN(lastViewYaw)) {
            float vy = ViewFreeze.viewYaw();
            float vp = ViewFreeze.viewPitch();
            if (Math.abs(vy - lastViewYaw) > MOUSE_EPSILON || Math.abs(vp - lastViewPitch) > MOUSE_EPSILON) {
                return true;
            }
        }
        if (!Float.isNaN(lastAppliedYaw) && (point != null || handingBack)) {
            return Math.abs(Mth.wrapDegrees(player.getYRot() - lastAppliedYaw)) > MOUSE_EPSILON
                    || Math.abs(player.getXRot() - lastAppliedPitch) > MOUSE_EPSILON;
        }
        return false;
    }

    private void onMouse(LocalPlayer player) {
        if (!yielded) {
            takeovers++;
            BloodCampFeature.LOGGER.info("[BloodCamp] Aura: your mouse moved - aura stands down");
        }
        yielded = true;
        yieldUntil = ticks + MOUSE_YIELD_TICKS;
        if (ownsHold) {
            giveBackCamera(player);
        }
        point = null;
        key = null;
        planned = false;
        bankActive = false;
        handingBack = false;
        lastAppliedYaw = Float.NaN;
        lastAppliedPitch = Float.NaN;
    }

    /** Body straight under the held view, camera released - nothing moves on screen (FreeCam.release's hand-back). */
    private void giveBackCamera(LocalPlayer player) {
        float viewYaw = ViewFreeze.viewYaw();
        float viewPitch = ViewFreeze.viewPitch();
        if (!Float.isNaN(viewYaw)) {
            float yaw = player.getYRot() + Mth.wrapDegrees(viewYaw - player.getYRot());
            player.setYRot(yaw);
            player.setYHeadRot(yaw);
            player.setXRot(Mth.clamp(viewPitch, -90f, 90f));
            float shift = yaw - viewYaw;
            player.yBob += shift;
            player.yBobO += shift;
        }
        ownsHold = false;
        handingBack = false;
        ViewFreeze.release();
        lastViewYaw = Float.NaN;
        lastViewPitch = Float.NaN;
        BloodCampFeature.LOGGER.info("[BloodCampAim] camera given back: body yaw={} pitch={}", fmt(player.getYRot()),
                fmt(player.getXRot()));
    }

    private static String fmt(float f) {
        return String.format(java.util.Locale.ROOT, "%.2f", f);
    }

    private static String fmtVec(Vec3 v) {
        return v == null ? "none" : String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", v.x, v.y, v.z);
    }

    /** Nothing left to aim at in Freecam Mode: turn the body back toward the camera like a hand would, then release. */
    private void handBack(LocalPlayer player) {
        float viewYaw = ViewFreeze.viewYaw();
        float viewPitch = ViewFreeze.viewPitch();
        if (Float.isNaN(viewYaw)) {
            ownsHold = false;
            handingBack = false;
            return;
        }
        ViewFreeze.hold(player.getYRot(), player.getXRot());
        float dy = Mth.wrapDegrees(viewYaw - player.getYRot());
        float dp = viewPitch - player.getXRot();
        if (Math.abs(dy) < 0.4f && Math.abs(dp) < 0.4f) {
            giveBackCamera(player);
            return;
        }
        if (!handingBack) {
            handingBack = true;
            planned = false;
            BloodCampFeature.LOGGER.info("[BloodCampAim] hand-back: turning body {} / {} deg back under the camera",
                    fmt(dy), fmt(dp));
        }
        // Aim at a point straight down the view direction; the same human movement turns the body there.
        Vec3 eye = player.getEyePosition();
        point = null;
        Vec3 viewPoint = eye.add(Vec3.directionFromRotation(viewPitch, viewYaw).scale(10.0));
        Minecraft client = Minecraft.getInstance();
        double t = now(client);
        if (!planned) {
            plan(player, viewPoint, t, true);
        }
        write(player, client, viewPoint, t);
    }

    private void apply(Minecraft client, double t) {
        LocalPlayer player = client.player;
        if (handingBack) {
            float viewYaw = ViewFreeze.viewYaw();
            if (Float.isNaN(viewYaw)) {
                return;
            }
            Vec3 viewPoint = player.getEyePosition().add(
                    Vec3.directionFromRotation(ViewFreeze.viewPitch(), viewYaw).scale(10.0));
            write(player, client, viewPoint, t);
            return;
        }
        if (point == null) {
            return;
        }
        if (!planned) {
            if (bankActive && !bankTurn.settled((t - t0) * 50.0)) {
                writeBank(player, bankAim, t); // rule A: the running turn slows past its peak before a new one starts
                return;
            }
            bankActive = false;
            if (t < reactionEnd) {
                lastAppliedYaw = player.getYRot(); // holding still while reacting
                lastAppliedPitch = player.getXRot();
                return;
            }
            plan(player, point, t, false);
            followPoint = point;
            followT = t;
        }
        // The planned movement is relative to the target point, so a jumping point would jump the body: follow it with
        // a time constant of FOLLOW_TAU_TICKS instead.
        Vec3 aim = follow(point, t);
        float before = player.getYRot();
        if (bankActive) {
            bankAim = aim;
            writeBank(player, aim, t);
        } else {
            write(player, client, aim, t);
        }
        if (t >= t2) {
            maxRestingFrameYaw = Math.max(maxRestingFrameYaw, Math.abs(Mth.wrapDegrees(player.getYRot() - before)));
        }
    }

    private Vec3 follow(Vec3 target, double t) {
        if (followPoint == null) {
            followPoint = target;
            followT = t;
            return target;
        }
        double dt = Math.max(0.0, t - followT);
        followT = t;
        double a = 1.0 - Math.exp(-dt / (loose ? LOOSE_FOLLOW_TAU : human && moving ? MOVING_FOLLOW_TAU : FOLLOW_TAU_TICKS));
        followPoint = followPoint.add(target.subtract(followPoint).scale(a));
        return followPoint;
    }

    /** Rolls one approach from where the body is now to {@code target}. */
    private void plan(LocalPlayer player, Vec3 target, double t, boolean quick) {
        bankActive = false;
        if (humanPaths && !quick && planBank(player, target, t)) {
            return;
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        float[] tgt = angles(lagEye != null ? lagEye : player.getEyePosition(), target);
        e0Yaw = Mth.wrapDegrees(player.getYRot() - tgt[0]);
        e0Pitch = player.getXRot() - tgt[1];
        float d = (float) Math.hypot(e0Yaw, e0Pitch);
        flick = human && !quick && Math.abs(e0Yaw) >= FLICK_DEGREES;
        double dur;
        if (flick) {
            // A flick is quicker than Fitts' law says for a turn this big, and its length varies more.
            double base = (5.0 + d / 30.0) * (0.85 + 0.4 * r.nextDouble()) * slowness;
            double minYaw = 1.81 * Math.abs(e0Yaw) / (FLICK_YAW_CAP * 0.9);
            double minPitch = 1.81 * Math.abs(e0Pitch) / (FLICK_PITCH_CAP * 0.9);
            dur = Math.max(base, Math.max(minYaw, minPitch));
            pitchK = 0.85 * (0.8 + 0.45 * r.nextDouble());
        } else {
            double fitts = (2.5 + 1.6 * (Math.log(1.0 + d / 2.5) / Math.log(2.0))) * (0.85 + 0.3 * r.nextDouble()) * slowness;
            // Stretch so the bell's peak (1.875 x average speed) stays under the per-tick caps, with a margin.
            double minYaw = 1.875 * Math.abs(e0Yaw) / (YAW_CAP * 0.85);
            double minPitch = 1.875 * Math.abs(e0Pitch) / (PITCH_CAP * 0.85);
            dur = Math.max(quick ? 3.0 : 4.0, Math.max(fitts, Math.max(minYaw, minPitch)));
            pitchK = 1.0;
        }
        float roll = r.nextFloat();
        float endFrac;
        if (d < 1.5f || quick) {
            endFrac = 0f;
        } else if (flick) {
            endFrac = roll < 0.7f ? 0.03f + 0.06f * r.nextFloat() : roll < 0.92f ? -(0.02f + 0.03f * r.nextFloat()) : 0f;
        } else if (roll < 0.6f) {
            endFrac = 0.02f + 0.04f * r.nextFloat();   // stops a little short
        } else if (roll < 0.9f) {
            endFrac = -(0.03f + 0.05f * r.nextFloat()); // goes a little past
        } else {
            endFrac = 0f;
        }
        endYaw = e0Yaw * endFrac;
        endPitch = e0Pitch * endFrac;
        float endMag = (float) Math.hypot(endYaw, endPitch);
        float endCap = flick ? 12f : 4f;
        if (endMag > endCap) {
            endYaw *= endCap / endMag;
            endPitch *= endCap / endMag;
        }
        arc = d < 2f ? 0f : (float) ((r.nextBoolean() ? 1 : -1) * (flick ? Math.min(6.0, d * (0.02 + 0.02 * r.nextDouble()))
                : Math.min(3.0, d * (0.015 + 0.035 * r.nextDouble()))));
        t0 = t;
        t1 = t + dur;
        tp = flick && endFrac != 0f ? t1 + 1 + r.nextInt(3) : t1;
        t2 = endFrac == 0f ? t1 : tp + (flick ? 3 : 2) + r.nextInt(3);
        tremorPhaseA = r.nextDouble() * Math.PI * 2;
        tremorPhaseB = r.nextDouble() * Math.PI * 2;
        tremorPeriodA = 13 + r.nextDouble() * 10;
        tremorPeriodB = 21 + r.nextDouble() * 12;
        tremorAmp = 0.06f + 0.1f * r.nextFloat();
        planned = true;
        approaches++;
        if (flick) {
            flicks++;
            lastFlickTicks = t2 - t0;
        }
        BloodCampFeature.LOGGER.info("[BloodCampAim] approach #{}{}: error yaw={} pitch={} dist={} deg, duration={} ticks, "
                        + "end={} ({}), arc={} target={}", approaches, quick ? " (hand-back)" : flick ? " (flick)" : "", fmt(e0Yaw),
                fmt(e0Pitch), fmt(d), String.format(java.util.Locale.ROOT, "%.1f", dur),
                String.format(java.util.Locale.ROOT, "%.3f", endFrac),
                endFrac > 0 ? "short" : endFrac < 0 ? "past" : "exact", fmt(arc), fmtVec(target));
        if (!quick && fromIdle) {
            lastReactionTicks = (int) (ticks - pickedAtTick); // a turn started from rest (the testkit reads it)
        }
    }

    /** The planned error from the target at time {@code t}, into {@link #errYaw} / {@link #errPitch}. */
    private void error(double t) {
        if (t <= t0) {
            errYaw = e0Yaw;
            errPitch = e0Pitch;
            return;
        }
        if (t < t1) {
            double tau = (t - t0) / (t1 - t0);
            // A flick peaks early and tails off (tau^0.85); its pitch runs on its own clock.
            double ty = flick ? Math.pow(tau, 0.85) : tau;
            float s = (float) minJerk(ty);
            float sp = flick ? (float) minJerk(Math.pow(tau, pitchK)) : s;
            float ey = e0Yaw + (endYaw - e0Yaw) * s;
            float ep = e0Pitch + (endPitch - e0Pitch) * sp;
            float d = (float) Math.hypot(e0Yaw, e0Pitch);
            if (d > 1e-3f && arc != 0f) {
                float side = (float) (arc * Math.sin(Math.PI * ty));
                ey += -e0Pitch / d * side;
                ep += e0Yaw / d * side;
            }
            errYaw = ey;
            errPitch = ep;
            return;
        }
        if (t < tp) {
            errYaw = endYaw; // the pause before a flick's correction
            errPitch = endPitch;
            return;
        }
        if (t < t2) {
            float s = (float) minJerk((t - tp) / (t2 - tp));
            errYaw = endYaw * (1 - s);
            errPitch = endPitch * (1 - s);
            return;
        }
        // Resting on target: a slow drift, never more than a few tenths (more while he or the mob moves: movingAmp).
        double since = t - t2;
        float ramp = (float) Math.min(1.0, since / 6.0);
        float amp = (tremorAmp + movingAmp) * ramp;
        errYaw = (float) (amp * (Math.sin(tremorPhaseA + since * 2 * Math.PI / tremorPeriodA)
                + 0.5 * Math.sin(tremorPhaseB + since * 2 * Math.PI / tremorPeriodB)));
        errPitch = (float) (amp * 0.6f * Math.sin(tremorPhaseB + since * 2 * Math.PI / tremorPeriodA));
        if (loose) {
            // Nothing to click yet: the look sits near it and wanders a few degrees, as eyes do while waiting.
            double ls = Math.max(0.0, t - Math.max(t2, looseT0));
            float k = (float) Math.min(1.0, ls / 10.0);
            errYaw += (float) (k * looseAmpYaw * Math.sin(tremorPhaseA + ls * 2 * Math.PI / loosePeriodYaw));
            errPitch += (float) (k * looseAmpPitch * Math.sin(tremorPhaseB + ls * 2 * Math.PI / loosePeriodPitch));
        }
    }

    /** Human Turn Paths: one aim-bank path from where the body is now to {@code target}; false = use the formula. */
    private boolean planBank(LocalPlayer player, Vec3 target, double t) {
        TurnBank bank = TurnBank.get();
        Vec3 eye = player.getEyePosition();
        float[] tgt = angles(eye, target);
        float ey = Mth.wrapDegrees(player.getYRot() - tgt[0]);
        float ep = player.getXRot() - tgt[1];
        double dpc = gcd(Minecraft.getInstance());
        // The target's width: a blood mob's half width plus the aim test's margin, seen from here.
        double width = 2 * Math.toDegrees(Math.atan2(BANK_TARGET_HALF_WIDTH, Math.max(0.5, eye.distanceTo(target))));
        // The turn is (-ey, -ep); its direction: 0 = right (yaw up), 90 = up (pitch down).
        int i = bank == null ? -1 : bank.pick(Math.hypot(ey, ep), Math.toDegrees(Math.atan2(ep, -ey)), width, dpc,
                ThreadLocalRandom.current());
        if (i < 0 || !loadBankTurn(bank, i, -ey, -ep)) {
            bankFallbacks++;
            return false;
        }
        bankLook.begin(player.getYRot(), player.getXRot(), dpc);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        e0Yaw = ey;
        e0Pitch = ep;
        endYaw = 0f;
        endPitch = 0f;
        arc = 0f;
        t0 = t;
        t1 = t + bankTurn.duration() / 50.0;
        t2 = t1;
        tremorPhaseA = r.nextDouble() * Math.PI * 2;
        tremorPhaseB = r.nextDouble() * Math.PI * 2;
        tremorPeriodA = 13 + r.nextDouble() * 10;
        tremorPeriodB = 21 + r.nextDouble() * 12;
        tremorAmp = 0.06f + 0.1f * r.nextFloat();
        flick = false;
        planned = true;
        bankActive = true;
        bankAim = target;
        approaches++;
        bankTurns++;
        BloodCampFeature.LOGGER.info("[BloodCampAim] approach #{} (turn path {}): error yaw={} pitch={} dist={} deg, width={} deg,"
                        + " {} ms, target={}", approaches, i, fmt(e0Yaw), fmt(e0Pitch), fmt((float) Math.hypot(ey, ep)),
                fmt((float) width), (int) bankTurn.duration(), fmtVec(target));
        if (fromIdle) {
            lastReactionTicks = (int) (ticks - pickedAtTick);
        }
        return true;
    }

    private boolean loadBankTurn(TurnBank bank, int i, double dyaw, double dpitch) {
        if (bankTurn == null) {
            bankTurn = new BankTurn(bank.maxSamples());
        }
        return bankTurn.load(bank, i, dyaw, dpitch);
    }

    /** Half the width (blocks) a bank turn aims to land inside: a blood mob's 0.3 plus the aim test's 0.1. */
    private static final double BANK_TARGET_HALF_WIDTH = 0.4;

    /**
     * The bank approach at time {@code t}: the path's offset (plus, once it has ended, the resting drift) relative to the
     * followed target, sent as whole mouse counts from the turn's start ({@link CountLook}). No allocation.
     */
    private void writeBank(LocalPlayer player, Vec3 target, double t) {
        double dx = target.x - player.getX();
        double dyy = target.y - player.getEyeY();
        double dz = target.z - player.getZ();
        double tgtYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double tgtPitch = Mth.clamp(-Math.toDegrees(Math.atan2(dyy, Math.sqrt(dx * dx + dz * dz))), -90.0, 90.0);
        bankTurn.at((t - t0) * 50.0);
        double ey = e0Yaw + bankTurn.yaw();
        double ep = e0Pitch + bankTurn.pitch();
        if (t > t2) {
            double since = t - t2;
            double ramp = Math.min(1.0, since / 6.0);
            ey += tremorAmp * ramp * (Math.sin(tremorPhaseA + since * 2 * Math.PI / tremorPeriodA)
                    + 0.5 * Math.sin(tremorPhaseB + since * 2 * Math.PI / tremorPeriodB));
            ep += tremorAmp * 0.6 * ramp * Math.sin(tremorPhaseB + since * 2 * Math.PI / tremorPeriodA);
        }
        double wantPitch = Mth.clamp(tgtPitch + ep, -90.0, 90.0);
        bankLook.to(Mth.wrapDegrees(tgtYaw + ey - bankLook.startYaw()), wantPitch - bankLook.startPitch());
        if (bankLook.stepX() != 0 || bankLook.stepY() != 0) {
            float prevYaw = player.getYRot();
            float prevPitch = player.getXRot();
            float yaw = (float) bankLook.yaw(); // the start's running yaw plus counts: never wrapped
            player.setYRot(yaw);
            player.setYHeadRot(yaw);
            player.setXRot((float) bankLook.pitch());
            wroteThisApproach = true;
            bankFrames++;
            double cy = (yaw - prevYaw) / bankLook.dpc();
            double cp = (player.getXRot() - prevPitch) / bankLook.dpc();
            if (Math.abs(cy - Math.rint(cy)) > 0.02
                    || (Math.abs(player.getXRot()) < 89.9f && Math.abs(cp - Math.rint(cp)) > 0.02)) {
                bankOffGrid++;
            }
        }
        lastAppliedYaw = player.getYRot();
        lastAppliedPitch = player.getXRot();
    }

    private void write(LocalPlayer player, Minecraft client, Vec3 target, double t) {
        Vec3 eye = player.getEyePosition();
        if (human && moving) {
            // His own walking is followed a moment late, like a hand does, never cancelled exactly.
            if (lagEye == null) {
                lagEye = eye;
            } else {
                double a = 1.0 - Math.exp(-Math.max(0.0, t - lagEyeT) / EYE_LAG_TAU);
                lagEye = lagEye.add(eye.subtract(lagEye).scale(a));
            }
            lagEyeT = t;
            eye = lagEye;
        }
        float[] tgt = angles(eye, target);
        error(t);
        float wantYaw = tgt[0] + errYaw;
        float wantPitch = Mth.clamp(tgt[1] + errPitch, -90f, 90f);
        float curYaw = player.getYRot();
        float curPitch = player.getXRot();
        double gcd = gcd(client);
        double dy = Mth.wrapDegrees(wantYaw - curYaw);
        double dp = wantPitch - curPitch;
        // A frame can never carry more than a tick's cap (a lag spike must not turn into one big jump).
        dy = Mth.clamp(dy, -YAW_CAP, YAW_CAP);
        dp = Mth.clamp(dp, -PITCH_CAP, PITCH_CAP);
        if (human) {
            // ...and a whole tick's frames together never more than the cap, nor much more than the tick before.
            double roomYaw = Math.max(0.0, Math.min(flick ? FLICK_YAW_CAP : YAW_CAP, prevTickYawMoved + YAW_ACCEL) - tickYawMoved);
            double roomPitch = Math.max(0.0, Math.min(flick ? FLICK_PITCH_CAP : PITCH_CAP, prevTickPitchMoved + PITCH_ACCEL) - tickPitchMoved);
            dy = Mth.clamp(wantYawStep(wantYaw, curYaw), -roomYaw, roomYaw);
            dp = Mth.clamp(wantPitch - curPitch, -roomPitch, roomPitch);
        }
        dy = Math.round(dy / gcd) * gcd;
        dp = Math.round(dp / gcd) * gcd;
        if (dy != 0.0 || dp != 0.0) {
            float yaw = (float) (curYaw + dy); // running yaw + a delta: never wrapped
            player.setYRot(yaw);
            player.setYHeadRot(yaw);
            player.setXRot(Mth.clamp((float) (curPitch + dp), -90f, 90f));
            wroteThisApproach = true;
            tickYawMoved += (float) Math.abs(dy);
            tickPitchMoved += (float) Math.abs(dp);
        }
        lastAppliedYaw = player.getYRot();
        lastAppliedPitch = player.getXRot();
    }

    private static double wantYawStep(float wantYaw, float curYaw) {
        return Mth.wrapDegrees(wantYaw - curYaw);
    }

    /** The longest {@link #plan} can make a turn of this error (its Fitts' time at +15%, or the cap stretch), ticks. */
    static double maxTurnTicks(float errYaw, float errPitch) {
        float d = (float) Math.hypot(errYaw, errPitch);
        double fitts = (2.5 + 1.6 * (Math.log(1.0 + d / 2.5) / Math.log(2.0))) * 1.15;
        double minYaw = 1.875 * Math.abs(errYaw) / (YAW_CAP * 0.85);
        double minPitch = 1.875 * Math.abs(errPitch) / (PITCH_CAP * 0.85);
        return Math.max(4.0, Math.max(fitts, Math.max(minYaw, minPitch)));
    }

    static double minJerk(double tau) {
        double x = Mth.clamp(tau, 0.0, 1.0);
        return x * x * x * (10 - 15 * x + 6 * x * x);
    }

    /** {yaw, pitch} from {@code eye} to {@code p} (vanilla's convention; the yaw is a direction, compared wrapped). */
    static float[] angles(Vec3 eye, Vec3 p) {
        Vec3 d = p.subtract(eye);
        double h = Math.sqrt(d.x * d.x + d.z * d.z);
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, h));
        return new float[]{yaw, Mth.clamp(pitch, -90f, 90f)};
    }

    /** Degrees per mouse count at his sensitivity (same as Auto Puzzles' HumanLook). */
    static double gcd(Minecraft client) {
        double s = 0.5;
        try {
            s = client.options.sensitivity().get();
        } catch (RuntimeException ignored) {
            // keep the default
        }
        double f = s * 0.6 + 0.2;
        return f * f * f * 8.0 * 0.15;
    }
}
