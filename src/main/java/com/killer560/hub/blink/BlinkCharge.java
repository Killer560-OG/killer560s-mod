package com.killer560.hub.blink;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ModChat;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import org.slf4j.Logger;

import java.util.ArrayDeque;

/**
 * Blink's Charge style (killer560, 2026-10-25: "I can stand still and do a terminal then once it is done I start walking
 * and release it so I shoot 22 packets forward the instant it finishes"; "During a blink going off I should be able to
 * flick levers mine blocks and things like that").
 *
 * <p><b>Charging.</b> While Charge is on, a client tick in which he did not move and did nothing the server checks against
 * his look (no use, block click, hit, dig edge or input change) is banked: its tick-end, and the move packet a turn of the
 * camera made, are not sent. The server and GrimAC simply see a client that has fallen a little behind real time - which
 * GrimAC allows up to 1120 ms (22 ticks, see {@link BlinkConfig#GRIM_MAX_TICKS}). Every other packet goes out live, so
 * terminal clicks, levers, mining and abilities all work while charging; a tick with such an action goes out whole (its
 * move carries the look the action is checked against) and simply is not banked.
 *
 * <p><b>Shooting.</b> Only when he says so (killer560, 2026-10-25): the Charge key's release (a second press in Toggle,
 * letting go in Hold). If no movement key is down at that moment the shot is armed and fires the first tick one is, so a
 * shot never goes off standing still and moves him nowhere (his 2026-10-25 log: a dozen 0.00-block shots). The client runs the banked ticks of his own movement - the vanilla player tick, driven by the keys he is
 * really holding - one after another, each followed by its tick-end, before this tick's own. The server receives them
 * together and moves him that far in one go, and so does his screen. Nothing writes position or velocity: every one of
 * those ticks is the game's own physics on real key presses.
 *
 * <p><b>Never runs out.</b> The bank is empty after a shot and fills again whenever he stands still. A full bank stays
 * full until he fires it, through server teleports too (Hypixel re-syncs a charging player about once a second): each one
 * keeps what the oldest waiting ping answer covers, all of it after a second of charging ({@link #confirmTeleportLocked}).
 */
public final class BlinkCharge {

    private static final Logger LOGGER = BlinkLog.LOGGER;

    private record Held(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
    }

    private static final Object LOCK = new Object();
    private static volatile boolean active;
    private static Connection connection;
    private static int banked;
    /** This tick's move, kept until the tick-end says whether the tick is banked or sent. */
    private static Held stash;
    /** This tick sent something checked against his look or position: it goes out whole. */
    private static boolean busy;
    /** Re-entry from our own sends (the stash, the shot's ticks) passes straight through. */
    private static boolean passing;
    /** A teleport was just confirmed: the move that answers it goes out at once, never kept for the tick-end. */
    private static boolean teleportMoveNext;
    /**
     * Something has gone out since the last tick-end. A waiting ping answer may only go first in a tick: GrimAC's Post
     * check flags an item use followed by a ping answer before the next movement (testkit 62-argrim-1025-chargechain:
     * Auto Routes sent its use at the start of the tick, then Blink's tick sent the due answers behind it).
     */
    private static boolean tickOpen;
    /**
     * A GrimAC Post packet (dig, use, swing, swap, click, entity action...) went out since the last tick end, so after his
     * last move: a ping answer before the next move flags Post (1112-blink-ownbreak-swap, s4lava-1204). Only what keeps a
     * tick open WITHOUT this (a chunk batch ack, keep-alive or ping request between ticks) lets a tick-start catch-up go.
     */
    private static boolean postOpen;
    /** Banked ticks a shot still has to run (it stopped at {@link #SHOT_BLOCKS_PER_TICK}); they run next tick. */
    private static int shotLeft;
    private static String shotLeftWhy = "";
    /**
     * The Charge tick the split was made in. The rest waits one whole client tick before it runs (campaign-blink-1027):
     * until then a key shot's rest ran in the SAME tick (the key's fire comes before the continuation in {@link #tick}),
     * so a split shot went out as one burst - Speed III/IV shots over stairs, edges and slabs drew "moved too quickly"
     * (3D 10.6-10.7 blocks) and GrimAC Simulation 0.7-3.1 + GroundSpoof + TickTimer, and the server set them back.
     */
    private static long shotLeftAt;
    /**
     * The most a shot moves him inside one tick. The vanilla server takes more than five move packets in one of its ticks
     * as one, and sets back a player moved more than 10 blocks in it ("moved too quickly"): a Speed IV shot of 10.5 blocks
     * was set back, an 11-block one passed only when the burst happened to straddle two server ticks (testkit
     * 1025-blink-charge-far, 2026-10-25). Past this the rest of the shot runs the next tick.
     */
    private static final double SHOT_BLOCKS_PER_TICK = 9.5;
    /** Test hook: null = decide by the server (see {@link #serverTickBudget}); TRUE/FALSE forces it. */
    static Boolean tickBudgetForTest;

    /**
     * Whether the server sets back more than 10 blocks inside ONE of its ticks, so a shot past the budget is split
     * (blinkone-1105). A modern server does (above). Hypixel's 1.8 server does not: its NetHandlerPlayServer.processPlayer
     * moves the player on every flying packet and judges "moved too quickly" from the last accepted packet (10 blocks a
     * packet; a shot tick moves at most ~1), with no per-server-tick count. There the split only spread one shot over 2-3
     * bursts ~100 ms apart (owner's log 2026-11-05: 20-tick Speed shots as 8+8+4, 5+9+6). Singleplayer skips the check.
     * "Hypixel" is the real one (address and a non-local remote), not the testkit's loopback server labeled with its name.
     */
    private static boolean serverTickBudget(Minecraft client) {
        Boolean forced = tickBudgetForTest;
        return forced != null ? forced
                : !client.hasSingleplayerServer() && !com.killer560.hub.util.PerTickServerClock.onHypixel();
    }
    /*
     * 2026-10-27 (ap3-s2ee3-262-1027): the 10 blocks are per SERVER tick, measured from where its tick began, and a server
     * that falls behind ("Can't keep up") takes two or more client ticks in one of its own. A split shot's second part
     * then landed in the same server tick as the first: "Player0 moved too quickly! -6.66,0,-7.94" (8.2 + 2.2 blocks),
     * the vanilla server put him back, and GrimAC saw the 2.17-block jump (Simulation 2.166, GroundSpoof, TickTimer -
     * testkit 1027-ap3-s2ee3-blink-0.5 on 26.2 under load). So the second part waits until the server has visibly ticked
     * since the first: two of its pings have arrived (GrimAC and vanilla send one per tick), or SPLIT_WAIT_MAX_MS passed.
     * And the real ticks before a shot share its server tick too: the 10.37 blocks were 8.2 of shot on top of 2.2 of run
     * sent since that server tick began. So a shot part's budget is 9.5 less how far he has come since the server tick
     * before last (where he was when the ping before the latest one arrived) - known only while the server pings every
     * tick; with no ping in the last PING_FRESH_MS the budget is the plain 9.5.
     */
    private static net.minecraft.world.phys.Vec3 lastPingPos;
    private static long lastPingMs;
    private static net.minecraft.world.phys.Vec3 prevPingPos;
    private static long prevPingMs;
    private static final long PING_FRESH_MS = 250L;
    /**
     * No server ping for this long means the server (or the link) stalled. The held answers go at once and banking stops
     * until pings come again: GrimAC measures a stall from the newest answer it has, so answers held the usual second would
     * put every stall over its 1000 ms ping-abuse limit (blinklag-1104). The bank is kept and backed again afterwards.
     */
    private static final long STALL_MS = 150L;
    /**
     * The usual ping gap and how much it swings (running averages): a stall is a gap well past what this link does, never
     * under STALL_MS and never over STALL_MAX_MS. A fixed 150 ms took a jittery link's late pings (gaps of 152-195 ms with the
     * latency swinging 120 ms) and a 9 TPS server's 111 ms ticks as stalls, sent the answers early every few ticks and left
     * every shot waiting for still ticks while he sprinted (1027-blink-c-jitter / -slowserver "did not act" since
     * blinklag-1104). A real 250 ms stall still trips it on a steady link (1026-blink-lag). The swing rises fast and falls
     * slowly, and both are kept across Charge on/off (it is the link's, not the charge's): reset at charge-on, a quiet bank
     * fill let it fall to a few ms, and the first jitter gap after it read as a stall (jitter base 300, shot 0).
     */
    private static double gapAvgMs = 50.0;
    private static double gapDevMs;
    private static final long STALL_MAX_MS = 400L;

    private static long stallAfterMs() {
        return Math.clamp(Math.round(gapAvgMs + 100.0 + 3.0 * gapDevMs), STALL_MS, STALL_MAX_MS);
    }
    private static volatile boolean stalled;
    private static long stallsSeen;
    private static long pongsAtSplit;
    private static long splitAtMs;
    private static boolean splitWaitSaid;
    private static final long SPLIT_WAIT_MAX_MS = 300L;
    private static final int SPLIT_WAIT_PINGS = 2;
    /**
     * s4charge-1203 (killer560 12-03: "0 pauses"): a shot paused at a wall goes on the moment the server's break is back
     * and answered, with no split wait after it. The break came from a dig inside the first part, so the server has read
     * that part and ticked since (its update and a ping after it are in): the rest lands in a later server tick.
     */
    private static boolean pauseBackNow;
    /**
     * The answers to the server's pings, each sent {@link #ANSWER_DELAY_MS} after it was made while Charge is on (killer560,
     * 2026-10-25: the charge must never be dropped for time). GrimAC measures how far behind real time he may be from the
     * last ping he answered when a tick next arrives (Timer / TimerLimit lastMovementPlayerClock, javap 2.3.74): answered
     * live, every tick sent while charging - a lever's, a dig's, or a normal one once the bank is full - brought that clock
     * to the present and the bank was gone (testkit 1025-blink-charge, first run: every shot flagged Timer). With every
     * answer a steady second late, that clock is always a second old, so TimerLimit's own floor (real time - 1000 ms
     * ping-abuse-limit - 120 ms drift) is what binds and a full bank is always allowed; every answer still goes within a
     * second, far inside Grim's 60 s max-transaction-time. To Grim he is a player with a second of ping. In order, always.
     */
    private record Answer(Held held, long madeMs) {
    }

    private static final ArrayDeque<Answer> answers = new ArrayDeque<>();
    static final long ANSWER_DELAY_MS = 1050L;

    /**
     * The delay actually used: what the bank needs, so the answers are no later than they must be. GrimAC clamps the timer
     * balance up to (the answered ping's time - 120 ms drift), but never further back than now - 1000 ms (TimerLimit), so a
     * full bank of B ticks needs the balance 50 B + 50 ms behind with the oldest answer at least that old even right after
     * the due ones went: D = 50 B + 50 (1050 ms for twenty).
     */
    static long answerDelayMs() {
        // The bank to cover, not just the cap: a bank kept when Charge Ticks was lowered (or an owner's smaller cap) is
        // larger than the cap, and with the cap's shorter delay GrimAC never covered it - the shot after a hold drew Timer
        // however long he stood (1027-blink-c-mixed: "C2 (bank 17)", campaign-blink-1027).
        int need = Math.max(cap(), banked + shotLeft);
        // A full bank's answers wait 1050 ms (the bank and the firing tick), so the oldest is near a second old whenever
        // it is read and GrimAC's floor near its cap (TimerLimit.limitFallBehind: now - 1000 ms - drift; 1120 ms of room
        // for 1050). At 990 ms a leap batch's oldest answer was 907 ms and the shot drew TimerLimit on p3sim (owner's log
        // 16:54:28). 1150 ms drew TimerLimit on two kept-teleport shots at 150 ms (1027-blink-c-keep-delay, ts3).
        return Math.clamp(50L * need + 50L, 0L, ANSWER_DELAY_MS);
    }

    /** Always false: a server teleport keeps the bank, and only {@link #SETTLE_TICKS} after a moving one go out unbanked. */
    public static boolean settling() {
        return false;
    }

    /** The last server teleport did not move him (an in-place re-sync): its confirm leaves the bank alone. */
    private static volatile boolean teleportInPlace;
    private static long inPlaceTeleports;
    private static long movingTeleports;

    /** Blink's server-position hook, before vanilla answers it: how far the teleport moves him. Render thread. */
    static void noteServerTeleport(net.minecraft.world.phys.Vec3 from, net.minecraft.world.phys.Vec3 to, double dist) {
        teleportInPlace = dist < 0.1;
        if (!teleportInPlace) {
            // The split's budget reads how far he moved since the ping before last; across a teleport that is the teleport
            // itself, and the first part after a 19-block leap got 0 blocks (one tick, then a wait - testkit
            // 1027-blink-breaker-leap). Start that count again where the server put him.
            prevPingPos = null;
            lastPingPos = null;
        }
        if (active) {
            BlinkLog.event("charge: server teleport %.2f blocks, client at %s, server put him at %s, bank %d, %d answer(s) "
                    + "waiting (oldest %d ms) - %s", dist, BlinkLog.fmt(from), BlinkLog.fmt(to), banked, answers.size(),
                    oldestAnswerAgeMs(), (teleportInPlace ? "in place (re-sync)" : "moved") + ", bank kept (" + banked + ")");
        }
        lastTpMs = System.currentTimeMillis();
        // A teleport soon after a shot that undoes it is the server refusing the shot. GrimAC puts him back where the shot
        // started; Hypixel puts him back further, where it last accepted him (his 26.3 log 2026-11-11: four shots set back
        // 24-42 blocks to a spot behind the shot's start, and the old "at the start" test counted "0 set back").
        // A leap he clicked moves him far back from a shot's end too (S4: 38 blocks to the teammate): not a refused shot.
        boolean leaped = System.currentTimeMillis() - com.killer560.hub.pathfinding.MoveHooks.lastLeapMs.getAsLong() < LEAP_TP_MS;
        if (ticksSinceShot <= 40 && lastShotFrom != null && lastShotTo != null && to != null && dist > 0.5
                && !lastShotSetBack && !leaped && undoesShot(to)) {
            shotsSetBack++;
            lastShotSetBack = true;
            BlinkLog.event("SHOT SET BACK: %d tick(s) after shot #%d the server put him at %s (the shot went %s -> %s), the "
                    + "client was at %s; setback #%d of %d shot(s); the shot fired under: %s", ticksSinceShot, shots,
                    BlinkLog.fmt(to), BlinkLog.fmt(lastShotFrom), BlinkLog.fmt(lastShotTo), BlinkLog.fmt(from), shotsSetBack,
                    shots, lastShotCond);
            com.killer560.hub.util.ServerCorrections.report("Blink", "the server set back a charge shot - carrying on", dist);
        } else if (ticksSinceShot <= 40 && dist > 0.5) {
            BlinkLog.event("server teleport %d tick(s) after shot #%d: %.2f blocks, client at %s, server put him at %s - not "
                    + "back to the shot's start", ticksSinceShot, shots, dist, BlinkLog.fmt(from), BlinkLog.fmt(to));
        }
    }

    private static final long LEAP_TP_MS = 3000L;

    /** Ticks since the last shot (capped), the shot's start and end: a setback after a shot is told apart from a warp. */
    private static int ticksSinceShot = Integer.MAX_VALUE;
    private static net.minecraft.world.phys.Vec3 lastShotFrom;
    private static net.minecraft.world.phys.Vec3 lastShotTo;
    private static long shotsSetBack;
    private static boolean lastShotSetBack;
    /** What the last shot fired under (teleport and hold timing, unbacked ticks), for its setback or kept line. */
    private static String lastShotCond = "";
    /** When the last server teleport arrived. */
    private static long lastTpMs;

    /** The server's position is back at or behind the first half of the last shot (along its own direction). */
    private static boolean undoesShot(net.minecraft.world.phys.Vec3 to) {
        net.minecraft.world.phys.Vec3 path = lastShotTo.subtract(lastShotFrom);
        double len = path.length();
        if (len < 1.0) {
            return to.distanceTo(lastShotFrom) < 0.75;
        }
        return to.subtract(lastShotFrom).dot(path) / len < len / 2 && to.distanceTo(lastShotTo) > len / 2;
    }

    /**
     * Hypixel (Watchdog, not GrimAC) sets him back around a teleport: right after a teleport's confirm and the answers
     * sent with it, and after a teleport hold lets go its burst, a re-sync teleport often follows within ~0.55 s (his 26.3
     * log 2026-11-11: in-place re-syncs in pairs 224-556 ms apart while charging; shot #10 fired ~1 s after an etherwarp's
     * confirm and was set back 0 ticks later by one already on its way). A shot fired inside that window is lost with it,
     * so on Hypixel a shot waits until no teleport has come or been let go for this long. GrimAC never needed it.
     */
    static final long HYPIXEL_TP_QUIET_MS = 750L;
    /** Test hook: null = the real hypixel.net; TRUE/FALSE forces the Hypixel rules above. */
    static Boolean hypixelForTest;

    static boolean onHypixel() {
        Boolean forced = hypixelForTest;
        return forced != null ? forced : com.killer560.hub.util.PerTickServerClock.onHypixel();
    }

    /** How long a shot must still wait on Hypixel after the last teleport or hold release (0: none). */
    private static long hypixelQuietLeftMs() {
        if (!onHypixel()) {
            return 0L;
        }
        long last = lastTpMs;
        return last == 0L ? 0L : Math.max(0L, last + HYPIXEL_TP_QUIET_MS - System.currentTimeMillis());
    }

