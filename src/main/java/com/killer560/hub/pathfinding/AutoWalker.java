package com.killer560.hub.pathfinding;

import com.killer560.hub.util.HeldKeys;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModSounds;
import com.killer560.hub.util.ServerCorrections;
import com.killer560.hub.util.ViewFreeze;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import com.killer560.hub.compat.McCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Walks the computed path. CHEAT BUILD ONLY. Movement is discrete key presses only: a {@code KeyboardInput#tick}
 * mixin replaces the player's {@code Input} record; nothing writes a position or a velocity.
 * <p>
 * <b>Free camera</b>: for the whole session the camera is held on its own view with {@code util/ViewFreeze} while the
 * walker turns the real body ({@link WalkCamera}). A movement key, Escape, the chat key, the Emergency Cancel Key
 * ({@code macrostop/MacroStop}) or its own Start/Stop key ({@code PathStopKeyMixin}) stops it; a screen opening ends
 * it too. At the end the body is turned back under the view so nothing on screen jumps.
 * <p>
 * <b>Keys from a model</b> ({@link WalkPhysics}): every tick each of the nine key combinations (and sprint) is played
 * one move ahead with his real speed attribute, friction, momentum and air control, and the one landing closest to the
 * wanted velocity is pressed. The wanted speed is capped so the slide or airborne arc still stops at the soul, and
 * slows for every corner in proportion to its sharpness.
 * <p>
 * <b>Back onto the route</b> ({@link LocalPlanner}): in water or lava, fallen below the route, knocked off it, or with
 * no straight walk onto it for a moment, he plans a short way back over the loaded blocks and follows it; with no way
 * at all {@link #needsEscape} hands over to the runner's etherwarp / Ender Pearl escape, or the soul is skipped.
 * <p>
 * Failsafes stop the session with the alarm: a world change or disconnect. Damage, knockback and death are not stops;
 * a server correction or server-set rotation is reported and the walk carries on.
 */
public final class AutoWalker {

    private static final double[] CARROT_TRIES = {8.0, 6.0, 4.5, 3.2, 2.2, 1.4};
    /** No progress for this many client ticks (50 = 2.5 s at 20 tps) is stuck. Counted in ticks, not wall time, so a slow client does not call a climb stuck. */
    private static final long STUCK_TICKS = 50L;
    /** Client ticks of this session (the stuck clocks count these). */
    private static long walkerTicks;
    private static final double STUCK_PROGRESS = 1.0;
    /** A server move larger than this is a teleport (warp, pad), which NavigationManager re-plans on - not a correction. */
    private static final double CORRECTION_MAX_BLOCKS = 8.0;
    /** A server velocity this strong away from a jump pad is knockback. */
    private static final double KNOCKBACK_MIN = 0.25;
    private static final int WALL_TICKS_BEFORE_SIDESTEP = 4;
    private static final int SIDESTEP_TICKS = 9;
    private static final int BACKOFF_TICKS = 6;
    /** How far short of the soul (feet to its center) the walk aims to come to rest - inside the 3.0 click reach. */
    static final double STOP_SHORT = 1.6;
    /** A turn of less than this along the path is not slowed for. */
    private static final double CORNER_MIN_DEG = 25.0;
    /** Ticks with no straight walk onto the route before a way back is planned. */
    private static final int BLOCKED_TICKS_BEFORE_RESCUE = 8;
    /** This far below the route's next point (feet) is "fallen off". */
    private static final double FALLEN_BELOW = 2.2;
    private static final int MAX_RESCUES_PER_TARGET = 8;

    private static volatile boolean sessionActive;
    private static int positionPacketsSeen;
    private static boolean walking;
    private static boolean mixinApplied;
    private static boolean fallbackKeyHeld;

    private static boolean wantForward;
    private static boolean wantBack;
    private static boolean wantLeft;
    private static boolean wantRight;
    private static boolean wantJump;
    private static boolean wantSprint;
    private static boolean wantSneak;
    /** The runner clicks a soul from a ladder: sneak holds him there (vanilla stops the slide down while sneaking). */
    private static boolean ladderHold;
    private static int crouchTicks;
    private static int controlledJumps;
    private static int jumpReplans;
    /** The jump height the current way back / approach was planned with (NaN: none). */
    private static double plannedJump = Double.NaN;
    private static boolean noCarrot;
    /** The key combination pressed last tick (index into {@link WalkPhysics#KEYS}), for the switch penalty. */
    private static int lastCombo;

    private static int wallTicks;
    private static int sidestepTicks;
    private static int sidestepDir;
    private static int backoffTicks;
    private static boolean climbing;

    private static double bestRemaining = Double.MAX_VALUE;
    private static long bestRemainingAtMs;
    private static boolean stuck;
    private static int lastHurtTime;
    private static String stopReason;
    private static volatile Vec3 pendingMotion;
    /** Whether this session holds the camera (Auto Walk on). */
    private static boolean viewHeld;

    private static List<Vec3> rescuePath;
    private static int rescueIndex;
    private static String rescueWhy = "";
    private static int rescuesForTarget;
    private static Vec3 rescueTarget;
    private static int blockedTicks;
    private static int rescueCooldown;
    private static double rescueBest;
    private static long rescueBestAtMs;
    private static boolean needsEscape;
    private static String escapeWhy = "";
    /** The failure happened ON the route (or beside the soul): walking it again after a warp ends the same way. */
    private static boolean escapeRepeats;

    /** Testkit counters. */
    private static int jumpsPressed;
    private static int sidesteps;
    private static int climbTicks;
    private static int failsafes;
    private static String lastFailsafe = "";
    private static int rescuesPlanned;
    private static int rescuesDone;
    private static String lastRescue = "";

    private AutoWalker() {
    }


    /** Starts watching for player input / damage; call before {@link #setWalking}. */
    public static void startSession() {
        sessionActive = true;
        positionPacketsSeen = ServerCorrections.packetCount();
        noCarrot = false;
        stuck = false;
        stopReason = null;
        pendingMotion = null;
        clearKeys();
        wallTicks = 0;
        sidestepTicks = 0;
        backoffTicks = 0;
        climbing = false;
        bestRemaining = Double.MAX_VALUE;
        bestRemainingAtMs = walkerTicks;
        WalkCamera.clear();
        respawning = false;
        graceUntilMs = 0L;
        repathOnGround = false;
        clearRescueState();
        rescuesForTarget = 0;
        rescueTarget = null;
        LocalPlayer player = Minecraft.getInstance().player;
        lastHurtTime = player == null ? 0 : player.hurtTime;
        viewHeld = false;
        if (player != null && PathfindingConfig.getInstance().isAutoWalk() && PathfindingConfig.getInstance().isFreecam()) {
            viewHeld = true;
            ViewFreeze.hold(player.getYRot(), Mth.clamp(player.getXRot(), -90f, 90f));
        }
    }

    public static void endSession(String reason) {
        sessionActive = false;
        ladderHold = false;
        setWalking(false);
        clearKeys();
        WalkCamera.clear();
        clearRescueState();
        releaseView();
        stopReason = reason;
    }

    /** The body back under the view he is looking at, then the camera let go: nothing on screen moves. */
    private static void releaseView() {
        if (!viewHeld) return;
        viewHeld = false;
        LocalPlayer player = Minecraft.getInstance().player;
        float viewYaw = ViewFreeze.viewYaw();
        float viewPitch = ViewFreeze.viewPitch();
        if (player != null && !Float.isNaN(viewYaw)) {
            float yaw = player.getYRot() + Mth.wrapDegrees(viewYaw - player.getYRot());
            player.setYRot(yaw);
            player.setYHeadRot(yaw);
            player.setXRot(Mth.clamp(viewPitch, -90f, 90f));
            float shift = yaw - viewYaw;
            player.yBob += shift;
            player.yBobO += shift;
        }
        ViewFreeze.release();
    }

    public static boolean isSessionActive() { return sessionActive; }

    /** True while this session holds the free camera. */
    public static boolean holdsView() { return sessionActive && viewHeld; }

    public static String stopReason() { return stopReason; }

    /** Driving the player right now (the mixin asks this). */
    public static boolean isDriving() {
        return sessionActive && (walking || ladderHold) && !noCarrot && !respawning && PathfindingConfig.getInstance().isAutoWalk();
    }

    public static boolean wantForward() { return wantForward; }

    public static boolean wantBack() { return wantBack; }

    public static boolean wantLeft() { return wantLeft; }

    public static boolean wantRight() { return wantRight; }

    public static boolean wantJump() { return wantJump; }

    public static boolean wantSprint() { return wantSprint; }

    /** Sneak (crouch) this tick: under a 1.5-high ceiling, or to stop on a narrow spot without stepping off it. */
    public static boolean wantSneak() { return wantSneak; }

    /** Testkit: ticks the walker held sneak. */
    public static int crouchTicks() { return crouchTicks; }

    /** Testkit: controlled jumps (a jump with height to spare, steered in the air onto its cell). */
    public static int controlledJumps() { return controlledJumps; }

    /** Testkit: plans made again because his jump changed (Jump Boost on or off). */
    public static int jumpReplans() { return jumpReplans; }

    /** Hold still on a ladder (sneak) while not walking; cleared when walking starts again or the session ends. */
    static void holdOnLadder() { ladderHold = true; }

    public static void setWalking(boolean value) {
        if (value) ladderHold = false;
        if (walking == value) return;
        walking = value;
        noCarrot = false;
        if (!value) {
            clearKeys();
            releaseFallbackKey();
        }
        bestRemaining = Double.MAX_VALUE;
        bestRemainingAtMs = walkerTicks;
    }

    /** Forget the last applied rotation after a server-driven one (the etherwarp teleport reply). */
    public static void rebaseCamera() { WalkCamera.rebase(); }

    public static void clearStuck() {
        stuck = false;
        bestRemaining = Double.MAX_VALUE;
        bestRemainingAtMs = walkerTicks;
    }

    /** A new soul (or a fresh route): the rescue budget starts over. */
    static void newTarget() {
        rescuesForTarget = 0;
        clearRescueState();
        clearStuck();
    }

    /** A key he pressed, from {@code PathStopKeyMixin} (no screen open): only the Start/Stop key matters here; other stops are {@code macrostop/MacroStop}'s rule. */
    public static void onPlayerInput(int keyCode) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || McCompat.screen(Minecraft.getInstance()) != null) {
            return; // a key typed into chat or a menu is not his input to the world
        }
        if (keyCode == PathfindingConfig.getInstance().getResumeKeyCode()) {
            PathfindingFeature.onStartKey();
        }
    }

    public static void onMixinApplied() { mixinApplied = true; }

    public static boolean mixinApplied() { return mixinApplied; }

    /** From {@code PathMotionPacketMixin}: the server set the local player's velocity. Netty-safe (main thread). */
    public static void onServerMotion(Vec3 motion) {
        if (sessionActive) {
            pendingMotion = motion;
        }
    }


    private static int damageHits;
    /** How long after a death a server teleport is the respawn, not a correction or a staff check. */
    private static final long RESPAWN_GRACE_MS = 15_000L;
    /** A respawn that never shows a teleport still resumes after this. */
    private static final long RESPAWN_FALLBACK_MS = 3_000L;
    /** Hypixel's death line ("â˜  You died."): a Skyblock death has no death screen and no 0 health, just this line and a teleport. Anchored on the line start, which no player's chat can produce. */
    private static final java.util.regex.Pattern HYPIXEL_DEATH =
            java.util.regex.Pattern.compile("^\\s?☠ You [A-Za-z0-9 ',.()-]{1,80}$");

    /** Waiting for the respawn after a death: no driving, no stuck count, server moves are the respawn. */
    private static boolean respawning;
    private static long diedAtMs;
    private static boolean respawnTeleportSeen;
    private static LocalPlayer playerAtDeath;
    /** Until then a server teleport is still the death's respawn, never a correction or a staff check. */
    private static long graceUntilMs;
    private static boolean repathOnGround;
    private static int deaths;
    private static int knockbacks;
    private static boolean chatSubscribed;
    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-pathfinding");

    /** From {@code PathMotionPacketMixin}, main thread: the server says he died. */
    public static void onServerDeath() { onDeath("death packet"); }

    /** Hypixel's death chat line (see {@link #HYPIXEL_DEATH}). */
    private static void onChat(net.minecraft.network.chat.Component message) {
        if (!sessionActive) {
            return; // every chat line passes here; onDeath ignores one outside a session anyway
        }
        String plain = com.killer560.hub.util.ChatObserver.strip(message).trim();
        if (HYPIXEL_DEATH.matcher(plain).matches()) {
            Minecraft.getInstance().execute(() -> onDeath("death message"));
        }
    }

    /** Subscribes the Hypixel death-line listener once (from {@code PathfindingFeature.register}). */
    static void register() {
        if (!chatSubscribed) {
            chatSubscribed = true;
            com.killer560.hub.util.ChatObserver.subscribe(AutoWalker::onChat);
            // A movement key, Escape, the chat key or the Emergency Cancel Key stops it; any other key or a click does not.
            com.killer560.hub.macrostop.MacroStop.register("Auto Fairy Souls",
                    com.killer560.hub.macrostop.MacroStop.Kind.MOVEMENT, () -> sessionActive && (viewHeld || PathfindingConfig.getInstance().isAutoWalk()),
                    why -> stop("you pressed " + why));
        }
    }

    /** A death: nothing is driven until the respawn; the respawn teleport (and rotation) is neither a correction nor a staff check; then the path is planned again from the respawn point. */
    private static void onDeath(String how) {
        if (!sessionActive) return;
        long now = System.currentTimeMillis();
        if (respawning && now - diedAtMs < 2_000L) {
            return; // the packet and the chat line of one death
        }
        deaths++;
        respawning = true;
        respawnTeleportSeen = false;
        diedAtMs = now;
        graceUntilMs = now + RESPAWN_GRACE_MS;
        playerAtDeath = Minecraft.getInstance().player;
        clearKeys();
        releaseFallbackKey();
        clearRescueState();
        WalkCamera.rebase();
        LOGGER.info("[AutoWalker] died ({}) - waiting for the respawn, then re-pathing", how);
    }

    /** Dead and waiting, or inside the grace after the respawn (the world-change hook and the testkit ask). */
    public static boolean inDeathGrace() { return sessionActive && (respawning || System.currentTimeMillis() < graceUntilMs); }

    /** The respawn is done: a fresh start for the path, the camera and the stuck clock. */
    private static void resumeAfterRespawn(LocalPlayer player, String why) {
        respawning = false;
        settleTicks = RESPAWN_SETTLE_TICKS;
        graceUntilMs = Math.max(graceUntilMs, System.currentTimeMillis() + 2_000L);
        lastHurtTime = player.hurtTime;
        WalkCamera.rebase();
        clearStuck();
        NavigationManager.recalculate(true);
        LOGGER.info("[AutoWalker] respawned ({}) - re-pathing from {}", why, player.blockPosition());
    }

    private static void stop(String reason) {
        endSession(reason);
        AutoSoulRunner.onWalkerStopped(reason);
    }

    /** A failsafe stop: the alarm plays and the chat line says why. */
    static void failsafe(String reason) {
        failsafes++;
        lastFailsafe = reason;
        ModSounds.playCorrectionAlarm();
        stop("failsafe: " + reason);
    }


    /** Per render frame: the body's turn (see {@link WalkCamera}). */
    public static void frame() {
        if (sessionActive) {
            // Still while waiting after a teleport: a look-only packet then draws GrimAC NoFall after a respawn.
            WalkCamera.frame(EtherwarpHopper.isBusy() || respawning || settleTicks > 0);
        }
    }

    /** Called every client tick (START, before the player's own tick reads the input). */
    public static void tick(Minecraft client) {
        if (!sessionActive) {
            releaseFallbackKey();
            return;
        }
        walkerTicks++;
        LocalPlayer player = client.player;
        PathfindingConfig cfg = PathfindingConfig.getInstance();
        if (AutoSoulRunner.isWarping()) {
            // The runner's warp back to the island's spawn: the server switch, loading screen and teleport are the warp, not a failsafe, screen or correction.
            clearKeys();
            releaseFallbackKey();
            positionPacketsSeen = ServerCorrections.packetCount();
            WalkCamera.rebase();
            if (viewHeld && player != null) {
                ViewFreeze.hold(player.getYRot(), player.getXRot());
            }
            return;
        }
        if (player == null || client.level == null) {
            failsafe("disconnected or left the world");
            return;
        }
        if (settleTicks > 0) {
            // Another teleport while waiting starts the wait over.
            settleTicks = positionPacketsSeen == ServerCorrections.packetCount() ? settleTicks - 1 : Math.max(settleTicks - 1, SETTLE_TICKS);
            clearKeys();
            releaseFallbackKey();
            positionPacketsSeen = ServerCorrections.packetCount();
            if (viewHeld) {
                ViewFreeze.hold(player.getYRot(), player.getXRot());
            }
            return;
        }
        if (viewHeld) {
            // The free camera's lease, renewed every tick (it lapses on its own if this stops).
            ViewFreeze.hold(player.getYRot(), player.getXRot());
        }
        if (player.isDeadOrDying()) {
            onDeath("0 health");
        }
        int packets = ServerCorrections.packetCount();
        boolean serverMoved = packets != positionPacketsSeen;
        if (respawning) {
            // Dead: nothing is driven. A vanilla death shows the death screen until respawn; Hypixel's never does (its respawn is a teleport). Either, or a few seconds, ends the wait.
            positionPacketsSeen = packets;
            clearKeys();
            WalkCamera.rebase();
            if (serverMoved) {
                respawnTeleportSeen = true;
            }
            boolean newPlayer = player != playerAtDeath;
            if (!player.isDeadOrDying() && player.getHealth() > 0f && !com.killer560.hub.util.ModScreens.blocksRoute(client)
                    && (newPlayer || respawnTeleportSeen || System.currentTimeMillis() - diedAtMs > RESPAWN_FALLBACK_MS)) {
                resumeAfterRespawn(player, newPlayer ? "new player" : respawnTeleportSeen ? "respawn teleport" : "timeout");
            }
            return;
        }
        if (com.killer560.hub.util.ModScreens.blocksRoute(client)) {
            stop("a screen opened");
            return;
        }
        Vec3 motion = pendingMotion;
        pendingMotion = null;
        boolean knocked = motion != null && !EtherwarpHopper.isBusy() && !EnderPearlHopper.isBusy()
                && motion.horizontalDistance() + Math.max(0.0, motion.y - 0.42) > KNOCKBACK_MIN
                && !nearJumpPad(player.position());
        if (knocked) {
            // Keep working if knocked back: plan again from the new spot, now and once more on landing.
            knockbacks++;
            lastHurtTime = player.hurtTime;
            clearStuck();
            clearRescueState();
            repathOnGround = true;
            NavigationManager.recalculate(true);
            LOGGER.info(String.format(Locale.US, "[AutoWalker] knocked back (speed %.2f) - re-pathing", motion.length()));
        } else if (player.hurtTime > lastHurtTime) {
            // Plain damage (no knockback) is not a stop either; counted and logged, never said.
            lastHurtTime = player.hurtTime;
            damageHits++;
            LOGGER.info("[AutoWalker] took damage with no knockback - carrying on");
        } else {
            lastHurtTime = player.hurtTime;
        }
        if (repathOnGround && player.onGround()) {
            repathOnGround = false;
            NavigationManager.recalculate(true);
        }
        if (serverMoved) {
            positionPacketsSeen = packets;
            // Wherever the server put him, progress is measured from here, so a displacement is not read as "stuck" later.
            clearStuck();
            double moved = ServerCorrections.lastMoveDistance();
            float turned = ServerCorrections.lastRotationChange();
            WalkCamera.rebase();
            if (System.currentTimeMillis() < graceUntilMs) {
                // A late respawn teleport (or its rotation): the death's, not a correction or a staff check.
                NavigationManager.recalculate(true);
                LOGGER.info("[AutoWalker] server move of {} blocks inside the respawn grace - not a correction", moved);
                // A teleport landing like any other: no key yet (see acceptServerMoves).
                settleTicks = RESPAWN_SETTLE_TICKS;
                clearKeys();
                releaseFallbackKey();
                return;
            } else if (!EtherwarpHopper.isBusy() && !EnderPearlHopper.isBusy()) {
                if (moved <= CORRECTION_MAX_BLOCKS && moved >= ServerCorrections.MIN_MOVE_BLOCKS) {
                    // A correction never stops anything: chat line + alarm, the path is planned again from where the server put him.
                    if (ServerCorrections.lastMoveOwn()) {
                        LOGGER.info("[AutoWalker] his own item's teleport ({} blocks) - carrying on from here", moved);
                    } else {
                        ServerCorrections.report("Auto Fairy Souls", "- carrying on from here", moved);
                    }
                    clearRescueState();
                    NavigationManager.recalculate(true);
                } else if (moved < ServerCorrections.MIN_MOVE_BLOCKS && turned >= 1.0f) {
                    // A rotation the server set without moving him - what a staff check looks like. Same rule:
                    // reported loudly, never a stop.
                    ServerCorrections.reportEvent("Auto Fairy Souls", String.format(Locale.US,
                            "the server turned your camera %.0f degrees (possible staff check) - carrying on", turned));
                }
            }
        }
        if (!walking || !cfg.isAutoWalk()) {
            clearKeys();
            // Clicking a soul from a ladder: with no key down he slides off its reach before the look is set.
            wantSneak = ladderHold && cfg.isAutoWalk() && player.onClimbable() && !player.onGround();
            if (wantSneak && !mixinApplied) {
                HeldKeys.press(client.options.keyShift, true);
                fallbackKeyHeld = true;
            } else if (!wantSneak) {
                releaseFallbackKey();
            }
            return;
        }

        drive(client, player, cfg);
        keepLadderOutOfWater(client.level, player);
        endSprintBeforeTheStop(player);
        if (!mixinApplied) {
            HeldKeys.set(client, wantForward, wantBack, wantLeft, wantRight, wantJump, wantSneak, wantSprint);
            fallbackKeyHeld = true;
        }
        checkStuck(player);
    }

    private static void drive(Minecraft client, LocalPlayer player, PathfindingConfig cfg) {
        finalApproach = false;
        Level level = client.level;
        Vec3 pos = player.position();
        double jumpH = WalkTerrain.jumpHeight(player);
        clearKeys();
        if (rescueCooldown > 0) {
            rescueCooldown--;
        }
        if (needsEscape) {
            return; // nothing to walk to: the runner escapes with a tool or skips the soul
        }
        if (rescuePath != null) {
            driveRescue(level, player, pos, jumpH);
            return;
        }
        Vec3 carrot = chooseCarrot(level, pos, jumpH);
        if (carrot == null) {
            noCarrot = true;
            releaseFallbackKey();
            return;
        }
        noCarrot = false;
        Vec3 far = NavigationManager.pointAhead(pos, 3.0);
        double dx = carrot.x - pos.x;
        double dz = carrot.z - pos.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        // Straight below the carrot (the foot of a climb) the direction is noise: hold the current aim.
        float yaw = horizontal < 0.6 ? (WalkCamera.isActive() ? WalkCamera.targetYaw() : player.getYRot())
                : (float) -Math.toDegrees(Math.atan2(dx, dz));
        // A natural walking look: about chest height on the carrot, a little down, never staring at the sky.
        double dy = carrot.y + 1.1 - player.getEyeY();
        float pitch = (float) Mth.clamp(-Math.toDegrees(Math.atan2(dy, Math.max(1.0, horizontal))) + 6.0, -30.0, 35.0);

        // ---- off the route: water, lava, fallen below it, or blocked; ahead of the route's own ladders, so a pit with a ladder is planned out of
        // On a ladder the route's own climb is not "off the route" unless it has stopped getting anywhere (a blocked or wrong ladder).
        String why = player.onClimbable() && !stuck ? null : offRouteReason(level, player, pos, carrot, jumpH);
        if (why != null && !player.onGround() && !player.isInWater() && !player.isInLava() && !player.onClimbable()) {
            // Still falling: plan from where he lands, not from mid-air.
            return;
        }
        if (why != null) {
            startRescue(level, player, pos, jumpH, why);
            if (rescuePath != null) {
                driveRescue(level, player, pos, jumpH);
            }
            return;
        }

        // ---- ladders: the path climbs and a ladder is right here (or he is on one)
        boolean pathClimbs = far != null && far.y - pos.y > 1.2;
        BlockPos ladder = pathClimbs ? WalkTerrain.climbableNear(level, pos, 1.6) : null;
        climbing = pathClimbs && (player.onClimbable() || ladder != null);
        if (climbing) {
            climbTicks++;
            BlockPos at = player.onClimbable() ? BlockPos.containing(pos) : ladder;
            float into = at == null ? Float.NaN : WalkTerrain.ladderYaw(level, at);
            Vec3 c = Vec3.atCenterOf(ladder != null ? ladder : at);
            double toLadder = Math.hypot(c.x - pos.x, c.z - pos.z);
            if (Float.isNaN(into) || (!player.onClimbable() && toLadder > 0.7)) {
                // Walk to the ladder first (or face a facing-less vine); from beside it, face its wall.
                into = toLadder < 0.2 ? (Float.isNaN(into) ? player.getYRot() : into)
                        : (float) -Math.toDegrees(Math.atan2(c.x - pos.x, c.z - pos.z));
            }
            WalkCamera.aim(yaw(into, player), -28f);
            wantForward = Math.abs(Mth.wrapDegrees(into - player.getYRot())) < 50f;
            centerOnLadder(player, pos);
            return;
        }

        WalkCamera.aim(yaw(yaw, player), pitch);

        // ---- walls: blocked, nothing jumpable in front: sidestep to the free side, then back off
        if (backoffTicks > 0) {
            backoffTicks--;
            wantBack = true;
            wantLeft = sidestepDir < 0;
            wantRight = sidestepDir > 0;
            return;
        }
        boolean blocked = player.horizontalCollision && player.onGround();
        double heading = Math.toRadians(player.getYRot());
        double hx = -Math.sin(heading);
        double hz = Math.cos(heading);
        double riseAhead = WalkTerrain.riseAhead(level, pos, hx, hz);
        boolean jumpable = WalkTerrain.jumpable(level, player, pos, hx, hz, riseAhead, jumpH);
        if (sidestepTicks > 0) {
            sidestepTicks--;
        } else if (blocked && !jumpable) {
            if (++wallTicks >= WALL_TICKS_BEFORE_SIDESTEP) {
                wallTicks = 0;
                sidestepDir = freeSide(level, pos, hx, hz, jumpH);
                if (sidestepDir == 0) {
                    backoffTicks = BACKOFF_TICKS;
                    sidestepDir = Math.random() < 0.5 ? -1 : 1;
                } else {
                    sidestepTicks = SIDESTEP_TICKS;
                    sidesteps++;
                }
            }
        } else {
            wallTicks = 0;
        }
        if (sidestepTicks > 0) {
            wantForward = true;
            wantLeft = sidestepDir < 0;
            wantRight = sidestepDir > 0;
            return;
        }

        // ---- the keys: the combination whose next move lands closest to the allowed speed
        WalkPhysics.Model model = WalkPhysics.read(player);
        double allowed = allowedSpeed(level, player, pos, model);
        // A step his jump clears with height to spare (Jump Boost) is taken from a walk, not a sprint (a sprint jump adds 0.2 along the facing and flies past the step).
        boolean bigJumpAhead = jumpable && jumpH - riseAhead >= CONTROLLED_JUMP_SPARE;
        if (bigJumpAhead && player.onGround()) {
            allowed = Math.min(allowed, 0.2);
        }
        double ux = horizontal < 1.0e-6 ? 0 : dx / horizontal;
        double uz = horizontal < 1.0e-6 ? 0 : dz / horizontal;
        NavigationManager.Target soulTarget = NavigationManager.target();
        finalApproach = soulTarget != null && soulTarget.stayOnArrive
                && NavigationManager.remainingDistance() < FINAL_WALK_BLOCKS;
        boolean sprintOk = cfg.isAutoSprint() && !player.isInWater() && horizontal > 1.5 && !finalApproach && !bigJumpAhead;
        chooseKeys(model, player.getYRot(), ux * allowed, uz * allowed, sprintOk);
        if (!bigJumpAhead && crouchStepIfStill(player, model, ux * allowed, uz * allowed)) {
            crouchTicks++;
        }
        // At the water surface (feet in the water, eyes out) the keys are not steered either; he floats there on his own until his eyes are under.
        if (player.isInWater() && !player.isUnderWater()) {
            wantForward = wantBack = wantLeft = wantRight = false;
        }
        NavigationManager.Target navTarget = NavigationManager.target();
        if (LOGGER.isDebugEnabled() && navTarget != null && navTarget.stayOnArrive && NavigationManager.remainingDistance() < 7.0) {
            LOGGER.debug(String.format(Locale.US, "[AutoWalker] approach: %.2f left, speed %.2f, allowed %.2f, ground %s, "
                            + "keys %s%s%s%s%s", NavigationManager.remainingDistance(), model.speed(), allowed, model.onGround,
                    wantForward ? "W" : "", wantBack ? "S" : "", wantLeft ? "A" : "", wantRight ? "D" : "",
                    wantSprint ? "+sprint" : ""));
        }

        // ---- jumps: an obstacle this jump clears, a gap the path crosses, or swimming up
        if (player.onGround() && wantForward && jumpable && !bigJumpAhead) {
            wantJump = true;
        } else if (player.onGround() && bigJumpAhead && !player.isSprinting() && model.speed() <= 0.26) {
            // Slowed to a walk at the step: jump, with W for the step (at Skyblock 600 one W tick is a 0.6 push, more than the walk speed allowed, so the keys alone never chose W). The flight is braked by the air-drag speed limit.
            wantJump = true;
            wantForward = true;
            wantBack = false;
            wantSprint = false;
            controlledJumps++;
        } else if (player.onGround() && wantForward && wantSprint
                && WalkTerrain.dropBelow(level, pos.x + hx * 1.1, pos.z + hz * 1.1, pos.y) > WalkTerrain.MAX_DROP
                && carrot.y - 0.5 >= pos.y - 1.0) {
            wantJump = true;
        } else if (player.isInWater() && carrot.y - 0.5 > pos.y - 0.2) {
            wantJump = true;
        }
        if (wantJump) {
            jumpsPressed++;
        }
    }

    /**
     * The fastest move this tick (blocks) from which he can still stop where the walk ends and get round every corner
     * ahead without running past it.
     */
    private static double allowedSpeed(Level level, LocalPlayer player, Vec3 pos, WalkPhysics.Model model) {
        // In the air horizontal drag is 0.91 a tick, so a long Jump Boost jump brakes far less than a walk.
        double friction = model.onGround ? model.friction : 1.0;
        double k = friction * WalkPhysics.FRICTION_SCALE;
        double allowed = 10.0;
        NavigationManager.Target target = NavigationManager.target();
        if (target != null && target.stayOnArrive) {
            double remaining = NavigationManager.remainingDistance() - STOP_SHORT;
            allowed = Math.min(allowed, WalkPhysics.speedToStopWithin(remaining, friction) + 0.04);
        }
        List<Vec3> path = NavigationManager.path();
        if (path.size() >= 3) {
            int seg = NavigationManager.closestSegment(pos);
            Vec3 proj = NavigationManager.projectOnSegment(pos, path.get(seg), path.get(seg + 1));
            double along = proj.distanceTo(path.get(seg + 1));
            double horizon = 6.0 + model.speed() * 8.0;
            for (int i = seg + 1; i < path.size() - 1 && along < horizon; i++) {
                double turn = turnDegrees(path.get(i - 1), path.get(i), path.get(i + 1));
                if (turn > CORNER_MIN_DEG) {
                    allowed = Math.min(allowed, cornerSpeed(turn) + (1.0 - k) * Math.max(0.0, along - 0.4));
                }
                along += path.get(i).distanceTo(path.get(i + 1));
            }
        }
        return Math.max(0.05, allowed);
    }

    /** Horizontal turn at {@code b}, degrees (0 = straight on). */
    private static double turnDegrees(Vec3 a, Vec3 b, Vec3 c) {
        double ax = b.x - a.x;
        double az = b.z - a.z;
        double bx = c.x - b.x;
        double bz = c.z - b.z;
        double la = Math.sqrt(ax * ax + az * az);
        double lb = Math.sqrt(bx * bx + bz * bz);
        if (la < 0.3 || lb < 0.3) return 0;
        double cos = (ax * bx + az * bz) / (la * lb);
        return Math.toDegrees(Math.acos(Mth.clamp(cos, -1.0, 1.0)));
    }

    /** The move length (blocks a tick) a corner this sharp is taken at: a quarter turn at ~a walk, a slight bend fast. */
    static double cornerSpeed(double turnDeg) {
        double t = Math.min(1.0, Math.max(0.0, (turnDeg - CORNER_MIN_DEG) / (120.0 - CORNER_MIN_DEG)));
        return 0.24 + 1.4 * (1.0 - t) * (1.0 - t);
    }

    /**
     * Sets the want-keys to the combination (of the nine, sprint or not) whose move this tick comes closest to
     * {@code (wantX, wantZ)}. Holding the previous combination is preferred a little, so the keys do not flutter.
     */
    private static void chooseKeys(WalkPhysics.Model model, float bodyYaw, double wantX, double wantZ, boolean sprintOk) {
        int chosen = WalkPhysics.chooseCombo(model, bodyYaw, wantX, wantZ, sprintOk, lastCombo);
        int bestCombo = chosen >> 1;
        boolean bestSprint = (chosen & 1) != 0;
        lastCombo = bestCombo;
        int fw = WalkPhysics.KEYS[bestCombo][0];
        int st = WalkPhysics.KEYS[bestCombo][1];
        wantForward = fw > 0;
        wantBack = fw < 0;
        wantLeft = st > 0;
        wantRight = st < 0;
        wantSprint = bestSprint;
    }


    /** At a high Speed one key from a stand overshoots a slow stretch, so no key scores best and he never moves: that step goes crouched. */
    private static boolean crouchStepIfStill(LocalPlayer player, WalkPhysics.Model model, double wantX, double wantZ) {
        if (wantSneak || wantForward || wantBack || wantLeft || wantRight || !player.onGround() || model.speed() >= 0.05) {
            return false;
        }
        model.inputScale = model.sneakScale;
        chooseKeys(model, player.getYRot(), wantX, wantZ, false);
        wantSneak = wantForward || wantBack || wantLeft || wantRight;
        return wantSneak;
    }

    /** Why he is off the route right now, or null. */
    private static String offRouteReason(Level level, LocalPlayer player, Vec3 pos, Vec3 carrot, double jumpH) {
        if (rescueCooldown > 0) return null;
        if (player.isInLava()) return "in lava";
        Vec3 here = NavigationManager.pointAhead(pos, 0.0);
        if (player.isInWater()) {
            Vec3 ahead = NavigationManager.pointAhead(pos, 2.0);
            boolean routeSwims = ahead != null && LocalPlanner.water(level, BlockPos.containing(ahead.x, ahead.y - 0.5, ahead.z));
            if (!routeSwims) return "in water";
        }
        if (here != null && player.onGround() && here.y - 0.5 - pos.y > FALLEN_BELOW
                && Math.hypot(here.x - pos.x, here.z - pos.z) < 12.0) {
            return "fell off the route";
        }
        // No straight walk to the carrot is not a reason by itself (real paths fail the strict check past fences, slabs and foliage).
        // Blocked while making no progress is: "stuck" after STUCK_TICKS, or sooner pressed against a wall with no straight walk ahead.
        boolean anyWalkable = carrot != null && WalkTerrain.walkable(level, pos, new Vec3(carrot.x, carrot.y - 0.5, carrot.z), jumpH);
        if (!anyWalkable && player.onGround() && player.horizontalCollision) {
            if (++blockedTicks >= BLOCKED_TICKS_BEFORE_RESCUE + WALL_TICKS_BEFORE_SIDESTEP + SIDESTEP_TICKS) {
                return "blocked, with no straight walk on along the route";
            }
        } else if (anyWalkable) {
            blockedTicks = 0;
        }
        if (stuck) return "stuck";
        return null;
    }

    private static void startRescue(Level level, LocalPlayer player, Vec3 pos, double jumpH, String why) {
        blockedTicks = 0;
        stuck = false;
        if (++rescuesForTarget > MAX_RESCUES_PER_TARGET) {
            fail("tried " + MAX_RESCUES_PER_TARGET + " ways back for this soul");
            return;
        }
        BlockPos start = LocalPlanner.startCell(level, pos);
        boolean ahead = why.startsWith("blocked") || why.startsWith("stuck");
        List<BlockPos> goals = rescueGoals(level, pos, start, ahead);
        long t0 = System.nanoTime();
        List<BlockPos> cells = LocalPlanner.plan(level, start, goals, jumpH);
        long us = (System.nanoTime() - t0) / 1000;
        rescuesPlanned++;
        lastRescue = why;
        if (cells.size() < 2) {
            LOGGER.info("[AutoWalker] {} at {} - no way back over the loaded blocks ({} goals, {} us)", why, start,
                    goals.size(), us);
            fail(why + ", and no way back on foot");
            return;
        }
        rescuePath = LocalPlanner.toPoints(level, cells);
        plannedJump = jumpH;
        rescueIndex = 1;
        rescueWhy = why;
        rescueTarget = rescuePath.get(rescuePath.size() - 1);
        rescueBest = Double.MAX_VALUE;
        rescueBestAtMs = walkerTicks;
        ModChat.log("Auto Fairy Souls", ModChat.text("Off the route (" + why + ") - "),
                ModChat.dim(cells.size() + " steps back"));
        LOGGER.info("[AutoWalker] {} at {} - {} step(s) back to {} ({} us)", why, start, cells.size(), cells.get(cells.size() - 1), us);
    }

    /** The route's feet cells around {@code start} and the soul (an escape's landing must reach one of them). */
    static List<BlockPos> routeGoals(Level level, Vec3 pos, BlockPos start) { return rescueGoals(level, pos, start, false); }

    /** Where a way back may end: route points (feet cells he can stand in, not water or lava) and the soul. Blocked or stuck, only points AHEAD and not right beside him count. */
    private static List<BlockPos> rescueGoals(Level level, Vec3 pos, BlockPos start, boolean aheadOnly) {
        List<BlockPos> goals = new ArrayList<>();
        List<Vec3> path = NavigationManager.path();
        int from = aheadOnly && path.size() >= 2 ? NavigationManager.closestSegment(pos) + 1 : 0;
        if (from == 0 && !path.isEmpty()) {
            // The route starts at its first graph point, which can be far from him: points from him to it too.
            Vec3 a = new Vec3(pos.x, pos.y + 0.5, pos.z);
            Vec3 b = path.get(0);
            double len = a.distanceTo(b);
            for (double t = 3.0; t < len; t += 2.0) {
                Vec3 q = a.add(b.subtract(a).scale(t / len));
                addGoal(level, start, BlockPos.containing(q.x, q.y - 0.5 + 0.01, q.z), goals);
            }
        }
        for (int i = from; i < path.size(); i++) {
            Vec3 p = path.get(i);
            // The route's own points can be far apart: points along each segment too, every 2 blocks, or a stretch has no goal in the planner's box.
            if (i >= 1) {
                Vec3 a = path.get(i - 1);
                double len = a.distanceTo(p);
                for (double t = 2.0; t < len; t += 2.0) {
                    Vec3 q = a.add(p.subtract(a).scale(t / len));
                    if (!aheadOnly || Math.hypot(q.x - pos.x, q.z - pos.z) >= 2.5) {
                        addGoal(level, start, BlockPos.containing(q.x, q.y - 0.5 + 0.01, q.z), goals);
                    }
                }
            }
            if (aheadOnly && Math.hypot(p.x - pos.x, p.z - pos.z) < 2.5) continue;
            addGoal(level, start, BlockPos.containing(p.x, p.y - 0.5 + 0.01, p.z), goals);
        }
        NavigationManager.Target target = NavigationManager.target();
        if (target != null) {
            addGoal(level, start, BlockPos.containing(target.pos.x, target.pos.y - 0.5 + 0.01, target.pos.z), goals);
        }
        return goals;
    }

    private static void addGoal(Level level, BlockPos start, BlockPos g, List<BlockPos> goals) {
        if (Math.abs(g.getX() - start.getX()) > LocalPlanner.RADIUS || Math.abs(g.getZ() - start.getZ()) > LocalPlanner.RADIUS
                || Math.abs(g.getY() - start.getY()) > LocalPlanner.HEIGHT) {
            return;
        }
        if (g.distManhattan(start) <= 1 || LocalPlanner.water(level, g) || LocalPlanner.lava(level, g)) return;
        // A graph point can sit a block off the real floor: take the cell on, just above or just below it.
        for (int dy : new int[]{0, 1, -1}) {
            BlockPos c = g.above(dy);
            if (LocalPlanner.cell(level, c) && !LocalPlanner.water(level, c)) {
                goals.add(c);
                return;
            }
        }
    }

    private static void fail(String why) {
        LocalPlayer player = Minecraft.getInstance().player;
        // A warp back walks the same route, so it fails the same way unless it was a fall or a push off the route; only those are undone by walking it again.
        // (The graph's points sit 1.5 over the feet: NavigationManager.centre of a node a block above the floor.)
        escapeRepeats = approaching || player != null && NavigationManager.distanceSqToRoute(player.position().add(0, 1.5, 0)) < 1.5 * 1.5;
        rescuePath = null;
        needsEscape = true;
        escapeWhy = why;
        clearKeys();
    }

    private static void clearRescueState() {
        rescuePath = null;
        plannedJump = Double.NaN;
        approaching = false;
        rescueIndex = 0;
        blockedTicks = 0;
        needsEscape = false;
        escapeWhy = "";
    }

    /** Following the planned way back: one cell at a time, slow and exact, swimming and jumping as it needs. */
    private static void driveRescue(Level level, LocalPlayer player, Vec3 pos, double jumpH) {
        List<Vec3> pts = rescuePath;
        // His jump changed since planning (Jump Boost came or went): plan again from here.
        if (!Double.isNaN(plannedJump) && Math.abs(jumpH - plannedJump) > 0.1 && (player.onGround() || player.isInWater())) {
            jumpReplans++;
            LOGGER.info(String.format(Locale.US, "[AutoWalker] jump height %.2f -> %.2f - planning again", plannedJump, jumpH));
            rescuePath = null;
            plannedJump = Double.NaN;
            if (approaching) {
                approaching = false; // the runner plans the approach again
                return;
            }
            startRescue(level, player, pos, jumpH, "jump changed");
            return;
        }
        // Skip cells he has reached, and ones a straight walk on dry ground passes anyway; in a tight cell "reached" is closer to its center.
        while (rescueIndex < pts.size()) {
            Vec3 p = pts.get(rescueIndex);
            double h = Math.hypot(p.x - pos.x, p.z - pos.z);
            // A way out of water is not over while he is still in it: its last cell can be "reached" from the water below.
            boolean stillWet = rescueIndex == pts.size() - 1 && "in water".equals(rescueWhy) && player.isInWater();
            if (!stillWet && h < (tightCell(level, p) ? 0.3 : 0.45) && Math.abs(p.y - pos.y) < 0.9) {
                rescueIndex++;
            } else {
                break;
            }
        }
        if (rescueIndex >= pts.size()) {
            if (approaching) {
                // In place to click: the runner takes it from here (it checks reach and sight itself).
                approaching = false;
                rescuePath = null;
                approachesDone++;
                clearKeys();
                return;
            }
            finishRescue("arrived");
            return;
        }
        boolean fluid = player.isInWater() || player.isInLava();
        while (!fluid && player.onGround() && rescueIndex + 1 < pts.size()) {
            Vec3 next = pts.get(rescueIndex + 1);
            Vec3 cur = pts.get(rescueIndex);
            if (Math.abs(next.y - pos.y) < 0.6 && Math.abs(cur.y - pos.y) < 0.6
                    && WalkTerrain.walkable(level, pos, next, jumpH) && !LocalPlanner.water(level, BlockPos.containing(next))) {
                rescueIndex++;
            } else {
                break;
            }
        }
        // Off the planned way (fell again, pushed): plan again from here, measured to the segments up to the cell he heads for.
        // In the air only the horizontal distance counts, so a jump's height is not "off".
        boolean airborne = !fluid && !player.onGround() && !player.onClimbable();
        double off = offDistance(pos, pts.get(0), airborne);
        for (int i = 1; i <= Math.min(pts.size() - 1, rescueIndex); i++) {
            off = Math.min(off, offDistance(pos, NavigationManager.projectOnSegment(pos, pts.get(i - 1), pts.get(i)), airborne));
        }
        if (off > 3.0) {
            rescuePath = null;
            if (approaching) {
                approaching = false; // the runner plans the approach again from here
                return;
            }
            startRescue(level, player, pos, jumpH, "off the way back");
            return;
        }
        // Progress is a cell reached or getting closer to the cell he is heading for, not the way's END (a way may first lead away from it).
        double toNext = pos.distanceTo(pts.get(rescueIndex)) - rescueIndex * 1000.0;
        if (toNext < rescueBest - 0.3) {
            rescueBest = toNext;
            rescueBestAtMs = walkerTicks;
        } else if (walkerTicks - rescueBestAtMs > STUCK_TICKS) {
            LOGGER.info(String.format(Locale.US, "[AutoWalker] no progress on the way back: at %.2f %.2f %.2f, step %d of %d "
                            + "(%.1f %.1f %.1f), ground %s, ladder %s, water %s", pos.x, pos.y, pos.z, rescueIndex,
                    pts.size() - 1, pts.get(rescueIndex).x, pts.get(rescueIndex).y, pts.get(rescueIndex).z,
                    player.onGround(), player.onClimbable(), player.isInWater()));
            rescuePath = null;
            if (approaching) {
                approaching = false;
                return;
            }
            startRescue(level, player, pos, jumpH, "stuck on the way back");
            return;
        }
        Vec3 target = pts.get(rescueIndex);
        double dx = target.x - pos.x;
        double dz = target.z - pos.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = horizontal < 0.25 ? WalkCamera.isActive() ? WalkCamera.targetYaw() : player.getYRot()
                : (float) -Math.toDegrees(Math.atan2(dx, dz));
        WalkCamera.aim(yaw(yaw, player), target.y > pos.y + 0.5 ? -15f : 15f);
        double rise = target.y - pos.y;
        if (fluid) {
            float err = Math.abs(Mth.wrapDegrees(yaw - player.getYRot()));
            wantForward = horizontal > 0.3 && err < 50f;
            // Swim up toward the cell, out over the bank, and always up out of lava.
            wantJump = player.isInLava() || rise > -0.3 || player.horizontalCollision;
        } else {
            WalkPhysics.Model model = WalkPhysics.read(player);
            boolean last = rescueIndex == pts.size() - 1;
            wantSneak = shouldSneak(level, player, pos, pts, target, horizontal, last);
            model.inputScale = wantSneak ? model.sneakScale : 1.0;
            boolean turnNext = rescueIndex + 1 < pts.size()
                    && turnDegrees(pos, target, pts.get(rescueIndex + 1)) > CORNER_MIN_DEG;
            double allowed = Math.min(0.22, turnNext || last
                    ? WalkPhysics.speedToStopWithin(horizontal, model.friction) + 0.08 : 0.22);
            double ux = horizontal < 1.0e-6 ? 0 : dx / horizontal;
            double uz = horizontal < 1.0e-6 ? 0 : dz / horizontal;
            if (airborne) {
                // Steer the fall onto the cell: the speed that covers what is left by the tick his feet come down through its height (WalkPhysics.ticksToLand).
                // Under the top of a ledge keep toward it; a cell with a roof two blocks up is entered on the way up, while his head still fits.
                int land = WalkPhysics.ticksToLand(pos.y, player.getDeltaMovement().y, target.y);
                BlockPos targetCell = BlockPos.containing(target.x, target.y + 0.01, target.z);
                boolean roofed = !LocalPlanner.passable(level, targetCell.above(2));
                if (land > 0 && !roofed && (pos.y >= target.y - 0.05 || rise < -0.5)) {
                    // a tick early: air drag (x0.91) eats into each push, and over the edge is enough to land on it
                    allowed = Math.min(0.25, horizontal / Math.max(1, land - 1));
                } else {
                    allowed = 0.22;
                }
            }
            chooseKeys(model, player.getYRot(), ux * allowed, uz * allowed, false);
            crouchStepIfStill(player, model, ux * allowed, uz * allowed);
            if (wantSneak) {
                wantSprint = false;
                crouchTicks++;
            }
            boolean onLadder = player.onClimbable();
            if (onLadder && rise > 0.3) {
                wantJump = true; // vanilla climbs while jump is held on a ladder, whichever way he faces
                // Climbing: no strafe or back key (the model's sideways corrections beside water drew GrimAC Simulation); jump, and forward when the cell is ahead.
                wantLeft = false;
                wantRight = false;
                wantBack = false;
                wantSprint = false;
                centerOnLadder(player, pos);
                climbTicks++;
            } else if (player.onGround() && !wantSneak && rise > player.maxUpStep() + 0.01 && rise <= jumpH && horizontal < 1.7) {
                double spare = jumpH - rise;
                if (spare < CONTROLLED_JUMP_SPARE) {
                    // An ordinary jump onto a step his jump only just clears: W and jump together, as a player does.
                    wantJump = true;
                    jumpsPressed++;
                } else if (horizontal < 1.25 || player.horizontalCollision) {
                    // Height to spare (Jump Boost): no run-up or sprint; straight up from the foot of the step, steered in the air onto the cell above.
                    wantJump = true;
                    wantSprint = false;
                    jumpsPressed++;
                    controlledJumps++;
                }
            }
        }
    }

    /** A jump with at least this much height over the step is taken from a standstill and steered in the air. */
    static final double CONTROLLED_JUMP_SPARE = 0.6;

    /** Distance from {@code pos} to a point of the way: horizontal only while airborne (a jump's height is not "off"). */
    private static double offDistance(Vec3 pos, Vec3 p, boolean airborne) {
        return airborne ? Math.hypot(p.x - pos.x, p.z - pos.z) : p.distanceTo(pos);
    }

    /**
     * A cell with walls on two or more of its four sides at body height (a 1-wide gap, a hole's mouth, a tunnel's turn),
     * or one he fits only crouching.
     */
    private static boolean tightCell(Level level, Vec3 point) {
        BlockPos c = BlockPos.containing(point.x, point.y + 0.01, point.z);
        if (LocalPlanner.crouchCell(level, c)) return true;
        int walls = 0;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            BlockPos n = c.offset(d[0], 0, d[1]);
            if (!LocalPlanner.passable(level, n) || !LocalPlanner.passable(level, n.above())) {
                walls++;
            }
        }
        return walls >= 2;
    }

    /**
     * Crouch on the way back / approach: in a cell, or about to enter one, that only fits crouching (1.5 high), and on the
     * last cell of a walk to a soul when it is a narrow spot beside a drop. Never in fluids, on a ladder, or toward a cell below.
     */
    private static boolean shouldSneak(Level level, LocalPlayer player, Vec3 pos, List<Vec3> pts, Vec3 target,
                                       double horizontal, boolean last) {
        if (player.isInWater() || player.isInLava() || player.onClimbable()) return false;
        BlockPos here = BlockPos.containing(pos.x, pos.y + 0.01, pos.z);
        if (LocalPlanner.crouchCell(level, here)) return true;
        BlockPos targetCell = BlockPos.containing(target.x, target.y + 0.01, target.z);
        if (LocalPlanner.crouchCell(level, targetCell) && horizontal < 1.6) return true;
        if (rescueIndex + 1 < pts.size()) {
            Vec3 next = pts.get(rescueIndex + 1);
            BlockPos nextCell = BlockPos.containing(next.x, next.y + 0.01, next.z);
            if (LocalPlanner.crouchCell(level, nextCell) && Math.hypot(next.x - pos.x, next.z - pos.z) < 1.6) return true;
        }
        if (last && approaching && player.onGround() && horizontal < 1.2 && target.y > pos.y - 0.5 && target.y < pos.y + 0.5) {
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                BlockPos n = targetCell.offset(d[0], 0, d[1]);
                if (LocalPlanner.body(level, n) && !LocalPlanner.cell(level, n)
                        && WalkTerrain.dropBelow(level, n.getX() + 0.5, n.getZ() + 0.5, target.y) > 1.5) {
                    return true;
                }
            }
        }
        return false;
    }


    private static boolean approaching;
    private static int approachesPlanned;
    private static int approachesDone;

    /** Plans a walk to one of {@code goals} (feet cells the soul is in reach and sight from) and follows it with the way-back driver. False when no such walk exists. */
    static boolean approach(Level level, LocalPlayer player, List<BlockPos> goals) {
        Vec3 pos = player.position();
        BlockPos start = LocalPlanner.startCell(level, pos);
        rescuePath = null;
        approaching = false;
        needsEscape = false;
        long t0 = System.nanoTime();
        List<BlockPos> cells = LocalPlanner.plan(level, start, goals, WalkTerrain.jumpHeight(player), true);
        long us = (System.nanoTime() - t0) / 1000;
        approachesPlanned++;
        if (cells.size() < 2) {
            LOGGER.info("[AutoWalker] no walk to a spot the soul is in reach from ({} spots: {}, from {}, {} us)", goals.size(),
                    goals.subList(0, Math.min(4, goals.size())), start, us);
            return false;
        }
        rescuePath = LocalPlanner.toPoints(level, cells);
        plannedJump = WalkTerrain.jumpHeight(player);
        rescueIndex = 1;
        rescueWhy = "to the soul";
        rescueTarget = rescuePath.get(rescuePath.size() - 1);
        rescueBest = Double.MAX_VALUE;
        rescueBestAtMs = walkerTicks;
        approaching = true;
        LOGGER.info("[AutoWalker] {} step(s) to {}, where the soul is in reach ({} us)", cells.size(),
                cells.get(cells.size() - 1), us);
        return true;
    }

    static boolean isApproaching() { return sessionActive && approaching && rescuePath != null; }

    static void cancelApproach() {
        if (approaching) {
            approaching = false;
            rescuePath = null;
            clearKeys();
        }
    }

    /** No spot in reach of the soul can be walked to: the runner's escape / warp / skip takes over. */
    static void approachFailed(String why) {
        cancelApproach();
        fail(why);
        escapeRepeats = true;
    }

    public static int approachesPlanned() { return approachesPlanned; }

    public static int approachesDone() { return approachesDone; }

    /**
     * On a ladder, keep his 0.6-wide box inside the ladder's column (0.2 off center his head catches the shaft's block):
     * one strafe key toward the center. Never with water in his box (GrimAC Simulation); keepLadderOutOfWater has the last word.
     */
    private static void centerOnLadder(LocalPlayer player, Vec3 pos) {
        if (!player.onClimbable()) return;
        double ox = pos.x - (Math.floor(pos.x) + 0.5);
        double oz = pos.z - (Math.floor(pos.z) + 0.5);
        double yawRad = Math.toRadians(player.getYRot());
        // left of the body in Minecraft's yaw convention
        double lx = Math.cos(yawRad);
        double lz = Math.sin(yawRad);
        double side = -(ox * lx + oz * lz); // how far to move left (positive) to reach the center
        Vec3 v = player.getDeltaMovement();
        double need = side - (v.x * lx + v.z * lz) * 10.0; // less what his sideways speed carries him with no key
        wantLeft = false;
        wantRight = false;
        if (Math.abs(need) > 0.08) {
            wantLeft = need > 0;
            wantRight = need < 0;
        }
    }

    /** The last blocks to a soul's stop are walked, not sprinted (see {@link #endSprintBeforeTheStop}). */
    static final double FINAL_WALK_BLOCKS = 8.0;
    /** This tick's route target is a soul and fewer than {@link #FINAL_WALK_BLOCKS} of the route are left. */
    private static boolean finalApproach;

    /**
     * Sprint ends BEFORE the stop at a soul: a sprint still running there drew GrimAC Simulation and SprintE. Within the
     * last {@link #FINAL_WALK_BLOCKS} (and during an approach walk) sprint is not held; a running one ends with one
     * no-key tick, only on the ground with no wall contact. Discrete keys only.
     */
    private static void endSprintBeforeTheStop(LocalPlayer player) {
        if (!(finalApproach || approaching) || !player.isSprinting() || !player.onGround() || player.horizontalCollision
                || player.isInWater() || player.onClimbable()) {
            return;
        }
        wantForward = false;
        wantBack = false;
        wantLeft = false;
        wantRight = false;
        wantSprint = false;
        sprintEndsBeforeStop++;
    }

    /** Testkit probe (1102-fairy-arrival): sprints ended by a no-key tick before a soul's stop. */
    static int sprintEndsBeforeStop;

    public static int sprintEndsBeforeStop() { return sprintEndsBeforeStop; }

    /**
     * The last word on the keys on a ladder: never with water in his box (GrimAC flags the water current there even
     * for vanilla keys). For each side with water in the next two columns, from where his speed carries him (about ten
     * ticks of air drag): within 0.12 of that water, no key toward it and no sprint; within 0.05, the key away from it.
     */
    private static void keepLadderOutOfWater(Level level, LocalPlayer player) {
        if (level == null || !player.onClimbable()) return;
        Vec3 pos = player.position();
        Vec3 v = player.getDeltaMovement();
        double yawRad = Math.toRadians(player.getYRot());
        // world x and z of each key's push: forward, back, left, right
        double[] kx = {-Math.sin(yawRad), Math.sin(yawRad), Math.cos(yawRad), -Math.cos(yawRad)};
        double[] kz = {Math.cos(yawRad), -Math.cos(yawRad), Math.sin(yawRad), -Math.sin(yawRad)};
        boolean[] keys = {wantForward, wantBack, wantLeft, wantRight};
        boolean[] away = new boolean[4];
        boolean any = false;
        for (int axis = 0; axis < 2; axis++) {
            double p = axis == 0 ? pos.x : pos.z;
            double other = axis == 0 ? pos.z : pos.x;
            double vel = axis == 0 ? v.x : v.z;
            for (int sign = -1; sign <= 1; sign += 2) {
                double face = Double.NaN;
                for (int k = 1; k <= 2 && Double.isNaN(face); k++) {
                    int c = Mth.floor(p) + sign * k;
                    if (waterColumn(level, axis, c, other, pos.y)) {
                        face = sign > 0 ? c : c + 1;
                    }
                }
                if (Double.isNaN(face)) continue;
                double rest = p + vel * 10.0;
                double gap = sign > 0 ? face - (rest + 0.3) : (rest - 0.3) - face;
                if (gap >= 0.12) continue;
                any = true;
                for (int i = 0; i < 4; i++) {
                    double toward = sign * (axis == 0 ? kx[i] : kz[i]);
                    if (toward > 0.2) {
                        keys[i] = false;
                    } else if (gap < 0.05 && toward < -0.5) {
                        away[i] = true;
                    }
                }
            }
        }
        if (!any) return;
        for (int i = 0; i < 4; i++) {
            if (away[i] && !away[i ^ 1]) {
                keys[i] = true;
                keys[i ^ 1] = false;
            }
        }
        wantForward = keys[0];
        wantBack = keys[1];
        wantLeft = keys[2];
        wantRight = keys[3];
        wantSprint = false;
    }

    /** Water in that column (x = c for axis 0, z = c for axis 1) across his box's width, from below his feet to above his head. */
    private static boolean waterColumn(Level level, int axis, int c, double other, double y) {
        for (double o = -0.3; o <= 0.3; o += 0.6) {
            for (double dy = -0.6; dy <= 2.9; dy += 0.7) {
                BlockPos b = axis == 0 ? BlockPos.containing(c + 0.5, y + dy, other + o)
                        : BlockPos.containing(other + o, y + dy, c + 0.5);
                if (level.getBlockState(b).getFluidState().is(FluidTags.WATER)) return true;
            }
        }
        return false;
    }


    private static void finishRescue(String how) {
        LOGGER.info("[AutoWalker] back on the route ({}, after {})", how, rescueWhy);
        rescuesDone++;
        rescuePath = null;
        rescueCooldown = 10;
        blockedTicks = 0;
        clearStuck();
        NavigationManager.recalculate(true);
    }

    /** No way back on foot: the runner escapes with a tool it is allowed, or skips the soul. */
    public static boolean needsEscape() { return sessionActive && needsEscape; }

    public static String escapeWhy() { return escapeWhy; }

    /** True when the escape is from a failure a warp and the same walk would repeat (see {@link #fail}). */
    static boolean escapeRepeats() { return escapeRepeats; }

    /** The runner's warp landed: its teleport packet is the warp's, not a correction to report. */
    static void acceptServerMoves() {
        positionPacketsSeen = ServerCorrections.packetCount();
        WalkCamera.rebase();
        // No key the first ticks after a teleport landing: a key pressed the tick after one draws GrimAC Simulation.
        settleTicks = SETTLE_TICKS;
    }

    private static final int SETTLE_TICKS = 3;
    /** After a respawn: a step taken sooner draws GrimAC Simulation now and then. */
    private static final int RESPAWN_SETTLE_TICKS = 20;
    private static int settleTicks;

    /** After an escape landed (or a skip): walk on from wherever he is now. */
    static void escaped() {
        clearRescueState();
        rescueCooldown = 10;
        clearStuck();
        NavigationManager.recalculate(true);
    }

    public static boolean isRescuing() { return rescuePath != null; }

    /** The target yaw expressed next to the running yaw, so the camera never turns the long way. */
    private static float yaw(float target, LocalPlayer player) {
        return player.getYRot() + Mth.wrapDegrees(target - player.getYRot());
    }

    /** The furthest point along the path a straight walk reaches, else the path's next vertex. */
    private static Vec3 chooseCarrot(Level level, Vec3 pos, double jumpH) {
        Vec3 last = null;
        for (double ahead : CARROT_TRIES) {
            Vec3 c = NavigationManager.pointAhead(pos, ahead);
            if (c == null) return null;
            last = c;
            // Path points sit half a block above the feet; walkable() compares feet heights.
            if (WalkTerrain.walkable(level, pos, new Vec3(c.x, c.y - 0.5, c.z), jumpH)) {
                return c;
            }
        }
        return last;
    }

    /** -1 = left is free, 1 = right is free, 0 = neither (relative to the heading {@code hx, hz}). */
    private static int freeSide(Level level, Vec3 pos, double hx, double hz, double jumpH) {
        // Left of a heading (hx, hz) in Minecraft's yaw convention is (hz, -hx).
        Vec3 left = new Vec3(pos.x + hz * 1.2 + hx * 0.6, pos.y, pos.z - hx * 1.2 + hz * 0.6);
        Vec3 right = new Vec3(pos.x - hz * 1.2 + hx * 0.6, pos.y, pos.z + hx * 1.2 + hz * 0.6);
        boolean l = WalkTerrain.walkable(level, pos, left, jumpH);
        boolean r = WalkTerrain.walkable(level, pos, right, jumpH);
        if (l && r) {
            // Both free: go round on the side the path bends to.
            Vec3 c = NavigationManager.pointAhead(pos, 4.0);
            if (c != null) {
                double cross = hx * (c.z - pos.z) - hz * (c.x - pos.x);
                return cross > 0 ? 1 : -1;
            }
            return -1;
        }
        return l ? -1 : r ? 1 : 0;
    }

    private static boolean nearJumpPad(Vec3 pos) {
        String island = IslandDetector.graphIsland();
        IslandGraph graph = GraphRepository.get(island);
        if (graph == null) return false;
        for (IslandGraph.Node node : graph.withTag("jump_pad")) {
            if (node.distSq(pos.x, pos.y, pos.z) < 6.0 * 6.0) return true;
        }
        return false;
    }

    /** No progress for a few seconds while walking: plan a way round (see {@link #offRouteReason}). */
    private static void checkStuck(LocalPlayer player) {
        double remaining = rescuePath != null ? player.position().distanceTo(rescueTarget)
                : NavigationManager.remainingDistance();
        if (remaining < bestRemaining - STUCK_PROGRESS) {
            bestRemaining = remaining;
            bestRemainingAtMs = walkerTicks;
        } else if (walkerTicks - bestRemainingAtMs > STUCK_TICKS) {
            stuck = rescuePath == null && !needsEscape;
            bestRemainingAtMs = walkerTicks;
        }
    }

    /** Aims at an explicit yaw/pitch (a solved projectile angle, e.g. {@link EnderPearlHopper#solve}). */
    public static void lookAtAngle(float yaw, float pitch) {
        LocalPlayer player = Minecraft.getInstance().player;
        WalkCamera.aim(player == null ? yaw : yaw(yaw, player), pitch);
    }

    /** Aims at a point without walking (clicking a soul). */
    public static void lookAt(Vec3 point) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        Vec3 eye = player.getEyePosition();
        double dx = point.x - eye.x;
        double dy = point.y - eye.y;
        double dz = point.z - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) -Math.toDegrees(Math.atan2(dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        WalkCamera.aim(yaw(yaw, player), pitch);
    }

    /** How far the camera still has to turn to the current aim target, in degrees. */
    public static float aimError() { return WalkCamera.error(); }

    private static void clearKeys() {
        wantForward = false;
        wantBack = false;
        wantLeft = false;
        wantRight = false;
        wantJump = false;
        wantSprint = false;
        wantSneak = false;
    }

    private static void releaseFallbackKey() {
        if (!fallbackKeyHeld) return;
        fallbackKeyHeld = false;
        HeldKeys.releaseAll(Minecraft.getInstance());
    }

    /** One line for the start message: this player's jump, and whether Jump Boost (a God Potion) is raising it. */
    static String jumpSummary(LocalPlayer player) {
        int boost = WalkTerrain.jumpBoostLevel(player);
        double h = WalkTerrain.jumpHeight(player);
        return boost > 0
                ? String.format(Locale.US, "Jump Boost %d (god potion?) - jumps %.2f blocks", boost, h)
                : String.format(Locale.US, "no jump boost - jumps %.2f blocks", h);
    }

    public static int jumpsPressed() { return jumpsPressed; }

    public static int sidesteps() { return sidesteps; }

    public static int climbTicks() { return climbTicks; }

    public static int damageHits() { return damageHits; }

    public static int deaths() { return deaths; }

    public static int knockbacks() { return knockbacks; }

    public static boolean isRespawning() { return respawning; }

    public static int failsafes() { return failsafes; }

    public static String lastFailsafe() { return lastFailsafe; }

    public static int rescuesPlanned() { return rescuesPlanned; }

    public static int rescuesDone() { return rescuesDone; }

    public static String lastRescue() { return lastRescue; }
}