    private static String agoMs(long at) {
        return at == 0L ? "never" : (System.currentTimeMillis() - at) + " ms";
    }

    public static long shotsSetBack() {
        return shotsSetBack;
    }

    /** How long the oldest waiting ping answer has waited, ms (0 when none). */
    public static long oldestAnswerAgeMs() {
        synchronized (LOCK) {
            Answer a = answers.peekFirst();
            return a == null ? 0 : System.currentTimeMillis() - a.madeMs();
        }
    }

    /** The longest any answer has waited when it was sent, ms, and the most waiting at once (for the status line). */
    private static long maxAnswerWaitMs;
    private static int maxAnswersWaiting;

    public static long maxAnswerWaitMs() {
        return maxAnswerWaitMs;
    }

    public static int maxAnswersWaiting() {
        return maxAnswersWaiting;
    }

    public static long inPlaceTeleports() {
        return inPlaceTeleports;
    }

    public static long movingTeleports() {
        return movingTeleports;
    }

    /** A shot is waiting for a movement key (the release came while he stood still). */
    private static boolean armed;
    /** The armed shot ends charging when it fires (Hold mode's release). */
    private static boolean offAfterShot;
    private static boolean keyWasDown;

    public static boolean isArmed() {
        return armed;
    }
    private static long answersHeldTotal;

    /**
     * What else runs in each of a shot's ticks, before his movement (killer560, 2026-10-25: a blink that runs him into
     * breaker blocks should mine them, and one past a lever should still flick it). A shot's ticks all run inside one
     * real tick, where the auras would get one turn between them; these give each shot tick the turn a real tick gives
     * it, in a real tick's order: ActionGate's new tick, then the auras' START work, then his movement and the tick-end.
     */
    private static final java.util.List<java.util.function.Consumer<Minecraft>> SHOT_TICK_HOOKS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** A feature that acts on what he passes (an aura) adds its START tick here. Cheat build only matters. */
    public static void addShotTickHook(java.util.function.Consumer<Minecraft> hook) {
        SHOT_TICK_HOOKS.add(hook);
    }

    /**
     * Run at the END of each shot tick, after its movement and tick-end (2026-10-27): a feature that steers him tick by
     * tick (AP3) does its END work here, so the next shot tick moves on the keys and rotation it chose for that tick, not
     * on one set frozen for the whole shot. Before this a 20-tick AP3 release replayed the run's keys straight off a
     * platform in his S2 (Mod Only Test log 00:15:34).
     */
    private static final java.util.List<java.util.function.Consumer<Minecraft>> SHOT_TICK_END_HOOKS =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Asked before each shot tick: a reason ends the shot there, and the rest stays banked. Null = go on. */
    private static final java.util.List<java.util.function.Function<Minecraft, String>> SHOT_GUARDS =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    /** The shot loop is running (a driver's END work is inside it). */
    private static volatile boolean inShotLoop;
    /** An endFor that came while the shot loop ran: done once the loop is out. */
    private static volatile String pendingEnd;
    private static volatile String lastShotStoppedBy;

    public static void addShotTickEndHook(java.util.function.Consumer<Minecraft> hook) {
        SHOT_TICK_END_HOOKS.add(hook);
    }

    public static void addShotGuard(java.util.function.Function<Minecraft, String> guard) {
        SHOT_GUARDS.add(guard);
    }

    /** Why the last shot ended before its count (a guard), or null when it ran out. */
    public static String lastShotStoppedBy() {
        return lastShotStoppedBy;
    }

    /** The shot loop is running now (a hook asking from inside it). */
    public static boolean inShotLoop() {
        return inShotLoop;
    }

    /** Counts shot loops started (a feature's note about "this shot" goes stale with the next). */
    public static long shotSerial() {
        return shotSerial;
    }

    private static volatile long shotSerial;

    private static void runShotTickEndHooks(Minecraft client) {
        for (java.util.function.Consumer<Minecraft> hook : SHOT_TICK_END_HOOKS) {
            try {
                hook.accept(client);
            } catch (RuntimeException e) {
                LOGGER.error("[Blink] a shot-tick end hook threw", e);
            }
        }
    }

    /**
     * Asked before each shot tick: a reason PAUSES the shot there (the rest waits, as a split does) until it clears and
     * GrimAC has heard of it - a wall Breaker Aura asked the server to break that the server has not broken yet
     * (owner's p3sim log 16:54:51 / 16:55:05: walking through it on a zero-ping prediction drew Simulation .001-.7).
     */
    private static final java.util.List<java.util.function.Function<Minecraft, String>> SHOT_PAUSES =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private static String pausedWhy;
    private static long pausedAtMs;
    private static long shotPauses;
    /** The longest a shot pauses for the world; after it the rest stays banked (logged). */
    private static final long SHOT_PAUSE_MAX_MS = 2000L;

    public static void addShotPause(java.util.function.Function<Minecraft, String> pause) {
        SHOT_PAUSES.add(pause);
    }

    public static long shotPauses() {
        return shotPauses;
    }

    /** This tick's physics was skipped because the shot is paused (set at aiStep, read by the tick-end). Render thread. */
    private static boolean pauseFrozen;
    private static long pauseHeldTicks;

    /**
     * True while a shot is paused (the rest waits for a Breaker Aura wall): his physics and every automated world action
     * wait, and the tick is withheld uncounted, so no game time passes for him on either side. Live ticks during the pause
     * walked him into the wall still standing on the client and off its ledge, and the pause then ended because he had
     * fallen below the wall, not because it was gone: the rest of the shot fell 8 blocks into the lava (blinkbreaker-1110,
     * owner's boss sim 17:39:25, AP3 #38). Never past the position gap a reminder must keep (BadPacketsR).
     */
    public static boolean pauseHolds() {
        return shotPaused() && rebackKeepsPositions();
    }

    /**
     * A shot is paused: no automated world action goes out, not even on a tick sent for the position reminder. A Breaker
     * Aura dig on that tick rode a look a withheld tick had carried and drew experimental RotationBreak once per paused
     * shot (blinkbreaker-1110, 1027-blink-breaker-leap/-stand).
     */
    public static boolean shotPaused() {
        return active && shotLeft > 0 && pausedWhy != null && !inShotLoop;
    }

    /** LocalPlayer.aiStep head (Ap3FreezeMixin): skip his physics this tick while {@link #pauseHolds()}. */
    public static boolean takePauseFreeze() {
        if (!pauseHolds()) {
            return false;
        }
        pauseFrozen = true;
        pauseHeldTicks++;
        return true;
    }

    /** Ticks of his physics skipped and withheld while a shot was paused (testkit, log). */
    public static long pauseHeldTicks() {
        return pauseHeldTicks;
    }

    /**
     * A withheld tick: drops the held packet, owing the server its look when it carried one, and takes the tick back off
     * vanilla's position reminder count. The server never saw the tick, so a reminder counted with it came early by the
     * server's count, and GrimAC's experimental BadPacketsV flags a still position packet fewer than 19 ticks after the
     * last (ship3fix2-1104: every Blink case on experimental checks).
     */
    private static boolean sprintFlip(net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket p) {
        return p.getAction() == net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.START_SPRINTING
                || p.getAction() == net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.STOP_SPRINTING;
    }

    private static void dropStash() {
        boolean position = false;
        if (stash != null && stash.packet() instanceof ServerboundMovePlayerPacket m) {
            position = m.hasPosition();
            if (m.hasRotation()) {
                rotationOwed = true;
                owedYaw = m.getYRot(0f);
                owedPitch = m.getXRot(0f);
            }
        }
        stash = null;
        if (Minecraft.getInstance().player instanceof com.killer560.hub.util.mixin.BlinkReminderAccessor r) {
            if (position) {
                // Vanilla restarted its count for a position that never left: the next tick has to carry one.
                r.killer560$setPositionReminder(19);
                positionOwed = true;
            } else {
                r.killer560$setPositionReminder(Math.max(0, r.killer560$positionReminder() - 1));
            }
        }
    }

    /** A dropped position has not been resent yet. */
    private static volatile boolean positionOwed;

    public static boolean positionOwed() {
        return positionOwed;
    }

    private static String shotPauseReason(Minecraft client) {
        return firstReason(SHOT_PAUSES, client, "pause", null);
    }

    private static String shotGuardReason(Minecraft client) {
        return firstReason(SHOT_GUARDS, client, "guard", "a shot guard threw");
    }

    /** The first non-null answer of {@code checks}; one that throws is logged, and answers {@code onThrow} when that is set. */
    private static String firstReason(java.util.List<java.util.function.Function<Minecraft, String>> checks, Minecraft client,
                                      String what, String onThrow) {
        for (java.util.function.Function<Minecraft, String> check : checks) {
            try {
                String r = check.apply(client);
                if (r != null) {
                    return r;
                }
            } catch (RuntimeException e) {
                LOGGER.error("[Blink] a shot " + what + " threw", e);
                if (onThrow != null) {
                    return onThrow;
                }
            }
        }
        return null;
    }

    private static int shotTickActions;
    private static int shotPacketsSent;
    /** True while a shot's ticks are running (Breaker Aura predicts its breaks then: see {@link #inShot}). */
    private static volatile boolean shooting;
    /** Milliseconds the shots have run ahead of the wall clock: every shot tick is 50 ms to the server. */
    private static volatile long shotMsAhead;

    /**
     * A clock for features that time things in milliseconds (Secret Aura's 150 ms in-reach delay): the wall clock plus
     * 50 ms for every shot tick so far, so a shot's ticks count as the time they are to the server. Without it a lever
     * a shot passed was only clicked on the real tick after the shot (testkit 1025-blink-shot-lever, 2026-10-25). Never
     * goes backwards.
     */
    public static long nowMs() {
        return System.currentTimeMillis() + shotMsAhead;
    }

    /** Set for one tick by a driver that skipped his physics this tick (AP3's momentum-keeping charge). */
    private static volatile boolean frozenTick;
    private static long frozenTicksSent;

    /** A driver skipped his physics this tick: its tick-end banks wherever he is (mid-air too). Render thread. */
    public static void noteFrozenTick() {
        frozenTick = true;
    }

    private static long rolledTicks;
    private static int rollRun;

    /**
     * A paused tick that cannot bank (a full bank, an in-place re-sync): the tick-end goes out bare, as one real tick of a
     * player who did not move, so the lag stays at the bank and his kept velocity is never checked against a still spot.
     * Its same-spot move (a reminder, a turn) is dropped for the same reason. Lock held; false = not a plain roll, send as usual.
     */
    private static boolean rollTick() {
        if (busy && !tpOnly || shotLeft != 0) {
            rollRun = 0;
            return false;
        }
        busy = tpOnly = false; // an in-place re-sync's answer went out on its own: his physics stays paused
        dropStash(); // a same-spot move: a turn is owed and goes later, as a banked tick's does
        flushPreLocked();
        rolledTicks++;
        if (rollRun++ == 0) {
            BlinkLog.event("charge: bank full (%d) under a held tick - rolling: each held tick goes out bare, the bank stays", banked);
        }
        return true;
    }

    /** Only a teleport confirm and its answer went out this tick. */
    private static boolean tpOnly;

    /** Held ticks that went out bare on a full bank ({@link #rollTick}), for the testkit. */
    public static long rolledTicks() {
        return rolledTicks;
    }

    /** Frozen ticks that could not be banked and went out (a mismatch the server may see), for the log and the testkit. */
    public static long frozenTicksSent() {
        return frozenTicksSent;
    }

    /** This tick's tick-end would bank (charging, no shot pending, room in the bank). */
    public static boolean canBankNow() {
        return active && !shotPending() && banked < cap()
                && connection != null && connection.isConnected();
    }

    /** A shot's ticks are running now (render thread). */
    public static boolean inShot() {
        return shooting;
    }

    /** Shot ticks in which an aura sent something (a dig, a lever click), for the testkit and the log. */
    public static int shotTickActions() {
        return shotTickActions;
    }

    private static void runShotTickHooks(Minecraft client) {
        com.killer560.hub.util.ActionGate.onClientTick(client);
        for (java.util.function.Consumer<Minecraft> hook : SHOT_TICK_HOOKS) {
            try {
                hook.accept(client);
            } catch (RuntimeException e) {
                LOGGER.error("[Blink] a shot-tick hook threw", e);
            }
        }
    }

    private static long shots;
    private static long shotTicks;
    private static int lastShotTicks;
    private static double lastShotBlocks;
    private static long bankedTotal;

    private BlinkCharge() {
    }

    /** Blink's send hook, before its own hold. True when the packet is not to be sent now. Any thread. */
    static boolean onSend(Connection c, Packet<?> packet, ChannelFutureListener listener, boolean flush) {
        if (!active) {
            return false;
        }
        synchronized (LOCK) {
            return onSendLocked(c, packet, listener, flush);
        }
    }

    /**
     * Blink's send hook, first of all (Charge or a hold): a move that goes out while a banked tick's look is owed is sent
     * with that look instead. True when the move was re-sent (the original is not to be sent).
     */
    static boolean carryOwedLook(Connection c, Packet<?> packet, ChannelFutureListener listener, boolean flush) {
        if (packet instanceof ServerboundUseItemPacket) {
            useUnmoved = true;
        } else if (packet instanceof ServerboundClientTickEndPacket) {
            // A use whose look a banked tick already "sent" gets no move from vanilla: report it before the tick-end,
            // or the server still has the old look there (BadPacketsJ: a chest click, a still wait, then the warp).
            LocalPlayer player = Minecraft.getInstance().player;
            if (rotationOwed && useUnmoved && !movedThisTick && stash == null && player != null) {
                rotationOwed = false;
                c.send(new ServerboundMovePlayerPacket.Rot(owedYaw, owedPitch, player.onGround(),
                        player.horizontalCollision));
            }
            useUnmoved = movedThisTick = false;
        } else if (packet instanceof ServerboundMovePlayerPacket) {
            movedThisTick = true;
        }
        if (rotationOwed && packet instanceof ServerboundMovePlayerPacket move) {
            // A banked tick took a turn of the camera with it (its move was not sent), and vanilla, having "sent" it,
            // will not report that look again until he turns once more. The next move that goes out carries it, or
            // the server keeps the old look and every tick of the next shot runs the wrong way for GrimAC
            // (Simulation 0.13-0.34 on each of 20 ticks after a 180 turn, testkit 1025-blink-charge 2026-10-25).
            rotationOwed = false;
            if (!move.hasRotation() && !(owedYaw == wireYaw && owedPitch == wirePitch)) { // the server's look already: a repeat is AimDuplicateLook
                Packet<?> withLook = move.hasPosition()
                        ? new ServerboundMovePlayerPacket.PosRot(move.getX(0), move.getY(0), move.getZ(0), owedYaw,
                        owedPitch, move.isOnGround(), move.horizontalCollision())
                        : new ServerboundMovePlayerPacket.Rot(owedYaw, owedPitch, move.isOnGround(),
                        move.horizontalCollision());
                rotationsCarried++;
                c.send(withLook, listener, flush);
                return true;
            }
            if (move.hasRotation() && move.getYRot(0f) == wireYaw && move.getXRot(0f) == wirePitch) {
                // Turned back to the look the server still has (the turn away was banked): a repeated look is AimDuplicateLook.
                c.send(move.hasPosition()
                        ? new ServerboundMovePlayerPacket.Pos(move.getX(0), move.getY(0), move.getZ(0), move.isOnGround(),
                        move.horizontalCollision())
                        : new ServerboundMovePlayerPacket.StatusOnly(move.isOnGround(), move.horizontalCollision()), listener, flush);
                return true;
            }
        }
        return false;
    }

    private static boolean onSendLocked(Connection c, Packet<?> packet, ChannelFutureListener listener, boolean flush) {
        {
            if (!active || c != connection) {
                return false;
            }
            boolean answer = packet instanceof net.minecraft.network.protocol.common.ServerboundPongPacket;
            if (packet instanceof ServerboundPlayerActionPacket pa
                    && (pa.getAction() == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
                    || pa.getAction() == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK)) {
                noteOwnDigLocked(pa.getPos());
            }
            if (passing && !answer && !(packet instanceof ServerboundMovePlayerPacket)
                    && !(packet instanceof ServerboundClientTickEndPacket)) {
                shotPacketsSent++;
            }
            if (!answer && !passing) {
                // Only the client's own sends open and close a tick. Before 2026-10-26 our own re-sends counted too: a
                // tick that was not banked sends its kept move from inside the tick-end's hook, and that move re-opened
                // the tick, so while he moved with Charge on no answer was ever sent at a tick start - 18 waiting, the
                // oldest 1660 ms, at a 140 ms delay (testkit 1026-ap3-blink-3); walking long enough would reach GrimAC's
                // 60 s transaction limit.
                // Not for a teleport's confirm: it sends every answer through its ping back to back anyway, and releasing the
                // due ones first left the batch a younger oldest answer than the bank needs, so a covered leap took the
                // slow hold (1027-blink-c-keep-delay "walking after the tp" at 50 ms, ts9).
                // Nor while a block change waits for its answer: that answer must go at a tick START, before his physics
                // runs on the changed block (pumpDeferredBlocks); sent mid-tick, GrimAC had the wall gone for a move the
                // client made against it - Simulation .0077 decaying (1027-blink-breaker-stand at 50 ms, ts11).
                if (!tickOpen && heldBlocks.isEmpty()
                        && !(packet instanceof net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket)) {
                    releaseDueAnswersLocked(System.currentTimeMillis());
                }
                tickOpen = !(packet instanceof ServerboundClientTickEndPacket);
                postOpen = tickOpen && !(packet instanceof ServerboundMovePlayerPacket) && (postOpen
                        || !(packet instanceof net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket
                        || packet instanceof net.minecraft.network.protocol.common.ServerboundKeepAlivePacket
                        || packet instanceof net.minecraft.network.protocol.ping.ServerboundPingRequestPacket));
            }
            if (passing) {
                // Held actions go before anything a shot tick sends: a held scroll sent after the aimed use's own fresh
                // hotbar change put the old slot back and repeated one (BadPacketsA, 1105-zpew-aimed-same-swap on 26.2).
                if (!answer && !flushingPre) {
                    flushPreLocked();
                }
                return false;
            }
            if (answer) {
                LocalPlayer me = Minecraft.getInstance().player;
                if (me != null) {
                    prevPingPos = lastPingPos;
                    prevPingMs = lastPingMs;
                    long gap = System.currentTimeMillis() - lastPingMs;
                    if (lastPingMs > 0 && gap < 1000L) {
                        double d = Math.abs(gap - gapAvgMs);
                        gapDevMs += (d - gapDevMs) / (d > gapDevMs ? 4.0 : 64.0);
                        gapAvgMs += (gap - gapAvgMs) / 16.0;
                    }
                    lastPingPos = me.position();
                    lastPingMs = System.currentTimeMillis();
                }
                stalled = false;
                if (routeRunning() && answers.isEmpty()) {
                    pushAnswerNext = false;
                    routeAnswers++;
                    return false; // a route of ours is running: every answer goes at once (noteRoute)
                }
                Answer a = new Answer(new Held(packet, listener, flush), System.currentTimeMillis());
                answers.addLast(a);
                markHeldBlocksLocked(a);
                answersHeldTotal++;
                maxAnswersWaiting = Math.max(maxAnswersWaiting, answers.size());
                if (pushAnswerNext) {
                    // The ping GrimAC sent after a push (an explosion's knockback, a velocity) - it and everything before it
                    // go now, so GrimAC knows the push reached him before his next move (owner's p3sim log 16:54:42, a
                    // superboom with Charge on: Simulation 2.07 decaying x4 and a 6-block correction - GrimAC predicts the
                    // knockback only from the answer to that ping, which waited a second while he already flew).
                    pushAnswerNext = false;
                    // Back to back, oldest first and no move between: GrimAC's floor lands on the oldest (as at a teleport),
                    // so a full enough wait keeps the bank covered.
                    long oldestAge = System.currentTimeMillis() - answers.peekFirst().madeMs();
                    boolean coverKept = oldestAge >= 50L * (banked + shotLeft + 1) - TP_BATCH_SLACK_MS;
                    int sent = 0;
                    while (!answers.isEmpty()) {
                        sendLocked(answers.pollFirst().held());
                        sent++;
                    }
                    connection.flushChannel();
                    pushReleases++;
                    if (banked + shotLeft > 0 && !coverKept) {
                        rebackBank();
                    }
                    BlinkLog.event("charge: the server pushed him (%s) - %d answer(s) sent at once so GrimAC sees the push "
                            + "(oldest %d ms); bank kept (%d)%s", pushWhy, sent, oldestAge, banked, banked + shotLeft > 0
                            ? (coverKept ? ", still covered" : ", backed again on the next " + unbacked + " still tick(s)") : "");
                }
                return true;
            }
            if ((packet instanceof net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
                    || packet instanceof net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket)) {
                // A sprint or sneak action, or a hotbar change, goes right before the next move that is SENT. In a banked
                // tick the move is withheld; the action sent alone sat after his last sent move, and the next answer made
                // GrimAC's Post check flag it ("entity action", owner's p3sim log 16:54:25: AP3's frozen charge flips sprint;
                // "held item change", his scroll while charged, 1105-blink-charge-same-swap). A use or click flushes it first.
                // A sprint flip held while its tick was withheld (a paused shot, a banked tick) undoes the one before it:
                // both went out before one move and GrimAC's experimental BadPacketsX flagged two sprint actions with no
                // tick between (blinkbreaker-1110, gap-leap). The pair cancels, so neither goes.
                if (packet instanceof net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket pc
                        && preHeld.removeIf(h -> h.packet() instanceof net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket o
                        && sprintFlip(o) && sprintFlip(pc))) {
                    return true;
                }
                preHeld.addLast(new Held(packet, listener, flush));
                return true;
            }
            if (packet instanceof ServerboundMovePlayerPacket && teleportMoveNext) {
                flushPreLocked();
                // The answer to a teleport goes right behind its confirm. Kept for the tick-end, the next landing's confirm
                // overtook it when a Charged Chain's landings came back together, and GrimAC matched neither (BadPacketsN,
                // TickTimer, Simulation 6.0 - testkit 62-argrim-1025-chargechain, 2026-10-25).
                teleportMoveNext = false;
                // A move sent live makes its tick unbankable: a withheld tick-end left it open, and the mod's next command
                // (Mod Chat's /locraw at END_CLIENT_TICK) came after a move with no tick-end - experimental GrimAC
                // PacketOrderO (1026-blink-dimension-charge, cheatfail-1112: the confirm's move came a tick late, banked).
                busy = true;
                return false;
            }
            if (packet instanceof ServerboundMovePlayerPacket) {
                if (stash != null) {
                    // A second move in one tick (a teleport accept's answer): the first goes out as it was.
                    sendLocked(stash);
                    busy = true; // sent: this tick's tick-end must go too
                }
                stash = new Held(packet, listener, flush);
                return true;
            }
            if (packet instanceof ServerboundClientTickEndPacket) {
                boolean frozen = frozenTick;
                frozenTick = false;
                // A tick whose physics a driver skipped (AP3's momentum-keeping charge) banks in mid-air too: he did not
                // move because no game time passed for him, which is exactly what a banked tick tells the server.
                boolean still = frozen || stillThisTick();
                boolean settling = settleTicks > 0;
                if (settling) {
                    settleTicks--;
                }
                if (pauseFrozen) {
                    // A tick a paused shot held (takePauseFreeze): it never happened for him, so it never reaches GrimAC.
                    pauseFrozen = false;
                    if (!busy) {
                        dropStash();
                        return true;
                    }
                    frozenTicksSent++;
                    BlinkLog.event("charge: a tick held by the shot's pause had an action in it - sent as it was");
                }
                if (!frozen && automatedTurnUnheard()) {
                    busy = true;
                    tpOnly = false;
                }
                // While re-backing, a still tick is withheld only if the next position still goes in time (BadPacketsR).
                boolean posInTime = unbacked <= 0 || !still || rebackKeepsPositions();
                if (!posInTime) {
                    rebackPosTicks++;
                }
                boolean route = routeRunning();
                boolean fits = withholdFits();
                boolean bank = !busy && banked < cap() && still && shotLeft == 0 && !settling && !stalled && posInTime && !route
                        && fits && (owner != null || !BlinkConfig.getInstance().isChargeNodesOnly()); // Charge Only On Charge Nodes
                if (!fits && !busy && banked < cap() && still && System.currentTimeMillis() - gapSaidMs > 1000L) {
                    gapSaidMs = System.currentTimeMillis();
                    BlinkLog.event("charge: tick sent at bank %d - Hypixel re-syncs after about a second with no tick from "
                            + "him (the last left %d ms ago)", banked, System.currentTimeMillis() - lastFlyingLeftMs);
                }
                // Ticks of a kept bank GrimAC no longer backs (the waiting answers went out early: a hold, a configuration
                // phase) are backed again first, by withholding still ticks without counting them (campaign-blink-1027).
                boolean reback = !busy && unbacked > 0 && still && shotLeft == 0 && !settling && !stalled && posInTime
                        && !route && fits;
                if (reback) {
                    dropStash();
                    busy = false;
                    frozenTick = false;
                    unbacked--;
                    rebackedTotal++;
                    if (unbacked == 0) {
                        BlinkLog.event("charge: the kept bank (%d) is backed again - %d still tick(s) withheld since the "
                                + "answers went out early, %d sent between them for a position in time", banked, rebackRun + 1,
                                rebackPosTicks);
                        rebackRun = 0;
                        rebackPosTicks = 0;
                    } else {
                        rebackRun++;
                    }
                    return true;
                }
                if (frozen && !bank && rollTick()) {
                    return false;
                }
                if (frozen && !bank) {
                    frozenTicksSent++;
                    BlinkLog.event("charge: a tick with his physics skipped could not be banked (%s) - sent as it was",
                            busy ? "an action went out in it" : "the bank is full");
                }
                busy = tpOnly = false;
                if (bank) {
                    dropStash();
                    banked++;
                    bankedTotal++;
                    if (banked >= cap()) {
                        BlinkLog.event("charge: bank full (%d tick(s)) after %d ms since it was last empty; %d answer(s) "
                                + "waiting (oldest %d ms)", banked, System.currentTimeMillis() - bankEmptySinceMs,
                                answers.size(), oldestAnswerAgeMs());
                    }
                    return true;
                }
                if (stash != null) {
                    sendLocked(stash);
                    stash = null;
                } else {
                    // A tick that goes out without a move (vanilla sends none when he has not moved): its held actions go
                    // now, inside their own tick, not after it.
                    flushPreLocked();
                    sendOwedLookLocked();
                }
                return false;
            }
            if (packet instanceof net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket) {
                if (stash != null) {
                    sendLocked(stash); // a move made before this confirm goes before it
                    stash = null;
                }
                if (!teleportInPlace) {
                    // GrimAC must see him stand after a moving teleport before the next banked tick: banked from the
                    // confirm on, the first move it saw after the teleport was the next shot's first, sprinting one, and
                    // it was set back (Simulation .10 decaying; 1026-blink-setback-shot and -setback-variants, a shot set
                    // back while he still had speed; blinkkept-1111 put this back after blinktp-1111 dropped it).
                    settleTicks = SETTLE_TICKS;
                }
                confirmTeleportLocked();
                // The move vanilla sends right behind the confirm goes live too (teleportMoveNext), and this tick is not
                // banked: an action went in it.
                teleportMoveNext = true;
                tpOnly = !busy || tpOnly;
                busy = true;
                return false;
            }
            if (checkedAgainstLook(packet)) {
                busy = true;
                tpOnly = false;
                flushPreLocked();
                if (stash != null) {
                    sendLocked(stash);
                    stash = null;
                }
            }
            return false;
        }
    }

    /**
     * The camera is held off the body, so the look in this tick's move (or one a banked tick kept back) is an automated
     * action's aim: banked, the action would wait for the server to hear it for as long as he stands still. Not a charge a
     * feature drives (AP3): it steers the body under its own view and times its own bank. Lock held.
     */
    private static boolean automatedTurnUnheard() {
        return owner == null && com.killer560.hub.util.ViewFreeze.isHeld() && (rotationOwed
                || stash != null && stash.packet() instanceof ServerboundMovePlayerPacket m && m.hasRotation());
    }

    /**
     * A tick going out with no move of its own while a banked tick's look is owed: vanilla counts that look as sent, so
     * without this the server kept the old one until the next position reminder. Lock held.
     */
    private static void sendOwedLookLocked() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (!rotationOwed || player == null) {
            return;
        }
        rotationOwed = false;
        if (owedYaw != wireYaw || owedPitch != wirePitch) { // a repeated look is AimDuplicateLook
            rotationsCarried++;
            sendLocked(new Held(new ServerboundMovePlayerPacket.Rot(owedYaw, owedPitch, player.onGround(),
                    player.horizontalCollision), null, true));
        }
    }

    /** Packets the server judges against his look or position this tick, so their tick's move must go with them. */
    private static boolean checkedAgainstLook(Packet<?> p) {
        return p instanceof ServerboundUseItemPacket || p instanceof ServerboundUseItemOnPacket
                || p instanceof ServerboundAttackPacket || p instanceof ServerboundInteractPacket
                || p instanceof ServerboundPlayerActionPacket || p instanceof ServerboundPlayerInputPacket
                || p instanceof net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
    }

    /**
     * Ticks of the bank GrimAC does not back any more (campaign-blink-1027). GrimAC lets him fall behind real time only as
     * far as the last ping he answered is old (Timer/TimerLimit floor: real time - that ping's age - 120 ms). Charge keeps
     * every answer a second late so that floor is a second back; when the waiting answers go out early - a hold starting
     * (TransactionOrder) and its burst, a configuration phase - the floor jumps to the present and a kept bank is no longer
     * covered: the shot after a kept hold drew Timer x23 + TimerLimit and was half set back (1026-blink-both (a), final-1027).
     * The bank is KEPT (killer560 2026-10-27: never drop a blink he did not release); instead the next still ticks are
     * withheld without being counted, one per unbacked tick, which puts him that far behind real time again.
     */
    private static int unbacked;
    private static long gapSaidMs;
    private static int rebackRun;
    /** Still ticks of the current re-back sent anyway so a position went in time ({@link #rebackKeepsPositions}). */
    private static int rebackPosTicks;
    private static long rebackedTotal;

    public static int unbacked() {
        return unbacked;
    }

    public static long stallsSeen() {
        return stallsSeen;
    }

    public static long rebackedTotal() {
        return rebackedTotal;
    }

    /** The waiting answers went out early ({@code why}): what is banked is no longer backed by GrimAC's lag allowance. */
    static void answersWentEarly(String why) {
        // No lock: Blink's hold calls this from under its own lock, and Charge's sends take that one under Charge's.
        if (!active || banked + shotLeft <= 0) {
            return;
        }
        rebackBank();
        BlinkLog.event("charge: %s - the bank is kept (%d) but GrimAC no longer covers it; the next %d still tick(s) are "
                + "withheld to back it again", why, banked, unbacked);
    }

    /** After a shot or a spent tick: what is left of the bank is unbacked at most as far as it was (backed ticks go first). */
    private static void trimUnbacked() {
        unbacked = Math.max(0, Math.min(unbacked, rebackFor(banked + shotLeft)));
    }

    /**
     * Still ticks to withhold to back B banked ticks again: the bank, its firing tick and one more. Withholding exactly B
     * left GrimAC's balance 1000 ms behind for a 1050 ms shot, and with the answers at 1050 ms the leap-route shot drew
     * TimerLimit on 26.2 at 150 ms (ts10).
     */
    private static int rebackFor(int b) {
        return b <= 0 ? 0 : b + 2;
    }

    private static void rebackBank() {
        unbacked = rebackFor(banked + shotLeft);
        rebackRun = 0;
        rebackPosTicks = 0;
    }

    /** Sprint/sneak actions waiting for the next move that is sent (see onSendLocked). */
    private static final ArrayDeque<Held> preHeld = new ArrayDeque<>();
    /** Ticks after a moving teleport that go out as they are instead of banking. */
    private static int settleTicks;
    private static final int SETTLE_TICKS = 2;
    /** The server pushed him: the next ping's answer and all before it go at once. */
    private static boolean pushAnswerNext;
    private static String pushWhy = "";
    private static long pushReleases;

    public static long pushReleases() {
        return pushReleases;
    }

    /**
     * Block changes near him that could stop or free his movement are applied on the client at the moment GrimAC applies
     * them: when the answer to the first ping after the change goes out (GrimAC queues a server block change on its next
     * transaction). Applied at once, the client walked into a broken wall up to a second before GrimAC let him (Charge holds
     * the answers): Simulation .001-.7 in the owner's p3sim log (16:54:51, 16:55:05), .137-.4 decaying in testkit
     * 1027-blink-breaker-*. Answering early instead cost the bank its cover (Timer on the rest of the shot, ts7). So the
     * wall stays on his screen until its answer goes on the normal schedule, and a Blink shot pauses at it (Breaker Aura's
     * shot pause) and goes on, still covered, once it is gone.
     */
    private static final class HeldBlock {
        final Runnable apply;
        final long atMs;
        Answer mark;
        int pingsSeen;
        boolean ready;
        boolean entity;

        HeldBlock(Runnable apply, long atMs) {
            this.apply = apply;
            this.atMs = atMs;
        }
    }

    private static final ArrayDeque<HeldBlock> heldBlocks = new ArrayDeque<>();
    /** A held block change with no ping after it yet is applied after this long (a server without pings). */
    private static final long HELD_BLOCK_MAX_MS = 2500L;
    private static long heldBlocksApplied;

    public static long heldBlocksApplied() {
        return heldBlocksApplied;
    }

    /** His own digs (START/STOP_DESTROY_BLOCK sent while charging), pos -> sent ms; at most OWN_DIGS, each for OWN_DIG_MS. */
    private static final java.util.LinkedHashMap<net.minecraft.core.BlockPos, Long> ownDigs = new java.util.LinkedHashMap<>();
    private static final int OWN_DIGS = 16;
    private static final long OWN_DIG_MS = 3000L;
    private static long ownBreakCatchUps;
    private static int lastOwnBreakBankBefore = -1;
    private static int lastOwnBreakBankAfter = -1;
    /**
     * A break of his came back while another dig of his was still on its way or about to go (Breaker Aura has picks in
     * reach left): the catch-up waits for it (at most OWN_GROUP_MS), so a pair dug a tick apart shares one batch. Two
     * batches a tick apart kept only what the second one's oldest answer covers, 20 -> 2 (1112-blink-ownbreak-use, ts1).
     * The first break's update arrives at the tick start BEFORE the second dig goes, hence the aura's word (ts2). 0: none.
     */
    private static long ownCatchUpWantedMs;
    private static final long OWN_GROUP_MS = 250L;
    private static volatile long ownDigsComingMs;

    /** Breaker Aura, each tick it runs: picks in reach are still to be dug after this tick. */
    public static void ownDigsComing(boolean coming) {
        ownDigsComingMs = coming ? System.currentTimeMillis() : 0L;
    }

    private static void noteOwnDigLocked(net.minecraft.core.BlockPos pos) {
        ownDigs.remove(pos);
        ownDigs.put(pos.immutable(), System.currentTimeMillis());
        if (ownDigs.size() > OWN_DIGS) {
            ownDigs.pollFirstEntry();
        }
    }

    /**
     * One of his own digs came back as a break (the mixin's block hold): instead of waiting a second for its ping's answer,
     * every held answer goes now, back to back, then the change is applied, all before this tick's physics (packets are
     * handled between ticks), so the gap shows and is walkable on the next tick (killer560 2026-11-12: "it needs to instantly
     * break when i break the block or it is useless having blink held"). The bank kept is what the oldest answer covers, as
     * for a teleport (catchUpLocked): after a second of charging that is all of it. False (the change is held as before) when
     * it is not his dig or a tick is open. Render thread.
     */
    public static boolean catchUpForOwnBreak(net.minecraft.core.BlockPos pos) {
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            Long at = ownDigs.get(pos);
            if (at == null || now - at > OWN_DIG_MS || !active || answers.isEmpty()
                    || connection == null || !connection.isConnected()) {
                return false;
            }
            ownDigs.remove(pos);
            if (tickOpen) {
                // Back while a packet sent between ticks (the chunk batch ack after a shot crosses chunks, a ping request, a
                // frame click) keeps the tick open: answers never go mid-tick, so the catch-up goes at the next tick start
                // (pumpDeferredBlocks), not with its ping's answer a second later (killer560 12-04 2:19 AM, S3 entry shot
                // paused 1029 ms at -2,111,91).
                if (ownCatchUpWantedMs == 0) {
                    ownCatchUpWantedMs = now;
                }
                return false;
            }
            if (ownDigOnItsWayLocked(now) && (ownCatchUpWantedMs == 0 || now - ownCatchUpWantedMs < OWN_GROUP_MS)) {
                if (ownCatchUpWantedMs == 0) {
                    ownCatchUpWantedMs = now;
                }
                return false; // held with its answer; it goes with the next break's batch, or at OWN_GROUP_MS (pumpDeferredBlocks)
            }
            ownCatchUpLocked(pos.toShortString());
        }
        pumpDeferredBlocks(); // changes held before it are covered by the same answers
        return true;
    }

    /** A dig of his sent within OWN_GROUP_MS whose break has not come back yet, or one Breaker Aura is about to send. */
    private static boolean ownDigOnItsWayLocked(long now) {
        if (!shotPaused() && now - ownDigsComingMs <= 100L) { // a paused shot sends no dig
            return true;
        }
        for (long t : ownDigs.values()) {
            if (now - t <= OWN_GROUP_MS) {
                return true;
            }
        }
        return false;
    }

    /**
     * A dig of his came back as a break the mixin does not hold (too far to bump, or beside another in one packet): nothing
     * waits for it any more. Left in {@link #ownDigs} it held the catch-up the whole OWN_GROUP_MS: S4's out core walls at
     * x 61 are 3.2 blocks off at the pause, 293 ms instead of ~97 (s4-outcore-pauses-1203). Render thread.
     */
    public static void ownDigBack(net.minecraft.core.BlockPos pos) {
        synchronized (LOCK) {
            ownDigs.remove(pos);
        }
    }

    /** Under LOCK, answers not empty: every held answer goes now (catchUpLocked) for his break(s) at {@code where}. */
    private static void ownCatchUpLocked(String where) {
        ownCatchUpWantedMs = 0;
        int before = banked + shotLeft;
        long oldest = System.currentTimeMillis() - answers.peekFirst().madeMs();
        int sent = catchUpLocked();
        connection.flushChannel();
        ownBreakCatchUps++;
        lastOwnBreakBankBefore = before;
        lastOwnBreakBankAfter = banked + shotLeft;
        BlinkLog.event("charge: his break at %s came back - %d answer(s) sent back to back (oldest %d ms), the gap shows now; "
                + "bank %s", where, sent, oldest, before == lastOwnBreakBankAfter ? "kept (" + before + ")"
                : before + " -> " + lastOwnBreakBankAfter);
    }

    /** A dig of his went out for {@code pos} within the last few seconds. */
    public static boolean isOwnDig(net.minecraft.core.BlockPos pos) {
        synchronized (LOCK) {
            Long at = ownDigs.get(pos);
            return at != null && System.currentTimeMillis() - at <= OWN_DIG_MS;
        }
    }

    /** Own breaks that sent the answers at once, and the bank before/after the last one (testkit). */
    public static long ownBreakCatchUps() {
        return ownBreakCatchUps;
    }

    public static int[] lastOwnBreakBank() {
        return new int[]{lastOwnBreakBankBefore, lastOwnBreakBankAfter};
    }

    /**
     * Auto Charge never makes automation wait on the world (multiwarp-1130, killer560 2026-11-30: mob kills, superbooms and
     * "secret grabbed" all came late under it). Held answers delayed every block change and mob move near him about a
     * second at bank 20: in his 11-30 runs Auto Routes' BOOM nodes took 25.2 ticks after their await with Auto Charge on
     * against 3.6 off, ETHERWARP 5.4 against 3.7, and the chains it bought saved 241 ticks over the two runs against about
     * 780 lost. So with Auto Charge's charge (not his own key's) a change that would be held sends every held answer now,
     * back to back, as his own break does ({@link #catchUpForOwnBreak}), and applies at once; the bank kept is what the
     * oldest answer covers. A chain therefore spends only a bank built while nothing near him changed. Render thread.
     */
    public static boolean catchUpForAuto() {
        return catchUpForAuto(false);
    }

    /**
     * {@code tickStart}: called at START_CLIENT_TICK, before his movement tick, where the answers may go even though a click
     * he made on a frame since the last tick end marked the tick open (1130-autocatch-block-same-click: a container click
     * every frame kept a change held 56 ticks).
     */
    private static boolean catchUpForAuto(boolean tickStart) {
        return catchUpForAuto(tickStart, "a block near him changed");
    }

    private static boolean catchUpForAuto(boolean tickStart, String why) {
        synchronized (LOCK) {
            if (!autoOn || !active || tickOpen && !tickStart || inShotLoop || answers.isEmpty() || connection == null
                    || !connection.isConnected()) {
                return false;
            }
            int before = banked + shotLeft;
            catchUpLocked();
            logDrop(why, before);
            autoCatchUps++;
            autoCatchUpTicksLost += Math.max(0, before - banked - shotLeft);
        }
        pumpDeferredBlocks(); // changes held before it go first, in order
        return true;
    }

    /** The one-tick drops since the last line {@link #logDrop} wrote. */
    private static int smallDrops;

    /** A line for each catch-up that cost bank; single ticks are counted into the next line. Lock held. */
    private static void logDrop(String why, int before) {
        int now = banked + shotLeft;
        if (before - now == 1) {
            smallDrops++;
        } else if (before > now) {
            BlinkLog.event("charge: bank %d -> %d: %s, so every held answer went (%d single tick(s) lost that way before)",
                    before, now, why, smallDrops);
            smallDrops = 0;
        }
    }

    private static long autoCatchUps;
    private static long autoCatchUpTicksLost;

    /** Auto Charge's catch-ups so far and the banked ticks they gave up (testkit, the status line). */
    public static long[] autoCatchUpStats() {
        return new long[]{autoCatchUps, autoCatchUpTicksLost};
    }

    /** A block packet the mixin canceled: re-run it when the next ping's answer goes. Render thread. */
    public static void deferBlockUpdate(Runnable apply) {
        synchronized (LOCK) {
            HeldBlock h = new HeldBlock(apply, System.currentTimeMillis());
            // GrimAC applies a block change it sends at the transaction it sent just BEFORE it (BasePacketWorldReader.
            // handleBlockChange: sendTransaction() unless one went in the last 2 ms, then addRealTimeTask(lastTransactionSent)
            // - javap 2.3.74): the newest ping the client has answered or holds when the block packet arrives.
            h.mark = answers.peekLast();
            h.ready = h.mark == null; // nothing held before it: it waits only behind the queue (an entity's later move)
            heldBlocks.addLast(h);
        }
    }

    /** Entities whose moves are held (each later move waits behind them, in order); emptied with the queue. Under LOCK. */
    private static final java.util.Set<Integer> heldEntities = new java.util.HashSet<>();
    /** Moves of entities this near him are held: his hits and the shot's reach (12 blocks) around him. */
    private static final double HELD_ENTITY_RANGE_SQ = 20.0 * 20.0;
    /** Auto Charge's bank is spent on warps, not a run: only an entity that could push him or be hit costs it. */
    private static final double AUTO_ENTITY_RANGE_SQ = 6.0 * 6.0;
    /** Entities Auto Charge showed moving before GrimAC has it. The answers go as he nears one: GrimAC then walks its copy
     *  there over 3 ticks, so answers sent with his hit came too late (Hitboxes, 62-argrim-1225-farmob-hit). */
    private static final java.util.Set<Integer> aheadEntities = new java.util.HashSet<>();

    /** Those whose answers just went, and the ticks GrimAC may still walk them: a teleport put him beside one. */
    private static final java.util.Set<Integer> settlingEntities = new java.util.HashSet<>();
    private static int hitWaitTicks;

    /** Whether a hit on {@code id} would be judged where the entity was before its answers: the hit is not sent then. */
    public static boolean refusesHit(int id) {
        synchronized (LOCK) {
            boolean early = aheadEntities.contains(id) || hitWaitTicks > 0 && settlingEntities.contains(id);
            if (early) {
                BlinkLog.event("charge: a hit on entity %d not sent: the server has not caught up with its move yet", id);
            }
            return early;
        }
    }

    private static boolean nearAheadEntity(Minecraft client) {
        if (aheadEntities.isEmpty() || client.player == null || client.level == null) {
            return false;
        }
        for (int id : aheadEntities) {
            net.minecraft.world.entity.Entity e = client.level.getEntity(id);
            if (e != null && e.distanceToSqr(client.player) < AUTO_ENTITY_RANGE_SQ) {
                return true;
            }
        }
        return false;
    }

    /**
     * An entity move the mixin may hold like a block change (blinkone-1106): GrimAC checks his hit against where the pings
     * he has answered put the entity, and Charge holds those answers a second, so a stand moved under his crosshair drew
     * Hitboxes on every hit (1105-blink-oneshot-same-attack r8). He now sees it where GrimAC has it. A teleport INTO range
     * is held too ({@code to}, null for a relative move): the stand left 54 blocks behind by a held shot's run came back
     * under his crosshair unheld and every hit drew Hitboxes x3 (blinkhyp-1111, forced held round). Render thread.
     */
    public static boolean holdEntityMove(int id, net.minecraft.world.entity.Entity e, net.minecraft.world.phys.Vec3 to,
            Runnable apply) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (applyingDeferred || player == null || id == player.getId()) {
            return false;
        }
        boolean near = autoOn && !answers.isEmpty() && (e != null && e.distanceToSqr(player) < AUTO_ENTITY_RANGE_SQ
                || to != null && to.distanceToSqr(player.position()) < AUTO_ENTITY_RANGE_SQ);
        if (near && catchUpForAuto(false, "something moved within 6 blocks of him")) {
            return false;
        }
        synchronized (LOCK) {
            if (autoOn && !near && !heldEntities.contains(id)) {
                if (!answers.isEmpty()) {
                    aheadEntities.add(id);
                }
                return false;
            }
            if (!heldEntities.contains(id) && !(deferBlocks() && ((e != null && e.distanceToSqr(player) < HELD_ENTITY_RANGE_SQ)
                    || (to != null && to.distanceToSqr(player.position()) < HELD_ENTITY_RANGE_SQ)))) {
                return false;
            }
            heldEntities.add(id);
            deferBlockUpdate(apply);
            heldBlocks.peekLast().entity = true;
            return true;
        }
    }

    /**
     * How far a full bank can carry him, plus 3 blocks: a change inside it shown before GrimAC has it puts the shot
     * through blocks GrimAC still has. Sprint-jump pace (3.6 blocks a tick per point of movement speed).
     */
    public static double shotReach(LocalPlayer player) {
        return 3.0 + 20 * 3.6 * player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
    }

    /** Whether a block change near him waits for its ping's answer (Charge holding answers, no teleport hold). */
    public static boolean deferBlocks() {
        // Nothing to wait for when no answer is held: GrimAC has the ping before the change answered already.
        return active && connection != null && !answers.isEmpty();
    }

    /**
     * (Kept for the call site.) The first version marked the first ping AFTER the change and the client walked into the
     * gap a move after GrimAC had it: Grim had air and expected him to move on while the wall still stopped him -
     * setback to the wall and Simulation .0077 decaying (1027-blink-breaker-stand at 50 ms, ts11-ts13). Under LOCK.
     */
    private static void markHeldBlocksLocked(Answer a) {
        // Marks are taken when the block packet arrives (deferBlockUpdate); a later ping marks nothing.
    }

    /** An answer went: the block changes it marks are ready. Under LOCK. */
    private static void heldBlocksAnsweredLocked(Answer a) {
        for (HeldBlock h : heldBlocks) {
            if (h.mark == a) {
                h.ready = true;
            }
        }
    }

    private static volatile boolean applyingDeferred;

    /** The mixin re-running a held block packet must let it through. */
    public static boolean applyingDeferred() {
        return applyingDeferred;
    }

    /**
     * Render thread, at each tick start before his physics: answers that are due go first (so GrimAC has the change before
     * this tick's move), then the block changes they mark are applied, in order.
     */
    public static void pumpDeferredBlocks() {
        pumpDeferredBlocks(false);
    }

    /**
     * {@code tickStart}: at START_CLIENT_TICK, before his movement tick, his own break's catch-up goes even with the tick
     * marked open by something sent since the last tick end that is not a GrimAC Post packet ({@link #postOpen}); due
     * answers still wait.
     */
    private static void pumpDeferredBlocks(boolean tickStart) {
        java.util.List<Runnable> run = new java.util.ArrayList<>();
        int blocks = 0;
        synchronized (LOCK) {
            if (heldBlocks.isEmpty()) {
                return;
            }
            if (active && connection != null && connection.isConnected() && (!tickOpen || tickStart && !postOpen)) {
                long t = System.currentTimeMillis();
                if (ownCatchUpWantedMs != 0 && !answers.isEmpty()
                        && (t - ownCatchUpWantedMs >= OWN_GROUP_MS || !ownDigOnItsWayLocked(t))) {
                    ownCatchUpLocked("(held " + (t - ownCatchUpWantedMs) + " ms for his next dig)");
                }
                if (!tickOpen) {
                    releaseDueAnswersLocked(t);
                }
            }
            if (answers.isEmpty()) {
                ownCatchUpWantedMs = 0;
            }
            long now = System.currentTimeMillis();
            while (!heldBlocks.isEmpty()) {
                HeldBlock h = heldBlocks.peekFirst();
                boolean sent = h.ready || (h.mark != null && !answers.contains(h.mark));
                if (!(sent || !active || connection == null || now - h.atMs > HELD_BLOCK_MAX_MS)) {
                    break;
                }
                heldBlocks.pollFirst();
                run.add(h.apply);
                blocks += h.entity ? 0 : 1;
            }
            if (heldBlocks.isEmpty()) {
                heldEntities.clear();
            }
        }
        // No world (a disconnect or a configuration phase): they belonged to the old one, and vanilla's handlers would
        // throw on the null level (1027-ap3-blink-combo-crn, cheatfail-1112).
        if (run.isEmpty() || Minecraft.getInstance().level == null) {
            return;
        }
        applyingDeferred = true;
        try {
            for (Runnable r : run) {
                try {
                    r.run();
                } catch (RuntimeException e) {
                    LOGGER.error("[Blink] a held block change threw", e);
                }
            }
        } finally {
            applyingDeferred = false;
        }
        if (blocks > 0) {
            heldBlocksApplied += blocks;
            BlinkLog.event("charge: %d held block change(s) applied with their ping's answer", blocks);
        }
    }

    /** Sends the held actions, in order, before a move goes. Under LOCK. */
    private static void flushPreLocked() {
        if (preHeld.isEmpty() || connection == null || !connection.isConnected()) {
            return;
        }
        boolean was = passing;
        passing = true;
        flushingPre = true;
        try {
            while (!preHeld.isEmpty()) {
                Held h = preHeld.pollFirst();
                connection.send(h.packet(), h.listener(), h.flush());
            }
        } finally {
            passing = was;
            flushingPre = false;
        }
    }

    /** {@link #flushPreLocked} is sending: its own packets must not start another flush (they would overtake each other). */
    private static boolean flushingPre;

    /**
     * The server pushed the local player (an explosion with knockback, a velocity packet): GrimAC brackets it with pings
     * and predicts the push only once the ping after it is answered. Render thread, before vanilla applies it.
     */
    public static void onServerPush(String why) {
        synchronized (LOCK) {
            if (!active) {
                return;
            }
            pushAnswerNext = true;
            pushWhy = why;
        }
    }
    /** How far short of the bank's ticks the oldest answer may be and still cover it (the shot is a tick later at least). */
    private static final long TP_BATCH_SLACK_MS = 120L;
    /** Teleports confirmed while charging (each one sends its answers and its confirm at once), and those that cut the bank. */
    private static long tpBatches;
    private static long tpClipped;
    /** The bank before and after the last teleport, and when it was (testkit, HUD). */
    private static volatile int lastTpBankBefore = -1;
    private static volatile int lastTpBankAfter = -1;
    private static volatile long lastTpAtMs;

    private static int coverFor(long oldestAgeMs) {
        return (int) Math.max(0L, (oldestAgeMs + TP_BATCH_SLACK_MS) / 50L - 1L);
    }

    /**
     * Sends every held answer back to back, then the actions held for this tick, and keeps the bank the oldest answer
     * covers (see confirmTeleportLocked). Returns the answers sent. Under LOCK, answers not empty.
     */
    private static int catchUpLocked() {
        int cover = coverFor(System.currentTimeMillis() - answers.peekFirst().madeMs());
        int sent = releaseAnswersLocked();
        // Actions held for this tick go after the answers: sent before them, they sat after his last move with an answer
        // behind - GrimAC Post "entity action" (1027-blink-c-p3sim (d) on 26.2, ts10).
        flushPreLocked();
        int before = banked + shotLeft;
        if (unbacked > 0 && before > 0) {
            // Already kept unbacked (after a stall): nothing fires until backed again, so the release only restarts that.
            rebackBank();
        } else if (before > cover) {
            int cut = before - cover;
            int fromBank = Math.min(cut, banked);
            banked -= fromBank;
            shotLeft -= cut - fromBank;
        }
        trimUnbacked();
        return sent;
    }

    /**
     * A server teleport's confirm is going out (blinktp-1111). GrimAC takes a confirm as the teleport only while the last
     * answer it has is exactly the one to the ping it sent before the teleport (SetbackTeleportUtil.checkTeleportQueue,
     * javap 2.3.74), and the client handles pings and the teleport in the server's order, so that answer is the newest one
     * waiting now: every waiting answer goes now, oldest first and back to back, then the confirm, then vanilla's landing
     * move, all live. Nothing is held after the confirm; answers to later pings wait their normal delay.
     * <p>GrimAC's Timer moves its lag floor only on the first answer after a tick packet (Timer.onPrePredictionPacketReceive,
     * hasGottenMovementAfterTransaction), so a back-to-back batch puts the floor at its OLDEST answer, and the landing move
     * (a tick packet) then holds the balance up to it (limitFallBehind). The bank kept is what that answer's age covers:
     * after a charge about a second (the whole bank, fireable on the next tick), in fast warps only the time since the last
     * one (100 ms keeps about 3 ticks). Kept beyond that, the shot drew Timer x31 (1027-ap3-blink-leap-route); held instead,
     * the confirm and every move after it reached the server a second late (the old teleport hold). Under LOCK.
     */
    private static void confirmTeleportLocked() {
        if (teleportInPlace) {
            inPlaceTeleports++;
        } else {
            movingTeleports++;
        }
        if (answers.isEmpty()) {
            flushPreLocked();
            return; // every answer has gone already: GrimAC has the teleport's ping answered
        }
        long oldestAge = System.currentTimeMillis() - answers.peekFirst().madeMs();
        int before = banked + shotLeft;
        int cover = coverFor(oldestAge);
        int sent = catchUpLocked();
        tpBatches++;
        boolean clipped = banked + shotLeft < before;
        if (clipped) {
            tpClipped++;
        }
        lastTpBankBefore = before;
        lastTpBankAfter = banked + shotLeft;
        lastTpAtMs = System.currentTimeMillis();
        BlinkLog.event("charge: %s teleport confirmed - %d answer(s) sent back to back (oldest %d ms) with the confirm "
                + "right behind; bank %s", teleportInPlace ? "in-place" : "moving", sent, oldestAge, clipped
                ? before + " -> " + lastTpBankAfter + " (the oldest answer covers " + cover + " tick(s))"
                : "kept (" + before + ")" + (unbacked > 0 ? ", backed again on the next " + unbacked + " still tick(s)" : ""));
        if (clipped && BlinkConfig.getInstance().isChatMessages()) {
            ModChat.send("Blink", ModChat.text("teleport kept " + lastTpBankAfter + " of " + before + " tick(s)"));
        }
    }

    /** Teleports confirmed while charging, and those that cut the bank (testkit). */
    public static long teleportBatches() {
        return tpBatches;
    }

    private static volatile long routeNotedMs;

    /**
     * A route of ours is running (Auto Routes, the Interactive Map's path), called each tick it runs: Charge then holds no
     * ping answer and banks no tick, so every block result shows at once (killer560 2026-11-11: with Charge toggled on,
     * route nodes took 22-63 ticks). The bank is kept and backed again on still ticks after the route. A Charged Chain,
     * which spends the bank, does not call it: a teleport's confirm never waits (confirmTeleportLocked).
     */
    public static void noteRoute(String who) {
        if (!active) {
            return;
        }
        routeNotedMs = System.currentTimeMillis();
        synchronized (LOCK) {
            if (!answers.isEmpty()) {
                int sent = releaseAnswersLocked();
                if (banked + shotLeft > 0) {
                    rebackBank();
                }
                BlinkLog.event("charge: %s running - %d answer(s) go now and nothing is held while "
                        + "it runs; bank kept (%d), backed again on the next %d still tick(s) after it", who, sent, banked, unbacked);
            }
        }
    }

    private static long routeAnswers;

    /** Ping answers sent at once because a route was running (testkit). */
    public static long routeAnswers() {
        return routeAnswers;
    }

    private static boolean routeRunning() {
        return System.currentTimeMillis() - routeNotedMs < 150L;
    }

    public static long teleportsClipped() {
        return tpClipped;
    }

    public static int lastTeleportBankAfter() {
        return lastTpBankAfter;
    }

    /** A shot asked for while the kept bank was not covered: it fires once it is (why, ticks, asked at). */
    private static volatile String deferredWhy;
    private static int deferredCount;
    private static long deferredAtMs;
    /** The longest a shot waits for cover; after it, it fires anyway (logged). */
    private static final long SHOT_WAIT_MAX_MS = 10000L;
    /**
     * On hypixel.net his key release fires after at most this long (killer560 2026-11-11, "when it is on full charge it
     * wont let me release it"): Hypixel's in-place re-syncs every second kept the bank uncovered and the release waited
     * 6248 ms. A held teleport confirm goes first; the bank is fired uncovered (Hypixel may set it back, logged).
     */
    static final long HYPIXEL_KEY_WAIT_MS = 50L;
    /** How long the shot being fired waited (its chat line says so); 0 for an at-once shot. */
    private static long shotWaitedMs;

    /** GrimAC's lag allowance covers the whole bank now: no teleport held, nothing unbacked. */
    private static boolean covered() {
        // A Blink hold running shares the same allowance: a shot inside it went out in its burst and drew Timer
        // (1027-blink-c-order (e)); it waits for the hold to end and the bank to be backed again.
        return unbacked <= 0 && !com.killer560.hub.pathfinding.MoveHooks.blinkHolding.getAsBoolean();
    }

    /** Of {@code count} banked ticks (negative: all), how many the lag allowance still covers (rebackFor keeps 2 spare). */
    private static int coveredPart(int count) {
        if (com.killer560.hub.pathfinding.MoveHooks.blinkHolding.getAsBoolean()) {
            return 0;
        }
        int all = count < 0 ? banked : Math.min(count, banked);
        return Math.clamp(banked + shotLeft - unbacked, 0, all);
    }

    /** GrimAC's lag allowance covers the bank now (AP3's release node finishes on it, so the shot fires next tick). */
    public static boolean shotCovered() {
        return covered();
    }

    /**
     * A shot asked now would wait in {@link #shoot}: the bank is not covered, or Hypixel's quiet time after a teleport is
     * still running. A route that holds for its release must test this, not {@link #shotCovered()}.
     */
    public static boolean shotWouldWait() {
        return !covered() || hypixelQuietLeftMs() > 0L;
    }

    /** A shot is waiting for the bank to be covered (testkit, HUD). */
    public static boolean shotWaiting() {
        return deferredWhy != null;
    }

    /** A banked tick's move carried a new look that has not reached the server yet; the next move sent carries it. */
    private static volatile boolean rotationOwed;
    private static boolean useUnmoved;
    private static boolean movedThisTick;
    private static float owedYaw;
    private static float owedPitch;
    private static long rotationsCarried;

    /** Moves that had a banked tick's look added to them (testkit and log). */
    public static long rotationsCarried() {
        return rotationsCarried;
    }

    /** He did not move this tick (render thread: the tick-end is sent at the end of the client tick). */
    private static boolean stillThisTick() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !p.onGround() || p.isPassenger()) {
            return false;
        }
        double dx = p.getX() - p.xo;
        double dy = p.getY() - p.yo;
        double dz = p.getZ() - p.zo;
        return dx * dx + dy * dy + dz * dz < 1.0E-8;
    }

    /** Sends every held ping answer, in order (Charge switching off). */
    private static int releaseAnswersLocked() {
        int n = 0;
        if (connection != null && connection.isConnected()) {
            while (!answers.isEmpty()) {
                Answer a = answers.pollFirst();
                sendLocked(a.held());
                n++;
                heldBlocksAnsweredLocked(a);
            }
        }
        answers.clear();
        if (!aheadEntities.isEmpty()) {
            settlingEntities.addAll(aheadEntities);
            aheadEntities.clear();
            hitWaitTicks = 4;
        }
        return n;
    }

    /** Hypixel keeps the world's packets back until the pings before them are answered, so held answers make its world late. */
    public static boolean worldHeldBack() {
        synchronized (LOCK) {
            if (active && oldestAnswerAgeMs() > 100L) {
                worldHeldMs = System.currentTimeMillis();
            }
            return System.currentTimeMillis() - worldHeldMs < 1000L;
        }
    }

    private static long worldHeldMs;

    /** Sends the answers that have waited their second, in order. Render thread, each tick start. */
    private static void releaseDueAnswersLocked(long now) {
        if (connection == null || !connection.isConnected()) {
            return;
        }
        boolean any = false;
        long delay = answerDelayMs();
        while (!answers.isEmpty() && now - answers.peekFirst().madeMs() >= delay) {
            Answer a = answers.pollFirst();
            maxAnswerWaitMs = Math.max(maxAnswerWaitMs, now - a.madeMs());
            sendLocked(a.held());
            any = true;
            heldBlocksAnsweredLocked(a);
        }
        if (any) {
            connection.flushChannel();
        }
    }

    private static void sendLocked(Held h) {
        if (h.packet() instanceof ServerboundMovePlayerPacket && !preHeld.isEmpty()) {
            flushPreLocked();
        }
        passing = true;
        try {
            connection.send(h.packet(), h.listener(), h.flush());
        } finally {
            passing = false;
        }
    }

    /**
     * Blink's START_CLIENT_TICK. Reads the Charge key (Toggle: a press starts charging, the next fires the bank, a press with
     * nothing banked or a shot already waiting switches Charge off; Hold: charging while the key is down, letting go fires
     * and ends it) and runs what is due. {@code allowed} is the Skyblock gate; {@code keys} is false with the Blink card
     * off (only Auto Charge's charge runs then: the Charge key is not read, so it neither takes over, fires nor ends it).
     */
    static void tick(Minecraft client, boolean allowed, ClientPacketListener listener, boolean keys) {
        // Auto Charge never leaves a change near him held into a new tick (one held while a tick was open, multiwarp-1130).
        if (!autoOn || heldBlocks.isEmpty() || !catchUpForAuto(true)) {
            pumpDeferredBlocks(true);
        }
        if (hitWaitTicks > 0 && --hitWaitTicks == 0) {
            settlingEntities.clear();
        }
        if (autoOn && nearAheadEntity(client)) {
            catchUpForAuto(true, "he came within 6 blocks of a mob that had moved");
        }
        BlinkConfig cfg = BlinkConfig.getInstance();
        boolean down = keys && chargeKeyDown(client, cfg);
        boolean pressed = down && !keyWasDown;
        boolean letGo = keys && !down && keyWasDown;
        keyWasDown = down;
        if (ticksSinceShot < Integer.MAX_VALUE) {
            ticksSinceShot++;
            if (ticksSinceShot == 41 && !lastShotSetBack && shots > 0) {
                BlinkLog.event("charge: shot #%d kept - no setback in 40 ticks (%d of %d shot(s) set back so far)", shots,
                        shotsSetBack, shots);
            }
        }
        if (!down) {
            latched = false;
        }
        tickStamp++;
        if (!allowed && !active) {
            // Skyblock Only stops a charge from STARTING; one already running keeps its bank through the gate flipping
            // (a scoreboard gap on a server switch) - killer560 2026-10-27, never drop a blink he did not release.
            if (pressed) {
                BlinkLog.event("Charge key pressed but not used: Skyblock Only is on and this is not Skyblock");
            }
            return;
        }
        if (owner == null && handedBackCap > 0 && banked == 0 && !shotPending()) {
            handedBackCap = 0; // the handed-back bank is spent: back to Charge Ticks
        }
        if (owner != null) {
            // A feature drives Charge (AP3's Blink nodes): his Charge key neither starts, fires nor ends it meanwhile.
            if (pressed || letGo) {
                BlinkLog.event("Charge key %s ignored: %s is driving Charge (bank %d/%d)", pressed ? "press" : "release",
                        owner, banked, cap());
            }
        } else if (cfg.getChargeMode() == BlinkConfig.Mode.TOGGLE) {
            if (pressed) {
                if (autoOn) {
                    autoOn = false; // his key takes Auto Charge's charge over as his own "charge on", bank kept
                    BlinkLog.event("Charge key pressed (Toggle): Auto Charge's charge is now his, bank kept (%d)", banked);
                } else if (!active) {
                    BlinkLog.event("Charge key pressed (Toggle): charge on");
                    turnOn(listener.getConnection());
                } else if (banked > 0 && !armed) {
                    BlinkLog.event("Charge key pressed (Toggle): fire %d banked tick(s)", banked);
                    fire(client, false);
                } else {
                    BlinkLog.event("Charge key pressed (Toggle): charge off (%s)", armed ? "a shot of " + banked
                            + " tick(s) was armed - not fired" : "nothing banked");
                    autoRefused = true; // he switched it off: Auto Charge waits until he leaves the dungeon
                    reset("key");
                }
            }
        } else {
            if (down && autoOn && !latched) {
                autoOn = false; // his hold takes Auto Charge's charge over, bank kept; letting go fires it as ever
                BlinkLog.event("Charge key down (Hold): Auto Charge's charge is now his, bank kept (%d)", banked);
            } else if (down && !active && !latched) {
                BlinkLog.event("Charge key down (Hold): charge on");
                turnOn(listener.getConnection());
            } else if (letGo && active) {
                if (banked > 0) {
                    BlinkLog.event("Charge key up (Hold): fire %d banked tick(s), then charge off", banked);
                    fire(client, true);
                } else {
                    BlinkLog.event("Charge key up (Hold): nothing banked, charge off");
                    reset("key up");
                }
            }
        }
        autoCharge(listener);
        if (!active) {
            return;
        }
        if (++statusTicks >= STATUS_EVERY_TICKS) {
            statusTicks = 0;
            status();
        }
        if (listener.getConnection() != connection) {
            reset("new connection");
            return;
        }
        synchronized (LOCK) {
            if (!stalled && lastPingMs > 0 && System.currentTimeMillis() - lastPingMs > stallAfterMs()
                    && !tickOpen) { // never mid-tick: answers after his use and before the tick's move are GrimAC Post (zpew-aimed-same-swap)
                stalled = true;
                stallsSeen++;
                int n = releaseAnswersLocked();
                BlinkLog.event("charge: no server ping for %d ms (link's usual gap %.0f +- %.0f ms) - lag; %d answer(s) sent "
                        + "now, banking paused (bank %d kept)", System.currentTimeMillis() - lastPingMs, gapAvgMs, gapDevMs, n, banked);
                if (n > 0) {
                    answersWentEarly("server lag");
                }
            }
            if (!tickOpen && heldBlocks.isEmpty()) { // with block changes held, pumpDeferredBlocks released them above
                releaseDueAnswersLocked(System.currentTimeMillis());
            }
        }
        String dw = deferredWhy;
        // On Hypixel an uncovered key shot fires only the ticks still covered (his log 12-13, shot #37: 10 fired with 5
        // unbacked were set back); with none covered it waits on like any other.
        int part = dw == null || covered() ? deferredCount : coveredPart(deferredCount);
        boolean prompt = dw != null && dw.startsWith("key") && onHypixel() && part != 0
                && System.currentTimeMillis() - deferredAtMs >= HYPIXEL_KEY_WAIT_MS && !clickGoesFirst(client, dw);
        if (dw != null && (prompt || (covered() && hypixelQuietLeftMs() == 0L && !clickGoesFirst(client, dw))
                || System.currentTimeMillis() - deferredAtMs > SHOT_WAIT_MAX_MS)) {
            String why = dw;
            int c = deferredCount;
            long waited = System.currentTimeMillis() - deferredAtMs;
            // At SHOT_WAIT_MAX_MS a covered shot still fires even inside Hypixel's quiet time (re-syncs that never stop
            // for 10 s would otherwise keep it forever); an uncovered one is not fired, its bank kept. On Hypixel his key
            // release fires after HYPIXEL_KEY_WAIT_MS, a held teleport confirm sent first.
            boolean ok = covered() || prompt;
            deferredWhy = null;
            if (ok) {
                if (!covered()) {
                    int all = c < 0 ? banked : Math.min(c, banked);
                    BlinkLog.event("charge: the shot (%s) waited %d ms on Hypixel - firing now the %d covered tick(s) of %d, "
                            + "not waiting for %s", why, waited, part, all, waitReason());
                    if (part < all && BlinkConfig.getInstance().isChatMessages()) {
                        ModChat.send("Blink", ModChat.text((all - part) + " tick(s) not covered yet - "
                                + (offAfterShot ? "dropped" : "kept banked")));
                    }
                    c = part;
                } else {
                    BlinkLog.event("charge: the shot (%s) waited %d ms for the bank to be covered, Hypixel's quiet time or "
                            + "his click - firing", why, waited);
                }
                shotWaitedMs = waited;
                if (why.startsWith("released by")) {
                    requestFrom = client.player == null ? null : client.player.position();
                    requestTicks = 0;
                }
                fireNow(client, client.player, why, c);
            } else {
                // Moving ticks can never cover it (each one spends the real time it takes), and fired uncovered the shot is
                // set back with TimerLimit: not fired, the bank kept for his next release (campaign-blink-1027).
                BlinkLog.event("charge: the shot (%s) was not fired - after %d ms the bank is still not covered (he kept "
                        + "moving; it needs about a second standing still after a teleport); bank kept (%d)", why, waited, banked);
                if (BlinkConfig.getInstance().isChatMessages()) {
                    ModChat.send("Blink", ModChat.text("shot not fired - stand still a second after a teleport, bank kept"));
                }
            }
        }
        if (shotLeft > 0 && pausedWhy != null) {
            String still = shotPauseReason(client);
            long waited = System.currentTimeMillis() - pausedAtMs;
            if (still == null && !pushAnswerNext) {
                LOGGER.info("[Blink] charge SHOT paused {} ms ({}) - the server has done it and GrimAC heard; going on",
                        waited, pausedWhy);
                pausedWhy = null;
                pauseBackNow = answersHeldTotal - pongsAtSplit >= 1;
            } else if (waited > SHOT_PAUSE_MAX_MS) {
                int c;
                synchronized (LOCK) {
                    c = shotLeft;
                    banked += c;
                    shotLeft = 0;
                }
                LOGGER.info("[Blink] charge SHOT pause gave up after {} ms ({}): {} tick(s) kept banked", waited,
                        still != null ? still : pausedWhy, c);
                pausedWhy = null;
            }
        }
        boolean splitWaiting = shotLeft > 0 && (pausedWhy != null || !pauseBackNow && (tickStamp < shotLeftAt + 2
                || (answersHeldTotal - pongsAtSplit < SPLIT_WAIT_PINGS
                && System.currentTimeMillis() - splitAtMs < SPLIT_WAIT_MAX_MS)));
        if (splitWaiting) {
            if (!splitWaitSaid) {
                splitWaitSaid = true;
                if (pausedWhy != null) {
                    LOGGER.info("[Blink] charge SHOT paused: the other {} tick(s) wait - {}", shotLeft, pausedWhy);
                } else {
                    LOGGER.info("[Blink] charge SHOT split: the other {} tick(s) wait for the server's next tick ({} of {} "
                            + "pings since the first part)", shotLeft, answersHeldTotal - pongsAtSplit, SPLIT_WAIT_PINGS);
                }
            }
        } else if (shotLeft > 0) {
            int c;
            synchronized (LOCK) {
                c = shotLeft;
                banked += c;
                shotLeft = 0;
            }
            LOGGER.info("[Blink] charge SHOT split: continuing after {} ms, {} ping(s) since the first part",
                    System.currentTimeMillis() - splitAtMs, answersHeldTotal - pongsAtSplit);
            shoot(client, client.player, shotLeftWhy + ", continued", c);
        } else if (shotWanted > 0) {
            // A feature's release (shootFor): this many of the bank, the rest stays banked.
            int c = shotWanted;
            shotWanted = 0;
            requestFrom = client.player == null ? null : client.player.position();
            requestTicks = 0;
            shoot(client, client.player, "released by " + shotWantedBy, c);
        }
        if (armed && movementKeyDown(client) && McCompat.screen(client) == null) {
            armed = false;
            shoot(client, client.player, "key, fired as he moved");
        }
        if (offAfterShot && !armed && shotLeft == 0 && deferredWhy == null) {
            offAfterShot = false;
            reset("fired");
        }
    }

    /** This charge was started by Auto Charge and his Charge key has not taken it over. */
    private static boolean autoOn;
    /** He switched a charge off with his key: Auto Charge starts none until he is out of a dungeon. */
    private static boolean autoRefused;

    /**
     * Multi Warps' Auto Charge (mwautocharge-1126, killer560 2026-11-26): Tick Split and the warp chains spend only Blink
     * Charge's covered bank, and he never had Charge on, so they went one warp a tick. While {@code wantsAutoCharge} holds,
     * Charge is switched on exactly as his key does ({@link #turnOn}): the same banking of still ticks, answer delay, stall
     * and release paths, nothing of its own on the wire. It never starts under a feature that drives Charge or a Blink
     * hold, and once not wanted it ends only when no shot of its bank is armed, waiting or running. Render thread, tick start.
     */
    private static void autoCharge(ClientPacketListener listener) {
        boolean busyRun = onHypixel() && automationRuns();
        autoRunTicks = busyRun ? autoRunTicks + 1 : 0;
        autoRestTicks = busyRun ? AUTO_REST_TICKS : Math.max(0, autoRestTicks - 1);
        if (busyRun && autoOn && owner == null && (banked == 0 || autoRunTicks > AUTO_REST_TICKS) && !armed && shotLeft == 0
                && deferredWhy == null && !inShotLoop) {
            BlinkLog.event("charge: Auto Charge rests while an automation runs (%d banked tick(s) unspent): on Hypixel held "
                    + "answers make the whole world late", banked);
            reset("Auto Charge: an automation runs");
        }
        if (!com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance().wantsAutoCharge()) {
            if (!com.killer560.hub.secrets.DungeonState.isInDungeon()) {
                autoRefused = false;
            }
            if (autoOn && owner == null && !armed && shotLeft == 0 && deferredWhy == null && !inShotLoop) {
                reset("Auto Charge: not wanted here");
            }
            return;
        }
        if (!active && autoRestTicks == 0 && !autoRefused && owner == null && !com.killer560.hub.pathfinding.MoveHooks.blinkHolding.getAsBoolean() && listener.getConnection().isConnected()) {
            turnOn(listener.getConnection());
            autoOn = true;
            BlinkLog.event("charge started by Multi Warps' Auto Charge (bank up to %d tick(s))", cap());
            ModChat.log("ZPEW", ModChat.text("Multi Warps: Auto Charge started Blink Charge (bank up to " + cap()
                    + " ticks" + (BlinkConfig.getInstance().isEnabled() ? ")" : ", Blink card off)")));
        }
    }

    /** How long a bank may wait for an automation's first chain, and how long after an automation charging starts again. */
    private static final int AUTO_REST_TICKS = 20;
    private static int autoRunTicks;
    private static int autoRestTicks;

    /**
     * Auto Clear, the Autopilot, an auto puzzle or a route waits on the world more than its chains save. A route never banks
     * a tick while it runs; the bank it started with is still its first chain's.
     */
    private static boolean automationRuns() {
        return com.killer560.hub.modules.Activities.isRunning("autosecret") || com.killer560.hub.modules.Activities.isRunning("autoclear")
                || com.killer560.hub.modules.Activities.isRunning("autopuzzles")
                || com.killer560.hub.modules.Activities.isRunning("autoroutes");
    }

    /** Why a Multi Warps chain has no covered bank to spend right now, in plain words for the log. Constants only. */
    public static String noBankReason() {
        if (!active) {
            com.killer560.hub.zpew.ZeroPingEtherwarpConfig z = com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance();
            if (!z.isAutoCharge()) {
                return BlinkConfig.getInstance().isEnabled() ? "Blink Charge is not charging and Auto Charge is off"
                        : "the Blink card is off and Auto Charge is off";
            }
            if (autoRefused) {
                return "Auto Charge was switched off by your Charge key until you leave the dungeon";
            }
            if (autoRestTicks > 0) {
                return "Auto Charge rests while an automation runs on Hypixel";
            }
            return z.wantsAutoCharge() ? "Auto Charge has not started (a feature or a Blink hold is driving)"
                    : "Auto Charge is on but this is not a dungeon";
        }
        if (banked <= 0) {
            return "no bank yet (it fills while you stand still)";
        }
        return shotCovered() ? "the bank ran out" : "the bank is not covered yet (about a second standing still after a teleport)";
    }

    /** Auto Charge's charge is on (testkit; the Charge HUD with the Blink card off). */
    public static boolean autoCharging() {
        return active && autoOn;
    }

    /** The release: now if a movement key is down, else as soon as one is. */
    private static void fire(Minecraft client, boolean thenOff) {
        offAfterShot = thenOff;
        if (movementKeyDown(client) && McCompat.screen(client) == null) {
            armed = false;
            shoot(client, client.player, "key");
            return;
        }
        armed = true;
        BlinkLog.event("charge: ARMED - fired %s, the shot of %d tick(s) waits for a movement key%s",
                McCompat.screen(client) == null ? "standing still" : "with a screen open", banked,
                McCompat.screen(client) == null ? "" : " and the screen to close");
    }

    /** Hold mode: the key was down across a world change; charging waits for it to come up (as a hold does). */
    private static boolean latched;
    private static final int STATUS_EVERY_TICKS = 200;
    private static int statusTicks;
    private static long bankEmptySinceMs;
    private static long statusInPlace;
    private static long statusMoving;
    private static long statusBanked;

    /** Every 10 s while charging: the bank, the answers waiting and how late, what the server did meanwhile. */
    private static void status() {
        BlinkLog.event("charge status: bank %d/%d%s, %d answer(s) waiting (oldest %d ms, delay %d ms, longest wait so far %d "
                        + "ms, most waiting %d), last 10 s: %d tick(s) banked, %d in-place re-sync(s), %d moving teleport(s); "
                        + "%d shot(s) so far, %d set back%s", banked, cap(), armed ? " ARMED" : "", answersHeld(),
                oldestAnswerAgeMs(), answerDelayMs(), maxAnswerWaitMs, maxAnswersWaiting, bankedTotal - statusBanked,
                inPlaceTeleports - statusInPlace, movingTeleports - statusMoving, shots, shotsSetBack,
                unbacked > 0 ? "; " + unbacked + " banked tick(s) not backed yet" : "");
        statusBanked = bankedTotal;
        statusInPlace = inPlaceTeleports;
        statusMoving = movingTeleports;
    }

    private static void turnOn(Connection conn) {
        synchronized (LOCK) {
            connection = conn;
            banked = 0;
            unbacked = 0;
            stash = null;
            busy = false;
            armed = false;
            offAfterShot = false;
            active = true;
        }
        lastPingMs = 0L; // a server that never pings is never judged stalled
        stalled = false;
        bankEmptySinceMs = System.currentTimeMillis();
        statusTicks = 0;
        statusBanked = bankedTotal;
        statusInPlace = inPlaceTeleports;
        statusMoving = movingTeleports;
        BlinkLog.event("charge on: bank up to %d tick(s) + the firing tick, answers %d ms late; %s", cap(), answerDelayMs(),
                BlinkLog.settings());
        if (BlinkConfig.getInstance().isChatMessages()) {
            ModChat.send("Blink", ModChat.text("charging"));
        }
    }

    /** Test hook: stands in for the Charge key. Null in play. */
    public static volatile Boolean keyHeldForTest;

    private static boolean chargeKeyDown(Minecraft client, BlinkConfig cfg) {
        Boolean forced = keyHeldForTest;
        if (forced != null) {
            return forced;
        }
        int code = cfg.getChargeKeyCode();
        if (code == com.killer560.hub.util.KeyUtil.NONE || client.getWindow() == null) {
            return false;
        }
        if (!keysReadUnder(client)) {
            // Chat, pause, the death screen, a mod screen: the key keeps the state it had (never fires, never starts).
            return keyWasDown;
        }
        return com.killer560.hub.util.KeyUtil.isBindDown(client.getWindow(), code);
    }

    private static boolean movementKeyDown(Minecraft client) {
        return client.options.keyUp.isDown() || client.options.keyDown.isDown() || client.options.keyLeft.isDown()
                || client.options.keyRight.isDown() || client.options.keyJump.isDown();
    }

    /** Runs the banked ticks of his own movement now, each with its tick-end, before this tick's own. Render thread. */
    private static void shoot(Minecraft client, LocalPlayer player, String why) {
        shoot(client, player, why, -1);
    }

    /**
     * Runs {@code count} banked ticks (all of them when negative or more than are banked); the rest stays banked, so a
     * route can split one bank across several releases (AP3's Blink Release nodes, killer560 2026-10-26).
     */
    private static void shoot(Minecraft client, LocalPlayer player, String why, int count) {
        boolean click = clickGoesFirst(client, why);
        if (!why.endsWith(", continued") && deferredWhy != null) {
            // A shot already waits for cover: this request joins it and waits too. Until blinkhyp-1111 a second press
            // skipped the wait and fired at once, inside the teleport hold, so the shot went out in the hold's burst and
            // Hypixel set it back (his 26.3 log 2026-11-11: shots #2, #8, #9 and #14, 24-42 blocks each).
            deferredCount = deferredCount < 0 || count < 0 ? -1 : Math.max(deferredCount, count);
            BlinkLog.event("charge: shot (%s) asked again while one waits (%d ms so far) - it keeps waiting for %s",
                    why, System.currentTimeMillis() - deferredAtMs, waitReason());
            return;
        }
        long quiet = why.endsWith(", continued") ? 0L : hypixelQuietLeftMs();
        if (!why.endsWith(", continued") && (!covered() || click || quiet > 0)) {
            // The kept bank is not covered by GrimAC's lag allowance yet: a teleport's confirm is still held behind its
            // ping's answer, or the ticks sent since then are not backed again. Fired now the shot is set back (the
            // owner's leap then release, 1027-ap3-blink-leap-now/-10, TimerLimit). killer560 2026-10-27: fire the kept
            // bank on the first tick the server will accept it, automatically - never drop it. It fires the tick the bank
            // is covered (about 2 s after a teleport if he stands still; after SHOT_WAIT_MAX_MS it is not fired, bank kept).
            deferredWhy = why;
            deferredCount = count;
            deferredAtMs = System.currentTimeMillis();
            BlinkLog.event("charge: shot (%s) waits for %s (bank %d)", why, click && covered()
                    ? "his attack click queued for this tick, which goes first" : waitReason(), banked);
            return;
        }
        fireNow(client, player, why, count);
    }

    /** The longest a key shot waits for his queued left clicks (he may click every tick). */
    private static final long CLICK_WAIT_MAX_MS = 250L;

    /** Why a shot cannot fire yet, for its wait line. */
    private static String waitReason() {
        if (covered() && hypixelQuietLeftMs() == 0L) {
            return "his attack click queued for this tick, which goes first";
        }
        if (covered()) {
            return "Hypixel's quiet time after a teleport (" + hypixelQuietLeftMs() + " ms left; last teleport " + agoMs(lastTpMs)
                    + " ago)";
        }
        return "the bank to be covered (" + (com.killer560.hub.pathfinding.MoveHooks.blinkHolding.getAsBoolean() ? "a Blink hold is running" : unbacked + " tick(s) not backed again yet") + ")";
    }

    /**
     * His own left click is queued for this tick's handleKeybinds, which runs after the shot: fired first, the shot carries
     * him past what he clicked on and his attack never goes out (1105-blink-oneshot-same-attack: "his ticks 0"). A key shot
     * waits for it (his click alone that tick, the shot the next), at most {@link #CLICK_WAIT_MAX_MS}.
     */
    private static boolean clickGoesFirst(Minecraft client, String why) {
        return why.startsWith("key") && com.killer560.hub.util.ActionGate.hisClickQueued(client.options.keyAttack)
                && (deferredWhy == null || System.currentTimeMillis() - deferredAtMs < CLICK_WAIT_MAX_MS);
    }

    private static void fireNow(Minecraft client, LocalPlayer player, String why, int count) {
        int n;
        synchronized (LOCK) {
            n = count < 0 ? banked : Math.min(count, banked);
            banked -= n;
            if (stash != null) {
                // Cannot happen at a tick's start (the tick-end settles it), but never leave a move behind.
                sendLocked(stash);
                stash = null;
            }
        }
        if (n <= 0 || player == null || connection == null || !connection.isConnected()) {
            BlinkLog.event("charge: shot (%s) skipped - %s", why, n <= 0 ? "nothing banked" : player == null ? "no player"
                    : "no connection");
            return;
        }
        net.minecraft.world.phys.Vec3 from = player.position();
        int unbackedAtStart = unbacked;
        String cond = String.format(java.util.Locale.ROOT, "%s; last teleport %s ago; "
                + "%d tick(s) not backed; %d answer(s) waiting (oldest %d ms); %s", why, agoMs(lastTpMs), unbacked, answers.size(), oldestAnswerAgeMs(), onHypixel() ? "hypixel" : "not hypixel");
        // This part's share of the server tick it lands in: 9.5 less what he moved since the ping before the latest one,
        // while the server is pinging at about its tick rate (else the plain 9.5).
        double budget = SHOT_BLOCKS_PER_TICK;
        long nowMs = System.currentTimeMillis();
        if (prevPingPos != null && nowMs - lastPingMs < PING_FRESH_MS && lastPingMs - prevPingMs < PING_FRESH_MS) {
            budget = Math.max(0.0, SHOT_BLOCKS_PER_TICK - prevPingPos.distanceTo(from));
        }
        boolean tickBudget = serverTickBudget(client);
        long t0 = System.nanoTime();
        int shotPacketsAtStart = shotPacketsSent;
        int ran = 0;
        int kept = 0;
        String stoppedBy = null;
        double lastStep = 0;
        passing = true;
        try {
            shotSerial++;
            inShotLoop = true;
            for (int i = 0; i < n; i++) {
                if (player.isRemoved() || client.level == null) {
                    break;
                }
                // A driver whose next tick needs the server or the real clock ends the shot here; the rest stays banked.
                String stop = pendingEnd != null ? pendingEnd : shotGuardReason(client);
                if (stop != null) {
                    kept = n - i;
                    synchronized (LOCK) {
                        banked += kept;
                    }
                    stoppedBy = stop;
                    break;
                }
                String pause = shotPauseReason(client);
                if (pause != null) {
                    shotLeft = n - i;
                    shotLeftWhy = why;
                    shotLeftAt = tickStamp;
                    pongsAtSplit = answersHeldTotal;
                    pauseBackNow = false;
                    splitAtMs = System.currentTimeMillis();
                    splitWaitSaid = false;
                    if (pausedWhy == null) {
                        pausedAtMs = System.currentTimeMillis();
                        shotPauses++;
                    }
                    pausedWhy = pause;
                    break;
                }
                double sofar = from.distanceTo(player.position());
                // Room for this tick, the firing tick's own move after the shot and one more tick that latency can put
                // into the same server tick (campaign-blink-1027), inside this part's share of the server tick (budget:
                // 9.5 less his run since the ping before last, ap3-s2ee3-262-1027). The cap is vanilla's "moved too
                // quickly" (ServerGamePacketListenerImpl.handleMovePlayer), which vanilla skips for the singleplayer
                // owner (shouldCheckPlayerMovement -> isSingleplayerOwner, javap 26.1.2), so in a singleplayer world
                // (the sim) the whole bank goes in one tick (blink-fastcover-1027), and so does Hypixel's 1.8 server,
                // which judges it per move packet (serverTickBudget).
                if (i > 0 && tickBudget && sofar + 3 * lastStep > budget) {
                    shotLeft = n - i;
                    shotLeftWhy = why;
                    shotLeftAt = tickStamp;
                    pongsAtSplit = answersHeldTotal;
                    pauseBackNow = false;
                    splitAtMs = System.currentTimeMillis();
                    splitWaitSaid = false;
                    break;
                }
                net.minecraft.world.phys.Vec3 before = player.position();
                int sentBefore = shotPacketsSent;
                shotMsAhead += 50L;
                shooting = true;
                try {
                    runShotTickHooks(client);
                } finally {
                    shooting = false;
                }
                if (shotPacketsSent > sentBefore) {
                    shotTickActions++;
                }
                // What ClientLevel.tickNonPassenger does for an entity each tick (javap 26.1.2), then the tick-end
                // Minecraft.tick sends after it: one whole client tick of his own movement, physics and keys.
                player.setOldPosAndRot();
                player.tickCount++;
                player.tick();
                // 26.3 sends his move from Minecraft.tick (LocalPlayer.sendChanges), not from his tick: without this a shot
                // moved him on the client only and the server set every one back (63-ap3 on 26.3, 2026-11-01).
                com.killer560.hub.compat.McCompat.sendPlayerChanges(player);
                connection.send(ServerboundClientTickEndPacket.INSTANCE);
                lastStep = before.distanceTo(player.position());
                ran++;
                // The END of this shot tick: a driver's own per-tick work (AP3 steers the next shot tick from here,
                // exactly as its END_CLIENT_TICK does between real ticks).
                runShotTickEndHooks(client);
            }
            connection.flushChannel();
        } finally {
            passing = false;
            inShotLoop = false;
        }
        if (ran == 0 && stoppedBy != null) {
            lastShotStoppedBy = stoppedBy;
            BlinkLog.event("charge: shot (%s) not started - %s; %d tick(s) kept banked", why, stoppedBy, kept);
            if (pendingEnd != null) {
                String why2 = pendingEnd;
                pendingEnd = null;
                reset(why2);
            }
            return;
        }
        double blocks = from.distanceTo(player.position());
        synchronized (LOCK) {
            trimUnbacked();
        }
        if (unbackedAtStart > 0) {
            BlinkLog.event("charge: shot fired with %d of its tick(s) not backed again yet (the answers went out early and "
                    + "he has not stood still long enough since) - GrimAC may set it back", Math.min(unbackedAtStart, ran));
        }
        shots++;
        shotTicks += ran;
        lastShotTicks = ran;
        lastShotBlocks = blocks;
        ticksSinceShot = 0;
        if (!why.endsWith(", continued")) {
            lastShotFrom = from;
            lastShotCond = cond;
            lastShotSetBack = false;
        }
        BlinkLog.event("charge: shot #%d fired under: %s", shots, cond);
        lastShotTo = player.position();
        lastShotTickStamp = tickStamp;
        if (banked == 0) {
            bankEmptySinceMs = System.currentTimeMillis();
        }
        requestTicks += ran;
        BlinkLog.event("charge SHOT (%s): %d banked tick(s) run in %.1f ms, moved %.2f blocks from %s to %s, %d action "
                        + "packet(s) inside it; %d answer(s) waiting (oldest %d ms); shot #%d%s; %d banked tick(s) left", why, ran,
                (System.nanoTime() - t0) / 1e6, blocks, fmt(from), fmt(player.position()), shotPacketsSent - shotPacketsAtStart,
                answersHeld(), oldestAnswerAgeMs(), shots, shotLeft > 0 ? "; SPLIT: " + shotLeft + " tick(s) left for the tick after next "
                        + "tick (the server takes at most 10 blocks a tick)" : "", banked);
        lastShotStoppedBy = stoppedBy;
        if (stoppedBy != null) {
            BlinkLog.event("charge SHOT ended early after %d of %d tick(s): %s - %d tick(s) kept banked", ran, n, stoppedBy,
                    kept);
        }
        if (pendingEnd != null) {
            String why2 = pendingEnd;
            pendingEnd = null;
            reset(why2);
        }
        if (BlinkConfig.getInstance().isChatMessages()) {
            ModChat.send("Blink", ModChat.text(String.format(java.util.Locale.ROOT, "shot %d tick(s), %.1f blocks%s", ran, blocks,
                    shotWaitedMs > 0 ? " (waited " + shotWaitedMs + " ms)" : "")));
        }
        shotWaitedMs = 0L;
    }

    /**
     * Spends one banked tick now, for a caller that needs a whole tick of its own inside this one (Auto Routes' Charged
     * Chain: one etherwarp per tick, BadPacketsJ). Runs {@code first} (the caller's tick - its use goes out here), then his
     * movement tick and its tick-end, exactly as a client tick orders them. Render thread, at a tick's start.
     *
     * @return false when nothing is banked (nothing was run)
     */
    public static boolean spendTick(Runnable first) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        synchronized (LOCK) {
            if (!active || banked <= 0 || player == null || connection == null || !connection.isConnected()) {
                return false;
            }
            banked--;
            trimUnbacked();
            if (stash != null) {
                sendLocked(stash);
                stash = null;
            }
        }
        runTick(first, player, connection);
        spentTicks++;
        return true;
    }

    /**
     * Multi Warp Mode Tick Split (mwtick-1111, killer560 2026-11-11): {@link #spendTick}, only while Charge has a bank GrimAC
     * covers. Never a tick past the bank: an unbanked tick runs his clock 50 ms ahead of the server's and GrimAC Timer
     * (2.3.74: +50 ms per tick packet, at most 120 ms of slack, never paid back while he sends a tick a tick) flags it,
     * and its cancelled move costs the next use's look (BadPacketsJ). Owner: nothing that flags ships. Render thread.
     *
     * @return false when there is no covered bank (nothing was run)
     */
    public static boolean splitTick(Runnable first) {
        boolean banked = active && shotCovered() && spendTick(first);
        boolean ran = banked || noBlinkTick(first);
        noBlinkRan = ran && !banked;
        if (ran) {
            com.killer560.hub.zpew.ZeroPingEtherwarp.splitRan();
        }
        return ran;
    }

    /**
     * Multi Warp Mode No Blink (multiwarp-1130, killer560 2026-11-30: "a multiwarp that needs no charged or held packets at
     * all", "flag as little as physically possible"): the next warp's use alone, no bank behind it. A use_item carries its own
     * look and the server turns him to it before the etherwarp's raycast, so a chain sends one use per warp at that warp's
     * look and no move or tick-end between them: no extra tick, so no GrimAC Timer. Measured 11-30 (testkit
     * 62-argrim-1130-useonly-*): one BadPacketsJ per extra warp (a use at a new look before the next flying packet) on
     * default and experimental Grim, every warp landing; a whole extra tick per warp drew Timer 29-62 instead. Hence
     * "(flags Grim)" on the label. Callers cap it by Warps Per Tick ({@code ZeroPingEtherwarp.chainMax}). Render thread.
     *
     * @return false when the mode is off or there is no player (nothing was run)
     */
    private static boolean noBlinkTick(Runnable first) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (!com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance().effectiveNoBlink() || player == null
                || player.connection == null || !player.connection.getConnection().isConnected()) {
            return false;
        }
        passing = true;
        inNoBlink = true;
        try {
            first.run();
        } finally {
            passing = false;
            inNoBlink = false;
        }
        noBlinkTicks++;
        return true;
    }

    private static long noBlinkTicks;

    private static boolean inNoBlink;

    private static boolean noBlinkRan;

    /** Whether the last {@link #splitTick} ran as a No Blink tick (no tick on the wire), not a banked one. */
    public static boolean noBlinkRan() {
        return noBlinkRan;
    }

    /** Whether a No Blink use is running now: it swaps nothing (the slot is held), so no PacketOrderE hold applies. */
    public static boolean inNoBlink() {
        return inNoBlink;
    }

    /** No Blink ticks run so far (testkit). */
    public static long noBlinkTicks() {
        return noBlinkTicks;
    }

    /** One whole client tick by hand: {@code first} (its use), his movement tick and its move, the tick-end. */
    private static void runTick(Runnable first, LocalPlayer player, Connection c) {
        passing = true;
        long moves = movesOnWire;
        try {
            first.run();
            player.setOldPosAndRot();
            player.tickCount++;
            player.tick();
            com.killer560.hub.compat.McCompat.sendPlayerChanges(player);
            // Never a second flying packet in one tick (TickTimer): a move that went may differ from his yaw only by
            // PlaceRotationGuard's nudge, and re-reporting it also repeats a look next tick (AimDuplicateLook).
            if (movesOnWire == moves) {
                reportLookOnWire(player, c);
            }
            player.connection.send(ServerboundClientTickEndPacket.INSTANCE); // through the send taps, as vanilla sends it
        } finally {
            passing = false;
        }
    }

    /** The look of the last move with a rotation that really went on the wire ({@link #onWire}); NaN before one. */
    private static volatile float wireYaw = Float.NaN;
    private static volatile float wirePitch = Float.NaN;
    private static volatile long movesOnWire;
    /** Spent ticks whose move had to be sent by {@link #reportLookOnWire} (vanilla thought the look already sent). */
    private static long spentLooksReported;

    /** From {@code mixin/BlinkConnectionMixin} at the RETURN of {@code Connection.send}: a held packet is cancelled at the
     *  head and only gets here when it is really let go. Any thread. */
    public static void onWire(Packet<?> packet) {
        if (packet instanceof ServerboundMovePlayerPacket move) {
            movesOnWire++;
            if (move.hasRotation()) {
                wireYaw = move.getYRot(0f);
                wirePitch = move.getXRot(0f);
            }
            if (move.hasPosition()) {
                positionWireMs = System.currentTimeMillis();
                positionOwed = false;
            }
        }
    }

    /** A banked tick's turn has not reached the server yet ({@link #carryOwedLook}). */
    public static boolean lookOwed() {
        return rotationOwed;
    }

    /** The look of the last move that really went on the wire, or null before one. */
    public static float[] wireLook() {
        float yaw = wireYaw;
        return Float.isNaN(yaw) ? null : new float[]{yaw, wirePitch};
    }

    /**
     * An automated turn whose look the next tick's action rides (Breaker Aura's aim), or an action waiting for a look a
     * banked tick kept back ({@code RightClick.askForLook}): this tick is sent, not banked, so it carries the look. Banked, the aim stays off the wire and the next tick's dig rides the old look: experimental
     * RotationBreak. Client thread, at the tick's head.
     */
    public static void lookMustGo() {
        if (active) {
            synchronized (LOCK) {
                busy = true;
                tpOnly = false;
            }
        }
    }

    /** Whether a block change is held for its ping's answer: a dig of his may be broken already on the server. */
    public static boolean blockChangesHeld() {
        if (!active) {
            return false;
        }
        synchronized (LOCK) {
            return !heldBlocks.isEmpty();
        }
    }

    /** When a move carrying a position last went on the wire; 0 before one. */
    private static volatile long positionWireMs;
    /**
     * Longest wait between two position packets that re-backing may cause. GrimAC 2.3.74's experimental BadPacketsR (javap)
     * flags answers spanning over 2000 ms (both the pings' clock and wall time) with no position packet among them, and
     * BadPacketsV a still position fewer than 19 ticks after the last, so a still player's only positions are vanilla's
     * 20-tick reminder and each withheld tick moves the next one 50 ms later. 22 re-backed still ticks in a row, right
     * after a stall or a frozen client (already ~2.5 s without one), drew BadPacketsR time=2055 ms (1026-blink-lag
     * "frozen client charging", ship5 2026-11-05).
     */
    private static final long POSITION_GAP_MAX_MS = 1800L;

    /**
     * True while withholding this still tick keeps the next position reminder inside {@link #POSITION_GAP_MAX_MS} of the
     * last position on the wire; once it would not, the tick goes out (the reminder first) and re-backing resumes after it.
     */
    private static boolean rebackKeepsPositions() {
        long last = positionWireMs;
        if (last == 0L || !(Minecraft.getInstance().player instanceof com.killer560.hub.util.mixin.BlinkReminderAccessor r)) {
            return true;
        }
        int ticksToReminder = 21 - r.killer560$positionReminder(); // this tick withheld comes off the count (dropStash)
        return System.currentTimeMillis() - last + 50L * ticksToReminder <= POSITION_GAP_MAX_MS;
    }

    /**
     * A spent tick's tick-end must find the server at the look its use was sent at (GrimAC BadPacketsJ compares them at the
     * tick packet). Vanilla reports a look only when it differs from the last one IT sent, and Charge kept that turn off the
     * wire (a banked tick), so when the use's look is the client's last "sent" one, no move went and the server still had
     * the look from before the turn. Seen on the wire in testkit 1027-zpewlk-0 (zpew263-1101, 26.2 and 26.3): USE -90/9.02
     * then the tick-end alone, one BadPacketsJ per burst whenever the setup turn had been banked. Sent only when the wire
     * look differs, so it is never a repeated look (AimDuplicateLook).
     */
    private static void reportLookOnWire(LocalPlayer player, Connection connection) {
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        if (Float.isNaN(wireYaw) || (yaw == wireYaw && pitch == wirePitch)) {
            return;
        }
        rotationOwed = false;
        spentLooksReported++;
        connection.send(new ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround(), player.horizontalCollision));
    }

    private static long spentTicks;

    /** After a run of {@link #spendTick}. What is left of the bank stays: the answers keep their steady delay. */
    public static void endSpend() {
    }

    /**
     * A hold is starting: the waiting answers go first, in order (TransactionOrder, testkit 1025-blink-charge-double), and
     * the bank is dropped even when none were waiting (before 2026-10-26 it was kept then, so a shot after the hold sent
     * the bank's ticks on top of the hold's). Returns a note for the hold's log line ("" when not charging).
     */
    static String dropForHold() {
        if (!active) {
            return "";
        }
        // The waiting answers go first (in order, ahead of the hold: TransactionOrder); the bank is KEPT (killer560
        // 2026-10-27: never drop a blink he did not release). Until then a hold dropped it.
        int n;
        synchronized (LOCK) {
            n = releaseAnswersLocked();
        }
        return String.format(java.util.Locale.ROOT, "; charging: %d waiting answer(s) sent first, bank kept (%d)", n, banked);
    }

    public static long answersHeldTotal() {
        return answersHeldTotal;
    }

    public static int answersHeld() {
        synchronized (LOCK) {
            return answers.size();
        }
    }

    /** Spent ticks that had to report their look themselves ({@code reportLookOnWire}). For the testkit. */
    public static long spentLooksReported() {
        return spentLooksReported;
    }

    public static long spentTicks() {
        return spentTicks;
    }

    /**
     * A login or respawn packet (a respawn, a dimension change) on the same connection: charging carries on and the bank
     * carries over (killer560 2026-10-27). What belonged to the old world goes: a move kept for its tick-end, an owed look,
     * the second half of a split shot (its ticks go back into the bank). Render thread.
     */
    static void onWorldChange() {
        if (!active) {
            return;
        }
        synchronized (LOCK) {
            if (stash != null && connection != null && connection.isConnected()) {
                sendLocked(stash);
            }
            stash = null;
            busy = false;
            tickOpen = postOpen = false;
            teleportMoveNext = false;
            banked += shotLeft;
            shotLeft = 0;
            // Held block and entity changes were the old world's: the new level must never get them.
            heldBlocks.clear();
            heldEntities.clear();
            aheadEntities.clear();
            settlingEntities.clear();
        }
        rotationOwed = false;
        ticksSinceShot = Integer.MAX_VALUE;
        lastShotFrom = null;
        BlinkLog.event("charge: world change - still charging, bank kept (%d), %d answer(s) waiting", banked, answersHeld());
    }

    /**
     * The server starts a configuration phase: the waiting answers are play packets, so they go now; charging carries on
     * with the bank kept for when play resumes (same connection).
     */
    static void onConfiguration() {
        if (!active) {
            return;
        }
        int n;
        synchronized (LOCK) {
            if (stash != null && connection != null && connection.isConnected()) {
                sendLocked(stash);
            }
            stash = null;
            n = releaseAnswersLocked();
        }
        BlinkLog.event("charge: configuration phase - %d answer(s) sent first, bank kept (%d)", n, banked);
        answersWentEarly("configuration phase");
    }

    /** The cap an owner had when it handed the charge back to the Charge key (kept until the bank is spent or reset). */
    private static int handedBackCap;

    /**
     * {@code who} stops driving Charge without ending it: the charge and its bank stay, and his Charge key drives it from
     * now on (it fires it), with the cap {@code who} had (killer560 2026-10-27: AP3 stopping for a leap must not drop the
     * bank; a later Blink Release node, his key, or Charge switching off releases it). A later {@link #beginFor} by
     * {@code who} takes it back, bank kept. No-op for another owner.
     */
    public static void handBack(String who, String why) {
        if (who == null || !who.equals(owner)) {
            return;
        }
        handedBackCap = ownerCap;
        handedBackBy = who;
        owner = null;
        if (inShotLoop) {
            // Inside a shot the bank is in the shot: what it does not fire is re-banked when it ends (AP3's stop ends it
            // at the next shot tick), and that is the bank kept.
            BlinkLog.event("charge handed back to the Charge key by %s (%s) inside a shot: the ticks it does not fire stay "
                    + "banked (cap %d)", who, why, handedBackCap);
            return;
        }
        BlinkLog.event("charge handed back to the Charge key by %s (%s): bank kept (%d of %d)", who, why, banked,
                handedBackCap);
    }

    /** Who last handed the charge back ({@link #handBack}); null once anyone drives it again. */
    private static String handedBackBy;

    /**
     * {@code who} takes back a charge it handed back, bank and cap kept, so its {@link #endFor} ends it again (an AP3
     * release after a leap fired, then the charge stayed with his Toggle Charge key, holding every answer; 2026-12-01).
     * No-op unless {@code who} handed it back and nobody drives it now.
     */
    public static void takeBack(String who) {
        if (who == null || owner != null || !who.equals(handedBackBy) || !active) {
            return;
        }
        owner = who;
        ownerCap = handedBackCap > 0 ? handedBackCap : ownerCap;
        handedBackBy = null;
        BlinkLog.event("charge taken back by %s: %d banked (cap %d)", who, banked, ownerCap);
    }

    /** Ends charging. What is banked is simply not owed: the server only saw a client a little behind. */
    static void reset(String why) {
        boolean was;
        int left;
        autoOn = false;
        synchronized (LOCK) {
            was = active;
            left = banked;
            active = false;
            banked = 0;
            unbacked = 0;
            shotLeft = 0;
            shotWanted = 0;
            owner = null;
            handedBackCap = 0;
            handedBackBy = null;
            lastShotTickStamp = -1;
            armed = false;
            offAfterShot = false;
            tickOpen = postOpen = false;
            busy = false;
            if (stash != null && connection != null && connection.isConnected()) {
                sendLocked(stash);
            }
            stash = null;
            pushAnswerNext = false;
            pausedWhy = null;
            releaseAnswersLocked();
            // Held actions with no move left to go before: after the answers, never between his last move and them
            // (GrimAC Post "held item change" at charge off, 1105-zpew-aimed-same-swap on 26.2).
            if (connection != null && connection.isConnected()) {
                flushPreLocked();
            }
            preHeld.clear();
            deferredWhy = null;
            connection = null;
        }
        if (was) {
            BlinkLog.event("charge off (%s), %d banked tick(s) left unused; %d shot(s), %d set back, %d tick(s) banked in all",
                    why, left, shots, shotsSetBack, bankedTotal);
        }
        if ("disconnect".equals(why)) {
            // Hold mode: a key still down from the old session waits for it to come up, as a hold does.
            // (A world change or a configuration phase no longer ends Charge at all: onWorldChange / onConfiguration.)
            if (keyWasDown) {
                latched = true;
            }
            // A teleport into the next world is not a setback of a shot made in the last one.
            ticksSinceShot = Integer.MAX_VALUE;
            lastShotFrom = null;
        }
    }

    /**
     * The most ticks Charge banks: Charge Ticks, 1-20 (killer560, 2026-10-25: set to 20 it must bank 20, and past 20
     * Hypixel sets the shot back). The firing tick goes out with the burst, so a full shot is 21 ticks of movement: 1050 ms,
     * inside GrimAC's 1120 (22 banked + 1 flagged, testkit 1025-blink-charge-sweep).
     */
    public static int cap() {
        String o = owner;
        return limit(o != null ? ownerCap : handedBackCap > 0 ? handedBackCap : settingsCap());
    }

    /**
     * The most a charge banks on hypixel.net. Hypixel re-syncs him (and so sets the next shot back) when no move or tick
     * packet of his has reached it for about a second: a full bank sits {@code (bank + 1) * 50} ms between two sent ticks.
     * In his logs 1000 ms (19 banked, a 20-tick Hold) was re-synced 17 of 33 times, 1050 ms nearly always, 850-950 ms never.
     */
    static final int HYPIXEL_MAX_TICKS = 17;
    /** On Hypixel no tick is withheld once the last move or tick packet that left is older than this (also under lag). */
    static final long HYPIXEL_GAP_MS = 875L;

    /** When the last move or tick-end packet actually left (Hypixel re-syncs him after about a second without one). */
    private static volatile long lastFlyingLeftMs;

    static void noteFlyingLeft() {
        lastFlyingLeftMs = System.currentTimeMillis();
    }

    /** One more tick may be withheld (banked, re-backed or held) without Hypixel's re-sync. */
    static boolean withholdFits() {
        return !onHypixel() || System.currentTimeMillis() - lastFlyingLeftMs <= HYPIXEL_GAP_MS;
    }

    /** {@code ticks} cut to what this server lets a charge bank: every bank size goes through here. */
    public static int limit(int ticks) {
        return onHypixel() ? Math.min(ticks, HYPIXEL_MAX_TICKS) : ticks;
    }

    /** The Charge Ticks setting (1-20): the bank a charge with no number of its own fills. */
    public static int settingsCap() {
        return limit(Math.clamp(BlinkConfig.getInstance().getChargeTicks(), 1, MAX_TICKS));
    }

    /** The most a charge banks whoever drives it (Hypixel sets a longer shot back, killer560 2026-10-25). */
    public static final int MAX_TICKS = 20;

    // A feature driving Charge instead of the key (AP3's Blink Charge / Blink Release nodes, killer560 2026-10-26: "if i
    // do /ap3 add blinkcharge 3 it should charge 3 packets while frozen then /blinkrelease 3 would release 3. if no number
    // have it go to the max")

    /** Who drives Charge instead of the Charge key, or null (the key). While set the key does nothing to Charge. */
    private static volatile String owner;
    /** The bank {@link #owner}'s charge fills (1-20). */
    private static int ownerCap;
    /** Ticks a caller asked to fire at the next tick start ({@link #shootFor}), 0 = none. */
    private static volatile int shotWanted;
    private static String shotWantedBy = "";
    /** One count per Charge tick: a shot remembers the tick it ran in ({@link #shotThisTick}). */
    private static long tickStamp;
    private static long lastShotTickStamp = -1;
    /** The last {@link #shootFor} release as a whole (a split shot is two shots): where it started and the ticks it ran. */
    private static net.minecraft.world.phys.Vec3 requestFrom;
    private static int requestTicks;

    /**
     * {@code who} drives Charge from now on: charging starts if it was off (his Charge key's charge is taken over if it was
     * on, bank kept) and banks up to {@code ticks} (1-20; 0 or less = the Charge Ticks setting). His Charge key does
     * nothing to it until {@link #endFor}. Render thread.
     *
     * @return null when charging, else why not (Blink is off, not Skyblock, no connection)
     */
    public static String beginFor(String who, int ticks) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return "not in this build";
        }
        if (!BlinkConfig.getInstance().isEnabled()) {
            return "Blink is off";
        }
        if (!com.killer560.hub.util.SkyblockGate.allows()) {
            return "Skyblock Only is on and this is not Skyblock";
        }
        Minecraft client = Minecraft.getInstance();
        ClientPacketListener listener = client.getConnection();
        if (listener == null || client.player == null || !listener.getConnection().isConnected()) {
            return "no connection";
        }
        int cap = ticks <= 0 ? settingsCap() : limit(Math.min(MAX_TICKS, ticks));
        handedBackCap = 0;
        handedBackBy = null;
        String was = owner;
        boolean wasActive = active;
        ownerCap = cap;
        owner = who;
        if (!wasActive || connection != listener.getConnection()) {
            turnOn(listener.getConnection());
            BlinkLog.event("charge started for %s: banks up to %d tick(s)", who, cap);
        } else {
            BlinkLog.event("charge %s %s: banks up to %d tick(s), %d already banked", was == null ? "taken over from the "
                    + "Charge key by" : "now driven by", who, cap, banked);
        }
        return null;
    }

    /** {@code who} is done with Charge: charging ends (whatever is still banked is not owed). No-op for another owner. */
    public static void endFor(String who, String why) {
        if (who == null || !who.equals(owner)) {
            return;
        }
        if (inShotLoop) {
            pendingEnd = who + ": " + why; // never reset under the shot loop: it ends the shot, then charging
            return;
        }
        reset(who + ": " + why);
    }

    /**
     * Fires {@code n} banked ticks (all of them when {@code n <= 0}) at the next tick start, along whatever movement is
     * being made then; the rest stays banked. The shot keeps every rule a key shot has (8.5 blocks a server tick, the shot-tick
     * aura hooks). Render thread.
     *
     * @return the ticks that will fire (0: nothing banked, or not charging - nothing is fired)
     */
    public static int shootFor(String who, int n) {
        synchronized (LOCK) {
            if (!active || banked <= 0) {
                BlinkLog.event("release asked for %s by %s: nothing fired - %s", n <= 0 ? "everything" : n + " tick(s)",
                        who, !active ? "not charging" : "nothing banked");
                return 0;
            }
            int k = n <= 0 ? banked : Math.min(n, banked);
            shotWanted = k;
            shotWantedBy = who;
            BlinkLog.event("release asked for %s by %s: %d of %d banked tick(s) fire at the next tick start%s",
                    n <= 0 ? "everything" : n + " tick(s)", who, k, banked, n > banked ? " (fewer banked than asked)" : "");
            return k;
        }
    }

    /** A {@link #shootFor} release has not run to its end yet (asked, or split over two ticks). */
    public static boolean shotPending() {
        return shotWanted > 0 || shotLeft > 0 || inShotLoop || deferredWhy != null;
    }

    /** A shot ran in the current tick (a feature that reads an 8-block move as a teleport must not here). */
    public static boolean shotThisTick() {
        return lastShotTickStamp == tickStamp;
    }

    /** Ticks the last {@link #shootFor} release ran in all, and how far it moved him from where it started. */
    public static int lastReleaseTicks() {
        return requestTicks;
    }

    public static double lastReleaseBlocks() {
        LocalPlayer p = Minecraft.getInstance().player;
        net.minecraft.world.phys.Vec3 from = requestFrom;
        net.minecraft.world.phys.Vec3 to = lastShotTo;
        return from == null || to == null || p == null ? 0 : from.distanceTo(to);
    }

    /** Who drives Charge now, or null (his key). */
    public static String owner() {
        return owner;
    }

    /**
     * Where a shot would put him if he fired now and kept doing what he is doing: his last tick's horizontal movement
     * repeated for every banked tick plus the firing tick, through vanilla's own collision ({@code Ap3RouteCollide}, read
     * off Entity.collide: the 0.6 step up over slabs, stairs, carpets and snow, walls clip, gravity off a ledge). Killer560
     * 2026-11-05: "the prediction needs to account for things like stepping up over half slabs"; the old box stopped at
     * the first block in the way. No jump arcs or speed changes. Worked out once per client tick (the render asks every
     * frame). Null when nothing is banked or he is standing still.
     */
    public static net.minecraft.world.phys.Vec3 landingEstimate() {
        LocalPlayer p = Minecraft.getInstance().player;
        int n = banked + shotLeft;
        if (!active || n <= 0 || p == null) {
            return null;
        }
        if (p.tickCount != estimateTick || n != estimateN || p != estimateFor) {
            estimateTick = p.tickCount;
            estimateN = n;
            estimateFor = p;
            estimate = simulateRun(p, n + 1);
        }
        return estimate;
    }

    private static int estimateTick = -1;
    private static int estimateN = -1;
    private static LocalPlayer estimateFor;
    private static net.minecraft.world.phys.Vec3 estimate;

    /** {@code ticks} ticks of his last tick's horizontal step from where he is, moved as vanilla moves him. */
    static net.minecraft.world.phys.Vec3 simulateRun(LocalPlayer p, int ticks) {
        double dx = p.getX() - p.xo;
        double dz = p.getZ() - p.zo;
        if (dx * dx + dz * dz < 1.0E-4) {
            return null;
        }
        net.minecraft.world.level.Level level = p.level();
        net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        com.killer560.hub.ap3.Ap3RouteCollide.Shapes world = (minX, minY, minZ, maxX, maxY, maxZ, out) -> {
            for (int bx = (int) Math.floor(minX); bx <= (int) Math.floor(maxX); bx++) {
                for (int bz = (int) Math.floor(minZ); bz <= (int) Math.floor(maxZ); bz++) {
                    // One block lower too: a fence's or wall's 1.5-high shape reaches up out of the block below.
                    for (int by = (int) Math.floor(minY) - 1; by <= (int) Math.floor(maxY); by++) {
                        net.minecraft.world.phys.shapes.VoxelShape shape = level.getBlockState(pos.set(bx, by, bz))
                                .getCollisionShape(level, pos);
                        if (shape.isEmpty()) {
                            continue;
                        }
                        for (net.minecraft.world.phys.AABB b : shape.toAabbs()) {
                            out.add(new com.killer560.hub.ap3.Ap3RouteCollide.Box(bx + b.minX, by + b.minY, bz + b.minZ,
                                    bx + b.maxX, by + b.maxY, bz + b.maxZ));
                        }
                    }
                }
            }
        };
        com.killer560.hub.ap3.Ap3RouteCollide.Scratch sc = com.killer560.hub.ap3.Ap3RouteCollide.scratch();
        double x = p.getX();
        double y = p.getY();
        double z = p.getZ();
        double vy = p.getDeltaMovement().y;
        boolean ground = p.onGround();
        for (int i = 0; i < ticks; i++) {
            com.killer560.hub.ap3.Ap3RouteCollide.Result r = com.killer560.hub.ap3.Ap3RouteCollide.collide(x, y, z,
                    p.getBbHeight(), dx, vy, dz, ground, com.killer560.hub.ap3.Ap3RouteCollide.stepOf(p.maxUpStep()), world, sc);
            x += r.dx;
            y += r.dy;
            z += r.dz;
            ground = r.onGround;
            // LivingEntity.travel: a vertical hit stops the fall, then gravity and air drag.
            vy = ((r.hitY ? 0.0 : vy) - 0.08) * 0.98;
        }
        return new net.minecraft.world.phys.Vec3(x, y, z);
    }

    public static boolean isActive() {
        return active;
    }

    public static int banked() {
        return banked;
    }

    public static long shots() {
        return shots;
    }

    public static long shotTicks() {
        return shotTicks;
    }

    public static int lastShotTicks() {
        return lastShotTicks;
    }

    public static double lastShotBlocks() {
        return lastShotBlocks;
    }

    public static long bankedTotal() {
        return bankedTotal;
    }

    private static String fmt(net.minecraft.world.phys.Vec3 v) {
        return String.format(java.util.Locale.ROOT, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z);
    }

    /**
     * Whether Blink's keys are read with the current screen up: none, or a container menu (a terminal, a chest), so
     * opening one mid-hold does not release it. Chat, signs and the mod's own screens read as up (a letter is typed there).
     */
    static boolean keysReadUnder(Minecraft client) {
        Object screen = McCompat.screen(client);
        return screen == null || screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>;
    }
}
