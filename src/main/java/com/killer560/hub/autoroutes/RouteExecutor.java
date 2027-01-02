package com.killer560.hub.autoroutes;

import com.killer560.hub.livemap.autoclear.WarpPace;
import com.killer560.hub.util.BoomTap;
import com.killer560.hub.util.ClickGap;
import com.killer560.hub.pathfinding.TrapWalk;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ServerCorrections;
import com.killer560.hub.util.SlotLoan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.HeldKeys;
import com.killer560.hub.util.ModChat;

/**
 * Auto Routes playback. CHEAT BUILD ONLY - only ever started by {@link AutoRoutesFeature} behind
 * {@link AutoRoutesConfig#isEnabled()}.
 * <p>
 * <b>Movement</b> seeks along the recorded {@link RoutePath} ({@link RoutePath#seek}): every tick it picks the
 * furthest recorded sample the player has reached, aims a little further along the path ("carrot") and presses
 * whichever of forward/back/left/right actually carries the player there relative to the live yaw, replaying the
 * recorded sneak/sprint and jumping where the recording jumped or the path climbs. The path SHAPE is the
 * recording's; the TIMING self-corrects, which is the whole lag defense: behind after a lag spike means "not there
 * yet, keep going", rubber-banded back means "re-reach the same sample". Keys go through the
 * {@code mixin/AutoRoutesInputMixin} rewrite of the {@code Input} record (physical keys stay readable, so "the
 * player pressed WASD, stop" works), or the key mappings when the mixin config isn't loaded - exactly
 * {@code pathfinding/AutoWalker}.
 * <p>
 * <b>Rotation</b> is only ever a wrapped delta on the running yaw through {@link RouteRotation} (Rotation 360 rule).
 * Legit mode turns the camera for every discrete action; obvious mode turns the BODY to each action's look on the
 * action's own tick while the camera is held still ({@code util/ViewFreeze}), and gives the body back to the held view
 * a tick after the last action - so every use and dig carries a rotation the next movement packet reports, as a
 * vanilla client's must (GrimAC BadPacketsJ / RotationBreak, 2026-10-05) - killer560: "legit or obvious - in legit
 * mode it rotates for every etherwarp."
 * <p>
 * <b>Discrete actions wait for real confirmation</b> (never a timer alone): an etherwarp / teleporting item is done
 * when the player actually arrives at the recorded landing, a dungeon-breaker node when its blocks are actually air,
 * a superboom when a block within {@link #BOOM_WATCH_RADIUS} of its hit changed (and one that changes nothing within a
 * round trip completes: there was nothing left to blow). Anything else that cannot be confirmed within a generous timeout, any
 * drift off the recorded path, the player taking the movement keys or the camera back, and any screen opening
 * <b>stops the route with a chat message</b> - "a stuck bot in a real run is worse than a stopped one". Mouse CLICKS
 * never stop it (killer560, 2026-10-04: "Auto routes should not stop if I click") - he clicks chests and levers
 * while a route runs.
 * <p>
 * <b>The {@code await} modifier</b> (any node may carry one - see {@link RouteNode#awaitEnabled}, and
 * {@link #tickAwait}) gates a node's own action behind "wait for N secrets" or "wait a fixed delay" FIRST -
 * killer560's old {@code AWAIT} node, folded onto whichever node needs it instead of taking a slot of its own.
 * <p>
 * <b>Timing</b> (killer560, 2026-10-04: "Each action should be done in 1 tick unless it is something like waiting on a
 * bat"). The executor ticks on {@code START_CLIENT_TICK}, before the player's own tick, and a node's action runs on
 * the tick it fires. Everything it needs is asked for at once: the hotbar slot (held-item packet, sent now), the
 * sneak (installed by the input mixin into THIS tick's {@code ServerboundPlayerInputPacket}) and the aim. The only
 * waits left are real ones: an etherwarp that needs a fresh sneak uses on the next tick, so the stream reads
 * held-item, input(shift), move, use - the server handles them in that order, sneak before use; a legit-mode camera
 * turn; an await gate; and the server's own answer (the landing, the broken block).
 */
public final class RouteExecutor {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoroutes");

    /** A sample counts as reached within this horizontal distance (tight: the path shape is the point)... */
    private static final double REACH_XZ = 0.45;
    /** ...and this vertical tolerance (loose: a jump arc's samples are reached from the ground). */
    private static final double REACH_Y = 1.1;
    private static final int SEEK_WINDOW = 60;
    private static final double LOOKAHEAD = 0.7;
    private static final int SNEAK_TIMEOUT = 20;
    private static final int AIM_TIMEOUT = 80;
    private static final int LANDING_TIMEOUT = 60;
    /**
     * How far round the block a superboom hit its confirmation watches for a change, as a cube. A Superboom does not
     * break the block it lands on: it blows the crypt or weak wall NEAR it ("anywhere close to a crypt", killer560,
     * 2026-10-01), so the old check - the hit block and its six neighbors - read a boom that opened a crypt one block
     * over as "didn't break anything" and stopped the route (his Museum stack, 2026-10-06: the sim broke 30 blocks).
     */
    private static final int BOOM_WATCH_RADIUS = 3;
    /** The least a boom that changed nothing waits for the server's answer before moving on, plus the round trip. */
    private static final int BOOM_SETTLE_MIN_TICKS = 4;
    private static final int BOOM_SETTLE_MAX_TICKS = 20;
    private static final int BREAKER_TIMEOUT = 40;
    private static final double LANDING_TOLERANCE = 2.0;
    /**
     * Measured block reach, squared.
     *
     * <p>Was 30.0 - 5.48 blocks, and measured with {@code distToCenterSqr}, so up to half a block further
     * again. The server refuses a block interaction past 4.5 to the BOX, so this was breaking blocks it had
     * no business reaching.
     */
    private static final double BREAKER_RANGE_SQ = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH * com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH;
    private static final String BREAKER_ID = ItemIdentity.BREAKER_ID;

    /** PREP runs on the tick a node fires and asks for everything at once (hotbar slot, sneak, aim); AIM waits only
     *  for what has a real wait (the server having the sneak, a legit-mode camera turn); DO / CONFIRM as named. */
    private enum Step { PREP, AIM, DO, CONFIRM }

    private static boolean running;
    private static Route route;
    private static RouteCoords.Frame frame;
    private static List<RouteNode> ordered = new ArrayList<>();
    private static int nextNode;
    private static int cursor;
    private static int noProgressTicks;
    private static double bestTargetDistance;
    private static int cameraGraceTicks;
    private static String stopReason;
    private static Object lastLevel;

    private static RouteNode activeNode;
    private static Step step;
    private static int stepTicks;
    /** {@link com.killer560.hub.util.ServerLag#mark()} on the step's first tick: every wait for the server's answer
     *  (a landing, a broken block, a boom, a kill) gets {@link #serverLagTicks()} more ticks, so a lagging server is
     *  never read as the action failing; 0 while the server keeps time (killer560, 2026-10-15). */
    private static long stepLag;
    private static int settleTicks;
    private static Vec3 actionOrigin;
    /**
     * Sneak the route holds whatever the node: set by an etherwarp and kept BETWEEN nodes while the next node is an
     * etherwarp (killer560, 2026-10-04: "Make it so it will hold crouch if it knows the next node it is going to hit
     * is an etherwarp. It should only uncrouch if it hits a walk node"), so the server already has the sneak when that
     * etherwarp fires and it uses on its firing tick. {@link #planSneak} decides after every node; a WALK, UNSNEAK or
     * USE_ITEM node, the route ending and {@link #stop} let go.
     */
    private static boolean forceSneak;
    /** {@link #execTicks} when an UNSNEAK node let go, -1 once something sneaks again: until then the recording's own
     *  sneak is not replayed, and nothing sneaks again in that same tick, or its shift-up would never leave. */
    private static long unsneakAt = -1;
    /** Executor ticks since the active node fired: 0 on the firing tick itself. The "[AutoRoutes] Node #n ... acted"
     *  log line reports it, so a log shows directly how long every action took. */
    private static int actionAge;
    /** {@link #actionAge} when the node's await gate opened (0 without one) - the action's own time starts there. */
    private static int awaitDoneAge;
    /** This node had to change the hotbar slot (for the log). */
    private static boolean nodeSwapped;
    /** {@link #actionAge} at which the server was known to have the etherwarp's sneak, or -1. */
    private static int sneakReadyAge;
    /** Warps re-aimed so the standing eye lands on the block too (the sneak was fresh); read by the testkit. */
    private static int standingReaims;

    public static int standingReaims() { return standingReaims; }
    /** Set by the position-packet hook ({@code LiveMapPacketListenerMixin}) when the server moves the player, cleared
     *  when a teleport's use is sent - Hypixel and the sim both teleport with that packet, so it is the landing check's
     *  proof that a teleport really happened, however short. */
    private static volatile boolean teleportPacketSeen;
    /** Every server position packet bumps this (the hook's thread); {@link #positionPacketsHandled} is the tick's copy.
     *  A packet the route did not ask for is a correction ({@link #checkCorrections}). */
    private static volatile int positionPackets;
    private static int positionPacketsHandled;
    /** {@link #execTicks} until which a packet is presumed to be the answer to a node that may teleport him itself (a
     *  USE_ITEM such as an AOTV, a COMMAND), not a correction. */
    private static long ownTeleportUntil;
    /** {@link #execTicks} of a teleport of ours that leaves him on his spot and has not been answered yet. */
    private static long stillAnswerAt = Long.MIN_VALUE / 2;

    /** A cast that only settles him onto his block is out: its answer is not a correction, however late. */
    static void expectStillAnswer() {
        stillAnswerAt = execTicks;
    }
    /** How long after such a node its teleport may still arrive (ping). */
    private static final int OWN_TELEPORT_GRACE_TICKS = 20;
    // ---- the warp being flown: an etherwarp node's own, or one saved hop of a path node ----
    /** Real-world look, landing and landing block of the warp under way ({@link #tickWarp}). */
    private static float warpYaw;
    private static float warpPitch;
    private static Vec3 warpLanding;
    private static BlockPos warpTarget;
    /**
     * Where {@link #warpYaw}/{@link #warpPitch} is the right look from: the node's own spot for its recorded look, a
     * path hop's origin for its saved one, or where he stood when it was worked out again. Null when there is no
     * landing block to aim at (nothing to re-aim to). See {@link #reaimIfMoved}.
     */
    private static Vec3 warpAimFrom;
    /** Where the warp's SAVED look is right from (the node's spot, a hop's origin); null with no landing block. */
    private static Vec3 warpSpot;
    /** Ticks this warp has spent stepping back onto {@link #warpSpot} because no ray from where he stood lands. */
    private static int warpCentreTicks;
    /** The path hop being flown, or -1: before the first, and for an etherwarp node's own warp. */
    private static int hopIndex = -1;
    /** The hops this flight flies when the way on was planned again from where he stood ({@link #replanHops}); null = the
     *  pair's saved ones. Never saved. */
    private static List<RouteNode.PathHop> liveHops;
    /** {@link #replanHops}: 1 while the planner works, then 0; replans asked this pair; a stamp that drops late answers. */
    private static int replanPending;
    private static int replansThisPair;
    private static int replanStamp;
    // ---- Zero Ping Chain (AutoRoutesConfig.isZeroPingChain) ----
    /** The first warp the server answered of the last tick it answered any of, and how many of that tick's it has answered. */
    private static InFlight answered;
    private static int answeredRun;

    /** An etherwarp sent and taken as landed on its PREDICTED landing; the server's teleport for it has not come yet.
     *  {@code target} is null for a trip's warp the route started on ({@link #adoptLanding}). */
    private record InFlight(RouteNode node, Vec3 landing, BlockPos target, long sentAt, int seq, long lag) {
        InFlight(RouteNode node, Vec3 landing, BlockPos target, long sentAt, int seq) {
            this(node, landing, target, sentAt, seq, com.killer560.hub.util.ServerLag.mark());
        }
    }
    /** The first warp of the client tick the last one went in, and how many went in it. */
    private static InFlight burst;
    private static int burstWarps;

    private static void noteWarpSent(RouteNode node) {
        landedShort = false;
        InFlight sent = new InFlight(node, warpLanding, warpTarget,
                com.killer560.hub.livemap.autoclear.ClearExecutor.clientTick(), warpUseSeq);
        newestWarp = sent;
        if (burst == null || burst.sentAt() != sent.sentAt()) {
            burst = sent;
            burstWarps = 0;
        }
        burstWarps++;
    }

    /** Real client ticks since the warp went out (a Charged Chain burst runs several executor ticks in one: {@link #execTicks} would time a landing out early). */
    private static long warpAge(InFlight f) {
        return com.killer560.hub.livemap.autoclear.ClearExecutor.clientTick() - f.sentAt();
    }
    // ---- The warp that opens a chain as a plain teleport (livemap/autoclear/PlainHop): the same landing for a quarter of the mana ----
    private static final int PLAIN_PAUSE_TICKS = 200;
    /** The warp under way went without sneak; the sneak was let go for it at a low bar; no warp goes so until this tick. */
    private static boolean warpPlain;
    private static boolean plainAsked;
    private static long plainPausedUntil = Long.MIN_VALUE;
    private static int plainHops;
    /** {@link #plainLook}'s last answer and what it was asked for. */
    private static RouteNode plainNode;
    private static int plainHop;
    private static Vec3 plainFrom;
    private static BlockPos plainBlock;
    private static long plainAt;
    private static float[] plainAim;

    /** Warps sent as a plain teleport - read by the testkit. */
    public static int plainHops() {
        return plainHops;
    }

    private record Shot(Vec3 from, BlockPos block, float yaw, float pitch) {
        static Shot of(RouteNode.PathHop h) {
            return new Shot(RouteCoords.toReal(frame, h.ox(), h.oy(), h.oz()), RouteCoords.toRealBlock(frame, h.target()),
                    RouteCoords.toRealYaw(frame, h.yaw()), h.pitch());
        }

        /** Whether it goes though the sneak is fresh: a look onto its block from the standing and the crouched eye. */
        boolean goesFresh(LocalPlayer player, Vec3 at) {
            double range = com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0;
            TeleportUtils.Rotation rot = TeleportUtils.reaim(new Vec3(at.x, at.y + TeleportUtils.eyeHeight(true), at.z), block,
                    range, yaw, Mth.clamp(pitch, -90f, 90f));
            return rot != null && com.killer560.hub.util.RightClick.aimForBothEyes(Minecraft.getInstance(), player, at, at,
                    block, range, rot.yaw(), rot.pitch()) != null;
        }
    }

    /**
     * The look that takes warp {@code hop} of {@code node} (-1: its own) from {@code feet} onto {@code block} without sneak,
     * or null when it stays an etherwarp: no such look, a burst takes it in one tick with the rest, the use may pair with a
     * block click, or one of the two warps chained behind it would wait on the sneak pressed again.
     */
    private static float[] plainLook(LocalPlayer player, RouteNode node, int hop, Vec3 feet, BlockPos block) {
        if (block == null || AutoRoutesConfig.getInstance().isLegitMode() || execTicks < plainPausedUntil
                || player.level() == null || burstAhead()) {
            return null;
        }
        if (node != plainNode || hop != plainHop || !block.equals(plainBlock) || execTicks - plainAt > 5
                || feet.distanceTo(plainFrom) > 1.0e-3) {
            plainNode = node;
            plainHop = hop;
            plainBlock = block;
            plainFrom = feet;
            plainAt = execTicks;
            plainAim = com.killer560.hub.livemap.autoclear.PlainHop.look(player.level(), feet, block);
            if (plainAim != null && !behindGoes(player, node, hop, Vec3.atBottomCenterOf(block.above()))) {
                plainAim = null;
            }
        }
        return plainAim == null || com.killer560.hub.util.RightClick.mayPairFrom(player, feet, plainAim[0], plainAim[1])
                ? null : plainAim;
    }

    /** The two warps chained behind go on their own ticks, the first from {@code land}. */
    private static boolean behindGoes(LocalPlayer player, RouteNode node, int hop, Vec3 land) {
        List<Shot> behind = new ArrayList<>();
        for (int i = hop + 1; hop >= 0 && i < hops(node).size() && behind.size() < 2; i++) {
            behind.add(Shot.of(hops(node).get(i)));
        }
        RouteNode next = behind.size() < 2 ? chainNext(node) : null;
        if (next != null && next.type == RouteNode.Type.PATH) {
            for (int i = 0; i < next.pathHops.size() && behind.size() < 2; i++) {
                behind.add(Shot.of(next.pathHops.get(i)));
            }
        } else if (next != null) {
            int then = unfiredAfter(ordered.indexOf(next));
            if (!next.hasLanding || behind.isEmpty() && then < ordered.size() && bareWarp(ordered.get(then))) {
                return false;
            }
            behind.add(new Shot(RouteCoords.toReal(frame, next.relativePos()), landingBlock(RouteCoords.toReal(frame,
                    next.landingX, next.landingY, next.landingZ)), RouteCoords.toRealYaw(frame, next.yaw), next.pitch));
        }
        return (behind.isEmpty() || behind.get(0).goesFresh(player, land))
                && (behind.size() < 2 || behind.get(1).goesFresh(player, behind.get(1).from()));
    }

    /** Multi Warps can send the warps ahead in one tick, for which the sneak stays down. */
    private static boolean burstAhead() {
        return AutoRoutesConfig.getInstance().isChargedChain() && com.killer560.hub.blink.BlinkCharge.banked() > 0
                && com.killer560.hub.zpew.ZeroPingEtherwarp.chainMax() >= 2;
    }

    /** The route tick whose input has the sneak up for a plain teleport, over {@link #forceSneak}. */
    private static long sneakUpAt = -1;

    /** The first warp of a node with none just gone or in the air (between chained warps the sneak is never let go), his own
     *  sneak key up. */
    private static boolean opensChain() {
        return hopIndex <= 0 && inFlight.isEmpty() && !Minecraft.getInstance().options.keyShift.isDown() && (newestWarp == null || warpAge(newestWarp) > 2)
                && com.killer560.hub.livemap.autoclear.ClearExecutor.ticksSinceLastWarp() > 2;
    }

    /** Where the warp under way puts him on {@code block}: 0.05 up after an etherwarp, on the block after a plain teleport. */
    private static Vec3 landingOn(BlockPos block) {
        return new Vec3(block.getX() + 0.5, com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.standYOn(
                Minecraft.getInstance().level, block) + (warpPlain ? 0.0 : 0.05), block.getZ() + 0.5);
    }

    /** A warp sent without sneak was refused or landed elsewhere: none goes so for a while. */
    private static void plainMissed() {
        if (warpPlain || inFlight.stream().anyMatch(f -> f.landing() != null && f.landing().y == Math.floor(f.landing().y))) {
            plainPausedUntil = execTicks + PLAIN_PAUSE_TICKS;
        }
    }

    /** The server landed a chained warp beside its prediction: the warp in flight was aimed from there, so none goes on its. */
    private static boolean landedShort;

    /** Every warp in flight, oldest first; the server answers them in this order. */
    private static final java.util.ArrayDeque<InFlight> inFlight = new java.util.ArrayDeque<>();
    /** Where the server will have him once every warp in flight lands - the newest's landing - or null with none. */
    private static Vec3 zpFeet;
    /** At most this many warps in flight at once (a Charged Chain spends up to Blink's 21 held ticks on one). */
    private static final int MAX_IN_FLIGHT = 21;
    /** Counters, for the testkit and the log. */
    private static int zpChained;
    private static int zpConfirmed;
    private static int zpBroken;

    public static int zeroPingChained() {
        return zpChained;
    }

    public static int zeroPingConfirmed() {
        return zpConfirmed;
    }

    public static int zeroPingBroken() {
        return zpBroken;
    }

    /**
     * landcast-1201: a warp that is not this route's (a start-node trip's last one) is in flight to {@code landing}: the
     * route starts from there, as after any chained warp, and the server's packet for it is answered like one.
     * Called just before {@link #start}; {@code node} is the start node.
     */
    static void adoptLanding(RouteNode node, List<Vec3> landings, long ageTicks) {
        inFlight.clear();
        for (Vec3 landing : landings) {
            inFlight.addLast(new InFlight(node, landing, null,
                    com.killer560.hub.livemap.autoclear.ClearExecutor.clientTick() - ageTicks,
                    com.killer560.hub.util.RightClick.lastUseSequence()));
        }
        newestWarp = inFlight.peekLast();
        Vec3 landing = landings.get(landings.size() - 1);
        zpFeet = landing;
        zpChained++;
        LOGGER.info("[AutoRoutes] Start on the landing in flight {} ({} tick(s) after its warp)", fmt(landing), ageTicks);
    }

    /** His feet as the next node must see them: the predicted landing of the warps in flight, else where he is. */
    private static Vec3 feet(LocalPlayer player) {
        return zpFeet != null ? zpFeet : player.position();
    }

    /** His box at {@link #feet}. */
    private static net.minecraft.world.phys.AABB feetBox(LocalPlayer player) {
        return zpFeet == null ? player.getBoundingBox() : player.getBoundingBox().move(zpFeet.subtract(player.position()));
    }

    /** The pearl of a trap room put him over {@code node}: a breaker needs no ground under him. Not low over it in a climb's jump, which goes on to its middle. */
    private static boolean dropsOnto(RouteNode node, Vec3 at, LocalPlayer player) {
        double over = player.getY() - at.y;
        return pearlThrown != null && (!walkGapWalk || over > 1.3) && node.type == RouteNode.Type.DUNGEON_BREAKER && !node.awaitEnabled && inTrapRoom()
                && !AutoRoutesConfig.getInstance().isLegitMode() && !player.onGround() && over > 0 && over < 6
                && Math.hypot(player.getX() - at.x, player.getZ() - at.z) < 1.7
                && node.breakerBlocks.stream().allMatch(b -> com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(),
                        RouteCoords.toRealBlock(frame, b)) < 4.4 * 4.4);
    }

    /**
     * How far a walk node's yaw turns so the walk still ends at the next node from where he stands, off its own spot (a pearl's
     * landing). Not for a walk that from its own spot passes beside that node: only his yaw as set can reach it then.
     */
    private static float offsetTurn(LocalPlayer player, RouteNode walk) {
        int i = ordered.indexOf(walk);
        while (i >= 0 && ++i < ordered.size()) {
            if (!ordered.get(i).sameTile(walk)) {
                Vec3 from = RouteCoords.toReal(frame, walk.relativePos());
                Vec3 to = RouteCoords.toReal(frame, ordered.get(i).relativePos());
                double r = Math.toRadians(RouteCoords.toRealYaw(frame, walk.yaw));
                double along = -Math.sin(r) * (to.x - from.x) + Math.cos(r) * (to.z - from.z);
                double half = player.getBbWidth() / 2.0;
                if (Math.abs(from.x - Math.sin(r) * along - to.x) >= ordered.get(i).halfRealX(frame.rotation()) + half
                        || Math.abs(from.z + Math.cos(r) * along - to.z) >= ordered.get(i).halfRealZ(frame.rotation()) + half) {
                    return 0f;
                }
                return from.distanceTo(to) < 4 || from.distanceTo(to) > 16 ? 0f : Mth.wrapDegrees((float) Math.toDegrees(
                        Math.atan2(player.getX() - to.x, to.z - player.getZ()) - Math.atan2(from.x - to.x, to.z - from.z)));
            }
        }
        return 0f;
    }

    /** A trap room's held walk to a breaker that waits for a secret, with Secret Aura's chest already in reach. */
    private static boolean chestOnTheWay(Minecraft client, RouteNode node, Vec3 at, LocalPlayer player) {
        return walkHoldYaw != null && walkHoldBody && walkAlignNode == null && node.type == RouteNode.Type.DUNGEON_BREAKER
                && waitsForSecret(node) && node.awaitAmount <= 1 && inTrapRoom() && player.onGround()
                && !AutoRoutesConfig.getInstance().isLegitMode() && Math.abs(at.y - player.getY()) <= 1.1
                && at.distanceToSqr(player.position()) < 64
                && com.killer560.hub.cheatutils.SecretAuraFeature.takingForRouteAwait(client) != null;
    }

    /**
     * He is in {@code node}'s ring at {@code at}. After a pearl of the route in a trap room his feet have to be up there too:
     * one that strikes the side of New Trap's platform leaves him on the ledge under it, with only his head in the ring.
     */
    private static boolean standsIn(RouteNode node, Vec3 at, LocalPlayer player) {
        return (pearlThrown == null || !inTrapRoom() || at.y - feet(player).y <= player.maxUpStep())
                && node.contains(frame, at, AutoRoutesConfig.getInstance().getHeight(), feetBox(player));
    }

    private static void clearZeroPing(String why) {
        if (!inFlight.isEmpty() || zpFeet != null) {
            LOGGER.info("[AutoRoutes] Zero Ping Chain cleared ({}): {} warp(s) were still in flight, predicted feet {}", why,
                    inFlight.size(), fmt(zpFeet));
        }
        inFlight.clear();
        zpFeet = null;
    }
    /**
     * The active node's teleport landed and the SERVER said so (its position packet arrived since the use). Then
     * {@link #finishAction} skips the interact delay and {@link #tick} fires whatever comes next on that same tick
     * ({@link #chainAfterLanding}): the server has already moved him, so there is nothing left to wait for - an
     * unconditional etherwarp chain runs at one warp per tick at zero ping (killer560, 2026-10-06: "it should only
     * really need to wait if it needs a secret or other nodes are going off").
     */
    private static boolean landingConfirmed;
    /** Set by {@link #finishAction} after a {@link #landingConfirmed} node: {@link #tick} carries on this same tick. */
    private static boolean chainAfterLanding;
    /**
     * Etherwarps Per Second (killer560, 2026-10-06: "something you use as a general time constraint, not a hard cap"):
     * a PACE, not a per-second budget. {@link #execTicks} counts executor ticks since the route started; a warp may go
     * out once it reaches {@link #nextWarpAt}, which each warp sets 20/rate ticks on. Fractions carry: a warp sent on the
     * tick the pace allowed schedules the next from the pace itself (3/s goes 0, 7, 14, 20 - 6.67 on average); a warp that
     * something else held longer (the landing, an await, a boom) schedules from its own tick, so time already spent counts
     * and nothing waits twice. Never ahead of the server: the landing check still comes first.
     */
    private static long execTicks;
    private static double nextWarpAt = Double.NEGATIVE_INFINITY;
    /** Ticks the warp under way has waited for the pace (for its "acted" line). */
    private static int warpPacedTicks;
    /** Ticks this warp's use waited for the server to hear its look first, a block click being unpaired (util/RightClick). */
    private static int warpTurnFirstTicks;
    /** The warp's use went out as one util/RightClick judged the server would take as an unpaired click's second half:
     *  with no landing inside {@code RightClick.eatenRetryTicks} it goes again (the click is paired by then). */
    private static boolean warpEaten;
    /** Warps sent again after an eaten use - read by the testkit. */
    private static int eatenResends;
    /** The AIM step in force is a resend of a warp whose first use already went out. */
    private static boolean warpResend;

    public static int eatenResends() {
        return eatenResends;
    }

    /** Times the warp under way was sent again after no landing came (see {@link #retryAim}). */
    private static int warpRetries;
    /** A refused warp goes again at most this many times from the same spot; past that the landing timeout and
     *  {@link #refireHoldAt} take over (a server refusing it every time - a block only it has - is not fought). */
    private static final int MAX_REFUSED_RETRIES = 2;
    /** Times it was sent again at the server's ack, on top of those and as many at most: what refused it can outlast the
     *  round trip (one first resend in three is refused again within 50 ms of the ack, none from 150 ms on). */
    private static int ackRetries;
    /** His left click released a hold on the warp under way (landing block missing, a breaker pick or a new block in its
     *  line): those checks are skipped until the next warp's PREP. */
    private static boolean warpForced;
    /** The "still no landing" line went out for the warp under way. */
    private static boolean warpSlowSaid;
    /** A use the server never acks counts as handled after this many round trips, as {@code RewardChest.NO_ACK_ROUND_TRIPS}. */
    private static final int NO_ACK_ROUND_TRIPS = 3;
    /**
     * Where he stood when a warp from there never landed (the server sent no teleport and he had not moved). The node he
     * stands in is NOT fired again by itself from here: on 2026-10-19 Slime #5's stack (two booms, a crypt, then path #9)
     * re-fired from the same spot after every timeout, five times in 35 s, each warp refused the same way - the "freeze".
     * The route keeps running; a left click (or moving off the spot) fires it again. Null when nothing is held.
     */
    private static Vec3 refireHoldAt;
    private static boolean refireHoldSaid;
    /** The prediction sequence of the warp's use, or -1: once the server has run it with no teleport the warp was refused
     *  ({@code ChestWindows.ran}). */
    private static int warpUseSeq = -1;
    private static int refusedRetries;

    /** Warps aimed again and sent once more after a refused one - read by the testkit. */
    public static int refusedRetries() {
        return refusedRetries;
    }

    /**
     * The secret gap (killer560, 2026-10-19: "auto routes is really slow after collecting secrets a lot of the time"):
     * {@link #execTicks} when a node's secret await was met, that node, and what held the route until the next node fired.
     * One INFO line ("secret gap: ...") when the next node fires or the route ends. -1 when nothing is pending.
     */
    private static long secretMetAt = -1;
    private static RouteNode secretMetNode;
    private static final StringBuilder secretGapWhy = new StringBuilder();
    /** The Kill Mimic hold was noted for the open gap. */
    private static boolean mimicGapSaid;

    /** A node's await was met by what it waited for (not a skip): the gap to the next node starts now. */
    private static void startSecretGap(RouteNode node) {
        if (node == null || node.awaitCondition == RouteNode.AwaitCondition.DELAY) {
            return;
        }
        secretMetAt = execTicks;
        secretMetNode = node;
        secretGapWhy.setLength(0);
        mimicGapSaid = false;
    }

    /** Something that held or moved the route while a secret gap is open, with its offset from the await being met. */
    private static void noteSecretGap(String what) {
        if (secretMetAt < 0) {
            return;
        }
        if (secretGapWhy.length() > 0) {
            secretGapWhy.append("; ");
        }
        secretGapWhy.append('+').append(execTicks - secretMetAt).append(' ').append(what);
    }

    /** The gap closes: {@code next} is what happened ("node #5 PATH fired", "the route ended"). */
    private static void endSecretGap(String next) {
        if (secretMetAt < 0) {
            return;
        }
        LOGGER.info("[AutoRoutes] secret gap: {} {} tick(s) after node #{} {}'s await was met ({})", next,
                execTicks - secretMetAt, route == null || secretMetNode == null ? "?" : route.indexOf(secretMetNode) + 1,
                secretMetNode == null ? "?" : secretMetNode.type,
                secretGapWhy.length() == 0 ? "nothing held it" : secretGapWhy);
        secretMetAt = -1;
        secretMetNode = null;
        secretGapWhy.setLength(0);
        mimicGapSaid = false;
    }

    // ---- logging only (no behavior reads these) ----
    /** The last two "held:" reasons logged (key and node) and the {@link #execTicks} each went out, for the rate limit. */
    private static String lastHoldKey;
    private static int lastHoldIdx;
    private static long lastHoldTick;
    private static String prevHoldKey;
    private static int prevHoldIdx;
    private static long prevHoldTick;

    /**
     * A wait that can repeat every tick is logged at most once per 20 route ticks per reason, two reasons alternating
     * included. Callers ask this before building the line's arguments.
     */
    private static boolean holdDue(String key, int idx) {
        long since = key.equals(lastHoldKey) && idx == lastHoldIdx ? execTicks - lastHoldTick
                : key.equals(prevHoldKey) && idx == prevHoldIdx ? execTicks - prevHoldTick : Long.MAX_VALUE;
        return since < 0 || since >= 20;
    }

    private static void logHold(String key, int idx, String format, Object... args) {
        if (!key.equals(lastHoldKey) || idx != lastHoldIdx) {
            prevHoldKey = lastHoldKey;
            prevHoldIdx = lastHoldIdx;
            prevHoldTick = lastHoldTick;
        }
        lastHoldKey = key;
        lastHoldIdx = idx;
        lastHoldTick = execTicks;
        LOGGER.info("[AutoRoutes] held: " + format, args);
    }

    /** "#5 ETHERWARP" for a log line, or "-" with no node. */
    private static String nodeTag(RouteNode node) {
        if (node == null) {
            return "-";
        }
        return "#" + (route == null ? "?" : String.valueOf(route.indexOf(node) + 1)) + " " + node.type;
    }

    /** Who called {@link #stop}: the first frame outside it, as Class.method:line (pure, logging only). */
    private static String stopCaller() {
        try {
            return StackWalker.getInstance().walk(frames -> frames
                    .filter(f -> !(f.getClassName().equals(RouteExecutor.class.getName())
                            && (f.getMethodName().equals("stop") || f.getMethodName().equals("stopCaller"))))
                    .findFirst()
                    .map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + "."
                            + f.getMethodName() + ":" + f.getLineNumber())
                    .orElse("?"));
        } catch (Throwable t) {
            return "?";
        }
    }

    /** A look onto {@link #warpTarget} from his eye that holds within the planner's margin (it may be the look already
     *  sent, if what stopped the first went away). When there is none the look already sent goes again: until
     *  2026-10-19 this returned false and nothing was sent, so the warp sat out the 61-tick landing timeout or his left
     *  click (his Mod Only Test log 16:15:55, Pedestal #3 hop 1: "still no landing", released by his click at 31 ticks,
     *  and the SAME look landed 1 tick after that resend). */
    private static boolean retryAim(LocalPlayer player) {
        Vec3 at = player.position();
        if (warpTarget == null) {
            // No recorded landing to aim at again: the same look goes once more.
            LOGGER.info("[AutoRoutes] Etherwarp: no landing {} tick(s) after the use and he has not moved - the server "
                    + "refused it; the node has no recorded landing, so the same look ({} / {}) goes once more", stepTicks,
                    String.format(Locale.US, "%.2f", Mth.wrapDegrees(warpYaw)), String.format(Locale.US, "%.2f", warpPitch));
            noteSecretGap("no landing " + stepTicks + " tick(s) after the use, server refused it - same look sent again");
            warpAimFrom = at;
            refusedRetries++;
            return true;
        }
        TeleportUtils.Rotation rot = clearLook(player);
        if (rot == null) {
            LOGGER.info("[AutoRoutes] Etherwarp: no landing {} tick(s) after the use and he has not moved - the server "
                            + "refused it; no other look from {} holds on {}, so the same look ({} / {}) goes once more "
                            + "(refusal called past {} tick(s), server lag {})", stepTicks, fmt(at),
                    warpTarget.toShortString(), String.format(Locale.US, "%.2f", Mth.wrapDegrees(warpYaw)),
                    String.format(Locale.US, "%.2f", warpPitch), WarpPace.refusedRetryTicks(), serverLagTicks());
            noteSecretGap("no landing " + stepTicks + " tick(s) after the use, server refused it - same look sent again");
            warpAimFrom = at;
            refusedRetries++;
            return true;
        }
        float yaw = player.getYRot() + Mth.wrapDegrees(rot.yaw() - player.getYRot());
        LOGGER.info("[AutoRoutes] Etherwarp: no landing {} tick(s) after the use and he has not moved - the server "
                        + "refused it; aimed again from {} at {} ({} / {} -> {} / {}), sending it once more (refusal "
                        + "called past {} tick(s): recent landings took up to {}, server lag {})", stepTicks,
                fmt(at), warpTarget.toShortString(), String.format(Locale.US, "%.2f", Mth.wrapDegrees(warpYaw)),
                String.format(Locale.US, "%.2f", warpPitch), String.format(Locale.US, "%.2f", rot.yaw()),
                String.format(Locale.US, "%.2f", rot.pitch()), WarpPace.refusedRetryTicks(),
                WarpPace.landingsMeasured() == 0 ? "? (none measured yet)" : String.valueOf(WarpPace.slowestRecentLanding()),
                serverLagTicks());
        noteSecretGap("no landing " + stepTicks + " tick(s) after the use, server refused it - sent again");
        warpYaw = yaw;
        warpPitch = rot.pitch();
        warpAimFrom = at;
        refusedRetries++;
        return true;
    }

    /** A refused warp after something moved him off the warp's spot, with no look from here that holds on its block: the
     *  AIM step steps him back onto the spot and the saved look goes from there (the same look from here cannot land). */
    private static boolean stepBackRetry(LocalPlayer player, RouteNode node) {
        double off = warpSpot == null ? 0.0 : Math.hypot(warpSpot.x - player.getX(), warpSpot.z - player.getZ());
        // A step, never a walk across the room: a click's Instant Transmission moves him about a block.
        if (warpSpot == null || warpTarget == null || hopIndex >= 0 || clearLook(player) != null || off <= CENTRE_TOLERANCE || off > 2.5) {
            return false;
        }
        LOGGER.info("[AutoRoutes] Etherwarp ({}): no landing {} tick(s) after the use, and no look from {} holds on {} - "
                + "stepping back onto its spot {} and sending it from there", nodeTag(node), stepTicks, fmt(player.position()),
                warpTarget.toShortString(), fmt(warpSpot));
        noteSecretGap("no landing " + stepTicks + " tick(s) after the use, moved off its spot - stepping back, sent again");
        warpYaw = warpSavedYaw;
        warpPitch = warpSavedPitch;
        warpAimFrom = warpSpot;
        warpCentreTicks = 0;
        refusedRetries++;
        return true;
    }

    /** Ticks the warp about to be sent has waited for him to come down; {@link #DROP_HOLD_MAX} bounds it. */
    private static int dropTicks;
    private static final int DROP_HOLD_MAX = 80;

    private static boolean unsupported(LocalPlayer player) {
        return !player.isInWater() && !player.onClimbable()
                && player.level().noCollision(player, player.getBoundingBox().move(0.0, -0.1, 0.0));
    }

    /** Further under the warp's spot than a step climbs: no walking back onto it. */
    private static boolean fellBelowSpot(LocalPlayer player) {
        return warpSpot != null && warpSpot.y - player.getY() > 0.6;
    }

    /** A block of the breaker stacked under this warp still stands: below his feet while he drops, in reach once down. */
    private static boolean breakerLeft(RouteNode warp, LocalPlayer player, boolean dropping) {
        if (lingerNode == null || lingerNode == warp || !lingerNode.sameTile(warp)) {
            return false;
        }
        for (BlockPos pos : lingerBlocks) {
            if (!player.level().getBlockState(pos).isAir() && (dropping ? pos.getY() < player.getY()
                    : com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), pos) <= BREAKER_RANGE_SQ)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The floor under a warp was dug away: it waits while the breaker's blocks under him are mined and, with no look onto
     * its block from mid-air, until he is down; then it is aimed from where he stands. Never stepped back up to its spot.
     */
    private static boolean dropHold(Minecraft client, LocalPlayer player, RouteNode node) {
        if (hopIndex > 0 || !inFlight.isEmpty() || warpTarget == null) {
            return false;
        }
        boolean wait = unsupported(player) ? breakerLeft(node, player, true) || warpSpot != null
                && warpSpot.y - player.getY() > LANDING_LIFT + REAIM_EPSILON && clearLook(player) == null
                : dropTicks > 0 && breakerLeft(node, player, false);
        if (wait && dropTicks < DROP_HOLD_MAX && !takeSkipClick(client)) {
            if (dropTicks++ == 0) {
                LOGGER.info("[AutoRoutes] Etherwarp ({}): the floor is gone - waiting for the drop{}", nodeTag(node),
                        lingerNode == null ? "" : " and the breaker's blocks");
            }
            return true;
        }
        if (dropTicks > 0) {
            LOGGER.info("[AutoRoutes] Etherwarp ({}): waited {} tick(s) for the drop - warping from {}", nodeTag(node),
                    dropTicks, fmt(player.position()));
            dropTicks = 0;
            clearBreakerLinger("another node fired");
        }
        return false;
    }

    /** The crouched look onto {@link #warpTarget} from where he stands, or null when none holds on it. */
    private static TeleportUtils.Rotation clearLook(LocalPlayer player) {
        Vec3 eye = player.position().add(0.0, TeleportUtils.eyeHeight(true), 0.0);
        double range = com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0;
        TeleportUtils.Rotation rot = TeleportUtils.getEtherwarpDirection(eye, warpTarget, range);
        return rot != null && TeleportUtils.holdsOn(eye, rot.yaw(), rot.pitch(), range, warpTarget) ? rot : null;
    }

    /** A warp is being sent on this tick: where the pace puts the next one. */
    private static void notePacedWarp() {
        double spacing = 20.0 / AutoRoutesConfig.getInstance().getEtherwarpsPerSecond();
        double from = execTicks - nextWarpAt < 1.0 ? nextWarpAt : execTicks;
        nextWarpAt = from + spacing;
    }

    /** {@link #planSneak}'s answer to "what fires next, and where he stands?" - read by {@link #settleAfter}. */
    private static RouteNode plannedNext;
    private static boolean plannedInPlace;
    /** PATH: a plan this node asked for, and how it came out ("ok", a reason, or null while it runs). */
    private static boolean planAsked;
    /** PATH: the pair the "planned before its breaker blocks changed" line last went out for. */
    private static RouteNode staleSaid;
    /** PATH: the "waits for its proof" line went out for the pair being held. */
    private static boolean provingSaid;
    private static volatile String planOutcome;
    private static final int PLAN_TIMEOUT = 600;
    /** Ticks spent waiting for a missing landing block, and whether chat has been told. */
    private static int blockWaitTicks;
    private static boolean blockWaitSaid;
    /** How long a warp waits for its landing block to come back before the route gives up (60 s). */
    private static final int BLOCK_WAIT_TIMEOUT = 1200;
    private static List<BlockPos> breakerQueue = new ArrayList<>();
    /** Charges the breaker had when the node fired, less what it has sent since - a node never asks for more. */
    private static int breakerChargesLeft;
    /** The breaker node has had enough charges for its standing blocks and is breaking; until then it waits. */
    private static boolean breakerReady;
    /** Ticks the breaker node has waited for charges, and whether chat has been told. */
    private static int breakerWaitTicks;
    private static boolean breakerWaitSaid;
    /** Ticks a breaker node has waited for his stand to reach the server (a block in reach only standing). */
    private static int breakerStandTicks;
    /** Vanilla's standing eye height, both versions. */
    private static final double STANDING_EYE = 1.62;
    /** How long a breaker node waits for its charges before the route gives up (30 s; 2 come back a second). */
    private static final int BREAKER_WAIT_TIMEOUT = 600;
    private static final Set<BlockPos> breakerSent = new HashSet<>();
    /** A breaker node's obsidian blocks, dug one at a time after its burst (killer560, 2026-10-19: obsidian takes time). */
    private static final List<BlockPos> breakerObsidian = new ArrayList<>();
    /** The obsidian block the node itself is digging, or null (a linger dig is not the node's). */
    private static BlockPos obsidianDigPos;
    /** The one obsidian dig under way, the node's or the linger's - never both, never beside another dig. */
    private static final com.killer560.hub.dungeonbreaker.ObsidianDig OBSIDIAN =
            new com.killer560.hub.dungeonbreaker.ObsidianDig(LOGGER, "[AutoRoutes] Breaker:");

    /** Obvious mode turns the body to the obsidian before each of its dig packets (GrimAC RotationBreak); legit, nothing. */
    private static java.util.function.Consumer<BlockPos> obsidianAim(LocalPlayer player) {
        return AutoRoutesConfig.getInstance().isLegitMode() ? null : p -> {
            if (lookFree()) turnBodyToward(player, digPoint(player, p));
        };
    }
    private static BlockPos boomTarget;
    /** The block (and face) a boom node's recorded look meets from the node's own standing eye - the block it was recorded
     *  on - or null when that look meets nothing in reach. Set in PREP, aimed at from wherever the eye is on each send. */
    private static BlockPos boomPlanned;
    private static Direction boomPlannedFace;
    private static Vec3 boomPlannedHit;
    /** The look the last boom send went out along (the recorded one, or one from this eye onto {@link #boomPlanned}). */
    private static float boomAimYaw;
    private static float boomAimPitch;
    /** His slot while a bat or crypt node has its weapon in hand. */
    private static final SlotLoan CRYPT_HAND = new SlotLoan();
    /** A crypt node is holding the use key down ({@link #holdUse}); {@link #releaseUse} lets go, and so does {@link #stop}. */
    private static boolean useHeld;
    /** Ticks of a crypt or bat node's attack time not counted because his mana could not pay the cast. */
    private static int cryptManaTicks;
    /** The most of them: two of the server's one-a-second mana pulses, under the 3 s Autopilot prices a crypt trip at. */
    private static final int CRYPT_MANA_WAIT = 40;
    private static final int CRYPT_KILL_SEEN = 10;
    /** Legit crypt node: how long it aims for pitch 90.0 before moving on with nothing used. */
    private static final int CRYPT_AIM_GIVE_UP = 60;
    /** Crypt node: route ticks in a row that ended with the look at pitch 90.0 (the server has it once this is 2). */
    private static int cryptDownTicks;
    /** Bat node with a Spirit Sceptre: the first uses go straight down, then it aims at the nearest secret bat. */
    public static final int BAT_DOWN_USES = 2;
    /** Ticks between two aimed sceptre uses: what a held right click does. */
    private static final int BAT_USE_GAP = 4;
    /** Legit: how close (degrees) the camera must be to the bat before a use goes. */
    private static final float BAT_AIM_TOLERANCE = 6f;
    /** {@link AwaitEvents#weaponUses} when the node started holding use; the uses since are the node's. */
    private static int batUseBase;
    /** The node tick (stepTicks) of the last aimed use. */
    private static int batLastUse;
    private static boolean batSeeking;
    /** Spirit Sceptre CRYPT node: aimed uses given to each crypt mob before it moves on to the next (killer560,
     *  2026-10-15: "If there are two or more that spawned have it do 2 bats at each before moving on"). */
    public static final int CRYPT_SHOTS_EACH = 2;
    /** How far from him a crypt mob is looked for (the sceptre's planning range, {@code WeaponReach.SCEPTRE_PLAN_RANGE}). */
    private static final double CRYPT_SEEK_RANGE = 24.0;
    /** Crypt mobs this crypt node has seen (entity id) and the aimed uses each has had, in the order first seen. */
    private static final Map<Integer, Integer> cryptShots = new java.util.LinkedHashMap<>();
    /** The crypt mob the node is shooting now, or -1: it keeps it until it is dead or has had its uses. */
    private static int cryptTarget = -1;
    /** Spirit Sceptre bats (non-secret bats) first seen since the node started holding use: its own shots in flight. */
    private static final Set<Integer> cryptBats = new HashSet<>();
    private static final Set<Integer> cryptBatsSeen = new HashSet<>();
    /** The node has given some crypt mob a use, or seen one it was tracking die. */
    private static boolean cryptHandled;
    private static final Map<BlockPos, BlockState> boomBefore = new HashMap<>();

    private static long awaitStartMs;
    /** ServerLag reading at the await's start: a server that stands still has not shown its secret yet. */
    private static long awaitLag;
    /** The last whole second of the open await that {@link #tickAwait} logged its wait for. */
    private static int awaitLogSecond;
    /** True once the CURRENT node's {@code awaitEnabled} gate (if it has one) has been satisfied - the node's
     *  own type-specific action (etherwarp, use, boom, ...) only starts once this is true. Set in
     *  {@link #beginAction}, read/advanced in {@link #tickAction}. AWAIT stopped being its own node type
     *  (2026-09-2x) - {@link #tickAwait} is now this pre-action gate for ANY node, not a case of its own. */
    private static boolean awaitPhaseDone = true;
    /** True from a node with an await firing until its own action starts - the span a screen may be open in
     *  (a secret chest's window) without stopping the route. */
    private static boolean awaitHeld;
    /** The active node's {@link RouteRunMemory#nodeKey}, and the secrets of this run remembered toward its await. */
    private static String awaitNodeKey;
    private static List<RouteRunMemory.Got> awaitRemembered = List.of();
    /** {@link AwaitEvents#now()} when the active node's own action began (its await met or skipped, or it had none). */
    private static int actionFromTick;
    /** Set by {@link #finishAction}: the next node's await also counts remembered secrets got at or after this tick -
     *  the finished node's window start, or the carry it began with if that is earlier. {@code Integer.MAX_VALUE} when
     *  there is no node before it (the route's start has its own lookback). */
    private static int carryFrom = Integer.MAX_VALUE;
    /** Set when a bat node gives its bat up, for the next secret await on the same tile ({@link #awaitBat}). */
    private static RouteRunMemory.Got batLeft;
    /** That bat while this await runs: it stands in only for a last secret nothing in reach can give. */
    private static RouteRunMemory.Got awaitBat;
    /** Ticks an await keeps the given-up bat back for a secret Secret Aura still has to click. */
    private static final int AWAIT_BAT_HOLD_TICKS = 40;
    /** The carry the active node began with. It is passed on whether or not the node has an await of its own: a node
     *  claims only the secrets its await met (RouteRunMemory.met), so what it did not use is still the next await's,
     *  however many nodes come between (fullclear-1016, his Double Diamond; 2026-10-18, a PATH that acted 67 ticks). */
    private static int nodeCarry = Integer.MAX_VALUE;
    /** {@link #execTicks} of a left click of his taken while the route was teleporting him between awaits (a warp
     *  or path node in flight, or the settle before the next node of a stack) - see {@link #takeEarlySkip}. */
    private static long earlySkipClickAt = Long.MIN_VALUE / 2;
    /** How long such a click still skips the await of the node it lands him on, in route ticks. */
    static final int EARLY_SKIP_TICKS = 10;
    /** The active node has sent its action (its "acted" line is written then). */
    private static boolean nodeActed;

    private static boolean mixinApplied;
    private static boolean fallbackKeysHeld;
    private static boolean warnedFallback;
    private static boolean warnedNoKeyAccessor;
    private static boolean wantForward;
    private static boolean wantBackward;
    private static boolean wantLeft;
    private static boolean wantRight;
    private static boolean wantJump;
    private static boolean wantSneak;
    private static boolean wantSprint;
    /**
     * True from the moment the route takes the input (it starts, or a node begins) until the player's own movement
     * keys are next seen all up. Keys still held from before that moment are the walk that carried him onto the
     * node, not a request to take over, so they are overridden instead of stopping the route; only a press that
     * comes AFTER a release counts as "you moved". Without this, walking onto a start node with W held stopped a
     * driven route on its first tick, and on a path-less route the held key kept the input mixin from ever
     * installing the etherwarp's sneak, so "/ar add ew start" never warped (2026-10-04).
     */
    private static boolean handsLatched;
    /**
     * Arrival re-fire (killer560, 2026-10-04: "if an ar goes back onto another ar pad, so for instance two ew nodes
     * point at each other, have them retoggle again and again"). Set when a teleporting node (an etherwarp, or a use
     * node with a recorded landing) finishes on a landing the SERVER confirmed with its position packet; the next
     * walk step of a path-less route consumes it, and if the player is now inside a node - any node of the route,
     * the one he warped from included, in any order - that node fires. Two etherwarps aimed at each other therefore
     * ping-pong until something stops the route. Never the node just performed (a warp onto its own ring would
     * warp in place forever), and never same-tick: each fire still runs its whole sneak / swap / aim / use / landing
     * cycle; the next fire goes on the tick the server-confirmed landing is seen ({@link #chainAfterLanding}).
     */
    private static RouteNode landedFrom;
    /** True once a landing has sent the route BACK to an earlier node (a loop such as a ping-pong). From then a FRESH
     *  movement key press stops the route ("you moved") on a path-less route too - otherwise a press there is only
     *  overridden during an action, which would leave a loop with no way out but the mouse or {@code /ar stop}. */
    private static boolean arrivalChain;
    /** A path-less route's WALK node: the real-world yaw it holds a sprint along until the next node fires, or null. */
    private static Float walkHoldYaw;
    /**
     * The held walk turns the BODY onto its yaw with the camera held, as AP3's walk node does, instead of easing the camera
     * and picking keys against wherever he faces (killer560, 2026-11-01, trap rooms: "the walk nodes in there start walking
     * before it is rotated. They should auto rotate just like walk nodes from ap3"). Trap rooms only.
     */
    private static boolean walkHoldBody;
    /** Trap-room walk holds that turned the body onto the walk before their first moving tick - read by the testkit. */
    private static int trapWalkTurns;

    public static int trapWalkTurns() {
        return trapWalkTurns;
    }

    private static Vec3 walkHoldLastPos;
    private static int walkHoldStallTicks;
    /** A held walk that has not moved for this many ticks has hit something and lets go. */
    private static final int WALK_HOLD_STALL_TICKS = 10;
    /**
     * A trap-room held walk that reached the next (non-walk) node's ring short of its point: AP3's align is bringing him
     * onto the point before the node fires, or null. A first touch of the ring left him up to 0.8 off it, and New Trap's
     * breaker #6 must drop him through a 1x1 hole (newtrap-route7, 2026-11-22).
     */
    private static RouteNode walkAlignNode;
    /** Trap-room walks that aligned onto the next node's point before firing it - read by the testkit. */
    private static int walkAligns;
    /** Ticks the open walk align gave the body back for his attack; at {@link #WALK_ALIGN_YIELD_MAX} the node fires. */
    private static int walkAlignYields;
    /** Ticks in a row a held walk stood in the next node's ring short of the wall it runs into. */
    private static int walkStills;
    /** A step up under the node stops him for a tick or two; stopped longer, he is held by something else. */
    private static final int WALK_STILL_MAX = 3;
    /**
     * An attack queued every tick (an attack key on the keyboard held down repeats, an autoclicker) would hold the align
     * for good, so after this many given-back ticks the node fires from where he stands, as on a refusal.
     */
    private static final int WALK_ALIGN_YIELD_MAX = 40;

    public static int walkAligns() {
        return walkAligns;
    }

    /**
     * Every node on one tile fires, as one unit (killer560, 2026-10-04): the nodes still to run in the stack being
     * performed, in firing order ({@link Route#stackOf}). Each waits for the one before it to finish and for
     * {@code settleTicks} after it, exactly as consecutive nodes always have. Any {@link #stop} - a node failing,
     * the player taking over, {@code /ar stop} - drops whatever is left.
     */
    private static final java.util.ArrayDeque<RouteNode> stackQueue = new java.util.ArrayDeque<>();
    /** The node whose tile the running stack is: its place in the route is the stack's place, so the route moves on
     *  from it once the stack is done. */
    private static RouteNode stackTrigger;
    /** Nodes performed since this run started. The route's walk-on progression skips them, so a node that already
     *  went off as part of an earlier node's stack is not fired a second time when the order reaches its own number.
     *  A landing re-fire ignores this - a ping-pong is meant to fire the same nodes again and again. */
    private static final Set<RouteNode> firedInRun = new java.util.LinkedHashSet<>();
    /** The nodes a go-back counts as done: unlike {@link #firedInRun}, not even a landing fires them again. */
    private static final Set<RouteNode> goBackDone = new HashSet<>();
    /** The node that fired last this run: standing in its ring is not a new step onto it ({@link #steppedOntoOther}). */
    private static RouteNode lastFired;
    /** Place in {@link #ordered} of the node this run started from: {@link #stackFor} never pulls in one before it. */
    private static int runFrom;
    /** {@link #carryOnNextStart}: the route, the client tick the carry lapses at and the nodes that count as fired. */
    private static Route carryRoute;
    private static long carryUntil;
    private static final Set<RouteNode> carryFired = new HashSet<>();
    private static final Set<RouteNode> carryDone = new HashSet<>();
    /** How long a carry waits for its warp to land and the next run to start (a walk-gap warp takes a few ticks). */
    private static final int CARRY_TICKS = 100;
    /** The same for a go-back's trip, which may cross rooms ({@link #carryAllBut}). */
    private static final int GO_BACK_CARRY_TICKS = 600;

    /**
     * A go-back for missed secrets: the next start of {@code r} (within {@link #GO_BACK_CARRY_TICKS}) counts every node but
     * {@code redo} as already fired, so only those nodes run, wherever their numbers sit, and the run then completes.
     */
    public static void carryAllBut(Route r, java.util.Collection<RouteNode> redo) {
        carryRoute = r;
        carryUntil = com.killer560.hub.livemap.autoclear.ClearExecutor.clientTick() + GO_BACK_CARRY_TICKS;
        carryFired.clear();
        for (RouteNode n : r.nodes()) {
            if (!redo.contains(n)) {
                carryFired.add(n);
            }
        }
        carryDone.clear();
        carryDone.addAll(carryFired);
    }

    /**
     * The next start of this route (within {@link #CARRY_TICKS}) carries on the run that is stopping now: what fired
     * stays fired and the order wraps from the new start, so Auto Secret's warp onto a node across a walk gap never
     * reruns the nodes before it, whatever their numbers.
     */
    static void carryOnNextStart() {
        if (!running || route == null) {
            return;
        }
        carryRoute = route;
        carryUntil = com.killer560.hub.livemap.autoclear.ClearExecutor.clientTick() + CARRY_TICKS;
        carryFired.clear();
        carryFired.addAll(firedInRun);
        carryDone.clear();
        carryDone.addAll(goBackDone);
    }

    private RouteExecutor() {
    }

    public static boolean isRunning() {
        return running;
    }

    /** Runs started, ever (only goes up): Auto Secret tells a route that started and stopped on one tick by it. */
    private static int starts;

    public static int starts() {
        return starts;
    }

    /**
     * A path-less run between nodes whose next node is not where he stands: only his own walk can fire it. Not while the
     * route is still carrying him there itself (acrev-trap-1122: New Trap was given up 10 t into its #3 pearl's flight):
     * a pearl it threw that has not teleported him yet, a held walk or a trap-room align.
     */
    public static boolean awaitingWalk() {
        return running && step == null && chainRefire.isEmpty() && route != null && route.path().isEmpty() && plannedNext != null
                && !plannedInPlace && pearlFlown() && !TrapRun.active() && walkHoldYaw == null && walkAlignNode == null;
    }

    private static boolean pearlFlown() {
        return pearlUntil == 0 || execTicks >= pearlUntil + com.killer560.hub.util.ServerLag.ticksSince(pearlLag);
    }

    /**
     * The node {@link #awaitingWalk} waits for him to walk into, with the run's route and room frame, or null
     * ({@link AutoRoutesFeature#warpOntoWalkNode}).
     */
    static WalkGap walkGap() {
        return awaitingWalk() && frame != null ? new WalkGap(route, frame, nearestUnfiredHead()) : null;
    }

    /**
     * The node to go to across a walk gap: of the nodes not yet fired this run that begin an unfired stretch of the run's
     * order (the node before it fired, or there is none), the nearest to him - not the lowest number (killer560,
     * 2026-11-27: "the number for the node does not matter"). Inside a stretch the route's own order still holds, since
     * a node there may need the breaker or boom before it. Once per gap, never per tick.
     */
    private static RouteNode nearestUnfiredHead() {
        LocalPlayer p = Minecraft.getInstance().player;
        RouteNode best = plannedNext;
        if (p == null) {
            return best;
        }
        double bestD = best == null ? Double.MAX_VALUE
                : p.position().distanceToSqr(RouteCoords.toReal(frame, best.relativePos()));
        for (int i = 0; i < ordered.size(); i++) {
            RouteNode n = ordered.get(i);
            RouteNode before = i == 0 ? null : ordered.get(i - 1);
            if (firedInRun.contains(n) || givenUpNode(n)
                    || before != null && !firedInRun.contains(before) && !givenUpNode(before)) {
                continue;
            }
            double d = p.position().distanceToSqr(RouteCoords.toReal(frame, n.relativePos()));
            if (d < bestD) {
                best = n;
                bestD = d;
            }
        }
        if (best != plannedNext) {
            LOGGER.info("[AutoRoutes] walk gap: #{} ({}) is the nearest node not fired yet - going there before #{}",
                    route.indexOf(best) + 1, best.type, plannedNext == null ? "?" : String.valueOf(route.indexOf(plannedNext) + 1));
        }
        return best;
    }

    record WalkGap(Route route, RouteCoords.Frame frame, RouteNode node) {
    }

    /** Route tick until which a pearl the route threw counts as in flight; its teleport (any position packet) ends it. */
    private static long pearlUntil;
    /** ServerLag reading at the throw: a server that stands still has not flown the pearl yet. */
    private static long pearlLag;
    /** The longest a thrown pearl is waited on for its teleport before the route counts as idle again. */
    private static final int PEARL_FLIGHT_MAX = 100;
    /** The pearl node the route last threw, until a node off its tile fires; and how often this run went back to one. */
    private static RouteNode pearlThrown;
    private static int pearlRethrows;
    private static final int PEARL_RETHROWS = 3;
    /** A pearl missed when its landing node is this far over or under him while its own node is on his floor, this near. */
    private static final double PEARL_MISS_HEIGHT = 3.0;
    private static final double PEARL_BACK_REACH = 6.0;

    /** The room of the route being played, or null when none is (Auto Trap stops a trap route the moment he leaves). */
    /** CRYPT nodes the running route has still to fire (the acting one included); 0 while idle. */
    public static int cryptNodesLeft() {
        int n = activeNode != null && activeNode.type() == RouteNode.Type.CRYPT ? 1 : 0;
        for (int i = Math.max(0, nextNode); running && i < ordered.size(); i++) {
            n += ordered.get(i).type() == RouteNode.Type.CRYPT && ordered.get(i) != activeNode ? 1 : 0;
        }
        return running ? n : 0;
    }

    public static String runningRoom() {
        Route r = route;
        return running && r != null ? r.roomName() : null;
    }

    /** Stops playback and tells the user why (chat, when chat feedback is on). Safe to call when idle. */
    /** {@code /ar stop} and its key - one of the user-stop reasons below. */
    private static final String STOPPED_BY_COMMAND = "you stopped it";
    /** Reasons that mean "the player took over" rather than "the route ended or the world changed". After
     *  one of these the feature must not re-arm until they have walked clear of every node (2026-09-16
     *  review: tapping W stopped a route and releasing W restarted it, because the player was still
     *  standing inside the ring the bot had just walked them through). */
    /** The Emergency Cancel Key (macrostop/MacroStop): a stop by him, so it latches like "you moved". */
    public static final String STOPPED_BY_EMERGENCY = "the Emergency Cancel Key";
    private static boolean emergencyRefusalLogged;
    private static final java.util.Set<String> USER_STOP_REASONS =
            java.util.Set.of("you moved", "you moved the camera", STOPPED_BY_COMMAND, STOPPED_BY_EMERGENCY);

    private static boolean stoppedByUser;
    /** Set when a route runs to its end. The player is then standing IN the last node, which with
     *  start-only OFF is a different node from the one it armed on - so it armed again and re-ran that
     *  node's use/boom/command a second time (2026-09-16 review). */
    private static boolean justFinished;

    /** True when the last stop was the player taking over. Cleared by {@code clearStoppedByUser}. */
    public static boolean wasStoppedByUser() {
        return stoppedByUser;
    }

    /** True while the player is still standing in the node a finished route ended on. */
    public static boolean justFinished() {
        return justFinished;
    }

    public static void clearJustFinished() {
        justFinished = false;
    }

    public static void clearStoppedByUser() {
        stoppedByUser = false;
    }

    /** {@code /ar stop} (and its key): stops the route as the player taking over, so the node he is standing in stays
     *  latched until he steps off it. @return false when nothing was running. */
    public static boolean stopByUser() {
        if (!running) {
            LOGGER.info("[AutoRoutes] /ar stop: nothing running - nothing to stop");
            return false;
        }
        stop(STOPPED_BY_COMMAND);
        return true;
    }

    public static void stop(String reason) {
        boolean wasRunning = running;
        if (wasRunning) {
            LOGGER.info("[AutoRoutes] stop called: reason={} by={} room={} node={} step={} stepTicks={} sinceFiring={} "
                            + "awaitDone={} run={} tick(s) next={}/{} stackLeft={} settle={} sneakHeld={} useHeld={} user={}",
                    reason, stopCaller(), route == null ? "?" : route.roomName(), nodeTag(activeNode), step, stepTicks,
                    actionAge, awaitPhaseDone, execTicks, nextNode, ordered.size(), stackQueue.size(), settleTicks,
                    forceSneak, useHeld, reason != null && USER_STOP_REASONS.contains(reason));
            endSecretGap("the route stopped (" + reason + ")");
        } else if (LOGGER.isDebugEnabled()) {
            LOGGER.debug("[AutoRoutes] stop({}) while idle - nothing to do (by {})", reason, stopCaller());
        }
        if (wasRunning && reason != null && USER_STOP_REASONS.contains(reason)) {
            stoppedByUser = true;
        }
        clearZeroPing("route stopped: " + reason);
        if (wasRunning && newestWarp != null && newestWarp.landing() != null && warpOut(newestWarp)) {
            stoppedWarp = newestWarp;
        }
        newestWarp = null;
        chainHoldWarp = null;
        chainHoldFrom = Long.MIN_VALUE / 2;
        chainRefire = List.of();
        warpAimHoldTicks = 0;
        // A breaker node only keeps mining once it has FINISHED; stopped while it was still acting (waiting for charges,
        // say), or stopped by him (a fresh movement key, his click), it sends nothing more (96-ar-breakerwait pass 2).
        if (wasRunning && (activeNode != null && activeNode == lingerNode
                || reason != null && USER_STOP_REASONS.contains(reason))) {
            clearBreakerLinger("route stopped: " + reason);
        }
        running = false;
        stopReason = reason;
        if (wasRunning && !stackQueue.isEmpty()) {
            LOGGER.info("[AutoRoutes] {} stacked node(s) not run: {}", stackQueue.size(), describeStack(stackQueue));
        }
        if (wasRunning && activeNode != null && !awaitPhaseDone && route != null) {
            LOGGER.info("[AutoRoutes] secret wait aborted: node #{} {} stopped while waiting {}/{} after {} tick(s) - {}",
                    route.indexOf(activeNode) + 1, activeNode.type, AwaitEvents.secrets() + awaitRemembered.size(),
                    Math.max(1, activeNode.awaitAmount), (System.currentTimeMillis() - awaitStartMs) / 50L, reason);
        }
        if (trapWalk) {
            TrapWalk.cancel("the route stopped (" + reason + ")");
            trapWalk = false;
        }
        pearlUntil = 0;
        TrapRun.clear();
        stackQueue.clear();
        stackTrigger = null;
        activeNode = null;
        step = null;
        refireHoldAt = null;
        forgetGateLater();
        landedFrom = null;
        arrivalChain = false;
        chainAfterLanding = false;
        landingConfirmed = false;
        // What a boom opened or found blown is only about this run of the route.
        boomOpenedAt = null;
        boomEmptyAt = null;
        boomSpentAt = null;
        // A crypt node stopped mid-hold must not leave right click held down.
        releaseUse(Minecraft.getInstance());
        forceSneak = false;
        unsneakAt = -1;
        endWalkHold();
        handsLatched = false;
        releaseKeys();
        RouteRotation.clear();
        AwaitEvents.end();
        if (wasRunning) {
            LOGGER.info("[AutoRoutes] Stopped: {}", reason);
            if (reason != null && AutoRoutesConfig.getInstance().isChatFeedback()) {
                AutoRoutesFeature.chat(com.killer560.hub.util.ModChat.bad("Stopped"),
                        com.killer560.hub.util.ModChat.dim(" - " + reason));
            }
        }
    }

    public static String stopReason() {
        return stopReason;
    }

    private static void leaveBat(boolean bat, RouteNode node) {
        if (bat) {
            batLeft = new RouteRunMemory.Got("batgiven " + RouteRunMemory.nodeKey(route, node), node.relativePos(),
                    AwaitEvents.now(), "the bat this run gave up on");
        }
    }

    /** Auto Secret is leaving the route at this node because it cannot be done: no auto goes back for it this run. */
    public static void giveUpActiveNode() {
        RouteNode node = activeNode();
        if (node != null && route != null) {
            RouteRunMemory.markGivenUp(route.roomName(), RouteRunMemory.nodeKey(route, node));
        }
    }

    /** The node currently being performed / walked toward, for the renderer's active highlight. */
    static RouteNode activeNode() {
        if (!running) {
            return null;
        }
        if (activeNode != null) {
            return activeNode;
        }
        return nextNode < ordered.size() ? ordered.get(nextNode) : null;
    }

    /** Starts playback of {@code route} from {@code startNode} (a node of that route). Only the feature's arming
     *  logic calls this, after every interlock in {@link AutoRoutesFeature} has passed. */
    static boolean start(Route r, RouteCoords.Frame f, RouteNode startNode) {
        return start(r, f, startNode, true);
    }

    /**
     * Starts {@code r} in a TRAP room he stands in, off its start node: the route walks him onto the node first and fires
     * it on arrival, as a gap walk does mid-route (trap-runs-1130: his Old Trap 11-30 07:11:58 - the start-node warp landed
     * 3.6 short inside the door, nothing warps out of or inside a trap room, and Dungeon Autopilot stopped there).
     * @return true when the walk started
     */
    public static boolean startByWalk(Route r, RouteCoords.Frame f, RouteNode startNode) {
        if (!start(r, f, startNode, false)) {
            return false;
        }
        if (walkGapInTrapRoom() || plannedInPlace) { // on the node already: the next tick's walk step fires it
            return true;
        }
        stop("could not walk onto the start node");
        return false;
    }

    private static boolean start(Route r, RouteCoords.Frame f, RouteNode startNode, boolean fireNow) {
        justFinished = false;
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (com.killer560.hub.macrostop.MacroStop.automationHeld()) {
            if (!emergencyRefusalLogged) { // asked every tick he stands in a node: once per hold
                emergencyRefusalLogged = true;
                LOGGER.info("[AutoRoutes] start refused: automation is held (Emergency Cancel Key or Map Cycler)");
            }
            return false;
        }
        emergencyRefusalLogged = false;
        if (player == null || r == null || f == null || startNode == null) {
            LOGGER.info("[AutoRoutes] start refused: player={} route={} frame={} startNode={} - something it needs is missing",
                    player != null, r == null ? "null" : r.roomName(), f != null, startNode == null ? "null" : startNode.type);
            return false;
        }
        if (running) {
            LOGGER.info("[AutoRoutes] start: \"{}\" still running ({}) - stopping it to start \"{}\"",
                    route == null ? "?" : route.roomName(), nodeTag(activeNode), r.roomName());
            stop("restarted");
        }
        route = r;
        frame = f;
        RoutePathPlanner.repair(r, f);
        long nowTick = com.killer560.hub.livemap.autoclear.ClearExecutor.clientTick();
        boolean carry = r == carryRoute && nowTick <= carryUntil;
        carryRoute = null;
        ordered = r.runOrder(startNode, carry);
        nextNode = Math.max(0, ordered.indexOf(startNode));
        runFrom = nextNode;
        wholeRun = startNode.start && !carry && r == RouteStore.getInstance().forRoom(r.roomName());
        cursor = Math.max(0, Math.min(Math.max(0, r.path().size() - 1), startNode.pathIndex));
        noProgressTicks = 0;
        bestTargetDistance = Double.MAX_VALUE;
        cameraGraceTicks = 2;
        stopReason = null;
        starts++;
        lastLevel = client.level;
        activeNode = null;
        step = null;
        settleTicks = 0;
        chainAfterLanding = false;
        landingConfirmed = false;
        execTicks = 0;
        plainPausedUntil = Long.MIN_VALUE;
        plainNode = null;
        warpPlain = false;
        sneakUpAt = -1;
        serverMovedAt = Long.MIN_VALUE / 2;
        aimTurnPos = null; // execTicks starts again: a count from the last run must not carry over
        // A route most often starts on the map's warp landing (the start node arms on that tick, no hold): a boom there
        // gets the landing-tick retry too.
        lastLandingAt = 0;
        chainRefusedAt = -1;
        boomSentAt = Long.MIN_VALUE / 2;
        hisBoomAt = Long.MIN_VALUE / 2;
        boomUnblown = null;
        boomRerun = null;
        secretMetAt = -1;
        secretMetNode = null;
        secretGapWhy.setLength(0);
        positionPacketsHandled = positionPackets;
        ownTeleportUntil = 0;
        stillAnswerAt = Long.MIN_VALUE / 2;
        manualUseAt = Long.MIN_VALUE / 2;
        usesAtBegin = com.killer560.hub.util.RightClick.usesSent();
        nextWarpAt = Double.NEGATIVE_INFINITY;
        forceSneak = false;
        unsneakAt = -1;
        awaitPhaseDone = true;
        carryFrom = Integer.MAX_VALUE;
        nodeCarry = Integer.MAX_VALUE;
        batLeft = null;
        earlySkipClickAt = Long.MIN_VALUE / 2;
        refireHoldAt = null;
        secretLeftThisRun = false;
        AwaitEvents.begin(client);
        forgetGateLater();
        landedFrom = null;
        arrivalChain = false;
        stackQueue.clear();
        stackTrigger = null;
        firedInRun.clear();
        goBackDone.clear();
        pearlThrown = null;
        pearlRethrows = 0;
        breakerRerunWarp = null;
        if (carry) {
            firedInRun.addAll(carryFired);
            goBackDone.addAll(carryDone);
            LOGGER.info("[AutoRoutes] \"{}\" carries on the run before it: {} node(s) already fired are not run again",
                    r.roomName(), carryFired.size());
        }
        carryFired.clear();
        carryDone.clear();
        lastFired = null;
        endWalkHold();
        RouteRotation.clear();
        running = true;
        handsLatched = true;
        RouteRunMemory.noteProgress(r.roomName(), nextNode, ordered.size());
        LOGGER.info("[AutoRoutes] Started \"{}\" from node {} ({}) at sample {} of {}, {} tick(s) after the last warp sent", r.roomName(),
                r.indexOf(startNode), startNode.type, cursor, r.path().size(),
                com.killer560.hub.livemap.autoclear.ClearExecutor.ticksSinceLastWarp());
        lastHoldKey = prevHoldKey = null;
        lastHoldTick = 0;
        AutoRoutesConfig startCfg = AutoRoutesConfig.getInstance();
        LOGGER.info("[AutoRoutes] start state: player {} | {} node(s) in order, first #{} | {} | {} mode | etherwarps/s {} "
                        + "| interact delay {} | input mixin {} | refused retry after {} tick(s)", fmt(player.position()),
                ordered.size(), r.indexOf(startNode) + 1, r.path().isEmpty() ? "path-less" : "recorded path",
                startCfg.isLegitMode() ? "legit" : "obvious", startCfg.getEtherwarpsPerSecond(),
                startCfg.getInteractDelayTicks(), mixinApplied, WarpPace.refusedRetryTicks());
        // No chat line: one route per room is progress, not a start he made (killer560, 2026-10-16).
        // The node he stepped onto goes off NOW (killer560, 2026-10-04: "If I do /ar add ew start, that means that
        // the second I hit that node it should go off"). This used to wait for the next tick's walk step to find
        // him inside the ring again, and on a path-less route a player still walking could be out of it by then.
        // Every node stacked on the start node's tile goes with it.
        if (!fireNow) {
            pearlUntil = 0;
            planSneak(null); // the start node is the walk's target (not in place): awaitingWalk() holds
            return true;
        }
        beginStack(startNode);
        // tick() does these for every later tick; the firing tick runs from the arming code instead.
        if (!com.killer560.hub.util.HotbarSelect.swapWouldFlag() || Activities.isRunning("blinkcharge")) {
            chainNodes(client, player);
        }
        applyFallbackKeys(client);
        return true;
    }

    /** Routes run to their end, ever (only goes up), and the room of the last one: Auto Secret notices a route that
     *  completed on the very tick it armed (a one-node route) by this, as it never sees it running. */
    private static int completions;
    private static String lastCompletedRoom;
    /** {@link #execTicks} is per run; this is the client tick ({@code ClearExecutor.clientTick()}) of the last completion. */
    private static long lastCompletedTick = -1;

    public static int completions() {
        return completions;
    }

    /**
     * Where a run of {@code r} will leave him (feet, real world): the landing of the last teleport of the last node's
     * stack, else the last node's own spot - or, on a recorded route that walks on past its last node, the path's end.
     * Auto Secret plans the trip to the next room from here while the route still runs. Null for an empty route.
     */
    public static Vec3 predictedEnd(Route r, RouteCoords.Frame f) {
        if (r == null || f == null) {
            return null;
        }
        if (com.killer560.hub.autotrap.AutoTrap.plays(f.roomName())) {
            return trapDoor(f).at(); // Auto Trap ends it there
        }
        List<RouteNode> order = r.runOrder(r.startNode(), false);
        RoutePath path = r.path();
        Vec3 rel = null;
        int lastIndex = -1;
        if (!order.isEmpty()) {
            RouteNode last = order.get(order.size() - 1);
            lastIndex = last.pathIndex;
            rel = last.relativePos();
            for (RouteNode n : r.stackOf(last)) {
                if (n.hasLanding && (n.type == RouteNode.Type.ETHERWARP || n.type == RouteNode.Type.USE_ITEM)) {
                    rel = new Vec3(n.landingX, n.landingY, n.landingZ);
                }
            }
        }
        if (!path.isEmpty() && (rel == null || lastIndex < path.size() - 1)) {
            RoutePath.Sample s = path.get(path.size() - 1);
            rel = new Vec3(s.x(), s.y(), s.z());
        }
        return rel == null ? null : RouteCoords.toReal(f, rel);
    }

    public static String lastCompletedRoom() {
        return lastCompletedRoom;
    }

    public static long lastCompletedTick() {
        return lastCompletedTick;
    }

    /** Where the warp that ended the last route lands, while he has not landed yet (null when he already stands there). */
    private static Vec3 endLanding;

    /** {@link #endLanding} of the route that completed at {@link #lastCompletedTick()}: Auto Secret's last-node wait reads the room from there. */
    public static Vec3 endLandingUnreached() {
        return endLanding;
    }

    /** The run under way is the room's own route from its start node, with nothing carried over from a run before it. */
    private static boolean wholeRun;

    /** The run under way is at its route's end (a trap route's: he left the room): a whole one teaches the room's time. */
    public static void noteRouteEnd() {
        if (wholeRun) {
            RouteTimes.ranWhole(route, execTicks);
        }
    }

    private static void complete() {
        endSecretGap("the route completed");
        justFinished = true;
        RouteRunMemory.noteProgress(route.roomName(), ordered.size(), ordered.size());
        completions++;
        lastCompletedRoom = route.roomName();
        lastCompletedTick = com.killer560.hub.livemap.autoclear.ClearExecutor.clientTick();
        if (secretLeftThisRun) {
            // An await was let go on a refused click (refusedClickLetGo): the room is NOT fully secreted, so Auto Secret
            // and Autopilot must not count it so.
            LOGGER.info("[AutoRoutes] run memory: {}'s route ran to the end with a secret left uncollected - not "
                    + "counted as fully secreted", route.roomName());
        } else {
            RouteRunMemory.routeCompleted(route.roomName());
        }
        LOGGER.info("[AutoRoutes] Route \"{}\" complete", route.roomName());
        RouteTimes.completed(route, execTicks);
        noteRouteEnd();
        net.minecraft.client.player.LocalPlayer ender = Minecraft.getInstance().player;
        endLanding = warpLanding != null && ender != null && ender.position().distanceTo(warpLanding) > LANDING_TOLERANCE
                ? warpLanding : null;
        stop(null); // logged above, never said (killer560, 2026-10-16: "remove the auto routes ... complete lines")
    }

    /** The input mixin asks this before touching anything. */
    public static boolean isSessionActive() {
        return running;
    }

    /** From the client's position-packet handler, on the client thread. */
    public static void onServerPositionPacket() {
        teleportPacketSeen = true;
        pearlUntil = 0;
        positionPackets++;
        if (running && LOGGER.isDebugEnabled()) {
            LOGGER.debug("[AutoRoutes] server position packet #{} at route tick {} (step {})", positionPackets,
                    execTicks, step);
        }
    }

    /** {@link #execTicks} of the last use packet HIS right click sent while a route ran (see {@link #onUseSent}). */
    private static long manualUseAt = Long.MIN_VALUE / 2;
    /** {@code RightClick.usesSent} when the run began: a teleport of his among them may still be on its way. */
    private static int usesAtBegin;
    /** True while {@link #useHeldItem} sends the route's own use, so the send tap never takes it for his. */
    private static boolean routeUsing;

    /**
     * From the send tap ({@code RightClickSendMixin}) for every use / use-on packet as it leaves the client. One sent
     * while the physical use button is down, and not by {@link #useHeldItem}, is his own right click - a manual etherwarp
     * or transmission mid-route (killer560, 2026-10-19: "make sure stuff like etherwarping through mobs and things wont
     * block the auto routes"). A position packet a round trip or so after it is his own teleport, not a server correction:
     * {@link #checkCorrections} then carries on exactly as before but without the correction alarm.
     */
    /** {@link com.killer560.hub.util.ActionGate#currentTick} of the last dig, swap, use, block or entity click or swing
     *  that left this client (anyone's): see {@link #quietThisTick}. */
    private static volatile long lastActionPacketTick = Long.MIN_VALUE;

    /** From the send tap ({@code RightClickSendMixin}): a packet that acts on the world is leaving. */
    public static void onActionPacket() {
        lastActionPacketTick = com.killer560.hub.util.ActionGate.currentTick();
    }

    /** Nothing that acts on the world has left this client in this client tick so far - so a node can start now without
     *  putting a second swap, use or dig beside one already sent this tick (one item use per tick, GrimAC BadPacketsA/J). */
    static boolean quietThisTick() {
        return lastActionPacketTick != com.killer560.hub.util.ActionGate.currentTick();
    }

    public static void onUseSent() {
        if (!running || routeUsing) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (useButtonPhysicallyDown(mc)) {
            if (execTicks - manualUseAt > 4) {
                LOGGER.info("[AutoRoutes] your own right click went out mid-route at tick {} (node {}) - a teleport in the "
                        + "next {} tick(s) is yours, not a correction", execTicks, nodeTag(activeNode),
                        warpRoundTripTicks() * NO_ACK_ROUND_TRIPS);
            }
            manualUseAt = execTicks;
        }
    }

    /** The physical key or mouse button bound to use, ignoring the mapping's own down-flag (a crypt node holds it). */
    private static boolean useButtonPhysicallyDown(Minecraft client) {
        try {
            com.mojang.blaze3d.platform.InputConstants.Key key =
                    ((com.killer560.hub.util.mixin.KeyMappingKeyAccessor) (Object) client.options.keyUse)
                            .killer560smod$getKey();
            if (key == null) {
                return false;
            }
            if (key.getType() == com.mojang.blaze3d.platform.InputConstants.Type.MOUSE) {
                return com.killer560.hub.compat.McInput.isNativeButtonDown(client.getWindow(), key.getValue());
            }
            return com.killer560.hub.compat.McInput.isKeyboard(key)
                    && com.killer560.hub.compat.McInput.isNativeKeyDown(client.getWindow(), key.getValue());
        } catch (Throwable t) {
            return false;
        }
    }

    /** His own right click went out within a few round trips: a teleport now is his, not the server's. */
    private static boolean manualTeleportLikely() {
        return execTicks - manualUseAt <= (long) warpRoundTripTicks() * NO_ACK_ROUND_TRIPS;
    }

    /**
     * Mod rule (killer560, 2026-10-06: "Nothing in this mod should stop from server corrections ever - just have it send
     * a chat message and make noises"). Run at the top of every tick: a server position packet the route did not ask
     * for is a correction - a chat line and the correction alarm ({@link ServerCorrections#report}), and the route
     * carries on from where the server put him. Never a stop, and nothing moves him back.
     * <ul>
     * <li>During a warp's CONFIRM (etherwarp node or path hop) a packet that does not leave him on the landing: the warp
     * is flown again from here - a path picks the hop that starts nearest him; an etherwarp re-fires when he is still in
     * its ring, waits for its own answer when the packet came within a tick of the use, else the node is let go and the route goes on (a path-less route fires the next node he stands in, a
     * recorded one rejoins its path).</li>
     * <li>While walking a recorded path: the cursor is put on the nearest sample of the whole path (a replan of where he
     * is on it), so the drift check measures from there rather than from a sample the correction left behind.</li>
     * <li>During a USE_ITEM or COMMAND node, and for {@link #OWN_TELEPORT_GRACE_TICKS} after one, a packet is presumed to
     * be that node's own teleport and is not reported.</li>
     * </ul>
     */
    private static void checkCorrections(Minecraft client, LocalPlayer player) {
        int packets = positionPackets;
        if (packets == positionPacketsHandled) {
            return;
        }
        int arrived = packets - positionPacketsHandled;
        positionPacketsHandled = packets;
        // Our own cast on the spot answers with a few hundredths of height, maybe after the next warp has gone.
        boolean still = execTicks - stillAnswerAt <= (long) warpRoundTripTicks() * NO_ACK_ROUND_TRIPS
                && arrived == 1 && ServerCorrections.lastMoveDistance() < 0.1
                && ServerCorrections.lastMoveDistance() >= ServerCorrections.MIN_MOVE_BLOCKS;
        stillAnswerAt = Long.MIN_VALUE / 2;
        if (still) {
            LOGGER.info("[AutoRoutes] position packet moved {}: our own cast on the spot, not a correction",
                    ServerCorrections.lastMoveDistance());
        }
        if (still || ServerCorrections.lastMoveDistance() < ServerCorrections.MIN_MOVE_BLOCKS) {
            LOGGER.debug("[AutoRoutes] position packet moved {} (< {}) - rotation-only, not a correction",
                    ServerCorrections.lastMoveDistance(), ServerCorrections.MIN_MOVE_BLOCKS);
            if (activeNode != null && activeNode.type == RouteNode.Type.ETHERWARP && awaitPhaseDone && step == Step.CONFIRM
                    && warpLanding != null && player.position().distanceTo(warpLanding) > LANDING_TOLERANCE) {
                teleportPacketSeen = false; // not this warp's landing: the refused-warp retry stays open
            }
            return; // he is where he was, or where his own cast put him
        }
        serverMovedAt = execTicks;
        if (!inFlight.isEmpty() && zeroPingPacket(client, player)) {
            return;
        }
        if (chainHoldWarp != null && onTile(player.position(), chainHoldWarp.landing())) {
            chainHoldWarp = null; // answered: on p3sim no ack says so
        }
        if (chainHeld()) {
            chainHoldFrom = execTicks; // still being answered: the time limit is the quiet after the last answer
            chainHoldLag = com.killer560.hub.util.ServerLag.mark();
        }
        RouteNode node = activeNode;
        if (!chainRefire.isEmpty()) {
            LOGGER.info("[AutoRoutes] position packet after a broken chain (moved {}) - a warp sent before the break",
                    String.format(Locale.US, "%.2f", ServerCorrections.lastMoveDistance()));
            lateLanding(player.position(), arrived);
            return; // refireLost goes on from where it put him
        }
        if (chainHeld() && node != null && node.type == RouteNode.Type.PATH && hopIndex >= 0
                && step != Step.CONFIRM) {
            // A warp of the broken chain answered late: the pair flies from the hop nearest where that put him.
            LOGGER.info("[AutoRoutes] position packet after a broken chain (moved {}) - a warp sent before the break; path "
                    + "#{} flies from where it put him", String.format(Locale.US, "%.2f",
                    ServerCorrections.lastMoveDistance()), route.indexOf(node) + 1);
            loadHop(node, nearestHopOrigin(player, node));
            return;
        }
        if (node != null && (node.type == RouteNode.Type.PATH || node.type == RouteNode.Type.WALK) && trapWalk) {
            // A walked trap-room pair has no teleport of its own: this is the server putting him back. Honored, never
            // fought, never a stop - AP3's walk planner plans the walk again from where he now is. Checked BEFORE the
            // warp branches below, so a correction mid-walk can never re-fly a hop saved on the pair (killer560,
            // 2026-10-20: a trap-room re-plan only ever walks).
            reportCorrection(String.format(Locale.US, "during node #%d's walk in a trap room - walking on from here",
                    route.indexOf(node) + 1));
            TrapWalk.onCorrection(client, player);
            return;
        }
        if (node != null && node.type == RouteNode.Type.ALIGN && trapWalk) {
            // An align has no teleport of its own either: the server put him somewhere. Honored, never fought, never a
            // stop - AP3's align carries on from the corrected position (and walks back first if it left the reach).
            reportCorrection(String.format(Locale.US, "during align #%d - aligning on from here", route.indexOf(node) + 1));
            TrapWalk.onCorrection(client, player);
            return;
        }
        if (walkAlignNode != null && trapWalk) {
            reportCorrection(String.format(Locale.US, "while walking onto node #%d - aligning on from here",
                    route.indexOf(walkAlignNode) + 1));
            TrapWalk.onCorrection(client, player);
            return;
        }
        // The WARP's confirm, not the await's: tickAwait runs its own PREP/CONFIRM cycle on the same step field before
        // the node acts, and a packet then was judged against warpLanding - unset for this node, so another warp's - and
        // let a start node go that had sent nothing (killer560, 2026-10-07: "the interactive map was off when it tried
        // to take me to the start node", testkit 96-ar-405-startwarp).
        if (cryptHopOut && node != null && node.type == RouteNode.Type.CRYPT) {
            cryptHopOut = false;
            LOGGER.info("[AutoRoutes] position packet during {}'s cast onto its mob: its own landing, not a correction (moved {})",
                    nodeTag(node), String.format(Locale.US, "%.2f", ServerCorrections.lastMoveDistance()));
            return;
        }
        boolean warping = node != null && awaitPhaseDone && step == Step.CONFIRM
                && (node.type == RouteNode.Type.ETHERWARP || node.type == RouteNode.Type.PATH);
        if (warping) {
            if (warpLanding == null || player.position().distanceTo(warpLanding) <= LANDING_TOLERANCE) {
                LOGGER.info("[AutoRoutes] position packet during {}'s warp{}: {} - its own landing, not a correction "
                                + "(moved {}, {} tick(s) after the use)", nodeTag(node),
                        hopIndex >= 0 ? " hop " + (hopIndex + 1) : "", warpLanding == null ? "no landing recorded"
                                : String.format(Locale.US, "%.2f from the landing", player.position().distanceTo(warpLanding)),
                        String.format(Locale.US, "%.2f", ServerCorrections.lastMoveDistance()), stepTicks);
                return; // the warp's own landing (tickWarp confirms it this tick)
            }
            double off = player.position().distanceTo(warpLanding);
            if (hopIndex >= 0) {
                int hop = nearestHopOrigin(player, node);
                reportCorrection(String.format(Locale.US,
                        "during path #%d's warp %d (%.1f from its landing) - flying from warp %d again",
                        route.indexOf(node) + 1, hopIndex + 1, off, hop + 1));
                loadHop(node, hop);
                return;
            }
            if (node.contains(frame, RouteCoords.toReal(frame, node.relativePos()), AutoRoutesConfig.getInstance().getHeight(),
                    player.getBoundingBox())) {
                reportCorrection(String.format(Locale.US,
                        "during etherwarp #%d (%.1f from its landing) - warping again", route.indexOf(node) + 1, off));
                step = Step.PREP;
                stepTicks = 0;
                return; // this tick's tickAction re-aims from here (the PREP branch) and fires as usual
            }
            if (stepTicks <= 1 && warpRetries < MAX_REFUSED_RETRIES && warpTarget != null) {
                // Too soon to be this use's own answer: something sent before it moved him off the ring (twoautos-1202, a
                // teammate's Redstone Crypt #4, one block, 1 tick after the use). Let go, the node was never entered again
                // and the route stood until the 20 s stall. The use is waited for from here instead; if it never moves him
                // the refused-warp retry below (tickWarp) aims again from where the server put him, or steps back onto the
                // node's spot when no look from here holds (his own Redstone Crypt #4, 2026-12-03 15:17: no look held from
                // the block the key click's Instant Transmission put him on, the node was let go and stood 60+ ticks).
                reportCorrection(String.format(Locale.US,
                        "during etherwarp #%d (%.1f from its landing) - waiting for it from here", route.indexOf(node) + 1, off));
                actionOrigin = feet(player);
                teleportPacketSeen = false;
                return;
            }
            reportCorrection(String.format(Locale.US,
                    "during etherwarp #%d (%.1f from its landing) - carrying on from here", route.indexOf(node) + 1, off));
            letGoAfterCorrection(client, player);
            return;
        }
        if (node != null && (node.type == RouteNode.Type.USE_ITEM || node.type == RouteNode.Type.COMMAND
                || node.type == RouteNode.Type.ETHERWARP || node.type == RouteNode.Type.PATH)) {
            LOGGER.info("[AutoRoutes] position packet during node {} (step {}, await done {}) moved {} - presumed the "
                            + "node's own teleport, not a correction", nodeTag(node), step, awaitPhaseDone,
                    String.format(Locale.US, "%.2f", ServerCorrections.lastMoveDistance()));
            return; // the node's own teleport, or a warp not yet sent / already confirmed
        }
        if (execTicks <= ownTeleportUntil) {
            LOGGER.info("[AutoRoutes] position packet moved {} within the last node's teleport grace ({} tick(s) left) - "
                            + "presumed its own teleport, not a correction",
                    String.format(Locale.US, "%.2f", ServerCorrections.lastMoveDistance()), ownTeleportUntil - execTicks);
            return;
        }
        if (ServerCorrections.lastMoveOwn()) {
            // A click whose button was up again when it went out (onUseSent reads the button).
            LOGGER.info("[AutoRoutes] position packet moved {}: the last item use's own teleport, not a correction",
                    String.format(Locale.US, "%.2f", ServerCorrections.lastMoveDistance()));
            RouteRotation.rebase();
            cameraGraceTicks = Math.max(cameraGraceTicks, 3);
            relocateOnPath(player);
            return;
        }
        reportCorrection((node != null ? "during node #" + (route.indexOf(node) + 1) + " "
                + node.type.name().toLowerCase(Locale.ROOT) : route.path().isEmpty() ? "between nodes" : "on the path")
                + " - carrying on from here");
        relocateOnPath(player);
    }

    /** Chat line + alarm, and the camera check re-based: a position packet may carry a rotation of its own, which must
     *  not read as him turning the camera (the same re-base a confirmed landing does). */
    private static void reportCorrection(String what) {
        LocalPlayer self = Minecraft.getInstance().player;
        if (manualTeleportLikely()) {
            // His own right click (a manual etherwarp, a transmission) teleported him: the route handles the move exactly
            // as it would a correction, but no alarm and no correction line (onUseSent).
            LOGGER.info("[AutoRoutes] Manual teleport tolerated: your own right click {} tick(s) ago moved you {} blocks {}"
                    + " - not a server correction, no alarm; the route carries on", execTicks - manualUseAt,
                    String.format(Locale.US, "%.1f", ServerCorrections.lastMoveDistance()), what);
            manualUseAt = Long.MIN_VALUE / 2;
            RouteRotation.rebase();
            cameraGraceTicks = Math.max(cameraGraceTicks, 3);
            return;
        }
        RouteTrace.correction(traceIndex(activeNode), activeNode == null ? "-" : traceWhat(activeNode),
                self == null ? null : self.position(), ServerCorrections.lastMoveDistance(), what);
        if (breakerFallQuiet()) {
            ServerCorrections.reportQuiet("Auto Routes", what + " in a breaker fall", ServerCorrections.lastMoveDistance());
        } else {
            ServerCorrections.report("Auto Routes", what, ServerCorrections.lastMoveDistance());
        }
        RouteRotation.rebase();
        cameraGraceTicks = Math.max(cameraGraceTicks, 3);
    }

    /** The saved hop of {@code node} whose origin is nearest him (the corrected position). */
    private static int nearestHopOrigin(LocalPlayer player, RouteNode node) {
        int best = 0;
        double bestD = Double.MAX_VALUE;
        List<RouteNode.PathHop> hs = hops(node);
        for (int i = 0; i < hs.size(); i++) {
            RouteNode.PathHop h = hs.get(i);
            double d = player.position().distanceTo(RouteCoords.toReal(frame, h.ox(), h.oy(), h.oz()));
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    /** A recorded path: the cursor goes to the nearest sample from the path's start up to a seek window ahead - a setback
     *  puts him back any distance, but never far ahead, and a cursor jumping past a node would fire it out of place. */
    private static void relocateOnPath(LocalPlayer player) {
        RoutePath path = route.path();
        if (path.isEmpty()) {
            return;
        }
        Vec3 rel = RouteCoords.toRelative(frame, player.position());
        int before = cursor;
        cursor = path.nearest(0, cursor + SEEK_WINDOW, rel.x, rel.y, rel.z);
        LOGGER.info("[AutoRoutes] path cursor relocated after a move: sample {} -> {} of {} (player {})", before, cursor,
                path.size(), fmt(player.position()));
        bestTargetDistance = Double.MAX_VALUE;
        noProgressTicks = 0;
    }

    /**
     * A warp the correction took him away from: the node is let go WITHOUT counting as done - on a path-less route the
     * walk step fires whichever node he stands in next (this one again if he walks back into it), on a recorded one the
     * cursor rejoins the path where he is. The rest of the stack goes with it; nothing stops.
     */
    private static void letGoAfterCorrection(Minecraft client, LocalPlayer player) {
        LOGGER.info("[AutoRoutes] node {} let go uncounted after {} tick(s) in step {}: {} stacked node(s) dropped, settle "
                        + "{} tick(s), player {} - the route carries on from here", nodeTag(activeNode), stepTicks, step,
                stackQueue.size(), AutoRoutesConfig.getInstance().getInteractDelayTicks(), fmt(player.position()));
        RouteRotation.clear();
        clearZeroPing("node let go after a correction");
        activeNode = null;
        step = null;
        stackQueue.clear();
        stackTrigger = null;
        landingConfirmed = false;
        chainAfterLanding = false;
        landedFrom = null;
        settleTicks = AutoRoutesConfig.getInstance().getInteractDelayTicks();
        releaseUse(client);
        clearMovement();
        relocateOnPath(player);
    }

    public static void onMixinApplied() {
        if (!mixinApplied) {
            LOGGER.info("[AutoRoutes] input mixin applied - the route drives through the Input record");
        }
        mixinApplied = true;
    }

    /**
     * Without the input mixin the executor drives by holding the key MAPPINGS, which means
     * {@code KeyMapping.isDown()} reports the bot's own state and the player's real keypresses become
     * invisible - so "press W to stop" silently stopped working (2026-09-16 review). Poll the physical keys
     * through GLFW instead, the same way every raw-polled keybind in this mod already does.
     * <p>
     * A route that cannot be stopped by the player is the worst failure this feature has, so this also logs
     * once when the fallback is first used: the mixin config is {@code required:false} by design, and
     * without a line in the log a non-applying mixin would be completely invisible.
     */
    private static boolean physicalMovementKeysInFallback(Minecraft client) {
        if (mixinApplied) {
            return false;
        }
        if (!warnedFallback) {
            warnedFallback = true;
            LOGGER.warn("[AutoRoutes] Input mixin did not apply - driving with key mappings instead. "
                    + "Movement keys are polled directly so you can still stop a route.");
        }
        var options = client.options;
        var window = client.getWindow();
        return rawDown(window, options.keyUp) || rawDown(window, options.keyDown)
                || rawDown(window, options.keyLeft) || rawDown(window, options.keyRight)
                || rawDown(window, options.keyJump);
    }

    /** The physical state of whatever key a mapping is bound to, ignoring the mapping's own down-flag
     *  (which the fallback path is busy forcing). Degrades to "not pressed" rather than throwing if the
     *  accessor mixin didn't apply either - the camera latch, clicks, opening a screen and the tab's Stop
     *  Route button all still stop a route without it. */
    private static boolean rawDown(com.mojang.blaze3d.platform.Window window,
                                   net.minecraft.client.KeyMapping mapping) {
        try {
            com.mojang.blaze3d.platform.InputConstants.Key key =
                    ((com.killer560.hub.util.mixin.KeyMappingKeyAccessor) (Object) mapping)
                            .killer560smod$getKey();
            if (!com.killer560.hub.compat.McInput.isKeyboard(key)) {
                return false;
            }
            return com.killer560.hub.compat.McInput.isNativeKeyDown(window, key.getValue());
        } catch (Throwable t) {
            if (!warnedNoKeyAccessor) {
                warnedNoKeyAccessor = true;
                LOGGER.warn("[AutoRoutes] Key accessor unavailable ({}) - movement keys cannot stop a route on "
                        + "the fallback path. Move the mouse or open a screen.", t.toString());
            }
            return false;
        }
    }

    /**
     * From the input mixin every tick while a route runs (and from {@link #tick} on the fallback path):
     * {@code userKeys} is whether the player is holding a movement key himself this tick.
     * <p>
     * Keys held since the route took the input ({@link #handsLatched}) are overridden while the route owns the
     * input - a driven route, a node's action, or a held walk - and left alone otherwise, so he can keep walking
     * between the nodes of a path-less route. A FRESH press stops a driven route ("you moved"), hands a held walk
     * back to him, and is overridden for the few ticks a path-less node's own action needs (the etherwarp's sneak).
     *
     * @return true when the route's input replaces his this tick
     */
    public static boolean onInputTick(boolean userKeys) {
        if (!running) {
            return false;
        }
        boolean driven = route != null && !route.path().isEmpty();
        if (!userKeys) {
            if (handsLatched) {
                LOGGER.info("[AutoRoutes] your movement keys are all up at tick {} - a fresh press from now counts as "
                        + "taking over", execTicks);
            }
            handsLatched = false;
            return isDriving();
        }
        // Between two nodes of one stack the route still owns the input: the stack is one unit.
        boolean acting = activeNode != null || !stackQueue.isEmpty();
        if (handsLatched) {
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("[AutoRoutes] movement key held since the route took the input - overridden (driven {}, "
                        + "acting {}, walk hold {})", driven, acting, walkHoldYaw != null);
            }
            return driven || acting || walkHoldYaw != null;
        }
        if (arrivalChain) {
            LOGGER.info("[AutoRoutes] fresh movement key during a landing loop (node {}) - stopping", nodeTag(activeNode));
            stop("you moved");
            return false;
        }
        if (driven) {
            LOGGER.info("[AutoRoutes] fresh movement key on a recorded route (node {}, sample {}) - stopping",
                    nodeTag(activeNode), cursor);
            stop("you moved");
            return false;
        }
        if (walkHoldYaw != null) {
            LOGGER.info("[AutoRoutes] fresh movement key - the held walk sprint is handed back to you (route keeps running)");
            endWalkHold();
            RouteRotation.clear();
            return false;
        }
        if (trapWalk && activeNode != null && (activeNode.type == RouteNode.Type.PATH
                || activeNode.type == RouteNode.Type.WALK || activeNode.type == RouteNode.Type.ALIGN)) {
            // A trap-room path walk drives him for as long as the walk takes, like a recorded route: a fresh press is him
            // taking over, not something to override. An ALIGN is AP3's align, and AP3's rule is the same: a key held
            // since the route took over is overridden (handsLatched, above), a press after a release is "you moved".
            LOGGER.info("[AutoRoutes] fresh movement key during node {}'s {} - stopping", nodeTag(activeNode),
                    activeNode.type == RouteNode.Type.ALIGN ? "align" : "trap-room walk");
            stop("you moved");
            return false;
        }
        if (breakerWaiting()) {
            // A breaker node waiting for charges can wait up to 30 s: a fresh movement key is him taking over, on a
            // path-less route too (a node's own few ticks of action override it; this is not a few ticks).
            LOGGER.info("[AutoRoutes] fresh movement key while breaker node {} waited {} tick(s) for charges - stopping",
                    nodeTag(activeNode), breakerWaitTicks);
            stop("you moved");
            return false;
        }
        if (warpClickReleases()) {
            // A warp held with no limit of its own (no look lands, a block in its line, a missing landing block, a pick,
            // or no landing a round trip after the use) is not a node's few ticks of action: a fresh press is him taking
            // over. Overriding it kept him frozen 26 s on his 2026-11-25 Pressure Plates #24 (arstuck-1125).
            LOGGER.info("[AutoRoutes] fresh movement key while node {}'s warp was held ({} tick(s) in {}) - stopping",
                    nodeTag(activeNode), stepTicks, step);
            stop("you moved");
            return false;
        }
        if (acting) {
            if (holdDue("keys-override", 0)) {
                logHold("keys-override", 0, "fresh movement key during node {} (path-less) - overridden for its action",
                        nodeTag(activeNode));
            }
        }
        return acting;
    }

    /** A breaker node is holding for charges ({@link #tickBreaker}), nothing sent yet. */
    private static boolean breakerWaiting() {
        return activeNode != null && activeNode.type == RouteNode.Type.DUNGEON_BREAKER && step == Step.DO
                && !breakerReady && breakerWaitTicks > 0;
    }

    /** Driving the player this tick (the mixin asks this). Sneak alone (an etherwarp prep) still counts. */
    public static boolean isDriving() {
        return running && (wantForward || wantBackward || wantLeft || wantRight || wantJump || wantSneak || wantSprint);
    }

    /** A running route's sneak is the one the server has: Secret Aura clicks through it. */
    public static boolean sneakIsOurs() {
        return running && wantSneak;
    }

    /**
     * The route is holding sneak between nodes ({@link #forceSneak}). The input mixin adds it to his own keys on a
     * tick it leaves them alone (he is walking a path-less route to the next node himself), so the held sneak is not
     * dropped for those ticks - otherwise the next etherwarp would wait a tick for a fresh one.
     */
    public static boolean holdsSneak() {
        // Not while a node waits on its await: see tickAction - he is clicking the secrets it waits for.
        // Nor under a screen: a vanilla client's keys are all up while one is open, and a container closed while the
        // input packet says sneaking is GrimAC MultiActionsD (2026-10-05, 62-argrim: an await met by the chest click
        // itself started the etherwarp's sneak a tick before the chest's window arrived).
        return running && forceSneak && sneakUpAt != execTicks && !(activeNode != null && awaitHeld)
                && !AutoRoutesFeature.screenBlocks(Minecraft.getInstance()) && !closeHeld();
    }

    /**
     * Inventory Walk (Stop To Click) is holding a container click or close until a tick with no movement, jump or sneak
     * at the server (iwcause-1102). While it does, the route sends no keys and no use: a close that reaches the server
     * while its input says sneak is GrimAC MultiActionsD, and Inventory Walk lets a held close out ahead of any use (a use
     * may open the next menu) - in 62-argrim-1027-invwalk-play a chest the route clicked opened and closed in the tick
     * #6's etherwarp held sneak, and the warp's use flushed the close with the sneak down. The keys go up for a tick, the
     * close goes, the sneak comes back and the use follows (two or three ticks, only when a close is caught like this).
     */
    private static boolean closeHeld() {
        try {
            return com.killer560.hub.pathfinding.MoveHooks.invWalkHeld.getAsInt() > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** True (and a hold logged) when a use must wait for Inventory Walk's held close (see {@link #closeHeld}). */
    private static boolean useWaitsForHeldClose(RouteNode node, String what) {
        if (!closeHeld()) {
            return false;
        }
        if (holdDue("iwclose:", traceIndex(node))) {
            logHold("iwclose:", traceIndex(node), "{}: Inventory Walk holds a container close for a still tick - keys up and "
                    + "the use waits, so the close never reaches the server with the sneak down (GrimAC MultiActionsD)", what);
        }
        return true;
    }

    /** The {@code Input} record the mixin installs for this tick. */
    public static Input drivenInput() {
        if (closeHeld()) {
            // Keys up while Inventory Walk holds a close (closeHeld): its still tick, then the close, then the keys again.
            if (lastInputBits != 0) {
                lastInputBits = 0;
                LOGGER.info("[AutoRoutes] input installed at tick {}: none - Inventory Walk holds a container close (node {})",
                        execTicks, nodeTag(activeNode));
            }
            return new Input(false, false, false, false, false, false, false);
        }
        int bits = (wantForward ? 1 : 0) | (wantBackward ? 2 : 0) | (wantLeft ? 4 : 0) | (wantRight ? 8 : 0)
                | (wantJump ? 16 : 0) | (wantSneak || com.killer560.hub.livemap.autoclear.ClearExecutor.sneakPrimed() ? 32 : 0)
                | (wantSprint ? 64 : 0);
        if (bits != lastInputBits) {
            boolean sneakChanged = ((bits ^ lastInputBits) & 32) != 0 || lastInputBits < 0;
            lastInputBits = bits;
            if (sneakChanged) {
                LOGGER.info("[AutoRoutes] input installed at tick {}: {} (node {})", execTicks, inputString(bits),
                        nodeTag(activeNode));
            } else if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("[AutoRoutes] input installed at tick {}: {}", execTicks, inputString(bits));
            }
        }
        if (wantSneak) {
            com.killer560.hub.livemap.autoclear.ClearExecutor.noteSneak();
        }
        return new Input(wantForward, wantBackward, wantLeft, wantRight, wantJump, (bits & 32) != 0, wantSprint);
    }

    /** The last input {@link #drivenInput} installed (logging only), -1 before any. */
    private static int lastInputBits = -1;

    private static String inputString(int bits) {
        StringBuilder sb = new StringBuilder();
        String[] names = {"W", "S", "A", "D", "jump", "sneak", "sprint"};
        for (int i = 0; i < names.length; i++) {
            if ((bits & (1 << i)) != 0) {
                sb.append(sb.length() == 0 ? "" : "+").append(names[i]);
            }
        }
        return sb.length() == 0 ? "no keys" : sb.toString();
    }

    public static float moveVectorX() {
        return (wantLeft ? 1f : 0f) - (wantRight ? 1f : 0f);
    }

    public static float moveVectorY() {
        return (wantForward ? 1f : 0f) - (wantBackward ? 1f : 0f);
    }

    /** Per render frame (from the feature's {@code LevelRenderEvents} hook): the smooth camera step. Runs every
     *  frame, not every tick, for the same reason SimonSays' Rotate Mode does - 20Hz looks stepped. */
    static void tickFrame() {
        if (running || MimicKiller.isBusy()) {
            RouteRotation.frame();
        }
    }

    /** Call at the START of every client tick while {@link #isRunning()} (before the player's tick sends this tick's
     *  input and movement packets); the feature has already applied its own interlocks (map open, Blood Rush, room
     *  known) before this runs. */
    static void tick(Minecraft client) {
        if (!running) {
            releaseKeys();
            return;
        }
        execTicks++;
        LocalPlayer player = client.player;
        if (player == null || client.level == null || client.level != lastLevel) {
            LOGGER.info("[AutoRoutes] world change at tick {}: player {} level {} same level as the start {}", execTicks,
                    player != null, client.level != null, client.level == lastLevel);
            stop("world change");
            return;
        }
        RouteRunMemory.noteProgress(route.roomName(), nextNode, ordered.size());
        checkCorrections(client, player);
        if (!inFlight.isEmpty()) {
            zeroPingTimeout(client, player);
        }
        if (com.killer560.hub.util.HotbarSelect.handClaimed()) {
            // Another automation's item is in hand for its click: swapping back now, neither of the two ever clicks.
            clearMovement();
            wantSneak = false;
            applyFallbackKeys(client);
            if (step == Step.AIM) { // the sneak went up: the node's ladder again
                step = Step.PREP;
                stepTicks = 0;
            }
            return;
        }
        if (com.killer560.hub.util.ChestWindows.ran(chainHoldSeq)) {
            chainHoldFrom = Long.MIN_VALUE / 2; // the last use of the broken chain is answered: nothing of it is still to come
            chainHoldSeq = -1;
            chainHoldWarp = null;
        }
        if (!AutoRoutesConfig.getInstance().isChargedChain()) {
            // Nothing of the route waits behind Blink Charge's answers (killer560 2026-11-11, routes crawled with Charge on).
            com.killer560.hub.blink.BlinkCharge.noteRoute("Auto Routes");
        }
        if (!AutoRoutesFeature.screenBlocks(client) && containerMenuOpen(player)) {
            // A chest's menu is open on the server before its screen is drawn: no sneak goes out under it.
            wantSneak = false;
        }
        if (AutoRoutesFeature.screenBlocks(client)) {
            if (activeNode != null && (awaitHeld || (activeNode.awaitEnabled && !nodeActed))) {
                // Waiting on secrets: the screen is almost always the secret itself - a chest's own window
                // (killer560's await:2 waits for exactly that). The wait carries on under it, the keys stay off,
                // and the node fires on the first tick the screen is closed. Anything else still stops the route.
                clearMovement();
                wantSneak = false;
                applyFallbackKeys(client);
                if (holdDue("screen-await:", traceIndex(activeNode))) {
                    logHold("screen-await:", traceIndex(activeNode), "node {} waits under a screen ({}) - await done {}, "
                                    + "{} tick(s) since firing; keys off", nodeTag(activeNode),
                            McCompat.screen(client) == null ? "none" : McCompat.screen(client).getClass().getSimpleName(),
                            awaitPhaseDone, actionAge);
                }
                if (awaitPhaseDone) {
                    // The await was met a tick before the chest's window arrived (the secret count and the window
                    // come in either order): the action had started but sent nothing, so it starts over, cleanly,
                    // when the window closes - sneak, aim and all.
                    if (step != Step.PREP || stepTicks != 0) {
                        LOGGER.info("[AutoRoutes] Node #{} {}: the clicked chest's window arrived after the await was met "
                                + "- the action starts over when it closes", route.indexOf(activeNode) + 1, activeNode.type);
                    }
                    step = Step.PREP;
                    stepTicks = 0;
                } else {
                    stepTicks++;
                    actionAge++;
                    tickAwait(client, player, activeNode);
                    if (awaitPhaseDone) {
                        awaitDoneAge = actionAge;
                        startSecretGap(activeNode);
                        noteSecretGap("met under a screen - fires when it closes");
                        LOGGER.info("[AutoRoutes] Node #{} {}: await met under a screen after {} tick(s) - fires when "
                                + "it closes", route.indexOf(activeNode) + 1, activeNode.type, actionAge);
                    }
                }
                return;
            }
            net.minecraft.client.gui.screens.Screen screen = McCompat.screen(client);
            if (screen == lateChestWindow || (screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>
                    && (AwaitEvents.chestClickedWithin(LATE_CHEST_WINDOW_TICKS)
                    || com.killer560.hub.util.ChestWindows.owedToAutomation()))) {
                // The window of a chest he just clicked, arriving after the route moved on. An await is met by the
                // click itself (his rule), and Hypixel credits the chest on that click - the window is only its view, a
                // round trip behind - so with any ping the route can warp before it arrives. That is not him opening
                // something: wait under it like the await's own window (keys off, nothing sent), carry on once it is
                // closed. It used to stop the route (2026-10-05, 96-ar-play on 26.2: "Stopped: a screen opened").
                if (screen != lateChestWindow) {
                    noteSecretGap("the clicked chest's window opened - waits under it until it closes");
                    LOGGER.info("[AutoRoutes] The clicked chest's window arrived after the route moved on - waiting "
                            + "under it, carries on when it closes");
                }
                lateChestWindow = screen;
                clearMovement();
                wantSneak = false;
                applyFallbackKeys(client);
                return;
            }
            LOGGER.info("[AutoRoutes] screen {} opened during node {} (step {}, await held {}) - not a chest window of a "
                            + "click in the last {} tick(s), so the route stops",
                    screen == null ? "null" : screen.getClass().getSimpleName(), nodeTag(activeNode), step, awaitHeld,
                    LATE_CHEST_WINDOW_TICKS);
            stop("a screen opened");
            return;
        }
        if (lateChestWindow != null) {
            LOGGER.info("[AutoRoutes] the late chest window closed - carrying on (tick {})", execTicks);
        }
        lateChestWindow = null;
        // Without the input mixin the same hand-over rules run off the physical keys (onInputTick). The fallback
        // cannot hide held keys from the game, but applyFallbackKeys re-asserts the mappings every tick.
        if (!mixinApplied) {
            onInputTick(physicalMovementKeysInFallback(client));
            if (!running) {
                return;
            }
        }
        if (cameraGraceTicks > 0) {
            // Held while the server is stalled: the grace covers a landing still to come, and a stall delays it.
            if (!com.killer560.hub.util.ServerLag.stalled()) {
                cameraGraceTicks--;
            }
        } else if (RouteRotation.userMovedCamera(player)) {
            if (activeNode != null && awaitHeld) {
                // Waiting on its await, the node is waiting for HIM: turning to click the chest it waits for is not
                // taking the route back (found 2026-10-05, 62-argrim: the await stopped as "you moved the camera").
                if (holdDue("camera-await", 0)) {
                    logHold("camera-await", 0, "you turned the camera while node {} waits on its await - not a takeover, "
                            + "the camera ease is dropped", nodeTag(activeNode));
                }
                RouteRotation.clear();
            } else if (!route.path().isEmpty() || activeNode != null || !stackQueue.isEmpty()) {
                LOGGER.info("[AutoRoutes] camera moved by you during node {} (step {}, {} stacked, recorded path {}) - "
                        + "stopping", nodeTag(activeNode), step, stackQueue.size(), !route.path().isEmpty());
                stop("you moved the camera");
                return;
            }
            // A path-less route between nodes: only a held walk was turning the camera - hand it back.
            if (walkHoldYaw != null) {
                LOGGER.info("[AutoRoutes] camera moved by you between nodes - the held walk is handed back to you");
            }
            endWalkHold();
            RouteRotation.clear();
        }
        // No click check (killer560, 2026-10-04: "Auto routes should not stop if I click"). A click used to stop a
        // driven route outright and skip an await on any route, so clicking the chest an await:2 was waiting on
        // fired the node early.
        RouteCoords.Frame now = RouteCoords.Frame.current();
        if (now == null || !now.sameRoom(frame)) {
            LOGGER.info("[AutoRoutes] room check failed at tick {}: now {} vs the route's {} (player {})", execTicks,
                    now == null ? "no room" : now.roomName(), frame.roomName(), fmt(player.position()));
            stop("left the room");
            return;
        }
        for (String line : AwaitEvents.drain()) {
            RouteNode waiting = activeNode != null && !awaitPhaseDone ? activeNode : null;
            LOGGER.info("[AutoRoutes] {}{}", line, waiting == null ? ""
                    : " - node #" + (route.indexOf(waiting) + 1) + " waits for " + Math.max(1, waiting.awaitAmount));
        }
        // A warp that is WAITING (held before its use, or a round trip on with no landing) takes the click itself in
        // tickWarp and goes off with it; only a click while one is really in flight is held for the next await.
        if (teleportingBetweenAwaits() && !warpClickReleases() && takeSkipClick(client)) {
            // killer560, 2026-10-14: "Left clicking for auto routes does not always skip the node." A click he makes
            // while the warp that lands him on the waiting node is still in flight (or the stack settles) reached
            // vanilla as a swing a tick or two BEFORE the node began waiting, and was gone by then: the node sat at
            // 0/N. Held for EARLY_SKIP_TICKS - the node it lands him on skips its await with it.
            earlySkipClickAt = execTicks;
            LOGGER.info("[AutoRoutes] Left click while the route was warping you - held for the next node's await");
        }
        if (MimicKiller.isBusy() && activeNode != null && !awaitPhaseDone
                && (takeSkipClick(client) || takeEarlySkip())) {
            // A left click skips a waiting node while Kill Mimic works too (it used to be swallowed by vanilla for as
            // long as Kill Mimic kept the hands - up to five seconds of Spirit Sceptre uses). The click means "go":
            // Kill Mimic lets go and the node acts now.
            LOGGER.info("[AutoRoutes] Node #{} {}: left click skipped the await ({}/{} secrets) - Kill Mimic stopped",
                    route.indexOf(activeNode) + 1, activeNode.type, AwaitEvents.secrets() + awaitRemembered.size(),
                    Math.max(1, activeNode.awaitAmount));
            MimicKiller.cancel(client, "left click skipped the await");
            awaitPhaseDone = true;
            actionFromTick = AwaitEvents.now();
            step = Step.PREP;
            stepTicks = 0;
        }
        if (MimicKiller.isBusy() && mayYieldToMimic()) {
            // Kill Mimic has the hands: no node starts and nothing moves until it is done. A node already waiting on
            // its await keeps counting - the mimic's death may be the very secret it waits for.
            if (holdDue("mimic", 0)) {
                logHold("mimic", 0, "Kill Mimic has the hands - route paused at node {} (await done {}), sneak let go",
                        nodeTag(activeNode), awaitPhaseDone);
            }
            clearMovement();
            forceSneak = false;
            wantSneak = false;
            if (activeNode != null && !awaitPhaseDone) {
                stepTicks++;
                actionAge++;
                tickAwait(client, player, activeNode);
                if (awaitPhaseDone) {
                    awaitDoneAge = actionAge;
                    startSecretGap(activeNode);
                    noteSecretGap("met while Kill Mimic had the hands - waits for it");
                }
            } else if (secretMetAt >= 0 && !mimicGapSaid) {
                mimicGapSaid = true;
                noteSecretGap("Kill Mimic has the hands - waiting for it");
            }
            applyFallbackKeys(client);
            return;
        }
        if (settleTicks > 0) {
            settleTicks--;
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("[AutoRoutes] settle: {} tick(s) left before the next node ({} stacked)", settleTicks,
                        stackQueue.size());
            }
            clearMovement();
            applyFallbackKeys(client);
            return;
        }
        // Not under a Blink charge: Blink banks and replays the movement packets, so what the send tap saw is not the
        // server's tick (62-argrim-1025-chargechain is PacketOrderE-clean without this hold, and held it lost its count).
        if (com.killer560.hub.util.HotbarSelect.swapWouldFlag() && !Activities.isRunning("blinkcharge")) {
            // A use, block click, attack or command already left in this server tick (his own click outside a tick,
            // another feature's): a node acting now would put its hotbar swap after it - GrimAC PacketOrderE, an order
            // no vanilla client sends (62-argrim-1017-breakerwarp, gridexp-1102). Everything waits for this tick's
            // movement packet; the walk keys stay as they were. This hold costs no tick after a Secret Aura click
            // (arsneak-1116): that click's own movement packet must still report the click's look (RotationPlace
            // post-flying, util/TurnFirst) and its unpaired click needs the warp's look heard before the use, so the
            // use cannot go before the second tick after it whatever goes in this one.
            if (holdDue("orderE", 0)) {
                logHold("orderE", 0, "node {}: a {} already went out this server tick - acting next tick so no hotbar swap "
                        + "follows it (GrimAC PacketOrderE)", nodeTag(activeNode), com.killer560.hub.util.HotbarSelect.orderConflict());
            }
            TrapWalk.Phase twPhase = trapWalk ? TrapWalk.phase() : TrapWalk.Phase.IDLE;
            if (twPhase == TrapWalk.Phase.PLANNING || twPhase == TrapWalk.Phase.WALKING || twPhase == TrapWalk.Phase.ALIGNING) {
                // A trap walk or align still takes this tick's step, or its plan falls a step behind him; at the body's
                // current yaw, since a turn after that use is GrimAC BadPacketsJ. An end it reaches is handled next tick.
                clearMovement();
                applyDrive(player, TrapWalk.tick(client, player, false), false);
                heldTrapSteps++;
            }
            driveTrapRun(player, false);
            if (sneakAheadOfMetAwait()) {
                // tl1127-await-confirm: the block click that meets this node's await is already out, so its warp's sneak
                // goes in this tick's input packet, behind the click (the server takes the click unsneaked, as a vanilla
                // click then shift would be). Sent a tick later it was still "fresh" on the click-gap tick and the
                // both-eyes rule held the use one more tick (his 11-27 runs: 42 of 124 click-met warps at click + 4).
                wantSneak = true;
                if (holdDue("orderE-sneak", 0)) {
                    logHold("orderE-sneak", 0, "node {}: its await is met by that click - the warp's sneak goes out in this "
                            + "tick, behind it", nodeTag(activeNode));
                }
            }
            applyFallbackKeys(client);
            return;
        }
        try {
            if (com.killer560.hub.livemap.autoclear.LevelEtherGrid.gateUp()
                    && gateAskedAt != com.killer560.hub.livemap.autoclear.LevelEtherGrid.gateStamp()) {
                gateAhead();
            }
            if (!chainRefire.isEmpty() && (activeNode == null || !chainHeld())) {
                clearMovement();
                if (!chainHeld()) {
                    refireLost(client, player);
                }
            } else if (activeNode != null) {
                clearMovement();
                tickAction(client, player);
            } else if (!stackQueue.isEmpty()) {
                // The next node of the stack, now the one before it has finished and settled.
                clearMovement();
                beginAction(stackQueue.poll());
            } else {
                tickWalk(client, player);
            }
            // A node finished this tick and the next may go NOW (settleAfter): after a server-confirmed landing (handled
            // before this tick began, and vanilla answered it with its teleport accept and a position packet of its own),
            // or - obvious mode, killer560 2026-10-19: "zero delay ever" - after any node that sent nothing this tick (a
            // breaker or boom whose block update just came, a path arrival, a kill counted). The rest of the stack, else
            // whatever the walk step fires: the landing re-fire's node, or the next node he stands in. Bounded: a stack of
            // nodes that each finish at once (arrivals, turns) runs through in one tick, but never more than CHAIN_MAX.
            chainNodes(client, player);
        } catch (Exception e) {
            LOGGER.error("[AutoRoutes] Playback error at tick {} in node {} step {} ({} tick(s) in step)", execTicks,
                    nodeTag(activeNode), step, stepTicks, e);
            stop("internal error (see log)");
            return;
        }
        tickTrapRun(client, player);
        applyFallbackKeys(client);
    }

    /** The tick the look of an action rides this tick's movement packet: {@link TrapRun} leaves the body on it. */
    private static long runLookTick = -1;
    /** The path node a run to the chest stands in for: played as its own walk when the run gets nowhere. */
    private static RouteNode runBack;
    /** The look {@link #throwOnTheRun} found for the pearl node it fires, taken by {@link #aimPearl}. */
    private static float[] runLook;

    private static void tickTrapRun(Minecraft client, LocalPlayer player) {
        if (!TrapRun.active()) {
            return;
        }
        if (!running || trapWalk) {
            TrapRun.clear();
            return;
        }
        if (TrapRun.stuck()) {
            boolean in = TrapRun.toChest();
            LOGGER.info("[AutoRoutes] trap run: no further at {} - the route's own walk goes on", fmt(player.position()));
            TrapRun.clear();
            if (in && runBack != null && activeNode != null && !awaitPhaseDone) {
                firedInRun.remove(activeNode);
                stackQueue.clear();
                stackTrigger = runBack;
                beginAction(runBack);
            }
            return;
        }
        // To the chest and out the look is the run's own; elsewhere a node acting (its click, its digs) has the body.
        driveTrapRun(player, execTicks != runLookTick && !com.killer560.hub.util.HotbarSelect.swapWouldFlag()
                && (activeNode == null || !awaitPhaseDone || TrapRun.toChest() || TrapRun.leaving()));
    }

    private static void driveTrapRun(LocalPlayer player, boolean looks) {
        TrapRun.Keys k = TrapRun.active() ? TrapRun.keys(player, looks) : null;
        if (k == null) {
            TrapRun.clear();
            return;
        }
        turnBody(player, k.yaw(), k.pitch());
        clearMovement();
        wantSneak = false;
        wantForward = k.forward() > 0;
        wantBackward = k.forward() < 0;
        wantLeft = k.left() > 0;
        wantRight = k.left() < 0;
        wantSprint = k.sprint() && !player.isInWater();
    }

    /** The nodes that go in the tick the one before them finished in. */
    private static void chainNodes(Minecraft client, LocalPlayer player) {
        for (int chained = 0; running && activeNode == null && chainAfterLanding && chained < CHAIN_MAX; chained++) {
            if (com.killer560.hub.util.HotbarSelect.handSpent()) {
                break; // the next node's item cannot come into the hand in this tick: it goes from the next one
            }
            chainAfterLanding = false;
            clearMovement();
            LOGGER.info("[AutoRoutes] {} - the next node goes this same tick ({}) at tick {}", chainWhy,
                    !stackQueue.isEmpty() ? "stacked " + nodeTag(stackQueue.peek()) : "walk step", execTicks);
            if (!stackQueue.isEmpty()) {
                beginAction(stackQueue.poll());
            } else {
                tickWalk(client, player);
            }
        }
        chainAfterLanding = false;
    }

    private static void tickWalk(Minecraft client, LocalPlayer player) {
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        RoutePath path = route.path();
        Vec3 pos = feet(player);
        Vec3 rel = RouteCoords.toRelative(frame, pos);

        if (path.isEmpty()) {
            // No recorded movement: the next node fires when the player walks into its ring (a trap-room held walk
            // first aligns onto the node's point, walkAlignOnto).
            clearMovement();
            if (walkHoldYaw != null && walkAlignNode == null) {
                tickWalkHold(player);
            }
            if (landedFrom != null) {
                RouteNode from = landedFrom;
                landedFrom = null;
                RouteNode arrived = nodeLandedIn(player, cfg, from);
                if (arrived != null) {
                    int at = ordered.indexOf(arrived);
                    if (at < nextNode) {
                        // Sent BACK to an earlier node (or the one it came from): a loop. A plain landing on the
                        // next node is the ordinary route and leaves his keys as they were.
                        arrivalChain = true;
                    }
                    nextNode = at;
                    LOGGER.info("[AutoRoutes] Landed in node #{} ({}) from #{} - firing it", route.indexOf(arrived) + 1,
                            arrived.type, route.indexOf(from) + 1);
                    beginStack(arrived);
                    return;
                }
                LOGGER.info("[AutoRoutes] landed from node #{} at {} - inside no other node, the walk step goes on",
                        route.indexOf(from) + 1, fmt(pos));
            }
            if (nextNode >= ordered.size()) {
                if (walkHoldYaw == null) {
                    LOGGER.info("[AutoRoutes] walk step: every node in order has fired ({} of {}) - completing",
                            nextNode, ordered.size());
                    complete(); // a walk node at the end keeps going until it runs into something
                } else {
                    if (holdDue("walk-end", 0)) {
                        logHold("walk-end", 0, "last node was a walk - sprinting on until it runs into something");
                    }
                }
                return;
            }
            RouteNode node = ordered.get(nextNode);
            Vec3 nodeAt = RouteCoords.toReal(frame, node.relativePos());
            if (dropsOnto(node, nodeAt, player)) {
                beginStack(node); // its digs go while he falls the last blocks of the pearl
                return;
            }
            if (chestOnTheWay(client, node, nodeAt, player) && TrapRun.beginNew(frame, node, player)) {
                LOGGER.info("[AutoRoutes] node {} begins on the run to it - its chest is in reach from {}", nodeTag(node), fmt(pos));
                beginStack(node);
                return;
            }
            if (walkAlignNode == node || standsIn(node, nodeAt, player)) {
                if (walkAlignOnto(client, player, node, nodeAt)) {
                    return;
                }
                if (refireHeld(client, player, node)) {
                    return;
                }
                beginStack(node);
            } else if (steppedOntoOther(player)) {
                return;
            } else if (++idleTicks == IDLE_SAY_TICKS && walkHoldYaw == null && !idleSaid) {
                // Normal while he walks to it himself; after a warp it names a landing that missed the next ring.
                idleSaid = true;
                RouteTrace.idle(traceIndex(node), node.type, idleTicks, pos, nodeAt, pos.distanceTo(nodeAt));
            }
            return;
        }

        int reached = path.seek(cursor, SEEK_WINDOW, rel.x, rel.y, rel.z, REACH_XZ, REACH_Y);
        if (reached > cursor) {
            cursor = reached;
            noProgressTicks = 0;
            bestTargetDistance = Double.MAX_VALUE;
        } else if (path.get(cursor).distance(rel.x, rel.y, rel.z) > 1.0) {
            // Rubber-banded backward onto an earlier stretch of the path: resume from there instead of cutting
            // straight toward a carrot that may now be through a wall (the spec's "re-converges on the same sample").
            int back = path.nearest(Math.max(0, cursor - SEEK_WINDOW), cursor, rel.x, rel.y, rel.z);
            if (back < cursor && path.reached(back, rel.x, rel.y, rel.z, REACH_XZ + 0.2, REACH_Y)) {
                LOGGER.info("[AutoRoutes] path: rubber-banded back from sample {} to {} (player {}) - resuming from there",
                        cursor, back, fmt(pos));
                cursor = back;
                noProgressTicks = 0;
                bestTargetDistance = Double.MAX_VALUE;
            }
        }
        if (nextNode < ordered.size() && cursor >= ordered.get(nextNode).pathIndex) {
            clearMovement();
            if (refireHeld(client, player, ordered.get(nextNode))) {
                return;
            }
            LOGGER.info("[AutoRoutes] path: reached sample {} (node {} anchored at {}) - firing it", cursor,
                    nodeTag(ordered.get(nextNode)), ordered.get(nextNode).pathIndex);
            beginStack(ordered.get(nextNode));
            return;
        }
        if (cursor >= path.size() - 1) {
            if (nextNode >= ordered.size()) {
                LOGGER.info("[AutoRoutes] path: end of the recorded path (sample {}) with every node fired - completing",
                        cursor);
                complete();
            } else {
                // Nodes anchored past the end of the path (hand-edited file) - run them where we stand.
                LOGGER.info("[AutoRoutes] path: end of the recorded path, node {} anchored past it ({}) - firing it here",
                        nodeTag(ordered.get(nextNode)), ordered.get(nextNode).pathIndex);
                clearMovement();
                beginStack(ordered.get(nextNode));
            }
            return;
        }

        RoutePath.Sample at = path.get(cursor);
        double drift = at.distance(rel.x, rel.y, rel.z);
        if (drift > cfg.getMaxDriftDistance()) {
            LOGGER.info("[AutoRoutes] path: {} blocks off sample {} (max drift {}) - player {} - stopping",
                    String.format(Locale.US, "%.2f", drift), cursor, cfg.getMaxDriftDistance(), fmt(pos));
            stop(String.format(Locale.US, "%.1f blocks off the recorded path", drift));
            return;
        }
        int targetIdx = path.lookahead(cursor, LOOKAHEAD);
        RoutePath.Sample target = path.get(targetIdx);
        double targetDistance = target.distance(rel.x, rel.y, rel.z);
        if (targetDistance < bestTargetDistance - 0.05) {
            bestTargetDistance = targetDistance;
            noProgressTicks = 0;
        } else if (++noProgressTicks > cfg.getReachTimeoutTicks()) {
            LOGGER.info("[AutoRoutes] path: no progress toward sample {} for {} tick(s) (limit {}, {} blocks off, best {}) - "
                            + "player {} - stopping", targetIdx, noProgressTicks, cfg.getReachTimeoutTicks(),
                    String.format(Locale.US, "%.2f", targetDistance), String.format(Locale.US, "%.2f", bestTargetDistance),
                    fmt(pos));
            stop("couldn't reach the next point in time");
            return;
        }
        steer(player, at, target);
        RouteRotation.follow(RouteCoords.toRealYaw(frame, target.yaw()), target.pitch());
    }

    /** Presses whichever keys move the player toward {@code target} given the LIVE yaw (8-way), replaying the
     *  recorded sneak/sprint and jumping where the recording jumped or the path climbs. */
    private static void steer(LocalPlayer player, RoutePath.Sample at, RoutePath.Sample target) {
        Vec3 tgt = RouteCoords.toReal(frame, target.x(), target.y(), target.z());
        Vec3 pos = player.position();
        double dx = tgt.x - pos.x;
        double dz = tgt.z - pos.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        wantForward = wantBackward = wantLeft = wantRight = false;
        if (h > 0.08) {
            double yr = Math.toRadians(player.getYRot());
            double fx = -Math.sin(yr);
            double fz = Math.cos(yr);
            double lx = Math.cos(yr);
            double lz = Math.sin(yr);
            double fwd = (dx * fx + dz * fz) / h;
            double lft = (dx * lx + dz * lz) / h;
            wantForward = fwd > 0.38;
            wantBackward = fwd < -0.38;
            wantLeft = lft > 0.38;
            wantRight = lft < -0.38;
        }
        boolean climb = tgt.y - pos.y > 0.6 && h < 1.6;
        // horizontalCollision alone is deliberately NOT a jump trigger: brushing a wall while walking past
        // it would jump every single ground tick, which the recording never did (2026-09-16 review). Only
        // jump where the recording jumped, or where the next sample is genuinely above us.
        wantJump = player.onGround() && (target.jump() || at.jump() || climb
                || (player.horizontalCollision && climb))
                || (player.isInWater() && climb);
        wantSneak = forceSneak || (unsneakAt < 0 && (at.sneak() || target.sneak()));
        wantSprint = !wantSneak && wantForward && (at.sprint() || target.sprint()) && !player.isInWater();
    }

    /**
     * A path-less route's WALK node: sprint along its recorded direction (killer560, 2026-10-04: "the walk should be
     * a sprint as well even though it is titled walk"). Discrete keys picked against the live yaw exactly like
     * {@link #steer}, with the camera eased onto the walk direction so the pick settles on W and the sprint holds.
     * The hold ends when the next node fires, he takes the keys or the mouse back, or he stops moving.
     */
    private static void tickWalkHold(LocalPlayer player) {
        Vec3 pos = player.position();
        if (walkHoldLastPos != null) {
            double mx = pos.x - walkHoldLastPos.x;
            double mz = pos.z - walkHoldLastPos.z;
            walkHoldStallTicks = mx * mx + mz * mz < 0.03 * 0.03 ? walkHoldStallTicks + 1 : 0;
        }
        walkHoldLastPos = pos;
        if (walkHoldStallTicks > WALK_HOLD_STALL_TICKS) {
            LOGGER.info("[AutoRoutes] walk hold: no movement for {} tick(s) at {} - it hit something, letting go",
                    walkHoldStallTicks, fmt(pos));
            endWalkHold();
            RouteRotation.clear();
            clearMovement();
            return;
        }
        if (walkHoldBody) {
            // Trap room: the body stays exactly on the walk (re-turned if anything else moved it) and the walk is W with
            // the sprint - no camera ease, no 8-way pick against another facing.
            float yaw = player.getYRot();
            float delta = Mth.wrapDegrees(walkHoldYaw - yaw);
            float pitch = chestShowPitch(player);
            if (Math.abs(delta) > 1e-3f || pitch != player.getXRot()) {
                turnBody(player, yaw + delta, pitch);
            }
            wantForward = true;
            wantBackward = wantLeft = wantRight = false;
            wantJump = false;
            wantSneak = forceSneak;
            wantSprint = !wantSneak && !player.isInWater();
            return;
        }
        double r = Math.toRadians(walkHoldYaw);
        double dx = -Math.sin(r);
        double dz = Math.cos(r);
        double yr = Math.toRadians(player.getYRot());
        double fwd = dx * -Math.sin(yr) + dz * Math.cos(yr);
        double lft = dx * Math.cos(yr) + dz * Math.sin(yr);
        wantForward = fwd > 0.38;
        wantBackward = fwd < -0.38;
        wantLeft = lft > 0.38;
        wantRight = lft < -0.38;
        wantJump = false;
        wantSneak = forceSneak;
        wantSprint = !wantSneak && wantForward && !player.isInWater();
        RouteRotation.follow(walkHoldYaw, player.getXRot());
    }

    /**
     * A chest is hidden until a look is on it. Walking to the breaker that waits for one, the body's pitch goes to it (the
     * yaw stays the walk's), so it is there to click on the way. His own pitch when there is none.
     */
    private static float chestShowPitch(LocalPlayer player) {
        RouteNode next = nextNode < ordered.size() ? ordered.get(nextNode) : null;
        if (next != null && next.type == RouteNode.Type.DUNGEON_BREAKER && waitsForSecret(next)
                && !AutoRoutesConfig.getInstance().isLegitMode()) {
            Vec3 at = RouteCoords.toReal(frame, next.relativePos());
            for (BlockPos chest : com.killer560.hub.autosecret.SecretSpots.chestSpots()) {
                Vec3 middle = Vec3.atCenterOf(chest);
                if (middle.distanceToSqr(at) < 16 && player.level().getBlockState(chest).isAir()) {
                    return TeleportUtils.getDirection(player.getEyePosition(), middle).pitch();
                }
            }
        }
        return player.getXRot();
    }

    /**
     * In the node's ring, or put right over it by a warp: a landing is a whole block and 0.05 up, so over a node on a slab or a
     * hopper he falls for 4 ticks before he is in its ring. A warp is aimed from where he is and needs none of them, nor does
     * an unsneak, and a secret wait can begin up there (the act itself waits, {@link #tickAction}).
     */
    private static boolean landedIn(RouteNode node, net.minecraft.world.phys.AABB box) {
        Vec3 at = RouteCoords.toReal(frame, node.relativePos());
        if (node.contains(frame, at, AutoRoutesConfig.getInstance().getHeight(), box)) {
            return true;
        }
        Vec3 feet = box.getBottomCenter();
        if (feet.y <= at.y || feet.y > Math.ceil(at.y - 1.0E-3) + LANDING_LIFT + 1.0E-3
                || !BlockPos.containing(at.x, 0.0, at.z).equals(BlockPos.containing(feet.x, 0.0, feet.z))) {
            return false;
        }
        for (RouteNode n : stackFor(node)) {
            if (n.type != RouteNode.Type.UNSNEAK && (n.type != RouteNode.Type.PATH || route.isPathSource(n))) {
                return n.type == RouteNode.Type.PATH || n.type == RouteNode.Type.ETHERWARP || waitsForSecret(n);
            }
        }
        return true; // a path's end alone does nothing
    }

    /** A secret wait that gates the node's act; a crypt's or bat's count is its kills. */
    private static boolean waitsForSecret(RouteNode n) {
        return n.awaitEnabled && n.awaitCondition == RouteNode.AwaitCondition.SECRET
                && n.type != RouteNode.Type.CRYPT && n.type != RouteNode.Type.BAT;
    }

    /** The node a route-made teleport landed the player in: the next node in order if it is that one, else the first
     *  in path order he is inside - never {@code from}, the node that warped him, nor anything stacked on its tile
     *  (a warp onto its own tile would otherwise fire that stack in place forever), nor one a go-back counts as done. */
    private static RouteNode nodeLandedIn(LocalPlayer player, AutoRoutesConfig cfg, RouteNode from) {
        net.minecraft.world.phys.AABB box = player.getBoundingBox();
        if (nextNode < ordered.size()) {
            RouteNode next = ordered.get(nextNode);
            if (next != from && !next.sameTile(from) && !givenUpNode(next) && !goBackDone.contains(next) && landedIn(next, box)) {
                return next;
            }
        }
        for (RouteNode node : ordered) {
            if (node != from && !node.sameTile(from) && !givenUpNode(node)
                    && !goBackDone.contains(node) && node.contains(frame, RouteCoords.toReal(frame, node.relativePos()), cfg.getHeight(), box)) {
                return node;
            }
        }
        return null;
    }

    /**
     * Manual play (killer560, 2026-11-22: "it should be order you step onto them"): a path-less run waiting for the next
     * node in order fires any OTHER node he steps into, and carries on in order from it. Not while Auto Secret / Dungeon
     * Autopilot drives (their chain stays in order) and not for the node that just fired while he still stands in it.
     */
    private static boolean steppedOntoOther(LocalPlayer player) {
        if (Activities.isRunning("autosecret") || Activities.isRunning("autoclear")) {
            return false;
        }
        for (RouteNode n : ordered) {
            if (n != lastFired && !n.sameTile(lastFired) && !givenUpNode(n)
                    && standsIn(n, RouteCoords.toReal(frame, n.relativePos()), player)) {
                nextNode = ordered.indexOf(n);
                LOGGER.info("[AutoRoutes] stepped onto node #{} ({}) out of order - firing it", route.indexOf(n) + 1, n.type);
                beginStack(n);
                return true;
            }
        }
        return false;
    }

    /** A bat / crypt node the route gave up on: a landing never counts as arriving in it ({@link RouteRunMemory#markGivenUp}). */
    private static boolean givenUpNode(RouteNode node) {
        return (node.type == RouteNode.Type.BAT || node.type == RouteNode.Type.CRYPT)
                && RouteRunMemory.givenUp(RouteRunMemory.nodeKey(route, node));
    }

    /**
     * A trap-room held walk that touched the next node's ring: brings him onto the node's point with AP3's align (the
     * same discrete keys and body turn as an ALIGN node, {@link #tickAlign}) before the node fires, because a ring touch
     * can be 0.8 short of a 1x1 hole the node drops him through. Not for a walk node next (the sprint carries on), nor
     * when he already stands still with his whole box inside the ring. Returns true while it still drives; false when
     * the node may fire now. A refusal or the align's timeout fires the node anyway: nothing here stops the route.
     */
    private static boolean walkAlignOnto(Minecraft client, LocalPlayer player, RouteNode node, Vec3 nodeAt) {
        if (walkAlignNode != node) {
            if (walkHoldYaw == null || !walkHoldBody || node.type == RouteNode.Type.WALK) {
                return false;
            }
            int rot = frame == null ? 0 : frame.rotation();
            double hx = node.halfRealX(rot);
            double hz = node.halfRealZ(rot);
            double half = player.getBbWidth() / 2.0;
            Vec3 v = player.getDeltaMovement();
            boolean still = v.x * v.x + v.z * v.z < 0.05 * 0.05;
            if (Math.abs(player.getX() - nodeAt.x) <= hx - half && Math.abs(player.getZ() - nodeAt.z) <= hz - half && still) {
                return false;
            }
            if (wallAhead(player, nodeAt, hx - half, hz - half)) {
                // A wall inside the node's ring stops the walk (killer560, 2026-11-29, New Trap #6 in the pocket by the chest:
                // "instead of having it align up high can it just run fully into the corner by the chest? that way it isnt
                // as slow"): the walk runs on into it, and the node fires once he stands still against it in the node (else
                // the align, as before). Within the ring, not only at the point: his own route's #6 is 0.2 short of that
                // wall, so a probe from the point alone aligned there (trap-beams-again-1129).
                if (!still) {
                    walkStills = 0;
                    return true;
                }
                if (wallAhead(player, player.position(), 0.0, 0.0) && standsIn(node, nodeAt, player)) {
                    return false;
                }
                if (++walkStills <= WALK_STILL_MAX) {
                    return true;
                }
            }
            walkStills = 0;
            walkAlignNode = node;
            walkAligns++;
            walkAlignYields = 0;
            trapWalk = true; // TrapWalk is driving: stop(), endWalkHold and the node's beginAction cancel it
            TrapWalk.beginAlign(client, player, nodeAt, hx, hz,
                    "Walk onto #" + (route.indexOf(node) + 1) + " in " + frame.roomName(), true);
            LOGGER.info("[AutoRoutes] walk reached node #{} {} off its point at speed {} - aligning onto it before it fires",
                    route.indexOf(node) + 1, String.format(Locale.US, "%.3f",
                            Math.hypot(nodeAt.x - player.getX(), nodeAt.z - player.getZ())),
                    String.format(Locale.US, "%.3f", v.horizontalDistance()));
        }
        if (com.killer560.hub.util.ActionGate.hisClickQueued(client.options.keyAttack)) {
            // His attack goes out this tick, judged by the looks it reports: the body faces his view for it and no key is
            // held; the align carries on next tick (the warp's rule, 62-argrim-1122-trapwalkalign-same-attack).
            BODY.giveBack(player);
            wantForward = wantBackward = wantLeft = wantRight = wantJump = wantSneak = wantSprint = false;
            if (++walkAlignYields < WALK_ALIGN_YIELD_MAX) {
                return true;
            }
            LOGGER.info("[AutoRoutes] walk onto node #{}: your attacks held the align {} tick(s) - firing it from ({}, {})",
                    route.indexOf(node) + 1, walkAlignYields, String.format(Locale.US, "%.3f", player.getX()),
                    String.format(Locale.US, "%.3f", player.getZ()));
            walkAlignNode = null;
            TrapWalk.cancel("his attacks held it");
            trapWalk = false;
            boolean outside = walkGapWalk && !standsIn(node, nodeAt, player);
            walkGapWalk = false;
            return outside;
        }
        if (walkGapWalk && node != pearlThrown && !TrapWalk.climbing() && player.onGround()
                && standsIn(node, nodeAt, player)) {
            // A gap walk only has to bring him into the node, as his own walk would: standing in it, it fires (an align
            // carried down a drop stood 0.28 off at the bottom until the 5 s timeout, 1129-sim-trap-nowarp r90). Not a
            // pearl thrown again: its look is picked for the spot he stands on, so it waits for him to stand on the point.
            // Nor a climb, which goes on to the node's own block: from the ring's edge the walk node after New Trap's #4
            // starts a block beside the opening it runs through.
            LOGGER.info("[AutoRoutes] walk onto node #{}: in the node at ({}, {}) - firing it", route.indexOf(node) + 1,
                    String.format(Locale.US, "%.3f", player.getX()), String.format(Locale.US, "%.3f", player.getZ()));
            walkAlignNode = null;
            walkGapWalk = false;
            TrapWalk.cancel("in the node");
            trapWalk = false;
            return false;
        }
        TrapWalk.Drive d = TrapWalk.tick(client, player);
        TrapWalk.Phase phase = TrapWalk.phase();
        if (phase == TrapWalk.Phase.ARRIVED || phase == TrapWalk.Phase.REFUSED) {
            // A gap walk fires the node only from inside it: one that ends over a drop onto the node (or was refused)
            // goes back to the walk step, which fires the node when he lands in it.
            boolean fire = !walkGapWalk || standsIn(node, nodeAt, player);
            LOGGER.info("[AutoRoutes] walk onto node #{}: {} at ({}, {}) - {}", route.indexOf(node) + 1,
                    phase == TrapWalk.Phase.ARRIVED ? "on the point" : "align refused (" + TrapWalk.refusal() + ")",
                    String.format(Locale.US, "%.3f", player.getX()), String.format(Locale.US, "%.3f", player.getZ()),
                    fire ? "firing it" : "not in the node yet, it fires when he is");
            walkAlignNode = null;
            walkGapWalk = false;
            trapWalk = false;
            return !fire;
        }
        applyDrive(player, d);
        return true;
    }

    /**
     * A block stops a walk along the held yaw's main axis within the node's ring at {@code at}: his box at its line, moved on
     * by the room he has inside the ring on that axis ({@code roomX}/{@code roomZ}) plus 0.05, collides.
     */
    private static boolean wallAhead(LocalPlayer player, Vec3 at, double roomX, double roomZ) {
        double r = Math.toRadians(walkHoldYaw);
        double dx = -Math.sin(r);
        double dz = Math.cos(r);
        boolean alongX = Math.abs(dx) > Math.abs(dz);
        // His own line across the walk (not the node's): the walk keeps it, and a corner beside the point stops him where
        // the point's line has no wall (his own route's r0 aligned 0.775 off, 1129-sim-trap-ownroute).
        net.minecraft.world.phys.AABB box = player.getBoundingBox().move(alongX ? at.x - player.getX() : 0.0,
                at.y + 0.01 - player.getY(), alongX ? 0.0 : at.z - player.getZ());
        double on = Math.max(0.0, alongX ? roomX : roomZ) + 0.05;
        return !player.level().noCollision(player, box.move(alongX ? Math.signum(dx) * on : 0.0, 0.0,
                alongX ? 0.0 : Math.signum(dz) * on));
    }

    /** {@link #walkAlignNode} is a gap walk ({@link #walkGapInTrapRoom}), not the end of a held walk. */
    private static boolean walkGapWalk;
    /** Gap walks begun, ever - read by the testkit. */
    private static int trapGapWalks;
    /** A node this close (flat) is aligned onto, also when it lies down a drop; further out AP3's walk planner goes. */
    private static final double GAP_ALIGN_REACH = 1.5;
    /**
     * A node over him this close (flat) is climbed onto ({@link TrapWalk#beginClimb}): the ledge a missed pearl leaves him on.
     * Not the pearl node: a climb ends anywhere on the block, a pearl is thrown from its point.
     */
    private static final double GAP_CLIMB_REACH = 3.0;

    public static int trapGapWalks() {
        return trapGapWalks;
    }

    /**
     * Auto Secret / Dungeon Autopilot in a TRAP room (ac-trap-nowarp-1129): a path-less route stands between nodes
     * because its next node needs a walk. No ability works in a trap room, so the warp other rooms get
     * ({@link AutoRoutesFeature#warpOntoWalkNode}) was refused by the server and the run stopped (killer560's run 9,
     * 2026-11-29 01:45:02: New Trap #6 fired 0.61 beside the hole it drops through, and #7 lies at its bottom). The
     * route walks him onto the node itself: AP3's align when the node is close (his feet reach the hole and he drops
     * onto it), a climb when it is close but over him, AP3's walk planner otherwise - the same discrete keys and body
     * turn as every trap-room walk.
     * @return true when the walk was started
     */
    public static boolean walkGapInTrapRoom() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (!awaitingWalk() || !inTrapRoom() || player == null || nextNode >= ordered.size()) {
            return false;
        }
        backToMissedPearl(player);
        return walkOntoNext(player, "in a trap room");
    }

    /**
     * The same for the next node at the bottom of a hole beside him (Granite's, after a late teleport put him off the hole the breaker
     * had just dug): no warp's look goes down it from its rim, so he walks into it.
     * @return true when the walk was started
     */
    public static boolean dropOntoNext() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (!awaitingWalk() || inTrapRoom() || player == null || !player.onGround() || nextNode >= ordered.size()) {
            return false;
        }
        Vec3 to = RouteCoords.toReal(frame, ordered.get(nextNode).relativePos());
        if (Math.hypot(to.x - player.getX(), to.z - player.getZ()) > GAP_ALIGN_REACH) {
            return false;
        }
        int walled = 0;
        BlockPos foot = BlockPos.containing(to.x, to.y + 0.01, to.z);
        BlockPos head = foot.atY(BlockPos.containing(player.position()).getY() + 1);
        if (!player.level().getBlockState(head).getCollisionShape(player.level(), head).isEmpty()) {
            return false;   // an opening one block high: he does not fit in from here
        }
        for (BlockPos at = foot.atY(BlockPos.containing(player.position()).getY()); at.getY() >= foot.getY(); at = at.below()) {
            if (!player.level().getBlockState(at).getCollisionShape(player.level(), at).isEmpty()) {
                return false;
            }
            boolean shut = true;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos beside = at.relative(side);
                shut &= player.level().getBlockState(beside).isCollisionShapeFullBlock(player.level(), beside);
            }
            walled += shut ? 1 : 0;
        }
        return walled >= HOLE_WALLED && walkOntoNext(player, "beside its hole");
    }

    /** Walled levels of a hole from which on no look from beside it reaches its bottom. */
    private static final int HOLE_WALLED = 3;

    private static boolean walkOntoNext(LocalPlayer player, String where) {
        Minecraft client = Minecraft.getInstance();
        RouteNode node = ordered.get(nextNode);
        Vec3 to = RouteCoords.toReal(frame, node.relativePos());
        com.killer560.hub.autotrap.TrapPrePlans.WayOut out = bundledWayOut(route, ordered, frame, node,
                com.killer560.hub.autotrap.TrapPrePlans.speedOf(player));
        if (out != null) {
            to = new Vec3(out.walk().x(), to.y, out.walk().z()); // land where the walk out starts, not in the node's middle
        }
        if (player.getY() - to.y > player.maxUpStep()) {
            to = new Vec3(clearOfEdge(to.x), to.y, clearOfEdge(to.z));
        }
        int rot = frame.rotation();
        double hx = node.halfRealX(rot);
        double hz = node.halfRealZ(rot);
        double flat = Math.hypot(to.x - player.getX(), to.z - player.getZ());
        String what = "Walk gap onto #" + (route.indexOf(node) + 1) + " in " + frame.roomName();
        walkAlignNode = node;
        walkGapWalk = true;
        walkAlignYields = 0;
        trapWalk = true; // TrapWalk is driving: stop(), endWalkHold and the node's beginAction cancel it
        trapGapWalks++;
        LOGGER.info("[AutoRoutes] walk gap {}: walking onto #{} ({}) {} off ({} below) - no warp works here",
                where, route.indexOf(node) + 1, node.type, String.format(Locale.US, "%.3f", flat),
                String.format(Locale.US, "%.2f", player.getY() - to.y));
        boolean over = to.y - player.getY() > player.maxUpStep();
        if (over && node != pearlThrown && flat <= GAP_CLIMB_REACH
                && TrapWalk.beginClimb(client, player, BlockPos.containing(to.x, to.y + 0.01, to.z), what)) {
            return true;
        }
        if (!over && flat <= GAP_ALIGN_REACH) {
            TrapWalk.beginAlign(client, player, to, hx, hz, what, true);
        } else {
            TrapWalk.begin(client, player, to, Math.min(hx, hz) * 0.8, what, null, null);
        }
        return true;
    }

    /** {@code v}, moved so his box's sides there stay off a block's line: a hair over it, a ledge beside the hole holds him up. */
    private static double clearOfEdge(double v) {
        for (int side = -1; side <= 1; side += 2) {
            double edge = v + side * 0.3;
            double line = Math.rint(edge);
            if (Math.abs(edge - line) < EDGE_CLEAR) {
                return line - side * (0.3 + EDGE_CLEAR);
            }
        }
        return v;
    }

    private static final double EDGE_CLEAR = 0.02;

    /**
     * A pearl that struck a block on its way up leaves him on the floor it was thrown from, far under the node it was to
     * carry him to, and no walk leads there. The gap walk goes back onto the pearl node instead: it throws again from its
     * own point, with its look picked afresh.
     */
    private static void backToMissedPearl(LocalPlayer player) {
        RouteNode pearl = pearlThrown;
        int at = pearl == null ? -1 : ordered.indexOf(pearl);
        if (at < 0 || at >= nextNode || pearlRethrows >= PEARL_RETHROWS
                || ItemIdentity.findHotbarSlot(player, pearl.item) < 0) {
            return;
        }
        RouteNode land = ordered.get(nextNode);
        Vec3 from = RouteCoords.toReal(frame, pearl.relativePos());
        double off = RouteCoords.toReal(frame, land.relativePos()).y - player.getY();
        if (Math.abs(off) < PEARL_MISS_HEIGHT || Math.abs(from.y - player.getY()) > 1.5
                || Math.hypot(from.x - player.getX(), from.z - player.getZ()) > PEARL_BACK_REACH) {
            return;
        }
        pearlRethrows++;
        firedInRun.remove(pearl);
        nextNode = at;
        LOGGER.info("[AutoRoutes] pearl node {} missed {} (he stands {} {} it): back onto {} to throw again ({} of {})",
                nodeTag(pearl), nodeTag(land), String.format(Locale.US, "%.2f", Math.abs(off)), off > 0 ? "under" : "over",
                nodeTag(pearl), pearlRethrows, PEARL_RETHROWS);
    }

    /** One tick of TrapWalk's keys and body yaw (null = at rest or re-planning: no keys). */
    private static void applyDrive(LocalPlayer player, TrapWalk.Drive d) {
        applyDrive(player, d, true);
    }

    /** {@code turn} false: the keys only, at the body's current yaw. */
    private static void applyDrive(LocalPlayer player, TrapWalk.Drive d, boolean turn) {
        if (d == null) {
            return;
        }
        float delta = Mth.wrapDegrees(d.yaw() - player.getYRot());
        if (turn && Math.abs(delta) > 1e-4f) {
            turnBody(player, player.getYRot() + delta, player.getXRot());
        }
        wantForward = d.forward();
        wantBackward = d.backward();
        wantLeft = d.left();
        wantRight = d.right();
        wantJump = d.jump();
        wantSneak = d.sneak();
        wantSprint = d.sprint() && !player.isInWater();
    }

    private static void endWalkHold() {
        if (walkAlignNode != null) {
            walkAlignNode = null;
            walkGapWalk = false;
            if (trapWalk) {
                TrapWalk.cancel("the walk ended");
                trapWalk = false;
            }
        }
        walkHoldYaw = null;
        walkHoldBody = false;
        walkHoldLastPos = null;
        walkHoldStallTicks = 0;
    }

    private static void clearMovement() {
        wantForward = wantBackward = wantLeft = wantRight = wantJump = wantSprint = false;
        wantSneak = forceSneak;
    }

    /** Without the input mixin (config not loaded) hold the key mappings instead, the way AutoWalker does. */
    private static void applyFallbackKeys(Minecraft client) {
        if (mixinApplied) {
            return;
        }
        HeldKeys.set(client, wantForward, wantBackward, wantLeft, wantRight, wantJump, wantSneak, wantSprint);
        fallbackKeysHeld = true;
    }

    private static void releaseKeys() {
        wantForward = wantBackward = wantLeft = wantRight = wantJump = wantSneak = wantSprint = false;
        if (!fallbackKeysHeld) {
            return;
        }
        LOGGER.info("[AutoRoutes] fallback key mappings released (input mixin not applied)");
        fallbackKeysHeld = false;
        Minecraft client = Minecraft.getInstance();
        HeldKeys.releaseAll(client);
    }

    /**
     * Fires {@code trigger} and every node stacked on its tile, in {@link Route#stackOf} order. The first node begins
     * now; {@link #tick} begins each later one once the one before it has finished and settled, and
     * {@link #finishAction} moves the route on from the trigger's place once the last is done.
     */
    private static void beginStack(RouteNode trigger) {
        if (refireHoldAt != null) {
            LOGGER.info("[AutoRoutes] the hold after an unlanded warp ends - node {} fires", nodeTag(trigger));
        }
        refireHoldAt = null; // any stack firing (a landing elsewhere, his click) ends the hold
        List<RouteNode> stack = stackFor(trigger);
        stackQueue.clear();
        stackQueue.addAll(stack);
        stackTrigger = trigger;
        // The landing re-fire is armed by the LAST teleport of a stack, so it is cleared once here, not per node.
        landedFrom = null;
        if (stack.size() > 1) {
            LOGGER.info("[AutoRoutes] Stack of {} on node #{}'s tile - firing in order: {}", stack.size(),
                    route.indexOf(trigger) + 1, describeStack(stack));
        }
        beginAction(stackQueue.poll());
    }

    /** What fires on {@code trigger}'s tile now: on a path-less route its stack plus any node on the tile the run would
     *  otherwise never fire ({@link Route#stackWithSkipped}); on a recorded route its stack. */
    private static List<RouteNode> stackFor(RouteNode trigger) {
        return route.path().isEmpty()
                ? route.stackWithSkipped(trigger, ordered, runFrom, n -> firedInRun.contains(n) || givenUpNode(n))
                : route.stackOf(trigger);
    }

    private static String describeStack(java.util.Collection<RouteNode> nodes) {
        StringBuilder sb = new StringBuilder();
        for (RouteNode n : nodes) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append('#').append(route == null ? "?" : String.valueOf(route.indexOf(n) + 1)).append(' ')
                    .append(n.type).append(n.start ? " (start)" : "");
        }
        return sb.toString();
    }

    /** Node actions begun, ever (only goes up). Auto Secret reads it to tell a route that is still working from one
     *  waiting on a walk nobody will make. */
    private static int actionsBegun = 0;

    public static int actionsBegun() {
        return actionsBegun;
    }

    /** Nodes fired or carried as done in this run. */
    public static int firedCount() {
        return firedInRun.size();
    }

    private static void beginAction(RouteNode node) {
        actionsBegun++;
        if (node != gateStop && !(gateResume && node == gateFor)) {
            forgetGateStop();
        }
        endSecretGap("node #" + (route == null ? "?" : String.valueOf(route.indexOf(node) + 1)) + " " + node.type + " fired");
        // Another node fired: a breaker node still mining what was out of reach stops here (see tickBreakerLinger). A path
        // arrival sends nothing (tickPath finishes it at once), so it leaves the linger running - killer560, 2026-10-19:
        // a zero-hop arrival ended the linger and the column below a shaft was never dug as he fell.
        boolean sendsNothing = node.type == RouteNode.Type.PATH && (route == null || !route.isPathSource(node));
        // A warp stacked on a breaker that dug his floor leaves the linger digging while he drops (dropHold).
        LocalPlayer drops = Minecraft.getInstance().player;
        dropTicks = 0;
        if (!sendsNothing && !((node.type == RouteNode.Type.ETHERWARP || node.type == RouteNode.Type.PATH)
                && unsupported(drops) && breakerLeft(node, drops, true))) {
            clearBreakerLinger(node.type == RouteNode.Type.DUNGEON_BREAKER ? "the breaker fired again" : "another node fired");
        }
        LocalPlayer self = Minecraft.getInstance().player;
        if (node.type == RouteNode.Type.ETHERWARP) {
            Vec3 at = RouteCoords.toReal(frame, node.relativePos());
            LOGGER.info("[AutoRoutes] Node #{} ETHERWARP begins: player {} node {} landing {} (room {}, sim={}, {} mode)",
                    route.indexOf(node) + 1, fmt(self.position()), fmt(at),
                    node.hasLanding ? fmt(RouteCoords.toReal(frame, node.landingX, node.landingY, node.landingZ))
                            : "not recorded",
                    frame.roomName(), com.killer560.hub.dungeon.SimHooks.canAct(Minecraft.getInstance()),
                    AutoRoutesConfig.getInstance().isLegitMode() ? "legit" : "obvious");
        } else {
            LOGGER.info("[AutoRoutes] Node #{} {} begins: player {} node {} | await {} | {} stacked after it | sneak held {} "
                            + "| run tick {}", route.indexOf(node) + 1, node.type, fmt(self.position()),
                    fmt(RouteCoords.toReal(frame, node.relativePos())), traceAwait(node), stackQueue.size(), forceSneak,
                    execTicks);
        }
        RouteTimes.began(route, node, execTicks);
        if (pearlThrown != null && node != pearlThrown && !node.sameTile(pearlThrown)) {
            pearlThrown = null; // the route acts somewhere else: that throw landed, or he walked on himself
        }
        lastHoldKey = prevHoldKey = null; // a new node: its first wait logs at once
        activeNode = node;
        step = Step.PREP;
        stepTicks = 0;
        quickClickWaits = 0;
        actionAge = -1;
        awaitDoneAge = 0;
        nodeSwapped = false;
        sneakReadyAge = -1;
        if (node != gateStop) {
            if (!firedInRun.remove(node)) {
                RouteRunMemory.nodeFired(RouteRunMemory.nodeKey(route, node));
            }
            firedInRun.add(node); // moved to the end: the set is in firing order (chainBroken)
            lastFired = node;
        }
        actionOrigin = feet(Minecraft.getInstance().player);
        // Any node firing ends a held walk ("keep me walking until I hit a different node", AP3's rule), and the
        // node owns the input from here: keys he is already holding are overridden, not read as a takeover.
        if (walkHoldYaw != null) {
            // The walk's camera ease goes with it - left running it kept turning him back to the walk's yaw through
            // the next node's await, and read his own turn toward the chest as "you moved the camera".
            RouteRotation.clear();
        }
        endWalkHold();
        clearMovement();
        handsLatched = true;
        // The await modifier (if this node has one) runs FIRST, as its own PREP/CONFIRM cycle through
        // tickAwait - see tickAction. Nothing else about the node starts until that gate opens.
        // A legacy standalone AWAIT node (an unmigrated file) is nothing but this wait.
        // A CRYPT node's await is not a gate before it acts but the number of kills its action goes on for ("crypt
        // await:1" = attack until one crypt or prince of yours dies) - see tickCrypt.
        awaitPhaseDone = (!node.awaitEnabled || node == refired || node == gateFor || node.type == RouteNode.Type.CRYPT
                || node.type == RouteNode.Type.BAT) && node.type != RouteNode.Type.AWAIT;
        awaitNodeKey = RouteRunMemory.nodeKey(route, node == gateStop && gateFirst != null ? gateFirst : node);
        awaitRemembered = List.of();
        awaitBat = null;
        actionFromTick = AwaitEvents.now();
        int carry = carryFrom;
        carryFrom = Integer.MAX_VALUE;
        nodeCarry = carry;
        if (!awaitPhaseDone && node.awaitCondition != RouteNode.AwaitCondition.DELAY) {
            // killer560, 2026-10-14: "if it remembers I already got that secret or that bat then it will not wait for
            // the await before doing that action". Met earlier this run: met now. First visit: a secret he already got
            // beside this node before the route started, and no other node's await used, counts toward it.
            if (RouteRunMemory.metThisRun(awaitNodeKey)) {
                LOGGER.info("[AutoRoutes] Node #{} {}: await already met earlier this run - secrets met from memory, "
                        + "not waiting", route.indexOf(node) + 1, node.type);
                awaitPhaseDone = true;
            } else {
                Vec3 nodeAt = RouteCoords.toReal(frame, node.relativePos());
                java.util.Set<String> window = AwaitEvents.windowSecrets();
                List<RouteRunMemory.Got> remembered = new ArrayList<>(RouteRunMemory.unclaimedNear(nodeAt,
                        AwaitEvents.beganAt(), window));
                for (RouteRunMemory.Got g : remembered) {
                    LOGGER.info("[AutoRoutes] Node #{} {}: await counts {} - already got this run", route.indexOf(node) + 1,
                            node.type, g.what());
                }
                if (carry != Integer.MAX_VALUE) {
                    // His secret taken while the node before this one was still acting - the item Hypixel's pickup
                    // packet hands him in the same batch as the warp's landing, or Secret Aura's click on the landing
                    // tick, or while it acted - arrives before this node's window opens. It is this node's.
                    java.util.Set<String> seen = new java.util.HashSet<>(window);
                    remembered.forEach(g -> seen.add(g.key()));
                    for (RouteRunMemory.Got g : RouteRunMemory.unclaimedNearSince(nodeAt, carry, seen)) {
                        remembered.add(g);
                        LOGGER.info("[AutoRoutes] Node #{} {}: await counts {} - got {} tick(s) ago, while the node "
                                + "before it was still acting", route.indexOf(node) + 1, node.type,
                                g.what(), Math.max(0, AwaitEvents.now() - g.tick()));
                    }
                }
                // A Redstone Key spot in reach of this node that the key never spawned at: one secret prefilled for it
                // (killer560, 2026-10-18 - a room with two key spots needs an await at each, and the empty one used to
                // wait for a skull that was never there). KeySpots says how a spot is judged empty.
                if (node.awaitCondition == RouteNode.AwaitCondition.SECRET) {
                    for (BlockPos spot : KeySpots.emptyInReach(Minecraft.getInstance(), frame, nodeAt)) {
                        String what = "redstone key spot at " + spot.toShortString() + " (the key never spawned there)";
                        remembered.add(new RouteRunMemory.Got("keyspot " + spot.asLong(), Vec3.atCenterOf(spot),
                                AwaitEvents.now(), what));
                        LOGGER.info("[AutoRoutes] Node #{} {}: await prefilled 1 - {}", route.indexOf(node) + 1, node.type,
                                what);
                    }
                }
                if (batLeft != null && node.awaitCondition == RouteNode.AwaitCondition.SECRET) {
                    if (batLeft.pos().distanceTo(node.relativePos()) < 1
                            && window.stream().noneMatch(k -> k.startsWith("bat "))
                            && remembered.stream().noneMatch(g -> g.key().startsWith("bat "))) {
                        awaitBat = batLeft;
                    }
                    batLeft = null;
                }
                awaitRemembered = remembered;
                int already = AwaitEvents.secrets() + remembered.size();
                if (!remembered.isEmpty() && already >= Math.max(1, node.awaitAmount)) {
                    // killer560, 2026-10-18: a secret he already picked up satisfies the await now - the route moves on
                    // on the next tick (tickAwait), it does not wait for a second pickup. Logged so the log shows it.
                    LOGGER.info("[AutoRoutes] Node #{} {}: await satisfied at once by {}/{} already-collected secret(s) - "
                            + "not waiting for another", route.indexOf(node) + 1, node.type, already,
                            Math.max(1, node.awaitAmount));
                }
            }
        }
        awaitHeld = !awaitPhaseDone;
        nodeActed = false;
        breakerQueue = new ArrayList<>();
        breakerSent.clear();
        breakerSentAt.clear();
        breakerSentSeq.clear();
        boomRetries = 0;
        breakerObsidian.clear();
        obsidianDigPos = null;
        breakerReady = false;
        breakerWaitTicks = 0;
        breakerWaitSaid = false;
        hopIndex = -1;
        liveHops = null;
        replanPending = 0;
        replansThisPair = 0;
        replanStamp++;
        if (trapWalk) {
            TrapWalk.cancel("another node fired");
        }
        trapWalk = false;
        // The last warp's landing and aim belong to that warp. Left over, checkCorrections measured a packet during
        // this node's await from them - in killer560's 2026-10-07 log from the landing of #6 of a run stopped two
        // minutes earlier, "47.4 from its landing" - and let the start node go (see checkCorrections).
        warpLanding = null;
        warpTarget = null;
        warpSpot = null;
        warpAimFrom = null;
        lineWaitTicks = 0;
        lineWaitBlock = null;
        useBorderHoldSinceMs = -1;
        jumpsDone = 0;
        landingConfirmed = false;
        planAsked = false;
        planOutcome = null;
        blockWaitTicks = 0;
        blockWaitSaid = false;
        boomTarget = null;
        boomPlanned = null;
        boomPlannedFace = null;
        boomPlannedHit = null;
        boomBefore.clear();
        CRYPT_HAND.forget();
        releaseUse(Minecraft.getInstance());
        awaitWaitWarned = false;
        idleTicks = 0;
        idleSaid = false;
        BlockPos traceAt = traceTarget(node);
        RouteTrace.start(traceIndex(node), node.type, self.position(), traceAt, blockName(traceAt), traceAwait(node));
        // The node acts NOW, on the tick it fired - not on the next tick's pass through tick(). Waiting for that pass
        // was one of the dead ticks in his 2026-10-04 log (an etherwarp took 3-4 ticks from "begins" to the use).
        Minecraft client = Minecraft.getInstance();
        try {
            tickAction(client, self);
        } catch (Exception e) {
            LOGGER.error("[AutoRoutes] Playback error on node {}'s firing tick (step {})", nodeTag(node), step, e);
            stop("internal error (see log)");
        }
    }

    // ------------------------------------------------------------------------------------------- trace (RouteTrace)

    /** The await-waiting WARN was said for the node acting now (once per node). */
    private static boolean awaitWaitWarned;
    /** Ticks a path-less route has stood with no node firing, and whether that gap was said. */
    private static int idleTicks;
    private static boolean idleSaid;
    /** A path-less route idle this long (he stands in no next node's ring) says where the next node is, once. */
    private static final int IDLE_SAY_TICKS = 60;
    /** An await waiting this long says what it has counted, once (a WARN: the route has gone nowhere for 10 s). */
    private static final long AWAIT_WARN_MS = 10_000L;

    private static int traceIndex(RouteNode node) {
        return route == null || node == null ? 0 : route.indexOf(node) + 1;
    }

    /** The block a node aims at: the block its recorded landing stands on, else the block under the node itself. */
    private static BlockPos traceTarget(RouteNode node) {
        if (frame == null || node == null) {
            return null;
        }
        if (node.hasLanding) {
            return landingBlock(RouteCoords.toReal(frame, node.landingX, node.landingY, node.landingZ));
        }
        Vec3 at = RouteCoords.toReal(frame, node.relativePos());
        return BlockPos.containing(at.x, at.y - 0.5, at.z);
    }

    private static String blockName(BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        if (pos == null || client.level == null || !client.level.isLoaded(pos)) {
            return null;
        }
        return client.level.getBlockState(pos).getBlock().getName().getString();
    }

    private static String traceAwait(RouteNode node) {
        if (!node.awaitEnabled) {
            return "none";
        }
        // "1 secret", never "secret 1": AwaitEvents' own count lines read "await secret 1: ..." and log readers (the
        // testkit included) find them by that text.
        return Math.max(1, node.awaitAmount) + " "
                + (node.awaitCondition == null ? "?" : node.awaitCondition.name().toLowerCase(Locale.ROOT));
    }

    private static void finishAction() {
        RouteNode finished = activeNode;
        if (!chainRefire.isEmpty()) {
            firedInRun.addAll(chainRefire); // the broken chain's last warp landed after all: nothing of it goes again
            chainRefire = List.of();
        }
        if (finished != null && (finished.type == RouteNode.Type.USE_ITEM || finished.type == RouteNode.Type.COMMAND)) {
            ownTeleportUntil = execTicks + OWN_TELEPORT_GRACE_TICKS; // its teleport, if it has one, may still be coming
        } else if (finished != null && (finished.type == RouteNode.Type.ETHERWARP
                || (finished.type == RouteNode.Type.PATH && !trapWalk))) {
            ownTeleportUntil = Math.max(ownTeleportUntil, execTicks + 3); // a late duplicate of the landing packet
        }
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        // Release the camera as soon as the node is done. Without this a path-less route (nodes
        // only, no recorded walk) kept pulling the view back to the finished node's yaw every frame while
        // the player tried to walk to the next one themselves (2026-09-16 review).
        RouteRotation.clear();
        activeNode = null;
        step = null;
        // The next node's await counts what this node's window got (everything since it opened: his pickups while this
        // node acted, Hypixel's pickup packet in the same batch as a warp's landing, a secret taken while the node waited)
        // that no met await used - plus whatever the node before it carried, if that is older. Anything a met await used
        // is claimed (RouteRunMemory.met) and never counted twice. The old bound (the last CARRY_TICKS before this finish)
        // let a secret taken early in a long action fall out, and the next await sat waiting for it (2026-10-18).
        carryFrom = Math.min(AwaitEvents.windowStart(), nodeCarry);
        nodeCarry = Integer.MAX_VALUE;
        AwaitEvents.window(Minecraft.getInstance());
        boolean landed = landingConfirmed;
        landingConfirmed = false;
        bestTargetDistance = Double.MAX_VALUE;
        noProgressTicks = 0;
        if (!stackQueue.isEmpty()) {
            planSneak(finished);
            settleAfter(landed, cfg);
            logFinished(finished, landed);
            return; // the rest of the stack first - tick() begins the next node after the settle
        }
        // The stack is done: the route moves on from the trigger's place, past anything already fired this run.
        int at = stackTrigger == null ? -1 : ordered.indexOf(stackTrigger);
        nextNode = (at >= 0 ? at : nextNode) + 1;
        while (nextNode < ordered.size() && firedInRun.contains(ordered.get(nextNode))) {
            nextNode++;
        }
        stackTrigger = null;
        planSneak(finished);
        if (gateLaterNow()) {
            planSneak(finished);
        }
        settleAfter(landed, cfg);
        logFinished(finished, landed);
        if (nothingFollows()) {
            LOGGER.info("[AutoRoutes] nothing follows node {} - the route completes now (no interact delay)",
                    nodeTag(finished));
            // killer560, 2026-10-15: "it needs to predict when it is going to finish auto routing a room that way the very
            // next tick it starts etherwarping to the next room". The interact delay is the wait before the NEXT node; with
            // none, the route is over now - it used to complete only after that delay and a tick of walk step, and Auto
            // Secret's next warp waited for it.
            settleTicks = 0;
            chainAfterLanding = false;
            complete();
        }
    }

    /** One line per finished node: how long it took, what comes next, and the wait before it (logging only). */
    private static void logFinished(RouteNode finished, boolean landed) {
        if (finished == null) {
            return;
        }
        LOGGER.info("[AutoRoutes] Node {} finished {} tick(s) after firing ({} after its await) | server-confirmed landing "
                        + "{} | next {}{} | settle {} tick(s) | chain same tick {} | {} stacked left | next in order {}/{}",
                nodeTag(finished), actionAge, actionAge - awaitDoneAge, landed, nodeTag(plannedNext),
                plannedNext == null ? "" : plannedInPlace ? " (fires where you stand)" : " (walk to it)", settleTicks,
                chainAfterLanding, stackQueue.size(), nextNode, ordered.size());
    }

    /**
     * Nothing is left for this run to fire after the node just finished: no stack, no node he landed in, no next node in
     * order, no held walk, and on a recorded route no walk left to the end of the path.
     */
    private static boolean nothingFollows() {
        if (!running || route == null || !stackQueue.isEmpty() || plannedNext != null || walkHoldYaw != null
                || nextNode < ordered.size()) {
            return false;
        }
        RoutePath path = route.path();
        return path.isEmpty() || cursor >= path.size() - 1;
    }

    /**
     * The wait before the next node. Etherwarp into etherwarp after a SERVER-confirmed landing: none - the next warp goes
     * on this same tick ({@link #chainAfterLanding}), so an unconditional chain runs at one warp per tick at zero ping
     * (killer560, 2026-10-06). Anything else - a landing followed by a boom, breaker, use or crypt, or any node after a
     * non-teleport - keeps the interact delay, as before: a breaker stacked on the landing tile and fired on the landing
     * tick itself sent its digs and the dedicated server broke nothing (62-argrim-play, 2026-10-06, not traced further),
     * while two ticks later, as before, it breaks them.
     */
    private static void settleAfter(boolean landed, AutoRoutesConfig cfg) {
        boolean warpNext = landed && plannedInPlace && plannedNext != null
                && (plannedNext.type == RouteNode.Type.ETHERWARP || plannedNext.type == RouteNode.Type.PATH);
        if (!cfg.isLegitMode()) {
            // killer560, 2026-10-19: "It never waits after a chest or after an item for any reason ... Zero delay ever."
            // The Interact Delay held every transition but warp-into-warp 2 ticks (494 times in his 2026-10-19 logs, 988
            // ticks), though every node already waits for the server's own answer before it finishes (a landing, the
            // broken blocks, the boom's change, the kill). The next node goes on this same tick when nothing acting on the
            // world has left this tick (one swap / use / dig set per tick), else on the next one. The old reason for it - a
            // breaker fired on a landing tick broke nothing on the dedicated server (62-argrim-play, 2026-10-06, never
            // traced) - is now covered where it can go wrong: the breaker digs again whatever is still standing a round
            // trip on (tickBreaker), and a boom that changed nothing digs once more before it calls the wall open.
            settleTicks = 0;
            chainAfterLanding = warpNext || quietThisTick();
            chainWhy = warpNext ? "server-confirmed landing" : "node done with nothing sent this tick";
            return;
        }
        chainAfterLanding = warpNext;
        chainWhy = "server-confirmed landing";
        settleTicks = warpNext ? 0 : cfg.getInteractDelayTicks();
        if (settleTicks > 0) {
            noteSecretGap("Interact Delay setting " + settleTicks + " tick(s) before the next node (legit mode)");
        }
    }

    /** Most nodes {@link #tick} starts in one tick after the one it was ticking finishes. */
    private static final int CHAIN_MAX = 8;
    /** Why the chain in {@link #tick} goes on this tick (for its log line). */
    private static String chainWhy = "";

    /**
     * After every node: does the route hold sneak until the next one ({@link #forceSneak})? The next node is the one
     * that will actually fire next - the rest of this stack; else, on a path-less route after a teleport the server
     * confirmed, the node he landed in (the landing re-fire's own pick, {@link #nodeLandedIn}); else the next node in
     * order. Of a stack, its first node to fire.
     * <ul>
     * <li>an ETHERWARP: held when it fires where he stands now (the same stack, the node he landed in, or the path
     * already at its sample) - set even if nothing was sneaking, so a boom before an etherwarp hands over a ready
     * sneak; and on a path-less route kept while he walks to it himself, if it was already held.</li>
     * <li>a WALK, UNSNEAK or USE_ITEM: let go now - the walk sprints, the unsneak says so, and a use must not be a
     * sneak-click. A CRYPT or BAT too, unless its Hyperion use can go sneaking ({@link #quickCrypt}) and a warp follows
     * at once.</li>
     * <li>anything else (boom, breaker, rotate, command): sneak does not change them, so a held sneak stays held
     * through them on a path-less route, ready for an etherwarp after; on a recorded route only if it fires in place
     * (the recording's own sneak flags drive the walk in between).</li>
     * <li>nothing left: let go; the route is about to complete.</li>
     * </ul>
     * Holding is just a held key: one input packet with shift down when it starts, nothing more until it ends.
     */
    private static void planSneak(RouteNode finished) {
        plannedNext = null;
        plannedInPlace = false;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || route == null || !running) {
            return;
        }
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        boolean pathless = route.path().isEmpty();
        java.util.Collection<RouteNode> ahead = stackQueue;
        boolean inPlace = !stackQueue.isEmpty();
        if (!inPlace) {
            boolean teleported = finished != null && teleportPacketSeen
                    && (finished.type == RouteNode.Type.ETHERWARP || finished.type == RouteNode.Type.PATH
                    || (finished.type == RouteNode.Type.USE_ITEM && finished.hasLanding));
            if (pathless && teleported) {
                RouteNode landedIn = nodeLandedIn(player, cfg, finished);
                if (landedIn != null) {
                    ahead = stackFor(landedIn);
                    inPlace = true;
                }
            }
            if (ahead.isEmpty() && nextNode < ordered.size()) {
                RouteNode n = ordered.get(nextNode);
                ahead = stackFor(n);
                inPlace = pathless
                        ? standsIn(n, RouteCoords.toReal(frame, n.relativePos()), player)
                        : n.pathIndex <= cursor;
            }
        }
        java.util.Iterator<RouteNode> it = ahead.iterator();
        RouteNode up = it.hasNext() ? it.next() : null;
        RouteNode then = it.hasNext() ? it.next() : null;
        plannedNext = up;
        plannedInPlace = inPlace;
        if (finished != null && (finished.type == RouteNode.Type.WALK || finished.type == RouteNode.Type.UNSNEAK)) {
            // They let go themselves, and a walk's held sprint must not be turned into a sneak. What comes next is still
            // planned above: without it a path-less run never said it waits for a walk and stood until Route Stall.
            return;
        }
        boolean was = forceSneak;
        if (up == null || unsneakAt == execTicks) {
            forceSneak = false; // nothing next, or an UNSNEAK node let go this tick
        } else {
            forceSneak = switch (up.type) {
                case ETHERWARP -> inPlace || (was && pathless);
                // A path pair in a trap room walks (tickTrapWalk): nothing to sneak for.
                case PATH -> !inTrapRoom() && (inPlace || (was && pathless));
                case WALK, UNSNEAK, USE_ITEM -> false;
                case CRYPT, BAT -> (inPlace || (was && pathless)) && warpsAtOnce(then)
                        && quickCrypt(up.type == RouteNode.Type.BAT ? cfg.getBatWeapon() : cfg.getCryptWeapon());
                default -> was && (pathless || inPlace);
            };
        }
        if (forceSneak) {
            unsneakAt = -1;
        }
        wantSneak = forceSneak;
        if (forceSneak != was) {
            LOGGER.info("[AutoRoutes] Sneak {} after node #{}: next is {}{}", forceSneak ? "held" : "released",
                    finished == null ? "?" : String.valueOf(route.indexOf(finished) + 1),
                    up == null ? "nothing" : "#" + (route.indexOf(up) + 1) + " " + up.type,
                    up == null ? "" : inPlace ? " (fires where you stand)" : " (you walk to it)");
        }
    }

    private static void tickAction(Minecraft client, LocalPlayer player) {
        RouteNode node = activeNode;
        if (TrapRun.leaving()) {
            return; // on his way out: the node he took the chest on ends with the route at the door
        }
        if (++stepTicks == 1) {
            stepLag = com.killer560.hub.util.ServerLag.mark();
        }
        actionAge++;
        if (!awaitPhaseDone) {
            // No sneak while it waits: he is collecting the secrets it waits for, and a sneaking right click with an
            // item in hand USES the item instead of opening the chest - with the etherwarp item the route just held,
            // that is a warp out of the room (found 2026-10-05, 96-ar-path). The sneak comes back with the action.
            // Except for an aura click the block takes crouched: standing him up for it costs the warp behind it a tick.
            // Bounded, so a click that has not gone by then is made standing. With nothing to click in reach the wait is
            // for a pickup, and the sneak stays too.
            wantSneak = forceSneak && warpsFirst(node) && awaitsSecretClick()
                    && (actionAge <= AWAIT_CROUCH_TICKS && com.killer560.hub.cheatutils.SecretAuraFeature.keepsCrouch(client)
                    || actionAge <= AWAIT_PICKUP_CROUCH_TICKS && keepsCrouchForPickup(client, player, node));
            // The node's own action (etherwarp, use, boom, ...) doesn't start until this clears - see
            // tickAwait, which is this gate for any node now that AWAIT isn't its own type any more. Once it
            // clears, the action starts in this same tick.
            tickAwait(client, player, node);
            boolean early = false;
            boolean skipped = false;
            if (!awaitPhaseDone && activeNode == node && (takeSkipClick(client) || (early = takeEarlySkip()))) {
                skipped = true;
                // killer560, 2026-10-06: "if I left click while on an await node then it should perform the teleport
                // even if it didn't grab a secret yet". The click is consumed here, at START_CLIENT_TICK, so vanilla's
                // handleKeybinds later this tick never sees it: no startAttack, no swing, no dig - the node's own
                // action (the warp) is the only thing that click sends.
                LOGGER.info("[AutoRoutes] Node #{} {}: left click{} skipped the await ({}/{} secrets) after {} tick(s)",
                        route.indexOf(node) + 1, node.type, early ? " (made while the route warped you here)" : "",
                        AwaitEvents.secrets() + awaitRemembered.size(), Math.max(1, node.awaitAmount), actionAge);
                awaitPhaseDone = true;
                actionFromTick = AwaitEvents.now();
                step = Step.PREP;
                stepTicks = 0;
            }
            if (!awaitPhaseDone || activeNode != node || TrapRun.leaving()) {
                return;
            }
            awaitDoneAge = actionAge;
            if (actionAge > 0) {
                LOGGER.info("[AutoRoutes] Node #{} {}: await held it {} tick(s)", route.indexOf(node) + 1, node.type,
                        actionAge);
            }
            if (!skipped) {
                startSecretGap(node);
            }
        }
        awaitHeld = false;
        // Begun over its low block for the wait: a boom or use is aimed from the node's own height, so he lands first.
        if (node.type != RouteNode.Type.PATH && node.type != RouteNode.Type.ETHERWARP && waitsForSecret(node)
                && !player.onGround() && !node.contains(frame, RouteCoords.toReal(frame, node.relativePos()),
                        AutoRoutesConfig.getInstance().getHeight(), feetBox(player))
                && landedIn(node, player.getBoundingBox())) {
            stepTicks = 0;
            return;
        }
        RouteBooms.Part without = step == Step.PREP && pilotBooms() ? com.killer560.hub.autosecret.AutoSecretFeature.withoutBooms(route.roomName()) : null;
        if (without != null && node.type != RouteNode.Type.BOOM && without.lost().contains(node)) {
            leaveOut(node);
            if (node == without.cut()) {
                stop(NO_BOOM_REST);
            } else {
                finishAction();
            }
            return;
        }
        switch (node.type) {
            case START, AWAIT -> {
                logActed(node, "");
                finishAction(); // a legacy AWAIT's wait already ran in tickAwait
            }
            case WALK -> {
                if (trapWalk) {
                    tickTrapWalk(client, player, node);
                    return;
                }
                // The one node that ends a held etherwarp sneak (killer560: "It should only uncrouch if it hits a
                // walk node"). Cleared before the player's tick, so this tick's input packet carries shift up.
                boolean wasSneaking = forceSneak;
                forceSneak = false;
                wantSneak = false;
                if (walksOut(player, node)) {
                    // Round the doorway's corner instead of along the nodes' lines, one of which swings wide past it.
                    trapWalk = true;
                    trapExit = false;
                    walkOutByDoor(client, player, "Walk #" + (route.indexOf(node) + 1) + " in " + frame.roomName());
                    step = Step.DO;
                    stepTicks = 0;
                    tickTrapWalk(client, player, node);
                    return;
                }
                // A recorded route's walking is the path's job, so there a walk node is just a marker. On a
                // path-less (/ar add) route it is the sprint.
                if (route.path().isEmpty()) {
                    walkHoldYaw = RouteCoords.toRealYaw(frame, node.yaw);
                    walkHoldLastPos = null;
                    walkHoldStallTicks = 0;
                    walkHoldBody = inTrapRoom();
                    if (walkHoldBody) {
                        walkHoldYaw += offsetTurn(player, node);
                        // The body goes onto the walk now, before any key: this tick's move (and every one after it) is
                        // along the node's yaw from the first tick, the camera held where he had it (AP3's Freeze View).
                        float before = player.getYRot();
                        turnBody(player, before + Mth.wrapDegrees(walkHoldYaw - before), player.getXRot());
                        trapWalkTurns++;
                        LOGGER.info("[AutoRoutes] Node #{} WALK in a trap room: body turned {} -> {} before walking "
                                + "(camera held)", route.indexOf(node) + 1, String.format(Locale.US, "%.2f", before),
                                String.format(Locale.US, "%.2f", player.getYRot()));
                    }
                }
                logActed(node, (route.path().isEmpty() ? " (sprint starts this tick)" : "")
                        + (wasSneaking ? " (released the held sneak)" : ""));
                finishAction();
            }
            case UNSNEAK -> {
                // Cleared before the player's tick, so this tick's input packet already carries shift up. A warp right
                // behind it sneaks again from the next tick (tickWarp).
                unsneakAt = execTicks;
                forceSneak = false;
                wantSneak = false;
                com.killer560.hub.livemap.autoclear.ClearExecutor.dropSneak();
                logActed(node, "");
                finishAction();
            }
            case COMMAND -> {
                // Always allowed (killer560, 2026-10-04: "Remove the option for allow command nodes, those should
                // always be an option"). The old opt-in existed because a shared routes file can carry one; /ar add
                // cannot make a command node, so one only arrives by hand-editing or receiving the file.
                if (node.command != null && !node.command.isBlank()) {
                    String cmd = com.killer560.hub.util.OutgoingChat.sendable(node.command).trim();
                    // The first word only: the rest of a hand-written command is his and may be anything.
                    int sp = cmd.indexOf(' ');
                    LOGGER.info("[AutoRoutes] Node #{} COMMAND: sending {} \"{}\" ({} chars) at tick {}",
                            route.indexOf(node) + 1, cmd.startsWith("/") ? "command" : "chat line",
                            sp < 0 ? cmd : cmd.substring(0, sp) + " ...", cmd.length(), execTicks);
                    if (cmd.startsWith("/")) {
                        player.connection.sendCommand(cmd.substring(1));
                    } else {
                        player.connection.sendChat(cmd);
                    }
                } else {
                    LOGGER.info("[AutoRoutes] Node #{} COMMAND: no command text - nothing sent", route.indexOf(node) + 1);
                }
                logActed(node, "");
                finishAction();
            }
            case ROTATE -> tickRotate(node);
            case ETHERWARP -> tickEtherwarp(client, player, node);
            case PATH -> tickPath(client, player, node);
            case USE_ITEM -> tickUseItem(client, player, node);
            case CRYPT, BAT -> tickCrypt(client, player, node);
            case BOOM -> tickBoom(client, player, node);
            case DUNGEON_BREAKER -> tickBreaker(client, player, node);
            case JUMP -> tickJump(player, node);
            case ALIGN -> tickAlign(client, player, node);
        }
    }

    /** ALIGN nodes that finished on their point since launch - read by the testkit (96-ar-align). */
    private static int alignsDone;

    public static int alignsDone() {
        return alignsDone;
    }

    /**
     * An ALIGN node (killer560, 2026-10-20: "an align node that I can do W2 L2 on"): AP3's ALIGN, run by AP3's own code.
     * Walking into its W x L box fired it; {@code TrapWalk.beginAlign} then brings him to rest on the node's point (the
     * block center it was placed on) with Ap3Executor's camera-method align - the discrete planner's key combination each
     * tick, the body yaw turned at most ALIGN_YAW_STEP a tick, sprint off - and it is done when both axes are within the
     * AP3 Align Tolerance at rest, held the settle ticks. Nothing but that stop ends it (no fixed delay); AP3's Align
     * Timeout or standing past AP3's reach (4 + W/2 + L/2 from the point) refuses it, which stops the route and says why.
     * Keys go in through the input mixin like a trap walk's; nothing writes a position or a velocity.
     */
    private static void tickAlign(Minecraft client, LocalPlayer player, RouteNode node) {
        if (step == Step.PREP) {
            trapWalk = true; // TrapWalk is driving: stop() and the next node's beginAction cancel it
            forceSneak = false;
            wantSneak = false;
            endWalkHold();
            Vec3 to = RouteCoords.toReal(frame, node.relativePos());
            int rot = frame == null ? 0 : frame.rotation();
            TrapWalk.beginAlign(client, player, to, node.halfRealX(rot), node.halfRealZ(rot),
                    "Align #" + (route.indexOf(node) + 1) + " (W" + RouteNode.fmtSize(node.alignWidth) + " L"
                            + RouteNode.fmtSize(node.alignLength) + ") in " + frame.roomName());
            logActed(node, String.format(Locale.US, " (aligning onto %.3f, %.3f from %.3f off)", to.x, to.z,
                    Math.hypot(to.x - player.getX(), to.z - player.getZ())));
            step = Step.DO;
            stepTicks = 0;
        }
        TrapWalk.Drive d = TrapWalk.tick(client, player);
        TrapWalk.Phase phase = TrapWalk.phase();
        if (phase == TrapWalk.Phase.REFUSED) {
            String why = TrapWalk.refusal();
            LOGGER.info("[AutoRoutes] Node #{} ALIGN: refused - {}", route.indexOf(node) + 1, why);
            AutoRoutesFeature.chatBad("Align #" + (route.indexOf(node) + 1) + ": " + why + ".");
            trapWalk = false;
            stop("align #" + (route.indexOf(node) + 1) + " " + why);
            return;
        }
        if (phase == TrapWalk.Phase.ARRIVED) {
            alignsDone++;
            LOGGER.info("[AutoRoutes] Node #{} ALIGN: on the point at ({}, {}) after {} tick(s)", route.indexOf(node) + 1,
                    String.format(Locale.US, "%.5f", player.getX()), String.format(Locale.US, "%.5f", player.getZ()),
                    actionAge);
            trapWalk = false;
            finishAction();
            return;
        }
        wantSneak = false;
        applyDrive(player, d);
    }

    /** Ticks a jump node waits for him to be on the ground before pressing anyway (a press in the air does nothing). */
    private static final int JUMP_GROUND_TIMEOUT = 20;
    /** Jump presses jump nodes have made since launch - read by the testkit (96-ar-662). */
    private static int jumpPresses;

    public static int jumpPresses() {
        return jumpPresses;
    }

    /** Jumps the active JUMP node has pressed so far; reset by {@link #beginAction}. */
    private static int jumpsDone;

    /**
     * A JUMP node (killer560, 2026-10-09; 2026-10-12: "That number is how many times it will jump"): {@link
     * RouteNode#jumpCount} presses of the jump key, each down for exactly one tick through the route's own input (the
     * input mixin installs {@link #drivenInput}, a discrete key press like every other route key) and let go the next.
     * Vanilla jumps on a tick the key is down and he is on the ground, so before each press it waits - pressing nothing -
     * until he is (after a jump, until he has landed), at most {@link #JUMP_GROUND_TIMEOUT} ticks per press. Done after
     * the last press is let go; the route carries on.
     */
    private static void tickJump(LocalPlayer player, RouteNode node) {
        int want = Math.max(RouteNode.MIN_JUMPS, Math.min(RouteNode.MAX_JUMPS, node.jumpCount));
        if (step == Step.PREP) {
            if (!player.onGround() && stepTicks <= JUMP_GROUND_TIMEOUT) {
                if (holdDue("jump-ground:", traceIndex(node))) {
                    logHold("jump-ground:", traceIndex(node), "node {} JUMP: jump {} of {} waits for the ground ({} of {} "
                            + "tick(s))", nodeTag(node), jumpsDone + 1, want, stepTicks, JUMP_GROUND_TIMEOUT);
                }
                return;
            }
            wantJump = true;
            jumpPresses++;
            jumpsDone++;
            if (jumpsDone == 1) {
                logActed(node, " (jump 1 of " + want + ")" + (player.onGround() ? ""
                        : " (not on the ground after " + JUMP_GROUND_TIMEOUT + " ticks)"));
            } else {
                LOGGER.info("[AutoRoutes] Node #{} JUMP: jump {} of {}{}", route.indexOf(node) + 1, jumpsDone, want,
                        player.onGround() ? "" : " (not on the ground after " + JUMP_GROUND_TIMEOUT + " ticks)");
            }
            step = Step.DO;
            stepTicks = 0;
            return;
        }
        // The tick after a press: clearMovement already let the key go before this ran.
        wantJump = false;
        if (jumpsDone < want) {
            step = Step.PREP; // the next press waits for him to land
            stepTicks = 0;
            return;
        }
        jumpCooldownUntil.put(node, System.currentTimeMillis() + JUMP_COOLDOWN_MS);
        LOGGER.info("[AutoRoutes] Node #{} JUMP: all {} jump(s) done {} tick(s) after firing - its tile will not arm for {} ms",
                route.indexOf(node) + 1, jumpsDone, actionAge, JUMP_COOLDOWN_MS);
        finishAction();
    }

    /**
     * killer560 (2026-10-14): "if i make a jump node with 1, then make it so it jumps once then times out for 3s before it
     * will trigger that node again. Right now it stops jumping but then falls right back onto the node." The jump itself
     * takes him out of the ring (0.1 high by default), and being in no node clears the latch and the finished flag, so
     * landing armed the node again. A finished JUMP node's tile does not arm for this long (real time), whatever the
     * latch says; the route it belongs to carries on at once.
     */
    static final long JUMP_COOLDOWN_MS = 3000;
    private static final java.util.Map<RouteNode, Long> jumpCooldownUntil = new java.util.IdentityHashMap<>();

    /** Milliseconds left on a jump cooldown covering {@code inside}'s tile (any finished jump node on it), or 0. */
    static long jumpCooldownLeft(RouteNode inside) {
        if (inside == null || jumpCooldownUntil.isEmpty()) {
            return 0;
        }
        long now = System.currentTimeMillis();
        long left = 0;
        java.util.Iterator<java.util.Map.Entry<RouteNode, Long>> it = jumpCooldownUntil.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<RouteNode, Long> e = it.next();
            long l = e.getValue() - now;
            if (l <= 0) {
                it.remove();
            } else if (e.getKey() == inside || e.getKey().sameTile(inside)) {
                left = Math.max(left, l);
            }
        }
        return left;
    }

    /** Read by the testkit (96-ar-jumpcd). */
    public static long jumpCooldownMs() {
        return JUMP_COOLDOWN_MS;
    }

    private static void tickRotate(RouteNode node) {
        if (step == Step.PREP) {
            LOGGER.info("[AutoRoutes] Node #{} ROTATE: turning to yaw {} pitch {} ({})", route.indexOf(node) + 1,
                    String.format(Locale.ROOT, "%.2f", RouteCoords.toRealYaw(frame, node.yaw)),
                    String.format(Locale.ROOT, "%.2f", node.pitch),
                    AutoRoutesConfig.getInstance().isLegitMode() ? "legit camera turn" : "obvious - nothing to turn");
            aimAt(node);
            step = Step.AIM;
            stepTicks = 0;
        }
        // !isActive() covers obvious mode, where aimAt() snaps and clears the controller instead of
        // running an approach - settled() is false forever in that case, so the node used to sit out the
        // whole AIM_TIMEOUT before moving on (2026-09-16 review). It now finishes on the tick it fired.
        if (!RouteRotation.isActive() || RouteRotation.settled(1.5f) || stepTicks > AIM_TIMEOUT) {
            if (RouteRotation.isActive() && !RouteRotation.settled(1.5f)) {
                LocalPlayer p = Minecraft.getInstance().player;
                RouteTrace.timeout(traceIndex(node), node.type.name(), "camera turn never settled within 1.5 degrees - "
                        + "going on anyway", stepTicks, p == null ? null : p.position());
            }
            logActed(node, RouteRotation.isActive() ? " (legit camera turn)" : "");
            finishAction();
        }
    }

    /**
     * The {@code awaitEnabled} modifier's own PREP/CONFIRM cycle - "wait for {@link RouteNode#awaitAmount}
     * secrets (or a delay) before this node fires", the old {@code AWAIT} node's behavior, now gating
     * whatever real action {@code node} is instead of being a node of its own (see {@link #tickAction}).
     * On success it clears {@link #awaitPhaseDone} and resets {@link #step}
     * so the node's own action starts fresh the very next tick, rather than finishing the node outright.
     */
    /**
     * A left click of his since the last tick, taken away from vanilla: every queued attack click is consumed and the
     * attack key let go, so {@code handleKeybinds} (later this same tick, javap 26.1.2 and 26.2) neither calls
     * {@code startAttack} for the click nor {@code continueAttack(true)} for the held button - no swing, no
     * START_DESTROY_BLOCK. The key stays up until he presses it again. Never under a screen: a click there is the
     * screen's, not an attack. A mob under the crosshair makes no difference (killer560, 2026-10-06: his left click
     * always skips the waiting node).
     * <p>
     * Only HIS clicks: the attack mapping's click count is raised by {@code KeyMapping.click}, which only the mouse and
     * keyboard handlers call for real input. Nothing in this mod clicks or holds the attack mapping - Breaker Aura,
     * Secret Aura, Auto Clear and the route's own nodes call {@code MultiPlayerGameMode} directly - so none of their
     * attacks or digs can reach this.
     */
    private static boolean takeSkipClick(Minecraft client) {
        if (McCompat.screen(client) != null) {
            return false;
        }
        boolean clicked = false;
        while (client.options.keyAttack.consumeClick()) {
            clicked = true;
        }
        if (clicked) {
            HeldKeys.press(client.options.keyAttack, false);
            LOGGER.info("[AutoRoutes] your left click taken from vanilla at tick {} (node {}, step {}, {} tick(s) in step)",
                    execTicks, nodeTag(activeNode), step, stepTicks);
        }
        return clicked;
    }

    /**
     * The route is moving him by teleport from one node to the next, so a left click of his has nothing else to do:
     * an etherwarp or path node whose use went out (in flight, or flying its hops), or the settle / stack between two
     * nodes. Not between nodes of a path-less route he walks himself - there a left click may be at a mob.
     */
    private static boolean teleportingBetweenAwaits() {
        if (!running) {
            return false;
        }
        if (activeNode != null) {
            return awaitPhaseDone && nodeActed
                    && (activeNode.type == RouteNode.Type.ETHERWARP || activeNode.type == RouteNode.Type.PATH);
        }
        return settleTicks > 0 || !stackQueue.isEmpty() || chainAfterLanding;
    }

    /**
     * The warp under way is waiting rather than in flight, so his left click is its trigger, taken by {@link #tickWarp}
     * (killer560, 2026-10-19: "left-clicking a node that is waiting for something does not make it go off" - his clicks
     * while Slime #9's warp sat 60 ticks with no landing were all held for an await that never came). Waiting = held
     * before the use (landing block missing, a breaker pick or a new block in its line), or the use went out a round
     * trip ago and no teleport has come.
     */
    private static boolean warpClickReleases() {
        RouteNode n = activeNode;
        if (!running || n == null || !awaitPhaseDone
                || (n.type != RouteNode.Type.ETHERWARP && n.type != RouteNode.Type.PATH)) {
            return false;
        }
        if (step == Step.AIM) {
            return blockWaitTicks > 0 || pickWaitBlock != null || lineWaitTicks > 0 || warpAimHoldTicks > 0;
        }
        return step == Step.CONFIRM && !teleportPacketSeen && stepTicks > warpRoundTripTicks();
    }

    /** A round trip for a warp's use, in ticks: the eaten-use retry wait plus any server stall. */
    private static int warpRoundTripTicks() {
        return com.killer560.hub.util.RightClick.eatenRetryTicks() + serverLagTicks();
    }

    /** His left click (or a bounded hold's limit) let the warp under way past what held it; logged at INFO. */
    private static void forceWarpPastHold(RouteNode node, String held, int heldTicks, boolean byClick) {
        warpForced = true;
        LOGGER.info("[AutoRoutes] {} on node #{} {}: released its wait ({}, {} tick(s)) - warping now",
                byClick ? "Left click" : "Time limit", route.indexOf(node) + 1, node.type, held, heldTicks);
        blockWaitTicks = 0;
        blockWaitSaid = false;
        pickWaitBlock = null;
        pickHeldTicks = 0;
        lineWaitTicks = 0;
        lineWaitBlock = null;
    }

    /**
     * {@link #refireHoldAt}: true while the node he stands in is held after a warp from here never landed. Moving off the
     * spot or a left click lets it fire again (both logged at INFO).
     */
    private static boolean refireHeld(Minecraft client, LocalPlayer player, RouteNode node) {
        if (refireHoldAt == null) {
            return false;
        }
        double moved = player.position().distanceTo(refireHoldAt);
        if (moved > 0.5) {
            LOGGER.info("[AutoRoutes] Node #{} {}: hold after the unlanded warp cleared - you moved {} blocks",
                    route.indexOf(node) + 1, node.type, String.format(Locale.US, "%.2f", moved));
            refireHoldAt = null;
            return false;
        }
        if (takeSkipClick(client)) {
            LOGGER.info("[AutoRoutes] Left click on node #{} {}: released the hold after the unlanded warp - firing it "
                    + "again", route.indexOf(node) + 1, node.type);
            refireHoldAt = null;
            return false;
        }
        if (!refireHoldSaid) {
            refireHoldSaid = true;
            LOGGER.info("[AutoRoutes] Node #{} {}: held - its warp from here never landed; left click fires it again, "
                    + "or move off the spot", route.indexOf(node) + 1, node.type);
            AutoRoutesFeature.note(ModChat.text("Node #" + (route.indexOf(node) + 1)),
                    ModChat.dim(" held: its etherwarp never landed. Left click to fire it again."));
        }
        return true;
    }

    /** A left click held by {@link #tick} while the route warped him here, at most {@link #EARLY_SKIP_TICKS} old:
     *  true once, and it is used up. */
    private static boolean takeEarlySkip() {
        if (execTicks - earlySkipClickAt > EARLY_SKIP_TICKS) {
            return false;
        }
        LOGGER.info("[AutoRoutes] the left click held {} tick(s) ago is used now (node {})", execTicks - earlySkipClickAt,
                nodeTag(activeNode));
        earlySkipClickAt = Long.MIN_VALUE / 2;
        return true;
    }

    /** The active node waits on secrets, a block click went out this tick, the count now meets its await, and its
     *  action is an etherwarp (a warp node, or the first of a saved path pair): its sneak may go in this tick. */
    private static boolean sneakAheadOfMetAwait() {
        RouteNode n = activeNode;
        return n != null && n.awaitEnabled && !awaitPhaseDone && n.awaitCondition != RouteNode.AwaitCondition.DELAY
                && warpsFirst(n)
                && "use_item_on".equals(com.killer560.hub.util.HotbarSelect.orderConflict())
                && AwaitEvents.secrets() + awaitRemembered.size() >= Math.max(1, n.awaitAmount);
    }

    /** The node's action starts with an etherwarp. */
    private static boolean warpsFirst(RouteNode n) {
        return n.type == RouteNode.Type.ETHERWARP || n.type == RouteNode.Type.PATH && !n.pathHops.isEmpty();
    }

    /** Ticks into an await that the sneak is kept for an aura click. */
    private static final int AWAIT_CROUCH_TICKS = 6;
    private static final int AWAIT_PICKUP_CROUCH_TICKS = 60;
    /** Further than any secret click reaches, from the eye. */
    private static final int CLICKABLE_SCAN = 6;

    /** Awaits this route kept crouched with nothing to click, ticks - read by the testkit. */
    private static int pickupCrouchTicks;

    public static int pickupCrouchTicks() {
        return pickupCrouchTicks;
    }

    /**
     * A secret wait with no unclicked secret block near is for a pickup or a bat: a sneaking use has nothing to spoil, and
     * the warp behind it needs no two ticks of crouching again. An item only a standing body reaches lets the sneak up.
     */
    private static boolean keepsCrouchForPickup(Minecraft client, LocalPlayer player, RouteNode node) {
        if (node.awaitCondition == RouteNode.AwaitCondition.DELAY || !player.getLastSentInput().shift()
                || !com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().isSecretAuraEnabled()) {
            return false;
        }
        net.minecraft.world.phys.AABB reaches = player.getBoundingBox().inflate(1, 0.5, 1);
        if (!client.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                reaches.expandTowards(0, 0.3, 0), e -> !e.getBoundingBox().intersects(reaches)).isEmpty()) {
            return false;
        }
        BlockPos eye = BlockPos.containing(player.getEyePosition());
        for (BlockPos pos : BlockPos.betweenClosed(eye.offset(-CLICKABLE_SCAN, -CLICKABLE_SCAN, -CLICKABLE_SCAN),
                eye.offset(CLICKABLE_SCAN, CLICKABLE_SCAN, CLICKABLE_SCAN))) {
            if (com.killer560.hub.dungeonbreaker.BreakerGuard.isSecretBlock(client.level, pos)
                    && !com.killer560.hub.cheatutils.SecretAuraFeature.isDone(pos)
                    && !com.killer560.hub.cheatutils.SecretAuraFeature.clickPending(pos)) {
                return false;
            }
        }
        pickupCrouchTicks++;
        return true;
    }

    /** A secret taken early is waited for this long: its own node comes later. */
    private static final long GATE_SECRET_MS = 750L;

    private static void tickAwait(Minecraft client, LocalPlayer player, RouteNode node) {
        boolean delay = node.awaitCondition == RouteNode.AwaitCondition.DELAY;
        boolean waitBegins = step == Step.PREP;
        if (waitBegins) {
            awaitStartMs = System.currentTimeMillis();
            awaitLag = com.killer560.hub.util.ServerLag.mark();
            awaitLogSecond = 0;
            awaitGaveUpBase = com.killer560.hub.cheatutils.SecretAuraFeature.gaveUpCount();
            awaitItemSpots = null;
            awaitHeldTicks = 0;
            awaitChestTicks = 0;
            awaitChestShown = 0;
            step = Step.CONFIRM;
            LOGGER.info("[AutoRoutes] secret wait start: node #{} {} waits for {} {} (window {} so far, {} remembered{}) - "
                            + "counts your chest/lever/skull clicks, your item pickups, a secret bat appearing within {} "
                            + "or killed by you, your mimic; a left click skips it", route.indexOf(node) + 1, node.type,
                    delay ? node.awaitAmount + " ms" : String.valueOf(Math.max(1, node.awaitAmount)),
                    delay ? "delay" : "secret(s)", AwaitEvents.secrets(), awaitRemembered.size(),
                    awaitRemembered.isEmpty() ? "" : ": " + awaitRemembered.stream().map(RouteRunMemory.Got::what).toList(),
                    AwaitEvents.BAT_SPAWN_RANGE);
        }
        boolean done;
        if (delay) {
            done = System.currentTimeMillis() - awaitStartMs >= node.awaitAmount;
        } else {
            // Only what HE did since the previous node finished counts (AwaitEvents): his clicks on secret blocks, his
            // pickups, a secret bat appearing next to him, a mimic of his dying. Never a crypt - that is a crypt
            // node's own count. The room's "x/y Secrets" bar is not read: a teammate's secret raises it too.
            int have = AwaitEvents.secrets() + awaitRemembered.size();
            // Counting the lost bat ahead of a lever still to pull left a gate shut and the route held at it for good.
            if (awaitBat != null && have + 1 == Math.max(1, node.awaitAmount)
                    && (System.currentTimeMillis() - awaitStartMs >= AWAIT_BAT_HOLD_TICKS * 50L
                    || com.killer560.hub.cheatutils.SecretAuraFeature.unclickedForRouteAwait(client) == null)) {
                LOGGER.info("[AutoRoutes] Node #{} {}: await counts {}", route.indexOf(node) + 1, node.type,
                        awaitBat.what());
                awaitRemembered = new ArrayList<>(awaitRemembered);
                awaitRemembered.add(awaitBat);
                awaitBat = null;
                have++;
            }
            done = have >= Math.max(1, node.awaitAmount);
            BlockPos chest = done ? chestOfAwait(client, node) : null;
            if (chest != null) {
                // Met by something else (its bat, an item) with the chest this wait is for not taken yet.
                if (awaitChestTicks++ == 0) {
                    LOGGER.info("[AutoRoutes] Node #{} {}: await {}/{} met, but not by its chest at {} - waiting for the chest's "
                            + "click", route.indexOf(node) + 1, node.type, have, Math.max(1, node.awaitAmount), chest.toShortString());
                }
                done = false;
            }
            if (done && awaitHeldTicks < AWAIT_CLICK_HOLD_TICKS && batMakesCount(node.awaitAmount)
                    && com.killer560.hub.cheatutils.SecretAuraFeature.takingForRouteAwait(client) != null) {
                // Met by a bat while Secret Aura has a secret picked in reach: its click goes first (bounded).
                awaitHeldTicks++;
                if (awaitHeldTicks == 1) {
                    LOGGER.info("[AutoRoutes] Node #{} {}: await met only with a bat while Secret Aura has a secret in reach - "
                            + "holding up to {} tick(s) for its click", route.indexOf(node) + 1, node.type,
                            AWAIT_CLICK_HOLD_TICKS);
                }
                done = false;
            }
            if (done && awaitHeldTicks < AWAIT_CLICK_HOLD_TICKS && anItemCounted()
                    && com.killer560.hub.cheatutils.SecretAuraFeature.takingKeyForRouteAwait(client) != null) {
                // An item met it with a loose Redstone Key still in reach: leaving now leaves the key and its chest.
                if (awaitHeldTicks++ == 0) {
                    LOGGER.info("[AutoRoutes] Node #{} {}: await met by an item with a Redstone Key in reach - holding up "
                            + "to {} tick(s) for its click", route.indexOf(node) + 1, node.type, AWAIT_CLICK_HOLD_TICKS);
                }
                done = false;
            }
            if (done) {
                LOGGER.info("[AutoRoutes] Node #{} {}: await {}/{} secrets met{}", route.indexOf(node) + 1, node.type,
                        have, Math.max(1, node.awaitAmount), awaitRemembered.isEmpty() ? ""
                                : " (" + awaitRemembered.size() + " remembered from earlier this run)");
                RouteTrace.awaitMet(traceIndex(node), node.type, have, Math.max(1, node.awaitAmount),
                        awaitRemembered.size(), (int) ((System.currentTimeMillis() - awaitStartMs) / 50L));
                java.util.Set<String> used = AwaitEvents.windowSecrets();
                // The held key click met it: the item is the next wait's.
                boolean keyTaken = awaitHeldTicks > 0 && used.stream().anyMatch(k -> k.startsWith("keypickup "));
                for (RouteRunMemory.Got g : awaitRemembered) {
                    used.add(g.key());
                }
                if (awaitHeldTicks > 0 || awaitChestTicks > 0) {
                    // Held clicks that meet it alone are claimed alone: the bat stays for a later node that waits for it.
                    if (!batMakesCount(node.awaitAmount) && used.removeIf(k -> k.startsWith("bat "))) {
                        LOGGER.info("[AutoRoutes] the held click met this await - the bat's credit is left for a later node");
                    }
                    awaitHeldTicks = 0;
                    awaitChestTicks = 0;
                }
                if (keyTaken) {
                    used.removeIf(k -> k.startsWith("item "));
                }
                RouteRunMemory.met(awaitNodeKey, used);
            } else if (refusedClickLetGo(client, node, have)) {
                // Let go uncounted: no RouteRunMemory.met, nothing claimed - the secret stays not collected.
                done = true;
            } else if (nothingInReachLetGo(client, player, node, have, System.currentTimeMillis() - awaitStartMs)) {
                done = true;
            } else if (node == gateStop && System.currentTimeMillis() - awaitStartMs > GATE_SECRET_MS) {
                LOGGER.info("[AutoRoutes] the secret taken while a gate fell was not registered - left for its own node");
                done = true;
            }
            long waitedMs = System.currentTimeMillis() - awaitStartMs;
            if (!done && waitedMs / 1000L > awaitLogSecond) {
                // Once a second while it waits: what it has, what it needs, and where he is (killer560, 2026-10-19:
                // "add a ton of loggers so it can find the cause" of Auto Routes sticking on secrets).
                awaitLogSecond = (int) (waitedMs / 1000L);
                LOGGER.info("[AutoRoutes] secret wait: node #{} {} still waiting {}/{} after {} tick(s) | window since tick "
                                + "{}: {} | remembered: {} | player {} | screen {} | stays: not enough secrets of yours "
                                + "seen yet", route.indexOf(node) + 1, node.type, have, Math.max(1, node.awaitAmount),
                        waitedMs / 50L, AwaitEvents.windowStart(), AwaitEvents.windowSecrets(),
                        awaitRemembered.stream().map(RouteRunMemory.Got::what).toList(),
                        String.format(Locale.US, "%.2f, %.2f, %.2f", player.getX(), player.getY(), player.getZ()),
                        com.killer560.hub.compat.McCompat.screen(client) == null ? "none"
                                : com.killer560.hub.compat.McCompat.screen(client).getClass().getSimpleName());
            }
            if (!done && !awaitWaitWarned && System.currentTimeMillis() - awaitStartMs >= AWAIT_WARN_MS) {
                awaitWaitWarned = true;
                RouteTrace.awaitWaiting(traceIndex(node), node.type, node.awaitCondition == null ? "?"
                                : node.awaitCondition.name().toLowerCase(Locale.ROOT), have, Math.max(1, node.awaitAmount),
                        awaitRemembered.size(), (int) ((System.currentTimeMillis() - awaitStartMs) / 1000L), player.position());
            }
        }
        if (done) {
            if (delay) {
                LOGGER.info("[AutoRoutes] Node #{} {}: await delay of {} ms over ({} ms waited) - acting now",
                        route.indexOf(node) + 1, node.type, node.awaitAmount, System.currentTimeMillis() - awaitStartMs);
            }
            awaitPhaseDone = true;
            actionFromTick = AwaitEvents.now();
            step = Step.PREP;
            stepTicks = 0;
            if (TrapRun.toChest()) {
                TrapRun.leave(client.player);
                LOGGER.info("[AutoRoutes] trap run: the chest is taken - on out from {}", fmt(client.player.position()));
            }
        } else if (waitBegins && awaitsSecretClick() && !com.killer560.hub.util.HotbarSelect.swapWouldFlag()
                && !Activities.isRunning("blinkcharge")) {
            com.killer560.hub.cheatutils.SecretAuraFeature.clickOnLanding(client);
        }
    }

    /** When an empty-hand use node began holding its click for the world border to lift (ms), or -1. */
    private static long useBorderHoldSinceMs = -1;
    /** An await of this route run was let go on a refused click: its completion does not mark the room fully secreted. */
    private static boolean secretLeftThisRun;
    /** Ticks a met await waits for Secret Aura's click (met with a bat, or by an item beside a Redstone Key), and how
     *  long this await has waited. */
    static final int AWAIT_CLICK_HOLD_TICKS = 5;
    private static int awaitHeldTicks;
    /** Ticks a met await has waited for its own chest ({@link #chestOfAwait}), and for how many of them the chest was there. */
    private static int awaitChestTicks;
    private static int awaitChestShown;

    /**
     * The chest {@code node}'s wait is there for while something else has met it, or null: in Secret Aura's reach, not taken,
     * and in reach of no other wait of this route that is still to come. A hidden one is waited for only as long as a chest
     * takes to appear, one that shows for {@link #AWAIT_CLICK_HOLD_TICKS}.
     */
    private static BlockPos chestOfAwait(Minecraft client, RouteNode node) {
        if (AwaitEvents.windowSecrets().stream().anyMatch(RouteExecutor::isChestKey)
                || awaitRemembered.stream().anyMatch(g -> isChestKey(g.key()))) {
            return null;
        }
        BlockPos at = com.killer560.hub.cheatutils.SecretAuraFeature.chestToCome(client, pos ->
                !RouteRunMemory.gotNear("block", Vec3.atCenterOf(pos), 0.5) && !laterWaitReaches(node, pos));
        if (at == null || roomSecretsAllFound()) {
            return null;
        }
        boolean waits = client.level.getBlockState(at).isAir()
                ? (System.currentTimeMillis() - awaitStartMs) / 50L < com.killer560.hub.autosecret.SecretSpots.itemAppearTicks()
                : awaitChestShown++ < AWAIT_CLICK_HOLD_TICKS;
        return waits ? at : null;
    }

    private static boolean isChestKey(String key) {
        return key.startsWith("block ")
                && com.killer560.hub.cheatutils.SecretAuraFeature.isChestSpot(BlockPos.of(Long.parseLong(key.substring(6))));
    }

    private static boolean laterWaitReaches(RouteNode node, BlockPos chest) {
        double range = com.killer560.hub.cheatutils.CheatUtilsConfig.clickRange(
                com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().getAuraRange());
        for (RouteNode n : route.nodes()) {
            if (n != node && waitsForSecret(n) && !RouteRunMemory.metThisRun(RouteRunMemory.nodeKey(route, n))
                    && com.killer560.hub.util.BlockHits.boxDistanceSq(RouteCoords.toReal(frame, n.relativePos())
                    .add(0, 1.62, 0), chest) <= range * range) {
                return true;
            }
        }
        return false;
    }

    /** The action bar counts the room's secrets all found: a chest still missing was a teammate's. */
    private static boolean roomSecretsAllFound() {
        com.killer560.hub.roomdatabase.RoomEntry e = com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(route.roomName());
        return e != null && e.secrets > 0 && com.killer560.hub.livemap.LiveMapFeature.barSecrets(e.name) >= e.secrets;
    }

    /** Whether the open await (this window and remembered) reaches {@code amount} only by counting a secret bat. */
    private static boolean batMakesCount(int amount) {
        java.util.Set<String> all = new java.util.HashSet<>(AwaitEvents.windowSecrets());
        awaitRemembered.forEach(r -> all.add(r.key()));
        return all.removeIf(k -> k.startsWith("bat ")) && all.size() < Math.max(1, amount);
    }
    private static boolean anItemCounted() {
        return AwaitEvents.windowSecrets().stream().anyMatch(k -> k.startsWith("item "))
                || awaitRemembered.stream().anyMatch(r -> r.key().startsWith("item "));
    }
    /** Secret Aura's give-up count when the active await began (its give-ups since are this await's). */
    private static int awaitGaveUpBase;
    /** His own refused secret clicks (no Secret Aura retry coming) after which a waiting await lets go. */
    static final int REFUSED_CLICKS_LET_GO = 3;
    /** Blocks round him an item secret of the room's database is taken as this await's. */
    private static final double AWAIT_ITEM_RANGE = 6.0;
    /** For the testkit: treat the route as driven by Auto Secret (a sim arena has no dungeon for it to run in). */
    private static boolean autoSecretDrivesForTest;
    /** For the testkit: the room database's item secrets (an arena has none); null reads the real ones. */
    private static List<BlockPos> itemSecretsForTest;
    /** Set by {@link #itemLetGo}: an item secret by him may still appear or be on its way, so the await keeps waiting. */
    private static boolean awaitItemPending;
    /** Set by {@link #itemLetGo}: an item secret lies in reach and his full inventory will not take it. */
    private static boolean awaitItemFull;
    /** The room's item secrets near this await's stand not taken this run, read once per await (null: not read yet). */
    private static List<BlockPos> awaitItemSpots;
    /** Those of {@link #awaitItemSpots} an item has lain at during this await: gone from there, it is not coming back. */
    private static final java.util.Set<BlockPos> awaitItemSeen = new java.util.HashSet<>();
    /** Items (entity ids) an await outwaited in the Magnetic Talisman's box: a go-back does not wait for them again. */
    private static final it.unimi.dsi.fastutil.ints.IntOpenHashSet itemsLeft = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    public static void autoSecretDrivesForTest(boolean on) { autoSecretDrivesForTest = on; }
    public static void itemSecretsForTest(List<BlockPos> spots) { itemSecretsForTest = spots; }

    /**
     * An await only he can meet, while Auto Secret drives and he is not going to: Deathmite #3 (his 11-15 log, 15:24:26-38)
     * waited 0/1 for 243 ticks with no chest, lever or skull in Secret Aura's reach, no item on the ground and no bat, the
     * room still 0/6 on the action bar, until he pressed Escape. Checked every tick (awaitletgo-1203: his
     * 12-03 Pit #2 waited 41 ticks with nothing that could count; routes never wait): let go UNCOUNTED (nothing claimed, the room not marked secreted) only when
     * Secret Aura has nothing to take in reach and no item entity or bat is near. Never on a route he runs himself.
     */
    private static boolean nothingInReachLetGo(Minecraft client, LocalPlayer player, RouteNode node, int have, long waitedMs) {
        long ticks = waitedMs / 50L - com.killer560.hub.util.ServerLag.ticksSince(awaitLag);
        boolean driven = autoSecretDrivesForTest || Activities.isRunning("autosecret");
        // On a route he runs himself only a full inventory lets go: that item cannot come.
        if (TrapRun.toChest() || letGoTooSoon(ticks) || !driven && com.killer560.hub.util.PickupRoom.free(player) > 0) {
            return false;
        }
        String item = itemLetGo(client, player, ticks);
        if (item == null && awaitItemPending || !driven && !awaitItemFull) {
            return false;
        }
        if (com.killer560.hub.cheatutils.SecretAuraFeature.takingInReach(client) != null
                || com.killer560.hub.autosecret.SecretSpots.chestNotThereYet(client, ticks) != null) {
            return false;
        }
        if (com.killer560.hub.autosecret.SecretSpots.essenceNotThereYet(client, ticks) != null
                || com.killer560.hub.autosecret.SecretSpots.batNotThereYet(client, ticks, AwaitEvents.BAT_SPAWN_RANGE) != null) {
            return false;
        }
        // An item counts only while it can still be picked up from here: in his pickup reach, or still falling or sliding.
        // One lying still out of reach never will while the await holds him (his 11-29 Archway #9: the item 2 blocks below
        // the stand, 52 and 133 ticks until his left click).
        AABB reach = com.killer560.hub.util.PickupRoom.reach(player);
        for (net.minecraft.world.entity.item.ItemEntity e : client.level.getEntitiesOfClass(
                net.minecraft.world.entity.item.ItemEntity.class, player.getBoundingBox().inflate(AWAIT_ITEM_RANGE))) {
            if (com.killer560.hub.dungeon.SecretDrops.chestOf(e.getId()) == null
                    && !com.killer560.hub.util.PickupRoom.cannotCome(player, e, ticks)
                    && (e.getBoundingBox().intersects(reach) || itemMoving(e))) {
                return false;
            }
        }
        // AwaitEvents counts a bat within a distance, so one in a corner of this box holds nothing; nor does one that already
        // appeared this run, which neither its kill nor its sight counts again.
        if (!client.level.getEntitiesOfClass(net.minecraft.world.entity.ambient.Bat.class,
                player.getBoundingBox().inflate(AwaitEvents.BAT_SPAWN_RANGE),
                b -> b.distanceTo(player) <= AwaitEvents.BAT_SPAWN_RANGE && !RouteRunMemory.has("bat " + b.getId())).isEmpty()) {
            return false;
        }
        int index = route.indexOf(node) + 1;
        LOGGER.info("[AutoRoutes] Node #{} {}: await let go at {}/{} secrets after {} tick(s) - Auto Secret drives and "
                        + "{} (no secret Secret Aura would take, no item in your pickup reach, no bat within {}) - the secret "
                        + "is left uncollected", index, node.type, have, Math.max(1, node.awaitAmount), ticks,
                item != null ? item : "nothing in reach could count", AwaitEvents.BAT_SPAWN_RANGE);
        if (awaitItemFull) {
            ModChat.send("Auto Routes", ModChat.bad("Inventory full"), ModChat.dim(" - the item secret is left"));
        }
        secretLeftThisRun = true;
        return true;
    }

    /** An await is never let go in the tick it began: Secret Aura reads {@link #secretAuraMayClick} at the START of a tick,
     *  from the state the route left, so in the begin tick it still saw the node before and took nothing (Spider #12, his
     *  12-04 run: let go at 0 ticks with the 9th chest 3.9 blocks away, which the same node's next tick clicked on a later run). */
    static final int LETGO_MIN_TICKS = 1;

    static boolean letGoTooSoon(long ticks) {
        return ticks < LETGO_MIN_TICKS;
    }

    private static boolean itemMoving(net.minecraft.world.entity.item.ItemEntity e) {
        return !e.onGround() && !e.isNoGravity() || e.getDeltaMovement().horizontalDistanceSqr() > 1.0E-4;
    }

    /**
     * Why an await Auto Secret drives can let go now for the room's item secret it stands by, or null (ap-item-await-1130,
     * his 11-29 Autopilot runs). Quartz Knight #14 stood 1.5 blocks from its item for 40 ticks and the item never
     * appeared (Hypixel spawned it only on the go-back: entity id 224795, issued at 15:18:06); an item appears within 5
     * ticks of him coming near it, so past {@link com.killer560.hub.autosecret.AutoSecretFeature#ITEM_APPEAR_TICKS} it is
     * not coming. Archway #9's item lay 2 blocks below the stand, out of pickup reach: nothing changes by waiting, so it
     * goes at once. Never while he is in the air. The caller still checks that nothing else could count.
     */
    private static String itemLetGo(Minecraft client, LocalPlayer player, long ticks) {
        if (awaitItemSpots == null) {
            awaitItemSpots = new ArrayList<>();
            awaitItemSeen.clear();
            for (BlockPos at : itemSecretsForTest != null ? itemSecretsForTest
                    : com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomItemSecrets()) {
                if (com.killer560.hub.autosecret.SecretSpots.bodyDistanceSq(player.getBoundingBox(), at)
                        <= AWAIT_ITEM_RANGE * AWAIT_ITEM_RANGE && !RouteRunMemory.gotNear("item", Vec3.atCenterOf(at), 2.5)) {
                    awaitItemSpots.add(at);
                }
            }
        }
        awaitItemPending = false;
        awaitItemFull = false;
        if (awaitItemSpots.isEmpty()) {
            return null;
        }
        if (!player.onGround()) {
            awaitItemPending = true;
            return null;
        }
        AABB reach = com.killer560.hub.util.PickupRoom.reach(player);
        String why = null;
        for (BlockPos at : awaitItemSpots) {
            List<net.minecraft.world.entity.item.ItemEntity> lying = client.level.getEntitiesOfClass(
                    net.minecraft.world.entity.item.ItemEntity.class, new AABB(at).inflate(2.0));
            if (lying.isEmpty()) {
                if (awaitItemSeen.contains(at)) {
                    why = "the item at " + at.toShortString() + " is gone";
                    continue;
                }
                if (com.killer560.hub.autosecret.SecretSpots.bodyDistanceSq(player.getBoundingBox(), at)
                        > com.killer560.hub.autosecret.SecretSpots.ITEM_DUE_RANGE
                        * com.killer560.hub.autosecret.SecretSpots.ITEM_DUE_RANGE) {
                    continue; // too far for it to appear for him here
                }
                if (ticks < com.killer560.hub.autosecret.SecretSpots.itemAppearTicks()) {
                    awaitItemPending = true; // it may still appear
                    return null;
                }
                why = "the item secret at " + at.toShortString() + " never appeared in " + ticks + " tick(s) by it";
                continue;
            }
            awaitItemSeen.add(at);
            for (net.minecraft.world.entity.item.ItemEntity e : lying) {
                if (com.killer560.hub.util.PickupRoom.cannotCome(player, e, ticks)) {
                    awaitItemFull = true;
                    why = "the item at " + at.toShortString() + " cannot be picked up: the inventory is full";
                    continue;
                }
                boolean magnet = !itemsLeft.contains(e.getId())
                        && com.killer560.hub.util.PickupRoom.inMagnet(player.getBoundingBox(), e.getBoundingBox());
                if (e.getBoundingBox().intersects(reach) || itemMoving(e)
                        || magnet && com.killer560.hub.util.PickupRoom.magnetMayTake(ticks)) {
                    awaitItemPending = true; // being taken, or still on its way
                    return null;
                }
                if (magnet) {
                    if (itemsLeft.size() >= 64) {
                        itemsLeft.clear();
                    }
                    itemsLeft.add(e.getId());
                }
                why = String.format(Locale.US, "the item at %.1f, %.1f, %.1f lies out of your pickup reach from this stand "
                        + "(%.1f below your feet, %.1f across)", e.getX(), e.getY(), e.getZ(), player.getY() - e.getY(),
                        Math.sqrt(e.position().subtract(player.position()).horizontalDistanceSqr()));
            }
        }
        return why;
    }

    /**
     * killer560, 2026-10-20: "if I am trying to grab a chest when it leaps to me then it'll sit there and the auto route
     * freezes for forever because it couldn't click when it tried." A Shadow Assassin's leap puts the blocks round him
     * outside the client's world border, and vanilla refuses every click on them before sending it (util/
     * ShadowAssassinLeap). Secret Aura now holds its click until the border lifts and clicks then - the await meets on
     * that click as on any other. This is the bound for when it never registers: the await lets go, UNCOUNTED (no secret
     * added, nothing claimed in RouteRunMemory), when a click was refused and no click is still coming - Secret Aura gave
     * the secret up (its MAX_ATTEMPTS spent, refused each time) and has nothing else to take in reach, or with the aura
     * off, {@link #REFUSED_CLICKS_LET_GO} of his own clicks were refused. Every count here is a real event, never a timer.
     * Says so in chat (a real failure: a secret was left).
     */
    private static boolean refusedClickLetGo(Minecraft client, RouteNode node, int have) {
        int gaveUp = com.killer560.hub.cheatutils.SecretAuraFeature.gaveUpCount() - awaitGaveUpBase;
        int refused = AwaitEvents.refused();
        if (gaveUp <= 0 && refused < REFUSED_CLICKS_LET_GO) {
            return false;
        }
        String coming = com.killer560.hub.cheatutils.SecretAuraFeature.takingInReach(client);
        if (coming != null) {
            return false; // a click of Secret Aura's is still to come (held for the border, or its retry)
        }
        int index = route.indexOf(node) + 1;
        String what = gaveUp > 0 ? "Secret Aura gave up on the secret at "
                + com.killer560.hub.cheatutils.SecretAuraFeature.lastGaveUp() + " after its clicks were refused"
                : refused + " secret clicks were refused";
        String leap = com.killer560.hub.util.ShadowAssassinLeap.describe(client);
        LOGGER.info("[AutoRoutes] Node #{} {}: await let go at {}/{} secrets - {} ({} refused client-side this await, {}) - "
                        + "the secret is left uncollected", index, node.type, have, Math.max(1, node.awaitAmount), what, refused,
                leap);
        AutoRoutesFeature.chatBad("Node #" + index + ": a secret click never registered (" + what + "; " + leap
                + ") - going on without it, " + have + "/" + Math.max(1, node.awaitAmount) + " secrets.");
        secretLeftThisRun = true;
        return true;
    }

    /**
     * Fire tick: slot, sneak and aim are all asked for at once. The use goes out as soon as the server has the
     * sneak - this very tick when the last input packet already carried shift, otherwise the next tick, after this
     * tick's input packet has carried it. A swap costs no tick: the held-item packet is sent before either.
     */
    private static void tickEtherwarp(Minecraft client, LocalPlayer player, RouteNode node) {
        if (node == gateLast) {
            gateLast = null;
            finishAction(); // its secret is taken and what it warps to is done
            return;
        }
        if (hopIndex < 0 && step == Step.PREP && !gateResumed(node) && gateWay(player, node, 0) && activeNode != node) {
            return;
        }
        if (hopIndex < 0 && (step == Step.PREP || step == Step.AIM && !node.hasLanding)) {
            // The saved look is right from the node's own spot and nowhere else: on the landing tick of the warp before he is
            // a twentieth of a block above it, walked onto the node up to 0.8 off, and either lands a long warp a block off.
            // So off the spot, by any axis, reaimIfMoved aims from HERE at the same block.
            warpSpot = RouteCoords.toReal(frame, node.relativePos());
            if (step == Step.PREP) {
                warpYaw = RouteCoords.toRealYaw(frame, node.yaw);
                warpPitch = node.pitch;
                warpSavedYaw = warpYaw;
                warpSavedPitch = warpPitch;
                warpAimFrom = warpSpot;
                warpCentreTicks = 0;
            }
            warpLanding = node.hasLanding ? RouteCoords.toReal(frame, node.landingX, node.landingY, node.landingZ) : null;
            warpTarget = node.hasLanding ? landingBlock(warpLanding) : savedLookBlock(player);
            if (step == Step.PREP) {
                reaimIfMoved(player, warpName(node));
            }
        }
        if (!tickWarp(client, player, node)) {
            return;
        }
        if (nextHop(node)) {
            tickEtherwarp(client, player, node);
            return;
        }
        if (node == gateFor) {
            beginGateStop(node);
            return;
        }
        finishAction();
        noteLanding(node);
        if (landedFrom != null) {
            LOGGER.info("[AutoRoutes] Node #{} ETHERWARP: landing re-fire armed (path-less, server teleport seen)",
                    route.indexOf(node) + 1);
        }
    }

    /** The block the look of a node saved with no landing meets from its own spot, null for none he could stand on. Read
     *  every tick until the warp goes: a wall a boom opened may still stand here for a few. */
    private static BlockPos savedLookBlock(LocalPlayer player) {
        TeleportUtils.RaycastResult shot = TeleportUtils.getEtherPos(warpSpot.add(0.0, TeleportUtils.eyeHeight(true), 0.0),
                warpSavedYaw, Mth.clamp(warpSavedPitch, -90f, 90f),
                com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0);
        return shot.succeeded() && !player.level().getBlockState(shot.pos()).getCollisionShape(player.level(), shot.pos())
                .isEmpty() ? shot.pos() : null;
    }

    /** What the log calls the warp of {@code node} that is up now. */
    private static String warpName(RouteNode node) {
        return hopIndex >= 0 ? "path hop " + (hopIndex + 1) : "node #" + (route.indexOf(node) + 1);
    }

    /** The block a landing stands on: feet are 1.05 over a full block's top (0.55 over a slab's), so half a block
     *  below the feet is inside it either way. */
    private static BlockPos landingBlock(Vec3 landing) {
        return BlockPos.containing(landing.x, landing.y - 0.5, landing.z);
    }

    /**
     * A PATH node (killer560, 2026-10-05). The first of a pair flies the warps saved on it ({@link RouteNode#pathHops}),
     * planning them first only when there are none or they are stale ({@link RoutePathPlanner}); the second of a pair
     * is the arrival and does nothing itself - landing in it fires it, and its own await and whatever is stacked on
     * its tile, through the ordinary landing re-fire.
     */
    private static void tickPath(Minecraft client, LocalPlayer player, RouteNode node) {
        if (node == gateLast) {
            gateLast = null;
            finishAction();
            return;
        }
        if (trapWalk) {
            tickTrapWalk(client, player, node);
            return;
        }
        if (hopIndex >= 0 && inTrapRoom()) {
            // Never a saved hop in a trap room, however it got loaded: the pair starts over as a walk below.
            LOGGER.info("[AutoRoutes] Node #{} PATH: hop {} loaded in a trap room - walking the pair instead",
                    route.indexOf(node) + 1, hopIndex + 1);
            hopIndex = -1;
        }
        if (hopIndex < 0) {
            if (!route.isPathSource(node)) {
                // An arrival is only real where he stands. Node #14 was stacked on #1's tile and "arrived" 24 blocks away
                // (22:10:48 in the Mod Only Test run), so the route walked on into its bat node from the wrong place.
                double off = feet(player).distanceTo(RouteCoords.toReal(frame, node.relativePos()));
                if (off > LANDING_TOLERANCE && !TrapRun.toChest()) {
                    stop("not at path #" + (route.indexOf(node) + 1) + " - "
                            + (Math.round(off * 10) / 10.0) + " blocks away");
                    return;
                }
                logActed(node, " (path arrival)");
                landingConfirmed = zpFeet != null; // arrived on a chained last hop's prediction: the next warp goes this tick
                finishAction();
                return;
            }
            RouteNode dest = route.pathDestination(node);
            if (dest == null) {
                AutoRoutesFeature.chatBad("Path #" + (route.indexOf(node) + 1)
                        + " has no later path node to go to - add one with /ar add path.");
                logActed(node, " (no destination path node)");
                finishAction();
                return;
            }
            if (TrapRun.toChest() && node == runBack) {
                logActed(node, " (on the run since the boom)");
                finishAction();
                if (running) {
                    beginStack(dest);
                }
                return;
            }
            if (inTrapRoom()) {
                // killer560, 2026-10-19: in a trap room no ability works, so a path pair WALKS from its first node to its
                // second - AP3's path planner and driver (ap3/TrapWalk), no etherwarp. Other rooms fly as below.
                trapWalk = true;
                forceSneak = false;
                wantSneak = false;
                final Route walkRoute = route;
                final RouteCoords.Frame walkFrame = frame;
                final List<RouteNode> order = ordered;
                final boolean leads = leadsOutOnly(dest);
                // A second node past the room's edge is the way out too (New Trap's pit exit).
                final boolean wayOut = com.killer560.hub.autotrap.TrapPrePlans.isWayOut(dest);
                String what = "Path #" + (route.indexOf(node) + 1) + " -> #" + (route.indexOf(dest) + 1) + " in "
                        + frame.roomName();
                int speed = com.killer560.hub.autotrap.TrapPrePlans.speedOf(player);
                com.killer560.hub.autotrap.TrapPrePlans.WayOut past = leads ? bundledWayOut(route, order, frame, node, speed) : null;
                // Auto Trap ends the route once he is out: the walk ends on the first tick the server has him there. A pair that
                // climbs out of the pit onto a tile round the corner from the door keeps its own walk; the walk node after it goes on.
                Door door = com.killer560.hub.autotrap.AutoTrap.plays(frame.roomName())
                        && (wayOut || past != null || leads && !dest.awaitEnabled
                        && (levelWithDoor(node) || Math.abs(dest.x - TRAP_DOOR.x) <= 1)) ? trapDoor(frame) : null;
                boolean through = wayOut || past != null || door != null;
                trapExit = leads;
                ranPast = leads && through;
                if (door != null && past == null && !wayOut && levelWithDoor(node)) {
                    // The pair's own walk goes onto its second node, a way round.
                    walkOutByDoor(client, player, what);
                    step = Step.DO;
                    stepTicks = 0;
                    tickTrapWalk(client, player, node);
                    return;
                }
                // The pair's bundled walk, planned offline for every speed 100..700 - no search.
                java.util.function.IntFunction<TrapWalk.SavedWalk> walks = v -> {
                    com.killer560.hub.autotrap.TrapPrePlans.WayOut w = leads ? bundledWayOut(walkRoute, order, walkFrame, node, v) : null;
                    TrapWalk.SavedWalk b = w != null ? w.walk() : com.killer560.hub.autotrap.TrapPrePlans.walk(walkFrame, node, dest, v);
                    return b == null && wayOut ? com.killer560.hub.autotrap.TrapPrePlans.leaving(walkFrame, v) : b;
                };
                TrapWalk.SavedWalk pre = walks.apply(speed);
                if (pre != null) {
                    LOGGER.info("[AutoRoutes] {}: {} for speed {} ({} ticks) - no search", what, past == null ? "pre-planned walk"
                            : "pre-planned walk out of the room, past its second node,", speed, pre.steps().size());
                }
                // A saved walk that still fits the pair is never replaced by a fresh plan from wherever he stood.
                TrapWalk.SavedWalk saved = pre != null || wayOut ? pre : savedWalk(frame, node, dest);
                Vec3 to = RouteCoords.toReal(frame, dest.relativePos());
                // Arrive with the feet well inside the second node's ring, so the walk step finds him in it and fires it.
                // (A trap room's boxed node arrives inside its W x L box's narrower side; a ring node is the same as before.)
                int destRot = frame.rotation();
                double half = Math.min(dest.halfRealX(destRot), dest.halfRealZ(destRot)) * 0.8;
                double hx = half;
                double hz = half;
                double[][] via = com.killer560.hub.autotrap.TrapPrePlans.crossingsReal(frame, dest);
                if (door != null) {
                    to = door.at().add(0, 0.5, 0); // half a block up: a jump's top is still in the gate
                    hx = door.halfX();
                    hz = door.halfZ();
                    via = com.killer560.hub.autotrap.TrapPrePlans.crossingsReal(frame, TRAP_DOOR.x, TRAP_DOOR.y, TRAP_DOOR.z);
                } else if (past != null) {
                    to = past.to();
                    hx = past.halfX();
                    hz = past.halfZ();
                    via = past.crossings();
                } else if (wayOut) {
                    hx = dest.halfRealX(destRot);
                    hz = dest.halfRealZ(destRot);
                } else if (leads) {
                    // The walk node after an exit pair runs on from wherever he is, so its plan ends in a gate wide only
                    // ALONG the exit walk's heading: sideways it must stay in the doorway line.
                    double yaw = Math.toRadians(RouteCoords.toRealYaw(frame, order.get(exitWalkAt(dest)).yaw));
                    if (Math.abs(Math.sin(yaw)) > Math.abs(Math.cos(yaw))) {
                        hx = Math.max(half, EXIT_GATE_HALF);
                        hz = Math.min(half, EXIT_GATE_SIDE);
                    } else {
                        hz = Math.max(half, EXIT_GATE_HALF);
                        hx = Math.min(half, EXIT_GATE_SIDE);
                    }
                }
                TrapWalk.begin(client, player, to, hx, hz, what, saved,
                        saved != null || through ? null : w -> saveWalkIfNone(walkRoute, walkFrame, node, dest, w), walks, through, via);
                if (leads && !through) {
                    TrapWalk.runOut();
                }
                step = Step.DO;
                stepTicks = 0;
                tickTrapWalk(client, player, node);
                return;
            }
            wantSneak = forceSneak;
            if (RoutePathPlanner.isProving(node)) {
                // Path nodes only ever fly a route proved the fewest (killer560, 2026-10-11): a proof still running in
                // the background holds the pair here - any key of his still stops the route as usual.
                if (!provingSaid) {
                    provingSaid = true;
                    AutoRoutesFeature.note(ModChat.text("Path #" + (route.indexOf(node) + 1)),
                            ModChat.dim(" waits for its proof (fewest warps) to finish..."));
                    LOGGER.info("[AutoRoutes] Node #{} PATH: holding until its background proof is in",
                            route.indexOf(node) + 1);
                }
                stepTicks = 0;
                return;
            }
            provingSaid = false;
            if (!RoutePathPlanner.valid(route, node)) {
                if (!planAsked) {
                    planAsked = true;
                    planOutcome = null;
                    stepTicks = 0;
                    LOGGER.info("[AutoRoutes] Node #{} PATH: no saved warps for this pair - planning them once",
                            route.indexOf(node) + 1);
                    RoutePathPlanner.plan(route, frame, node, why -> planOutcome = why == null ? "ok" : why);
                }
                String outcome = planOutcome;
                if (outcome == null) {
                    if (stepTicks > PLAN_TIMEOUT) {
                        RouteTrace.timeout(traceIndex(node), "PATH", "the path planner never answered", stepTicks,
                                player.position());
                        stop("the path planner did not answer");
                    } else {
                        if (holdDue("plan:", traceIndex(node))) {
                            logHold("plan:", traceIndex(node), "node {} PATH: waiting for the planner ({} of {} tick(s))",
                                    nodeTag(node), stepTicks, PLAN_TIMEOUT);
                        }
                    }
                    return;
                }
                LOGGER.info("[AutoRoutes] Node #{} PATH: planner answered \"{}\" after {} tick(s), saved warps valid {}",
                        route.indexOf(node) + 1, outcome, stepTicks, RoutePathPlanner.valid(route, node));
                if (RoutePathPlanner.SAME_BLOCK.equals(outcome) && sameBlockPair(player, node, dest)) {
                    return;
                }
                if (!"ok".equals(outcome) || !RoutePathPlanner.valid(route, node)) {
                    stop("no etherwarp path from #" + (route.indexOf(node) + 1) + " to #" + (route.indexOf(dest) + 1)
                            + " (" + outcome + ")");
                    return;
                }
            }
            if (node.planBreakers != RoutePathPlanner.breakerStamp(route, node) && staleSaid != node) {
                // His choice (2026-10-11): re-planning after pick changes is manual. Say so, once a pair.
                staleSaid = node;
                LOGGER.info("[AutoRoutes] Node #{} PATH: planned before its breaker blocks changed (stamp {} vs {}) - flying "
                                + "the old plan; /ar replan to plan again", route.indexOf(node) + 1, node.planBreakers,
                        RoutePathPlanner.breakerStamp(route, node));
                AutoRoutesFeature.chatBad("Path #" + (route.indexOf(node) + 1) + " -> #" + (route.indexOf(dest) + 1)
                        + " was planned before its breaker blocks changed - /ar replan to plan it with them.");
            }
            liveHops = RoutePathPlanner.repaired(route, frame, node);
            LOGGER.info("[AutoRoutes] Node #{} PATH: flying {} {} warp(s) to #{}", route.indexOf(node) + 1,
                    hops(node).size(), liveHops == null ? "saved" : "repaired", route.indexOf(dest) + 1);
            pathOffBlock = 0;
            if (!gateResumed(node)) {
                if (node == refired || !gateWay(player, node, 0)) {
                    loadHop(node, node == refired ? nearestHopOrigin(player, node) : 0);
                } else if (activeNode != node) {
                    return;
                }
            }
        }
        if (!tickWarp(client, player, node)) {
            return;
        }
        if (nextHop(node)) {
            tickPath(client, player, node);
            return;
        }
        if (node == gateFor) {
            beginGateStop(node);
            return;
        }
        // "landed" is any landing within LANDING_TOLERANCE of the planned feet; checkLandingBlock judged each by its block.
        LOGGER.info("[AutoRoutes] Node #{} PATH: all {} warp(s) landed, {}", route.indexOf(node) + 1, hops(node).size(),
                pathOffBlock == 0 ? "each on its planned block" : pathOffBlock + " of them OFF the planned block");
        finishAction();
        noteLanding(node);
    }

    /** The active PATH node is being walked by AP3 ({@link #tickTrapWalk}) rather than flown; reset by beginAction. */
    private static boolean trapWalk;

    /**
     * The route's room is a trap room (the room database's two TRAP rooms, {@code AutoTrap.isTrapRoom}): no ability works
     * there, so a path pair walks - first plan and every re-plan by AP3's walk planner, never an etherwarp.
     */
    private static boolean inTrapRoom() {
        return com.killer560.hub.autotrap.AutoTrap.isTrapRoom(frame == null ? null : frame.roomName());
    }

    /**
     * The walk saved on {@code src} (RouteNode#walkSteps), in real coordinates, or null when there is none or it is stale:
     * either node has moved since it was planned (the same rule as a path's saved warps, RoutePathPlanner.valid).
     */
    private static TrapWalk.SavedWalk savedWalk(RouteCoords.Frame frame, RouteNode src, RouteNode dest) {
        if (src.walkSteps.isEmpty()) {
            return null;
        }
        if (!(nearSaved(src.walkSrcX, src.x) && nearSaved(src.walkSrcY, src.y) && nearSaved(src.walkSrcZ, src.z)
                && nearSaved(src.walkToX, dest.x) && nearSaved(src.walkToY, dest.y) && nearSaved(src.walkToZ, dest.z))) {
            LOGGER.info("[AutoRoutes] Node #{} PATH: its saved trap walk is stale (a node moved since) - planning afresh",
                    route.indexOf(src) + 1);
            return null;
        }
        Vec3 at = RouteCoords.toReal(frame, src.walkFromX, src.walkFromY, src.walkFromZ);
        // A velocity is a direction: the real end of (from + v) less the real start.
        Vec3 tip = RouteCoords.toReal(frame, src.walkFromX + src.walkFromVX, src.walkFromY + src.walkFromVY,
                src.walkFromZ + src.walkFromVZ);
        List<TrapWalk.SavedStep> steps = new ArrayList<>(src.walkSteps.size());
        for (RouteNode.WalkStep w : src.walkSteps) {
            steps.add(new TrapWalk.SavedStep(w.fw(), w.st(), w.sneak(), RouteCoords.toRealYaw(frame, w.yaw()),
                    w.jump(), w.sprint()));
        }
        return new TrapWalk.SavedWalk(at.x, at.y, at.z, tip.x - at.x, tip.y - at.y, tip.z - at.z,
                src.walkFromGround, src.walkSpeed, steps);
    }

    private static boolean nearSaved(double a, double b) {
        return Math.abs(a - b) < 0.002;
    }

    /** {@code src} holds a saved walk for the pair as it stands now (the test of {@link #savedWalk}, nothing built). */
    private static boolean hasWalk(RouteNode src, RouteNode dest) {
        return !src.walkSteps.isEmpty() && nearSaved(src.walkSrcX, src.x) && nearSaved(src.walkSrcY, src.y)
                && nearSaved(src.walkSrcZ, src.z) && nearSaved(src.walkToX, dest.x) && nearSaved(src.walkToY, dest.y)
                && nearSaved(src.walkToZ, dest.z);
    }

    /**
     * {@code src} holds a saved walk that fits the pair but, at his movement speed now, ends short of {@code dest}
     * (trapwall-1203: it was planned at another speed; replayed it runs out and he stands for a live search).
     */
    private static boolean walkShort(LocalPlayer player, RouteCoords.Frame frame, RouteNode src, RouteNode dest) {
        if (player == null || !hasWalk(src, dest)) {
            return false;
        }
        TrapWalk.SavedWalk w = savedWalk(frame, src, dest);
        return w != null && TrapWalk.endsShort(player, w, RouteCoords.toReal(frame, dest.relativePos()));
    }

    private static void saveWalkIfNone(Route r, RouteCoords.Frame f, RouteNode src, RouteNode dest,
                                       TrapWalk.SavedWalk w) {
        if ((!hasWalk(src, dest) || walkShort(Minecraft.getInstance().player, f, src, dest))
                && r.nodes().contains(src) && r.nodes().contains(dest)) {
            saveWalk(r, f, src, dest, w);
        }
    }

    /** The route and its PATH pairs already looked at by {@link #prePlanTrapWalks} (cleared when the route changes). */
    private static Route prePlanRoute;
    private static final Set<RouteNode> prePlanSeen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    /**
     * Plans the trap walks of the room's route ahead (ar-trapplan-eaten-1126; killer560: a route never waits). In a trap
     * room, each PATH pair with no saved walk gets AP3's full first search on a background thread, from its first node
     * standing still, and the walk is saved on the node as a first plan would be - so the run that reaches the node
     * replays it with no search (11-26 New Trap #7: 50-61 ticks standing on the node while it searched, and he moved).
     * One pair a tick at most and one search at a time; each pair once a route (a stale or failed one again on the next
     * entry). Called every Auto Routes tick; outside a trap room it returns at once.
     */
    static void prePlanTrapWalks(Minecraft client, LocalPlayer player, RouteCoords.Frame f) {
        if (f == null || player == null || !com.killer560.hub.autotrap.AutoTrap.isTrapRoom(f.roomName())) {
            if (prePlanRoute != null) {
                prePlanRoute = null;
                prePlanSeen.clear();
            }
            return;
        }
        com.killer560.hub.autotrap.TrapPrePlans.warm();
        // Before the table is read every bundled pair looks uncovered and would be planned over.
        if (!com.killer560.hub.autotrap.TrapPrePlans.loaded() || TrapWalk.prePlanning()) {
            return;
        }
        Route r = RouteStore.getInstance().forRoom(f.roomName());
        if (r != prePlanRoute) {
            prePlanRoute = r;
            prePlanSeen.clear();
        }
        if (r == null) {
            return;
        }
        for (RouteNode n : r.nodes()) {
            if (n.type != RouteNode.Type.PATH || !prePlanSeen.add(n)) {
                continue;
            }
            RouteNode dest = r.pathDestination(n);
            if (dest == null || com.killer560.hub.autotrap.TrapPrePlans.isWayOut(dest)
                    || com.killer560.hub.autotrap.TrapPrePlans.covers(f.roomName(), n, dest,
                    com.killer560.hub.autotrap.TrapPrePlans.speedOf(player)) || bundledWayOut(r, r.nodes(), f, n,
                    com.killer560.hub.autotrap.TrapPrePlans.speedOf(player)) != null
                    || hasWalk(n, dest) && !walkShort(player, f, n, dest)) {
                continue; // a way out crosses at speed (planned live); a bundled pair has its walk for this speed
            }
            int rot = f.rotation();
            double half = Math.min(dest.halfRealX(rot), dest.halfRealZ(rot)) * 0.8; // as tickPath's walk arrives
            String what = "Path #" + (r.indexOf(n) + 1) + " -> #" + (r.indexOf(dest) + 1) + " in " + f.roomName();
            if (TrapWalk.prePlan(client, player, RouteCoords.toReal(f, n.relativePos()),
                    RouteCoords.toReal(f, dest.relativePos()), half, what,
                    w -> saveWalkIfNone(r, f, n, dest, w))) {
                LOGGER.info("[AutoRoutes] {}: {} - planning it ahead", what, hasWalk(n, dest)
                        ? "its saved trap walk ends short at this speed" : "no saved trap walk");
            }
            return;
        }
    }

    /**
     * Keeps a fresh first plan of a trap walk on the pair's first node, room-relative, and saves the routes file - like a
     * path's warps (RoutePathPlanner). A built-in Auto Trap path keeps it until the game closes.
     */
    private static void saveWalk(Route r, RouteCoords.Frame f, RouteNode src, RouteNode dest, TrapWalk.SavedWalk w) {
        if (r == null || f == null || w == null || w.steps().isEmpty()
                || w.steps().size() > RouteStore.MAX_WALK_STEPS) {
            return;
        }
        Vec3 rel = RouteCoords.toRelative(f, new Vec3(w.x(), w.y(), w.z()));
        Vec3 tip = RouteCoords.toRelative(f, new Vec3(w.x() + w.vx(), w.y() + w.vy(), w.z() + w.vz()));
        src.walkSteps.clear();
        for (TrapWalk.SavedStep s : w.steps()) {
            src.walkSteps.add(new RouteNode.WalkStep(s.fw(), s.st(), s.sneak(),
                    (float) RouteNode.roundSaved(RouteCoords.toRelativeYaw(f, s.yaw())), s.jump(), s.sprint()));
        }
        src.walkFromX = RouteNode.roundSaved(rel.x);
        src.walkFromY = RouteNode.roundSaved(rel.y);
        src.walkFromZ = RouteNode.roundSaved(rel.z);
        src.walkFromVX = RouteNode.roundSaved(tip.x - rel.x);
        src.walkFromVY = RouteNode.roundSaved(tip.y - rel.y);
        src.walkFromVZ = RouteNode.roundSaved(tip.z - rel.z);
        src.walkFromGround = w.onGround();
        src.walkSpeed = w.speed();
        src.walkSrcX = src.x;
        src.walkSrcY = src.y;
        src.walkSrcZ = src.z;
        src.walkToX = dest.x;
        src.walkToY = dest.y;
        src.walkToZ = dest.z;
        RouteStore.getInstance().save();
        LOGGER.info("[AutoRoutes] Node #{} PATH: trap walk saved with the route ({} tick(s))", r.indexOf(src) + 1,
                src.walkSteps.size());
    }

    /**
     * One tick of a trap-room path walk: AP3's planned keys for this tick go in through the input mixin (discrete keys,
     * the body turned to the step's yaw with the camera held, the yaw a delta on the running yaw, pitch untouched), until
     * AP3 says he stands on the second node - then the node finishes and the walk step fires the second node, which he is
     * standing in, as the arrival. A refusal (no walkable way, nowhere to stand) stops the route and says why.
     */
    /** The running trap-room path pair only leads out of the room: every node after its second is a walk. */
    private static boolean trapExit;
    /** Half the side of the gate a trap exit pair's walk ends in (blocks around the second node's point). */
    private static final double EXIT_GATE_HALF = 1.5;
    /** Its half size across the walk: a plan that ends wider coasts out of the doorway line, and TrapWalk aligns him first. */
    private static final double EXIT_GATE_SIDE = 0.15;

    /** The door of both trap rooms: the middle of their own north wall, room-relative, a step outside. */
    static final Vec3 TRAP_DOOR = new Vec3(15.5, 69, -4);
    /** Half the gate in {@link #trapDoor}: along the way out (a tick's whole travel counts), and across the 3-wide doorway. */
    private static final double DOOR_DEEP = 0.499;
    private static final double DOOR_WIDE = 1.2;

    /** Where a walk out of a trap room ends (feet, real coordinates), crossed at speed. */
    private record Door(Vec3 at, double halfX, double halfZ) {
    }

    /** {@link #trapDoor}'s spot. */
    static Vec3 trapDoorAt(RouteCoords.Frame f) {
        return trapDoor(f).at();
    }

    /** Only walking is left of the running route: what it came for is done. */
    public static boolean onlyWalksLeft() {
        for (int i = nextNode; running && i < ordered.size(); i++) {
            RouteNode.Type t = ordered.get(i).type;
            if (t != RouteNode.Type.PATH && t != RouteNode.Type.WALK) {
                return false;
            }
        }
        return running;
    }

    /** The first spot outside trap room {@code f} where the server takes abilities again: just past its own edge of the room, in the doorway. */
    private static Door trapDoor(RouteCoords.Frame f) {
        Vec3 mid = RouteCoords.toReal(f, TRAP_DOOR.x, TRAP_DOOR.y, 15.5);
        Vec3 out = RouteCoords.toReal(f, TRAP_DOOR.x, TRAP_DOOR.y, TRAP_DOOR.z);
        boolean x = Math.abs(out.x - mid.x) > Math.abs(out.z - mid.z);
        boolean high = x ? out.x > mid.x : out.z > mid.z;
        double at = com.killer560.hub.livemap.DungeonLayout.serverEdge(x ? mid.x : mid.z, x, high)
                + (high ? 1 : -1) * (DOOR_DEEP + 0.002);
        return x ? new Door(new Vec3(at, mid.y, mid.z), DOOR_DEEP, DOOR_WIDE)
                : new Door(new Vec3(mid.x, mid.y, at), DOOR_WIDE, DOOR_DEEP);
    }

    /** On the doorway's floor: open ground between the two, where New Trap's exit climbs out of the pit first. */
    private static boolean levelWithDoor(RouteNode node) {
        return Math.abs(node.y - TRAP_DOOR.y) < 0.5;
    }

    /** {@code node} and the walk nodes right after it only run him out of the trap room he is in: the last one's line goes through the doorway. */
    private static boolean walksOut(LocalPlayer player, RouteNode node) {
        if (frame == null || !com.killer560.hub.autotrap.AutoTrap.plays(frame.roomName()) || !route.path().isEmpty() || !levelWithDoor(node)
                || !com.killer560.hub.livemap.DungeonLayout.inServerRoom(player.getX(), player.getZ())) {
            return false;
        }
        int at = ordered.indexOf(node);
        while (at + 1 < ordered.size() && ordered.get(at + 1).type == RouteNode.Type.WALK && !ordered.get(at + 1).awaitEnabled) {
            at++;
        }
        RouteNode last = ordered.get(at);
        double yaw = Math.toRadians(last.yaw);
        return Math.cos(yaw) < -0.1 && Math.abs(last.x + last.z * Math.tan(yaw) - TRAP_DOOR.x) < 1.5;
    }

    /** Walks out of the trap room by its door from where he stands, ending on the first tick the server has him outside. */
    private static void walkOutByDoor(Minecraft client, LocalPlayer player, String what) {
        Door door = trapDoor(frame);
        TrapWalk.begin(client, player, door.at().add(0, 0.5, 0), door.halfX(), door.halfZ(), what, null, null, null, true,
                com.killer560.hub.autotrap.TrapPrePlans.crossingsReal(frame, TRAP_DOOR.x, TRAP_DOOR.y, TRAP_DOOR.z));
    }

    /** Index of the first walk node after a trap exit pair's second node (the one that runs him out). */
    private static int exitWalkAt(RouteNode dest) {
        int at = ordered.indexOf(dest) + 1;
        while (ordered.get(at).type == RouteNode.Type.PATH) {
            at++;
        }
        return at;
    }

    private static boolean leadsOutOnly(RouteNode dest) {
        return leadsOutOnly(route, ordered, dest);
    }

    private static boolean leadsOutOnly(Route r, List<RouteNode> order, RouteNode dest) {
        int at = order.indexOf(dest);
        if (at < 0 || at + 1 >= order.size() || !r.path().isEmpty()) {
            return false;
        }
        for (int i = at + 1; i < order.size(); i++) {
            if (order.get(i).type != RouteNode.Type.WALK) {
                return false;
            }
        }
        return true;
    }

    /** The running trap exit pair's walk leaves past its own second node, not onto it. */
    private static boolean ranPast;

    /**
     * The bundled walk that runs him out of the room from {@code node}, for an exit pair of a route of its own: its second
     * node stands inside the room, so the pair ends there in an align and the walk node after it starts from standing. A
     * second or walk node with an await keeps its stop.
     */
    private static com.killer560.hub.autotrap.TrapPrePlans.WayOut bundledWayOut(Route r, List<RouteNode> order,
                                                                                RouteCoords.Frame f, RouteNode node, int speed) {
        RouteNode dest = r.isPathSource(node) ? r.pathDestination(node) : null;
        RouteNode exit = dest == null || dest.awaitEnabled || !leadsOutOnly(r, order, dest) ? null
                : order.get(order.indexOf(dest) + 1);
        return exit == null || exit.awaitEnabled ? null : com.killer560.hub.autotrap.TrapPrePlans.wayOut(f, node, exit, speed);
    }

    /**
     * A trap walk whose second node throws a pearl throws it on the way there, from the first place a look lands him past
     * every block with room to spare: the server takes his place, not his speed, into the throw. Else it goes from the point.
     */
    private static boolean throwOnTheRun(Minecraft client, LocalPlayer player, RouteNode node) {
        RouteNode dest = route.isPathSource(node) ? route.pathDestination(node) : null;
        if (dest == null || AutoRoutesConfig.getInstance().isLegitMode() || !route.path().isEmpty()
                || com.killer560.hub.util.HotbarSelect.swapWouldFlag()
                || com.killer560.hub.util.ActionGate.hisClickQueued(client.options.keyAttack)
                || com.killer560.hub.util.ActionGate.hisUseGoesThisTick(client)
                || player.getLastSentInput().shift()) {
            return false;
        }
        RouteNode pearl = null;
        for (RouteNode n : route.stackOf(dest)) {
            if (n.awaitEnabled) {
                return false;
            }
            if (n.type == RouteNode.Type.USE_ITEM && n.item != null && n.item.toUpperCase(Locale.ROOT).contains("PEARL")) {
                pearl = n;
            }
        }
        int at = pearl == null ? -1 : ordered.indexOf(pearl);
        while (at >= 0 && ++at < ordered.size() && ordered.get(at).sameTile(pearl)) {
            // the landing is the next node in order off the pearl's tile
        }
        if (at < 0 || at >= ordered.size() || ItemIdentity.findHotbarSlot(player, pearl.item) < 0) {
            return false;
        }
        RouteNode over = ordered.get(at);
        Vec3 land = RouteCoords.toReal(frame, over.relativePos());
        if (over.type != RouteNode.Type.DUNGEON_BREAKER || over.breakerBlocks.isEmpty()) {
            return false;
        }
        Vec3 gate = Vec3.ZERO;
        for (BlockPos b : over.breakerBlocks) {
            gate = gate.add(Vec3.atCenterOf(RouteCoords.toRealBlock(frame, b)));
        }
        float[] look = PearlAim.onTheRun(player, land, gate.scale(1.0 / over.breakerBlocks.size()));
        if (look == null) {
            return false;
        }
        LOGGER.info("[AutoRoutes] pearl node {} thrown on the run from {} ({} off its point)", nodeTag(pearl), fmt(player.position()),
                String.format(Locale.US, "%.2f", player.position().distanceTo(RouteCoords.toReal(frame, pearl.relativePos()))));
        TrapWalk.cancel("its pearl goes on the run");
        logActed(node, " (walked by AP3 in a trap room, its pearl on the run)");
        finishAction();
        if (running) {
            firedInRun.add(dest);
            stackQueue.clear();
            stackTrigger = pearl;
            landedFrom = null;
            runLook = look;
            beginAction(pearl);
            runLook = null;
        }
        return true;
    }

    private static void tickTrapWalk(Minecraft client, LocalPlayer player, RouteNode node) {
        if (throwOnTheRun(client, player, node)) {
            return;
        }
        TrapWalk.Drive d = TrapWalk.tick(client, player);
        TrapWalk.Phase phase = TrapWalk.phase();
        RouteNode dest = route.pathDestination(node);
        if (phase == TrapWalk.Phase.REFUSED) {
            String pair = "Path #" + (route.indexOf(node) + 1) + " -> #" + (dest == null ? "?" : route.indexOf(dest) + 1);
            String why = TrapWalk.refusal();
            LOGGER.info("[AutoRoutes] Node #{} PATH: trap-room walk refused - {}", route.indexOf(node) + 1, why);
            AutoRoutesFeature.chatBad(pair + ": can't walk it in a trap room - " + why + ".");
            stop(pair + " can't be walked in a trap room");
            return;
        }
        if (phase == TrapWalk.Phase.ARRIVED) {
            logActed(node, " (walked by AP3 in a trap room, no etherwarp)");
            finishAction();
            if (running && trapExit) {
                // The pair only leads out of the room (killer560, 2026-12-02): no align onto its second node - the walk
                // node after it fires from where he stands and he runs straight on out.
                trapExit = false;
                int at = exitWalkAt(dest);
                if (at < ordered.size()) {
                    nextNode = at;
                    LOGGER.info("[AutoRoutes] trap exit: ran on out from #{} - firing #{} without an align",
                            route.indexOf(node) + 1, route.indexOf(ordered.get(at)) + 1);
                    if (ranPast) {
                        // He is past the second node: as part of the walk node's stack its arrival would stop the route.
                        firedInRun.add(dest);
                        stackQueue.clear();
                        stackTrigger = ordered.get(at);
                        landedFrom = null;
                        beginAction(stackTrigger);
                        return;
                    }
                    beginStack(ordered.get(at));
                    return;
                }
            }
            if (running && node.type == RouteNode.Type.WALK) {
                // Out of the room: straight on until the route ends.
                walkHoldYaw = RouteCoords.toRealYaw(frame, 180);
                walkHoldLastPos = null;
                walkHoldStallTicks = 0;
                walkHoldBody = true;
                return;
            }
            if (running && route.path().isEmpty()) {
                // The arrival fires the node he walked into, as a flown pair's landing re-fire does (nodeLandedIn).
                landedFrom = node;
            }
            return;
        }
        wantSneak = false;
        applyDrive(player, d); // null: planning, or holding still while a re-plan lands - no keys this tick
    }

    /** The hops this flight of {@code node}'s pair flies: the saved ones, or the rest planned again from here. */
    /** The node a way past a falling gate ({@link GateWays}) stops in the middle of, the stop itself (never a node of the
     *  route), and the warps after it; {@code gateResume} once the stop is under way. */
    private static RouteNode gateFor;
    private static RouteNode gateStop;
    /** The later node whose secret the stop takes. */
    private static RouteNode gateFirst;
    private static List<RouteNode.PathHop> gateRest;
    private static boolean gateResume;
    private static int gateAskedAt;
    private static int gateRounds;
    private static int gateDigs;
    private static int gateVisits;
    private static int gateRests;
    /** The rest of the route goes first: the node whose warps through the gate wait for its end, and those warps; and the node
     *  whose secret then ends the run, as what its own warps lead to is done. */
    private static RouteNode gateLater;
    private static List<RouteNode.PathHop> gateLaterHops;
    private static RouteNode gateLast;

    /** Ways past a falling gate taken: warped round, dug, a later secret first, the route's rest first - read by the testkit. */
    public static int[] gateWaysTaken() {
        return new int[]{gateRounds, gateDigs, gateVisits, gateRests};
    }

    /** The nodes still to fire, in order. */
    static List<RouteNode> unfired() {
        List<RouteNode> out = new ArrayList<>(ordered.subList(Math.min(Math.max(0, nextNode), ordered.size()), ordered.size()));
        out.removeIf(firedInRun::contains);
        return out;
    }

    /** The warps saved on {@code node}: a path's, or an etherwarp's one onto its landing. */
    static List<RouteNode.PathHop> savedHops(RouteNode node) {
        if (node.type != RouteNode.Type.ETHERWARP || !node.hasLanding) {
            return node.type == RouteNode.Type.PATH ? node.pathHops : List.of();
        }
        Vec3 landing = RouteCoords.toReal(frame, node.landingX, node.landingY, node.landingZ);
        return List.of(RoutePathPlanner.hop(frame, RouteCoords.toReal(frame, node.relativePos()),
                RouteCoords.toRealYaw(frame, node.yaw), node.pitch, landingBlock(landing)));
    }

    /** What the run fires once {@code node}'s warps have landed, in order: nothing done, nor stacked on a tile it was on before. */
    static List<RouteNode> restAfter(RouteNode node) {
        int at = ordered.indexOf(node) + 1;
        List<RouteNode> out = new ArrayList<>(ordered.subList(at, ordered.size()));
        out.removeIf(n -> firedInRun.contains(n) || givenUpNode(n) || ordered.subList(0, at).stream().anyMatch(n::sameTile));
        return goBackDone.isEmpty() ? out : List.of();
    }

    /** {@code node}'s warps from {@code at} on, as a way past a gate has to beat them; null when nothing may be flown instead. */
    private static GateWays.Trip gateTrip(RouteNode node, int at) {
        List<RouteNode.PathHop> hops = liveHops != null && node == activeNode ? liveHops : savedHops(node);
        return AutoRoutesConfig.getInstance().isLegitMode() || !route.path().isEmpty() || inTrapRoom() || at >= hops.size() ? null
                : new GateWays.Trip(route, frame, node, List.copyOf(hops), at, warpTicks(), landingTicks());
    }

    /** A gate began to fall: what could be flown instead of the next warps it stands in is worked out now. */
    private static void gateAhead() {
        gateAskedAt = com.killer560.hub.livemap.autoclear.LevelEtherGrid.gateStamp();
        int ahead = 0;
        List<RouteNode> next = unfired();
        if (activeNode != null && activeNode != gateStop) {
            next.add(0, activeNode);
        }
        for (RouteNode n : next) {
            if (++ahead > GATE_LOOK_AHEAD) {
                return;
            }
            if (!route.isPathSource(n) && n.type != RouteNode.Type.ETHERWARP) {
                continue;
            }
            GateWays.Trip t = gateTrip(n, 0);
            for (int i = n == activeNode ? Math.max(0, hopIndex) : 0; t != null && i < t.hops().size(); i++) {
                if (GateWays.left(frame, t.hops().get(i)) > 0) {
                    GateWays.ask(n == activeNode && hopIndex >= 0 ? gateTrip(n, i) : t);
                    return;
                }
            }
        }
    }

    /** Nodes past the one acting that {@link #gateAhead} looks through. */
    private static final int GATE_LOOK_AHEAD = 6;

    /**
     * Leaves {@code node}'s warps from {@code at} on for a quicker way past the gate falling in them, when there is one.
     * True when it took over: its first warp is loaded, or its stop has begun (then {@code node} is no longer the active one).
     */
    private static boolean gateWay(LocalPlayer player, RouteNode node, int at) {
        if (!com.killer560.hub.livemap.autoclear.LevelEtherGrid.gateUp() || gateResume && node == gateFor) {
            return false;
        }
        GateWays.Trip t = gateTrip(node, at);
        GateWays.Way way = t == null ? null : GateWays.best(t);
        if (way == null) {
            return false;
        }
        RouteNode.PathHop from = t.hops().get(at);
        if (way.stops() && way.out().isEmpty()
                && (zpFeet != null || player.position().distanceTo(RouteCoords.toReal(frame, from.ox(), from.oy(), from.oz())) > 0.35)) {
            return false; // the dig is worked out for that very spot, and goes once the server has him there
        }
        if (way.last() != null && (!stackQueue.isEmpty() || gateLater != null || gateLast != null)) {
            return false;
        }
        replanPending = 0;
        replanStamp++;
        if (way.stops()) {
            RouteTimes.unlearn(); // this node is timed in two halves
            boolean dig = way.first() == null;
            RouteNode.PathHop last = way.back().get(0);
            RouteNode stop = dig ? new RouteNode(RouteNode.Type.DUNGEON_BREAKER, last.ox(), last.oy(), last.oz(), node.yaw, node.pitch, 0)
                    : new RouteNode(RouteNode.Type.PATH, way.first().x, way.first().y, way.first().z, node.yaw, node.pitch, 0);
            for (BlockPos b : way.dig()) {
                stop.breakerBlocks.add(RouteCoords.toRelativeBlock(frame, b));
            }
            stop.awaitEnabled = !dig;
            gateFor = node;
            gateStop = stop;
            gateFirst = way.first();
            gateRest = way.back();
            gateDigs += dig ? 1 : 0;
            gateVisits += dig ? 0 : 1;
            if (way.out().isEmpty()) {
                beginGateStop(node);
                return true;
            }
        } else if (way.last() != null) {
            RouteTimes.unlearn();
            gateLater = node;
            gateLaterHops = way.back();
            gateLast = way.last();
            gateRests++;
        } else {
            gateRounds++;
        }
        List<RouteNode.PathHop> next = new ArrayList<>(t.hops().subList(0, at));
        next.addAll(way.out());
        liveHops = next;
        loadHop(node, at);
        return true;
    }

    private static void beginGateStop(RouteNode node) {
        gateResume = true;
        stackQueue.addFirst(node);
        beginAction(gateStop);
    }

    /** {@code node}'s warps after its stop at a gate are loaded; false when it made none. */
    private static boolean gateResumed(RouteNode node) {
        if (!gateResume || node != gateFor) {
            return false;
        }
        liveHops = gateRest;
        forgetGateStop();
        loadHop(node, 0);
        return true;
    }

    /** The run's end is reached with a gate's warps still to fly ({@link #gateLater}): they go now. */
    private static boolean gateLaterNow() {
        if (gateLater == null || !nothingFollows()) {
            return false;
        }
        gateFor = gateLater;
        gateRest = gateLaterHops;
        gateResume = true;
        gateLater = null;
        stackTrigger = gateFor;
        stackQueue.add(gateFor);
        return true;
    }

    private static void forgetGateLater() {
        forgetGateStop();
        gateLater = null;
        gateLaterHops = null;
        gateLast = null;
    }

    private static void forgetGateStop() {
        gateFor = null;
        gateStop = null;
        gateFirst = null;
        gateRest = null;
        gateResume = false;
    }

    private static List<RouteNode.PathHop> hops(RouteNode node) {
        return liveHops != null ? liveHops : node.pathHops;
    }

    /** Ticks a warp holds when no look lands before the way on is planned again. */
    private static final int REPLAN_AFTER = 3;
    /** The same for a missing landing block. At once: landingBlockThere calls it missing only in a chunk he has, so nothing
     *  is still arriving (20 ticks until arwarp20-1202; his 12-02 13:31:26 waited them all and then flew the replan). */
    private static final int REPLAN_AFTER_LANDING = 1;
    /** Ticks a path hop holds on a standing breaker pick before the pair is planned round it (the pick kept solid). */
    private static final int PICK_REPLAN_AFTER = 10;
    /** Ticks a path hop holds on a standing breaker pick before the warp goes anyway, as his left click would send it. */
    private static final int PICK_FORCE_AFTER = 30;
    /** Replans per pair flight: past these the hold is the old one (his left click). */
    private static final int MAX_REPLANS = 2;
    /** Path hops flown round a hold by planning the rest of the pair again - read by the testkit. */
    private static int hopReplans;

    public static int hopReplans() {
        return hopReplans;
    }

    /** Trap walk steps taken under a PacketOrderE hold - read by the testkit. */
    private static int heldTrapSteps;

    public static int heldTrapSteps() {
        return heldTrapSteps;
    }

    /**
     * A warp that cannot go from here - no look from his spot lands on its block, a hop's landing block is gone, or the server
     * refused every send ({@link #replanRefused}) - is flown round: the rest of the pair, or the way onto an etherwarp node's
     * own landing, is planned again from where he stands ({@link RoutePathPlanner#planFrom}) and flown at once. Nothing is
     * saved, nothing is sent while it plans, and the send-time checks still judge every new hop. With something standing on
     * an etherwarp node's landing and only a warp after it, the way goes to where that warp ends.
     *
     * @return true while held for the replan (or on the tick its hops were loaded); false = hold as before
     */
    private static boolean replanHops(LocalPlayer player, RouteNode node, String why, int heldTicks, int after,
                                      boolean standingSolid) {
        if (heldTicks < after || route == null || frame == null) {
            return false;
        }
        String what = warpName(node);
        if (replanPending == 1) {
            if (holdDue("replan:", traceIndex(node))) {
                logHold("replan:", traceIndex(node), "Etherwarp ({}): planning the way on again from here", what);
            }
            return true;
        }
        if (replansThisPair >= MAX_REPLANS) {
            return false;
        }
        Vec3 from = feet(player);
        if (hopIndex >= 0 && warpTarget != null && !RoutePathPlanner.reaches(from.x, from.y + TeleportUtils.eyeHeight(true),
                from.z, warpTarget, com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 0.5)) {
            // Beyond his item's reach (or 56 with none held): not a block in the way.
            return false;
        }
        boolean pair = node.type == RouteNode.Type.PATH;
        BlockPos end = warpsEnd(node);
        boolean covered = !pair && end != null && !TeleportUtils.etherwarpable(end);
        RouteNode past = null;
        if (covered && (zpFeet != null || !stackQueue.isEmpty() || unfiredAfter(ordered.indexOf(stackTrigger == null ? node
                : stackTrigger)) < ordered.size())) {
            past = zpFeet == null && stackQueue.isEmpty() ? chainNext(node) : null;
            if (past == null) {
                return false; // what comes after fires from that landing and nowhere else
            }
            // Only a warp comes after: where it ends counts, not where it starts.
            end = past.type == RouteNode.Type.PATH ? warpsEnd(past) : traceTarget(past);
        }
        replansThisPair++;
        BlockPos goal = end == null ? null : RoutePathPlanner.goalFor(end);
        if (covered && past == null && (landingBlock(from).equals(goal)
                || from.distanceTo(Vec3.atBottomCenterOf(end.above())) <= LANDING_TOLERANCE)) {
            logActed(node, " (something stands on its landing, and this is as near as a warp gets)");
            finishAction();
            return true;
        }
        replanPending = 1;
        int stamp = ++replanStamp;
        int at = hopIndex;
        LOGGER.info("[AutoRoutes] Etherwarp ({}): {} for {} tick(s) - planning the rest of node #{}'s {} again from {} ({}/{})",
                what, why, heldTicks, route.indexOf(past == null ? node : past) + 1, pair ? "pair" : "way", fmt(from),
                replansThisPair, MAX_REPLANS);
        RouteNode onward = past;
        RoutePathPlanner.planFrom(route, frame, past == null ? node : past, goal, from, standingSolid, found -> {
            if (stamp != replanStamp) {
                return;
            }
            replanPending = 0;
            if (!running || activeNode != node || hopIndex != at || step == Step.CONFIRM && teleportPacketSeen) {
                return; // over, or its landing came after all
            }
            if (found == null) {
                int trigger = ordered.indexOf(stackTrigger == null ? node : stackTrigger);
                if (pair && awaitPhaseDone && (autoSecretDrivesForTest || Activities.isRunning("autosecret")) && stackQueue.isEmpty()
                        && trigger >= 0 && unfiredAfter(trigger) >= ordered.size()) {
                    // A go-back's only node: its secret is taken and every node behind this way has fired, so nobody needs the way.
                    LOGGER.info("[AutoRoutes] Etherwarp ({}): no way from here and nothing left to fire behind it - the route ends", what);
                    finishAction();
                    return;
                }
                LOGGER.info("[AutoRoutes] Etherwarp ({}): no way from here - held as before", what);
                return;
            }
            if (onward != null) {
                logActed(node, " (something stands on its landing - the warp after it goes from here, in " + found.size() + ")");
                finishAction();
                stackTrigger = onward;
                nextNode = ordered.indexOf(onward);
                beginAction(onward);
                liveHops = found;
                hopReplans++;
                loadHop(onward, 0);
                return;
            }
            int first = Math.max(at, 0);
            GateWays.Trip saved = com.killer560.hub.livemap.autoclear.LevelEtherGrid.gateUp() ? gateTrip(node, first) : null;
            if (saved != null && GateWays.saved(saved) >= 0 && found.size() * saved.per() + GateWays.MARGIN >= GateWays.saved(saved)) {
                LOGGER.info("[AutoRoutes] Etherwarp ({}): the gate in its way is falling and open sooner than {} warp(s) round it",
                        what, found.size());
                return;
            }
            List<RouteNode.PathHop> next = new ArrayList<>(hops(node).subList(0, first));
            next.addAll(found);
            liveHops = next;
            hopReplans++;
            if (pair) {
                RoutePathPlanner.remember(node, next);
            }
            LOGGER.info("[AutoRoutes] Etherwarp ({}): flying {} new warp(s) from here instead (not saved)", what, found.size());
            loadHop(node, first);
        });
        return true;
    }

    /** Ways round a crusher taken instead of waiting - read by the testkit. */
    private static int wallRounds;

    public static int wallRounds() {
        return wallRounds;
    }

    /** What a way round must save over waiting to be taken: its first look is a turn the saved warp may not need. */
    private static final int ROUND_MARGIN = 2;

    /**
     * A warp held by a crusher is flown round by warps that keep out of every sweep, when those land sooner than the wall
     * lets the saved ones through. On a tie, or with no such way ready, it waits. Nothing is saved.
     */
    private static boolean goRound(LocalPlayer player, RouteNode node) {
        BlockPos end = route == null || frame == null || AutoRoutesConfig.getInstance().isLegitMode() ? null : warpsEnd(node);
        if (end == null || !TeleportUtils.etherwarpable(end)) {
            return false;
        }
        int at = Math.max(hopIndex, 0);
        int left = hopIndex < 0 ? 1 : hops(node).size() - hopIndex;
        Vec3 from = hopIndex < 0 ? feet(player) : warpSpot;
        List<RouteNode.PathHop> round = RoutePathPlanner.roundWall(route, frame, node, from, RoutePathPlanner.goalFor(end), left);
        if (round == null || round.size() > left && com.killer560.hub.modules.Modules.installed("playerstats")
                && com.killer560.hub.playerstats.PlayerStatsFeature.manaLow()) {
            return false;
        }
        double per = warpTicks();
        double waiting = 0;
        for (int i = 0; i < left; i++) {
            RouteNode.PathHop h = i == 0 ? null : hops(node).get(at + i);
            Vec3 feet = h == null ? feet(player) : RouteCoords.toReal(frame, h.ox(), h.oy(), h.oz());
            int open = com.killer560.hub.crushers.CrusherField.opensIn(feet.add(0, TeleportUtils.eyeHeight(true), 0),
                    h == null ? warpLanding : RouteCoords.toReal(frame, h.lx(), h.ly(), h.lz()), (int) Math.ceil(waiting));
            if (open < 0) {
                return false;
            }
            waiting = open + per;
        }
        if (round.size() * per + ROUND_MARGIN >= waiting) {
            return false;
        }
        LOGGER.info("[AutoRoutes] Etherwarp ({}): a crusher holds it - going round in {} warp(s), about {} tick(s) against {} "
                + "waiting (not saved)", warpName(node), round.size(), Math.round(round.size() * per), Math.round(waiting));
        List<RouteNode.PathHop> next = new ArrayList<>(hops(node).subList(0, at));
        next.addAll(round);
        liveHops = next;
        replanPending = 0;
        replanStamp++;
        wallRounds++;
        loadHop(node, at);
        return true;
    }

    /** Ticks from a warp's use to its landing. */
    private static int landingTicks() {
        return WarpPace.landingsMeasured() > 0 ? WarpPace.slowestRecentLanding() : 4;
    }

    /** Ticks each warp of a row adds. */
    private static double warpTicks() {
        boolean chains = com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance().isChain() && route.path().isEmpty();
        return Math.max(20.0 / AutoRoutesConfig.getInstance().getEtherwarpsPerSecond(), chains ? 1 : landingTicks() + 1);
    }

    /** The block {@code node}'s warps end on: a pair's arrival, an etherwarp node's own landing. */
    private static BlockPos warpsEnd(RouteNode node) {
        if (node.type == RouteNode.Type.PATH) {
            RouteNode dest = route.pathDestination(node);
            return dest == null ? null : RoutePathPlanner.blockUnder(frame, dest);
        }
        return hopIndex < 0 ? warpTarget : RouteCoords.toRealBlock(frame, liveHops.get(liveHops.size() - 1).target());
    }

    /** No look lands even from the warp's own spot: its block is past the item's reach, or something stands where he would. */
    private static boolean warpHopeless(LocalPlayer player) {
        return warpTarget != null && warpSpot != null && (!RoutePathPlanner.reaches(warpSpot.x,
                warpSpot.y + TeleportUtils.eyeHeight(true), warpSpot.z, warpTarget,
                com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0)
                || warpLanding != null && !TeleportUtils.etherwarpable(warpTarget) && !player.level().noCollision(player,
                player.getDimensions(net.minecraft.world.entity.Pose.CROUCHING).makeBoundingBox(warpLanding)));
    }

    /** The server refused the warp and every resend of it, not for want of mana: the way on is planned again from here, never
     *  with that warp first. */
    private static boolean replanRefused(LocalPlayer player, RouteNode node) {
        if (warpRetries < MAX_REFUSED_RETRIES || teleportPacketSeen || actionOrigin == null
                || player.position().distanceTo(actionOrigin) >= 0.3
                || stepTicks <= WarpPace.refusedRetryTicks() + serverLagTicks()
                || com.killer560.hub.modules.Modules.installed("playerstats")
                && com.killer560.hub.playerstats.PlayerStatsFeature.warpUnpaid(player.getMainHandItem())) {
            return false;
        }
        if (warpTarget != null && replanPending == 0 && replansThisPair < MAX_REPLANS) {
            com.killer560.hub.livemap.autoclear.TripCache.refuseHop(actionOrigin,
                    Vec3.atCenterOf(warpTarget).add(0.0, 0.55, 0.0));
        }
        return replanHops(player, node, "refused " + (warpRetries + 1) + " times, no landing", stepTicks, 0,
                node.type != RouteNode.Type.PATH);
    }

    /**
     * A pair whose two nodes share one block has no saved warps. Standing there, it is done; moved off it (his own warp
     * during the BOOM stacked before it, 8 blocks off: Pressure Plates #26 -> #28, 2026-11-25 15:36:52, where the route
     * stopped "on the same block") the pair is planned from where he stands and flown, not saved (la-warpmiss-1126).
     *
     * @return true while handled here; false = no way from here, stop as before
     */
    private static boolean sameBlockPair(LocalPlayer player, RouteNode node, RouteNode dest) {
        if (player.position().distanceTo(RouteCoords.toReal(frame, dest.relativePos())) <= LANDING_TOLERANCE) {
            logActed(node, " (pair on one block, already on it)");
            finishAction();
            return true;
        }
        if (replanPending == 1) {
            if (holdDue("replan:", traceIndex(node))) {
                logHold("replan:", traceIndex(node), "node {} PATH: planning its one-block pair from where you stand",
                        nodeTag(node));
            }
            return true;
        }
        if (replanPending == 2 || replansThisPair >= MAX_REPLANS) {
            stop("no etherwarp from where you stand onto path #" + (route.indexOf(dest) + 1) + " (it shares #"
                    + (route.indexOf(node) + 1) + "'s block)");
            return true;
        }
        replansThisPair++;
        replanPending = 1;
        int stamp = ++replanStamp;
        Vec3 from = feet(player);
        LOGGER.info("[AutoRoutes] Node #{} PATH: its pair ends on its own block and you stand {} off it at {} - planning "
                + "from here", route.indexOf(node) + 1, String.format(java.util.Locale.ROOT, "%.1f",
                player.position().distanceTo(RouteCoords.toReal(frame, dest.relativePos()))), fmt(from));
        RoutePathPlanner.planFrom(route, frame, node, RoutePathPlanner.goalFor(RoutePathPlanner.blockUnder(frame, dest)),
                from, true, found -> {
            if (stamp != replanStamp || !running || activeNode != node || hopIndex >= 0) {
                return;
            }
            replanPending = found == null ? 2 : 0;
            if (found == null) {
                LOGGER.info("[AutoRoutes] Node #{} PATH: no warp from here onto its one-block pair", route.indexOf(node) + 1);
                return;
            }
            liveHops = found;
            hopReplans++;
            LOGGER.info("[AutoRoutes] Node #{} PATH: flying {} new warp(s) from here (not saved)", route.indexOf(node) + 1,
                    found.size());
            loadHop(node, 0);
        });
        return true;
    }

    /** Loads the warp after the one that just landed, false after the last. It goes on THIS tick: tickWarp returns true a
     *  tick after a use taken as landed on its prediction (zeroPingChainNow), or with the server's position packet. */
    private static boolean nextHop(RouteNode node) {
        if (hopIndex < 0 || hopIndex + 1 >= hops(node).size()) {
            return false;
        }
        loadHop(node, hopIndex + 1);
        return true;
    }

    /** Points the warp step at saved hop {@code i} of {@code node}. */
    private static void loadHop(RouteNode node, int i) {
        hopIndex = i;
        RouteNode.PathHop h = hops(node).get(i);
        warpYaw = RouteCoords.toRealYaw(frame, h.yaw());
        warpPitch = h.pitch();
        warpLanding = RouteCoords.toReal(frame, h.lx(), h.ly(), h.lz());
        warpTarget = RouteCoords.toRealBlock(frame, h.target());
        step = Step.PREP;
        stepTicks = 0;
        blockWaitTicks = 0;
        blockWaitSaid = false;
        pickWaitBlock = null;
        pickHeldTicks = 0;
        // Not standing where the plan stood (the first hop, fired from anywhere in the node's ring): aim from HERE at
        // the same block, with the aim the Interactive Map itself uses, if that ray really lands on it.
        LocalPlayer player = Minecraft.getInstance().player;
        warpSpot = RouteCoords.toReal(frame, h.ox(), h.oy(), h.oz());
        warpAimFrom = warpSpot;
        warpSavedYaw = warpYaw;
        warpSavedPitch = warpPitch;
        warpCentreTicks = 0;
        if (i == 0 && node.type == RouteNode.Type.PATH) {
            RoutePathPlanner.roundAhead(route, frame, node, hops(node), warpsEnd(node));
        }
        if (player != null) {
            reaimIfMoved(player, "path hop " + (i + 1));
        }
    }

    /** Path hops whose look was turned to inside the landing's own teleport answer - read by the testkit. */
    private static int answerTurns;

    public static int answerTurns() {
        return answerTurns;
    }

    /**
     * From {@code mixin/RightClickTeleportMixin}, on the client thread, as a server position packet is about to be applied
     * - before vanilla answers it with its accept and a position-and-look packet. While a path hop is in flight with a
     * block click unpaired (util/RightClick), the next hop's use must go along a look the server has heard, and the
     * in-flight turn in {@link #tickWarp} only gets to run on a tick between the use and the landing: a landing one tick
     * after its use (most of them on Hypixel) came back before it, so the next hop sat a turn tick ({@code waited 1
     * tick(s) for the server to hear its look}: 25 times in his 17:43 log). Turning the body here, to exactly the look
     * {@link #loadHop} will work out from this landing, puts that look in the teleport answer itself, which GrimAC takes as
     * no tick packet (it checks nothing there, testkit UseRotationWatch) and a 1.8 server takes as his look - so the hop goes
     * on the landing tick and its use, its look and the tick's movement packet all agree. Only for this hop's own landing
     * (within {@link #LANDING_TOLERANCE} of the planned feet), obvious mode, a next hop to fly.
     * <p>The same for an etherwarp NODE whose landing fires a bare etherwarp node (arwrong-1118: 11 of 32 such chains in
     * his 2026-11-18 routes waited that tick after a Secret Aura click - Altar #2-#5, Layers #10-#14): the next node's
     * look as its PREP and {@link #reaimIfMoved} will work it out from this landing.
     */
    public static void beforeTeleportAnswer(LocalPlayer player, Vec3 target) {
        digLookInAnswer(player, target);
        RouteNode node = activeNode;
        if (!running || node == null || step != Step.CONFIRM || player == null || target == null || warpLanding == null
                || AutoRoutesConfig.getInstance().isLegitMode() || !com.killer560.hub.util.RightClick.unpaired()
                || target.distanceTo(warpLanding) > LANDING_TOLERANCE) {
            return;
        }
        float yaw;
        float pitch;
        Vec3 origin;
        BlockPos hopTarget;
        String what;
        if (hopIndex >= 0 && hopIndex + 1 < hops(node).size()) {
            RouteNode.PathHop h = hops(node).get(hopIndex + 1);
            yaw = RouteCoords.toRealYaw(frame, h.yaw());
            pitch = h.pitch();
            origin = RouteCoords.toReal(frame, h.ox(), h.oy(), h.oz());
            hopTarget = RouteCoords.toRealBlock(frame, h.target());
            what = "path hop " + (hopIndex + 1) + " landing: body turned to hop " + (hopIndex + 2);
        } else {
            RouteNode next = node.type == RouteNode.Type.ETHERWARP && zpFeet == null && inFlight.isEmpty()
                    ? bareEtherwarpNext(node) : null;
            if (next == null || !next.hasLanding
                    || !landedIn(next, player.getBoundingBox().move(target.subtract(player.position())))) {
                return;
            }
            yaw = RouteCoords.toRealYaw(frame, next.yaw);
            pitch = next.pitch;
            origin = RouteCoords.toReal(frame, next.relativePos());
            hopTarget = landingBlock(RouteCoords.toReal(frame, next.landingX, next.landingY, next.landingZ));
            what = "node #" + (route.indexOf(node) + 1) + " landing: body turned to node #" + (route.indexOf(next) + 1);
        }
        Vec3 eye = new Vec3(target.x, target.y + TeleportUtils.eyeHeight(true), target.z);
        double range = com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0;
        // reaimIfMoved's own choice, from the spot the landing puts him on.
        if (!(target.distanceTo(origin) <= REAIM_EPSILON
                && TeleportUtils.holdsOn(eye, yaw, Mth.clamp(pitch, -90f, 90f), range, hopTarget))) {
            TeleportUtils.Rotation rot = TeleportUtils.reaim(eye, hopTarget, range, yaw, Mth.clamp(pitch, -90f, 90f));
            if (rot != null) {
                yaw = rot.yaw();
                pitch = rot.pitch();
            }
        }
        if (com.killer560.hub.util.RightClick.heard(player, yaw, pitch)) {
            return;
        }
        turnBody(player, player.getYRot() + Mth.wrapDegrees(yaw - player.getYRot()), Mth.clamp(pitch, -90f, 90f));
        answerTurns++;
        LOGGER.info("[AutoRoutes] {}'s look ({} / {}) inside the teleport answer - a block click is unpaired, so the "
                        + "server hears that look before its use", what, String.format(Locale.US, "%.2f", Mth.wrapDegrees(yaw)),
                String.format(Locale.US, "%.2f", pitch));
    }

    /** {@link #reaimIfMoved}: the look is right from where he stands (unchanged). */
    private static final int AIM_OK = 0;
    /** {@link #reaimIfMoved}: he moved and the look was worked out again from here. */
    private static final int AIM_CHANGED = 1;
    /** {@link #reaimIfMoved}: he is off the look's spot and no ray from here lands on the block. */
    private static final int AIM_NO_RAY = 2;

    /**
     * The warp's look is worked out for {@link #warpAimFrom}. If he is not there - more than a hundredth of a block off
     * by any axis - it is worked out again from where he is, at {@link #warpTarget}, with the Interactive Map's aim
     * (verified to land on that block from this eye).
     * <p>
     * Called when the warp is set up AND again on the tick the use goes out: the use is sent at the start of a tick,
     * so the server's position for it is exactly the one the client has now (the last movement packet's). Between the
     * two he may still be moving - a node armed mid-jump or mid-walk drifts a few tenths in the tick before the
     * sneak reaches the server - and an aim from the earlier spot misses the block from the later one.
     *
     * @return {@link #AIM_OK}, {@link #AIM_CHANGED}, or {@link #AIM_NO_RAY} (the look is left as it was)
     */
    private static int reaimIfMoved(LocalPlayer player, String what) {
        if (warpTarget == null || warpAimFrom == null) {
            return AIM_OK;
        }
        Vec3 at = feet(player);
        Vec3 eye = new Vec3(at.x, at.y + TeleportUtils.eyeHeight(true), at.z);
        double range = com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0;
        if (at.distanceTo(warpAimFrom) <= REAIM_EPSILON) {
            // On its spot: the saved look goes - unless it lands only for its exact float values. A path saved before
            // the planner proved its hops within EtherSearch.AIM_MARGIN can graze a block edge, and the server's reading
            // of the running yaw is a few bits off: his Doors #13 hop 3 (yaw -895.91) was refused at the jungle log at
            // -26, 244, -85 and the route stood 20 s until Route Stall (fullclear-1016 run 019). Such a look is aimed again.
            if (TeleportUtils.holdsOn(eye, warpYaw, Mth.clamp(warpPitch, -90f, 90f), range, warpTarget)) {
                return AIM_OK;
            }
        }
        TeleportUtils.Rotation rot = TeleportUtils.reaim(eye, warpTarget, range, warpYaw, Mth.clamp(warpPitch, -90f, 90f));
        if (rot == null) {
            if (holdDue("noray:", what.hashCode())) {
                logHold("noray:", what.hashCode(), "Etherwarp ({}): no ray from {} ({} off the look's spot {}) lands on {} - the look "
                                + "is left as it was (yaw {} pitch {})", what, fmt(at),
                        String.format(Locale.ROOT, "%.2f", at.distanceTo(warpAimFrom)), fmt(warpAimFrom),
                        warpTarget.toShortString(), String.format(Locale.ROOT, "%.2f", warpYaw),
                        String.format(Locale.ROOT, "%.2f", warpPitch));
            }
            return AIM_NO_RAY;
        }
        LOGGER.info("[AutoRoutes] Etherwarp ({}): re-aimed from {} ({} off {}) at {}: yaw {} pitch {}", what, fmt(at),
                String.format(Locale.US, "%.2f", at.distanceTo(warpAimFrom)), fmt(warpAimFrom), warpTarget.toShortString(),
                String.format(Locale.US, "%.2f", rot.yaw()), String.format(Locale.US, "%.2f", rot.pitch()));
        warpAimFrom = at;
        warpYaw = rot.yaw();
        warpPitch = rot.pitch();
        return AIM_CHANGED;
    }

    /**
     * No ray from where he stands lands on the warp's block. The ring reaches up to 0.8 either side of the node, and a
     * pillar or a slab edge can hide the block from part of it (Museum #10 from 0.45/0.45 off, 96-ar-398-offnode); the
     * saved look from there lands a block or more wide, which is what stranded killer560's 2026-10-07 run. So he steps
     * back onto the spot the look belongs to, by discrete key presses with the sneak held (slow and precise), and the
     * warp goes from there with that look. After {@link #CENTRE_TIMEOUT} ticks it goes with the saved look regardless.
     *
     * @return true while still stepping (nothing is sent this tick)
     */
    private static boolean stepOntoWarpSpot(LocalPlayer player, String what) {
        Vec3 pos = player.position();
        double dx = warpSpot.x - pos.x;
        double dz = warpSpot.z - pos.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        Vec3 v = player.getDeltaMovement();
        // The saved look belongs to the spot's EYE too: on a landing tick he stands 0.05 over it, and the saved look fired
        // from there went over a slab lip at the sim's -26, 259, -128 and was refused (1015-sim-pathland, Quartz Knight). He
        // drops onto the spot the next tick by himself (gravity, not a wait), so "on it" includes the height.
        // A hop's spot is the last hop's LANDING, 0.05 over the floor he settles on: on the floor under it is on it too
        // (acslow-1115: the height test alone never passed there, and every such step ran its 40 ticks at 0.00 off).
        double dy = warpSpot.y - pos.y;
        boolean settled = h <= CENTRE_TOLERANCE && player.onGround() && v.x * v.x + v.z * v.z < 0.0004
                && (Math.abs(dy) < REAIM_EPSILON || (dy > 0 && dy <= LANDING_LIFT + REAIM_EPSILON));
        if (warpCentreTicks == CENTRE_DONE) {
            return false;   // back on it or timed out on an earlier tick: said once, the send-time checks hold or send it
        }
        if (settled || warpCentreTicks > CENTRE_TIMEOUT) {
            clearMovement();
            LOGGER.info("[AutoRoutes] Etherwarp ({}): {} - firing the saved look from {}", what, settled
                    ? String.format(Locale.US, "back on its spot (%.2f off) after %d tick(s)", h, warpCentreTicks)
                    : String.format(Locale.US, "still %.2f off its spot after %d tick(s)", h, warpCentreTicks), fmt(pos));
            if (!settled && activeNode != null) {
                RouteTrace.timeout(traceIndex(activeNode), what, String.format(Locale.US, "never back on its spot %s "
                        + "(%.2f off) - firing the saved look from here, which may land elsewhere", fmt(warpSpot), h),
                        warpCentreTicks, pos);
            }
            warpYaw = warpSavedYaw;
            warpPitch = warpSavedPitch;
            warpAimFrom = pos;
            warpCentreTicks = CENTRE_DONE;
            return false;
        }
        if (warpCentreTicks == 0) {
            LOGGER.info("[AutoRoutes] Etherwarp ({}): no ray from {} lands on {} - stepping back onto its spot {} first",
                    what, fmt(pos), warpTarget.toShortString(), fmt(warpSpot));
        }
        warpCentreTicks++;
        wantForward = wantBackward = wantLeft = wantRight = false;
        // GrimAC mispredicts a SNEAKING step in the first ticks after a server teleport (plain keys too:
        // 62-argrim-1125-tp-walk-control), so the step waits those out with the sneak held (62-argrim-1125-tp-armed).
        if (h > CENTRE_TOLERANCE / 2 && execTicks - serverMovedAt > TP_STEP_WAIT_TICKS) {
            double yr = Math.toRadians(player.getYRot());
            double fwd = (dx * -Math.sin(yr) + dz * Math.cos(yr)) / h;
            double lft = (dx * Math.cos(yr) + dz * Math.sin(yr)) / h;
            wantForward = fwd > 0.38;
            wantBackward = fwd < -0.38;
            wantLeft = lft > 0.38;
            wantRight = lft < -0.38;
        }
        wantJump = false;
        wantSprint = false;
        wantSneak = true;
        return true;
    }

    /** How close (blocks, horizontally) to a warp's spot counts as back on it when stepping there. */
    private static final double CENTRE_TOLERANCE = 0.12;
    /** Route tick of the last server position packet that moved him (a teleport or a correction). */
    private static long serverMovedAt = Long.MIN_VALUE / 2;
    /** Ticks after such a packet before a step back presses a movement key (see {@link #stepOntoWarpSpot}). */
    private static final int TP_STEP_WAIT_TICKS = 1;
    /** Ticks to spend stepping back onto a warp's spot before firing the saved look regardless. */
    private static final int CENTRE_TIMEOUT = 40;
    /** {@link #warpCentreTicks} once this warp's step back is over (on its spot, or timed out): it is not tried again. */
    private static final int CENTRE_DONE = Integer.MAX_VALUE;
    /** How far a landing stands over the floor (the planner's {@code y + 1.05} landing on a full block). */
    private static final double LANDING_LIFT = 0.05;
    /** A path hop this far (blocks, horizontally) off its spot is planned again from where he stands, not stepped back to. */
    private static final double STEP_BACK_MAX = 1.0;
    /** The warp's saved look in world terms (a node's recorded one, a hop's planned one), for {@link #stepOntoWarpSpot}. */
    private static float warpSavedYaw;
    private static float warpSavedPitch;

    /** How far (blocks) from the spot a warp's look belongs to still counts as standing on it. */
    private static final double REAIM_EPSILON = 0.01;

    /** A container's menu is open on the server (a chest the route or he clicked), whether or not its screen is drawn yet. */
    private static boolean containerMenuOpen(LocalPlayer player) {
        return player.containerMenu != player.inventoryMenu;
    }

    /**
     * One etherwarp, from {@link #warpYaw}/{@link #warpPitch} onto {@link #warpLanding}: an ew node's own, or one hop
     * of a path. Fire tick: slot, sneak and aim are all asked for at once. The use goes out as soon as the server has
     * the sneak - this very tick when the last input packet already carried shift, otherwise the next tick, after this
     * tick's input packet has carried it. A swap costs no tick: the held-item packet is sent before either.
     * <p>
     * If the block it lands on is not there (killer560, 2026-10-05: "let's say it needs to etherwarp to a block that
     * isn't there then have it wait till the block is back") nothing is sent: the route holds, sneak still down, says
     * so once in chat, and warps the tick the block is back - or stops after {@link #BLOCK_WAIT_TIMEOUT}.
     *
     * @return true on the tick the server-confirmed landing is seen
     */
    private static boolean tickWarp(Minecraft client, LocalPlayer player, RouteNode node) {
        if (containerMenuOpen(player)) {
            // Held until the container's menu is closed: a sneak through its close is MultiActionsD.
            wantSneak = false;
            return false;
        }
        if (step == Step.PREP && unsneakAt == execTicks && player.getLastSentInput().shift()) {
            return false; // an UNSNEAK node let go this tick: its shift-up goes to the server before this warp sneaks again
        }
        if (step == Step.PREP && dropHold(client, player, node)) {
            wantSneak = true;
            return false;
        }
        if (step == Step.PREP) {
            warpPacedTicks = 0;
            warpTurnFirstTicks = 0;
            warpClickGapTicks = 0;
            clickGapSaid = false;
            warpAimHoldTicks = 0;
            warpRetries = 0;
            ackRetries = 0;
            warpForced = false;
            plainAsked = false;
            int slot = ItemIdentity.findEtherwarpSlot(player);
            if (slot < 0) {
                LOGGER.info("[AutoRoutes] Etherwarp: no hotbar item with ethermerge / ETHERWARP_CONDUIT");
                stop("no etherwarp item in the hotbar");
                return false;
            }
            select(client, player, slot);
            warpSpentFromSlot = -1;
            LOGGER.info("[AutoRoutes] Etherwarp PREP ({}{}): slot {} {}, sneak {} at the server, look {} / {}, target {}, "
                            + "landing {}, pace next at {} (now {})", nodeTag(node),
                    hopIndex >= 0 ? " hop " + (hopIndex + 1) + "/" + hops(node).size() : "", slot + 1,
                    ItemIdentity.skyblockId(player.getInventory().getItem(slot)),
                    player.getLastSentInput().shift() ? "already" : "not yet",
                    String.format(Locale.ROOT, "%.2f", warpYaw), String.format(Locale.ROOT, "%.2f", warpPitch),
                    warpTarget == null ? "none" : warpTarget.toShortString(), fmt(warpLanding),
                    nextWarpAt == Double.NEGATIVE_INFINITY ? "-" : String.format(Locale.ROOT, "%.1f", nextWarpAt), execTicks);
            forceSneak = true;
            unsneakAt = -1;
            wantSneak = true;
            aimAt(warpYaw, warpPitch, node);
            warpResend = false;
            step = Step.AIM;
            stepTicks = 0;
        }
        if (step == Step.AIM && warpResend && teleportPacketSeen && inFlight.isEmpty() && landed(player, warpLanding)) {
            // The landing of the use before came in at this tick's start, after the resend was committed: no second warp.
            LOGGER.info("[AutoRoutes] Etherwarp: the landing came in before the resend - resend dropped");
            warpResend = false;
            step = Step.CONFIRM;
        }
        if (step == Step.AIM) {
            wantSneak = true;
            boolean breakerHand = breakerHasHand(client);
            if (warpSpentFromSlot >= 0) {
                LOGGER.info("[AutoRoutes] Etherwarp: the breaker use paired the stored click - etherwarp item back (slot {})",
                        warpSpentFromSlot + 1);
                // Last tick a Dungeon Breaker use paired the stored block click (spendStaleClickFirst): the etherwarp item
                // goes back in hand now, and the use below goes with it in this same tick.
                select(client, player, warpSpentFromSlot);
                warpSpentFromSlot = -1;
            } else if (!ItemIdentity.isEtherwarpItem(player.getMainHandItem()) && !breakerHand
                    && !(com.killer560.hub.modules.Modules.installed("playerstats")
                    && com.killer560.hub.playerstats.ManaHand.holds(player)
                    && !com.killer560.hub.playerstats.ManaHand.hisClick(client))) {
                // Back in AIM for a second send (refused, eaten, or his click) after he changed slots while it waited:
                // PREP's select is behind it, so the resend went out with whatever he held - BAT_WAND and
                // ITEM_SPIRIT_BOW on 2026-10-19 15:07:37 / 15:08:30, "sending it once more" with no warp at all.
                int slot = ItemIdentity.findEtherwarpSlot(player);
                if (slot >= 0) {
                    LOGGER.info("[AutoRoutes] Etherwarp: {} in hand at the send - selecting the etherwarp item (slot {})",
                            ItemIdentity.skyblockId(player.getMainHandItem()), slot + 1);
                    select(client, player, slot);
                } else {
                    if (holdDue("noether:", traceIndex(node))) {
                        logHold("noether:", traceIndex(node), "Etherwarp: {} in hand at the send and no etherwarp item in "
                                + "the hotbar now", ItemIdentity.skyblockId(player.getMainHandItem()));
                    }
                }
            }
            if (com.killer560.hub.util.HotbarSelect.refused()) {
                return false; // the warp item is not in hand yet
            }
            if (!warpForced && com.killer560.hub.util.RightClick.teleportDue(usesAtBegin)) {
                // A Hyperion of his sent just before the run began moves him before the server reads this warp.
                if (holdDue("owntp:", traceIndex(node))) {
                    logHold("owntp:", traceIndex(node), "Etherwarp ({}): your own teleport from before the run is still on its "
                            + "way - the warp goes from where it puts you", nodeTag(node));
                }
                return false;
            }
            // His left click goes out this tick in handleKeybinds, after us, aimed by his view: GrimAC judges the hit by the
            // looks this tick reports, so the body faces his view now and the warp turns and goes after it (arsneak-1116,
            // 62-argrim-1116-ar-same-*-attack: the use and a turned body in his attack's tick drew Hitboxes). Not while a
            // missing landing block or a pick holds the warp: there his click is the one that sends it (below).
            // A warp held because no look lands or a block stands in its line says "left click to send it": that click is
            // taken here, before vanilla could make it an attack, and the warp goes as it is (arstuck-1125: four of his
            // clicks on 2026-11-25 went out as Dungeon Breaker digs and the warp stayed held).
            if ((warpAimHoldTicks > 0 || lineWaitTicks > 0) && takeSkipClick(client)) {
                forceWarpPastHold(node, lineWaitTicks > 0 ? "a block in its line" : "no look from here lands on "
                        + (warpTarget == null ? "?" : warpTarget.toShortString()),
                        Math.max(warpAimHoldTicks, lineWaitTicks), true);
            }
            // His drop key and his bow let go hold it too (ActionGate.hisActGoesThisTick).
            if (!AutoRoutesConfig.getInstance().isLegitMode() && blockWaitTicks == 0 && pickWaitBlock == null
                    && com.killer560.hub.util.ActionGate.hisActGoesThisTick(client)) {
                BODY.giveBack(player);
                if (holdDue("hisattack:", traceIndex(node))) {
                    logHold("hisattack:", traceIndex(node), "Etherwarp ({}): your attack goes out this tick - the body faces "
                            + "your view for it, the warp goes after", nodeTag(node));
                }
                return false;
            }
            // A warp goes after his own queued right click, not before it in one tick: his block click after our bare
            // use_item is GrimAC PacketOrderN (and RotationPlace on a retry). Not a first send held for its line or
            // landing: a node run again for it goes first, with its own item in hand.
            if (!AutoRoutesConfig.getInstance().isLegitMode()
                    && (warpRetries + ackRetries > 0 || (lineWaitTicks == 0 && warpAimHoldTicks == 0 && blockWaitTicks == 0))
                    && com.killer560.hub.util.ActionGate.hisClickQueued(client.options.keyUse)) {
                BODY.giveBack(player);
                if (holdDue("hisuse:", traceIndex(node))) {
                    logHold("hisuse:", traceIndex(node), "Etherwarp ({}): your right click goes out this tick - the warp is sent "
                            + "after it", nodeTag(node));
                }
                return false;
            }
            // A right click on a block may be waiting on the server for its second half (util/RightClick): the server
            // must hear this warp's look before the use, or the use is taken as that click's end and nothing happens.
            // Turned here, while the sneak is still on its way to the server, it costs no tick.
            if (!AutoRoutesConfig.getInstance().isLegitMode()
                    && com.killer560.hub.util.RightClick.mustTurnFirst(player, zpFeet, warpYaw, warpPitch, "[AutoRoutes] Etherwarp", true)) {
                if (holdDue("turnearly:", traceIndex(node))) {
                    logHold("turnearly:", traceIndex(node), "Etherwarp ({}): a block click is unpaired - turning the body to "
                            + "the warp's look while the sneak is on its way ({} tick(s) in AIM)", nodeTag(node), stepTicks);
                }
                turnBody(player, player.getYRot() + Mth.wrapDegrees(warpYaw - player.getYRot()),
                        Mth.clamp(warpPitch, -90f, 90f));
            }
            // The reference ClearExecutor's rule, kept: never use before the SERVER has the sneak, or the warp is a plain AOTV
            // hop. lastSentInput is what the last ServerboundPlayerInputPacket said, and that packet was sent before
            // anything this tick sends, so the server applies the sneak first (handlePlayerInput -> setShiftKeyDown).
            // No round trip to wait for.
            float[] plain = player.getLastSentInput().shift() || warpForced ? null
                    : plainLook(player, node, hopIndex, feet(player), warpTarget);
            if (plain == null && !player.getLastSentInput().shift()) {
                if (stepTicks > SNEAK_TIMEOUT) {
                    LOGGER.info("[AutoRoutes] Etherwarp: sneak never reached the server (client shift={}, input mixin={})",
                            player.isShiftKeyDown(), mixinApplied);
                    RouteTrace.timeout(traceIndex(node), traceWhat(node), "sneak never reached the server (no shift in "
                            + "the last input packet)", stepTicks, player.position());
                    stop("couldn't start sneaking for the etherwarp");
                } else {
                    if (holdDue("sneak:", traceIndex(node))) {
                        logHold("sneak:", traceIndex(node), "Etherwarp ({}): waiting for the sneak to reach the server ({} of "
                                + "{} tick(s), client shift {})", nodeTag(node), stepTicks, SNEAK_TIMEOUT,
                                player.isShiftKeyDown());
                    }
                }
                return false;
            }
            if (chainHeld()) {
                if (holdDue("chainhold:", traceIndex(node))) {
                    logHold("chainhold:", traceIndex(node), "Etherwarp ({}): a chain broke {} tick(s) ago - nothing is sent "
                            + "until its warps are answered ({} tick(s) left)", nodeTag(node), execTicks - chainHoldFrom,
                            Math.max(1, chainHoldTicks() - (execTicks - chainHoldFrom)));
                }
                return false;
            }
            if (sneakReadyAge < 0) {
                sneakReadyAge = actionAge;
                LOGGER.debug("[AutoRoutes] Etherwarp: the server has the sneak {} tick(s) after firing", actionAge);
            }
            if (!warpForced && (!landingBlockThere(client) || pickStillStanding(client, player, node))) {
                // Held with no time limit of its own (a pick, up to 60 s for a missing block): his left click goes off.
                // A standing breaker pick is bounded (acrev-trap-1122: Spider stood 78 t on one its breaker skipped): the
                // rest of the pair is planned round it, and past PICK_FORCE_AFTER the warp goes as his click would send it.
                boolean pickHold = blockWaitTicks == 0 && pickWaitBlock != null;
                String pickWhy = "breaker block " + (pickWaitBlock == null ? "?" : pickWaitBlock.toShortString())
                        + " in the way";
                if (!running || activeNode != node
                        || (blockWaitTicks > 0 && hopIndex >= 0 && replanHops(player, node, "landing block "
                                + warpTarget.toShortString() + " missing", blockWaitTicks, REPLAN_AFTER_LANDING, false))
                        || (pickHold && replanHops(player, node, pickWhy, pickHeldTicks, PICK_REPLAN_AFTER, true))) {
                    return false;
                }
                boolean clicked = takeSkipClick(client);
                if (!clicked && !(pickHold && pickHeldTicks >= PICK_FORCE_AFTER)) {
                    return false;
                }
                forceWarpPastHold(node, blockWaitTicks > 0 ? "landing block " + warpTarget.toShortString() + " missing"
                        : pickWhy, blockWaitTicks > 0 ? blockWaitTicks : pickHeldTicks, clicked);
            }
            int warpSlot = breakerHand ? ItemIdentity.findEtherwarpSlot(player) : -1;
            if (warpSlot >= 0) {
                select(client, player, warpSlot); // the wait ended with the block still up
                if (com.killer560.hub.util.HotbarSelect.refused()) {
                    return false;
                }
            }
            if (!warpAimReady(player)) {
                if (holdDue("legitaim:", traceIndex(node))) {
                    logHold("legitaim:", traceIndex(node), "Etherwarp ({}): legit camera turn still settling ({} off, {} "
                            + "tick(s), gives up past {})", nodeTag(node), RouteRotation.error(), stepTicks, WARP_AIM_GIVE_UP);
                }
                return false;
            }
            // Etherwarps Per Second: not before the pace allows. Sneak stays held while it waits.
            if (execTicks < Math.ceil(nextWarpAt - 1e-9)) {
                warpPacedTicks++;
                if (holdDue("pace:", traceIndex(node))) {
                    logHold("pace:", traceIndex(node), "Etherwarp ({}): paced by Etherwarps Per Second - next warp at tick {}, "
                            + "now {}", nodeTag(node), String.format(Locale.ROOT, "%.1f", nextWarpAt), execTicks);
                }
                return false;
            }
            // The use goes out now, from where the server has him now: aim from here if he moved since the aim was
            // worked out. Obvious mode puts the look in the use packet itself, so it simply goes; legit mode turns the
            // camera to it first (aimReady's settle, or its timeout).
            String what = warpName(node);
            int aim = reaimIfMoved(player, what);
            if (aim == AIM_NO_RAY && !AutoRoutesConfig.getInstance().isLegitMode() && lineUnseen(player)) {
                if (warpAimHoldTicks == 0) {
                    if (holdDue("unseen:", traceIndex(node))) {
                        logHold("unseen:", traceIndex(node), "Etherwarp ({}): the line to {} crosses a chunk this client was never "
                                + "sent - the saved look goes from its spot", what, warpTarget.toShortString());
                    }
                }
                warpYaw = warpSavedYaw;
                warpPitch = warpSavedPitch;
                warpAimFrom = feet(player);
            } else if (aim == AIM_NO_RAY && warpSpot != null && zpFeet == null
                    && (hopIndex < 0 || Math.hypot(warpSpot.x - player.getX(), warpSpot.z - player.getZ()) <= STEP_BACK_MAX)
                    && !warpHopeless(player) && !fellBelowSpot(player) && stepOntoWarpSpot(player, what)) {
                return false;
            }
            if (aim != AIM_OK && AutoRoutesConfig.getInstance().isLegitMode()) {
                if (holdDue("legitreaim:", traceIndex(node))) {
                    logHold("legitreaim:", traceIndex(node), "Etherwarp ({}): look changed at the send ({}) - legit camera "
                            + "turns to it first", what, aim == AIM_CHANGED ? "re-aimed from here" : "no ray from here");
                }
                aimAt(warpYaw, warpPitch, node);
                return false;
            }
            // Every warp sent a tick after a chest or lever click met its await got no landing on Hypixel (2026-10-14):
            // the server traced the use along the look Secret Aura clicked the chest with, met the chest, and took the
            // use as the click's second half (util/RightClick). So when a block click is unpaired the server hears this
            // look first - turned on the firing tick above when the sneak was not yet out, which costs nothing; only a
            // warp that would otherwise go on the click's own tick waits, one tick.
            // The server's ray along this look (from the 1.8 eye) meets a block this client's look cannot reach, so no
            // click could pair the use and the server would drop it: aim at the same block along a look whose rays agree.
            // turnFirst below then turns to it - the one tick, only on that mismatch (killer560, 2026-10-15).
            if (!AutoRoutesConfig.getInstance().isLegitMode() && warpTarget != null) {
                Vec3 at = feet(player);
                float[] re = com.killer560.hub.util.RightClick.reaimIfUnpairable(client, player, zpFeet,
                        new Vec3(at.x, at.y + TeleportUtils.eyeHeight(true), at.z), warpTarget,
                        com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0,
                        player.getYRot() + Mth.wrapDegrees(warpYaw - player.getYRot()), Mth.clamp(warpPitch, -90f, 90f),
                        "[AutoRoutes] Etherwarp");
                if (re != null) {
                    LOGGER.info("[AutoRoutes] Etherwarp ({}): server and client rays disagree - re-aimed at {}: {} / {} -> "
                                    + "{} / {}", what, warpTarget.toShortString(),
                            String.format(Locale.ROOT, "%.2f", warpYaw), String.format(Locale.ROOT, "%.2f", warpPitch),
                            String.format(Locale.ROOT, "%.2f", re[0]), String.format(Locale.ROOT, "%.2f", re[1]));
                    warpYaw = re[0];
                    warpPitch = re[1];
                    warpAimFrom = at;
                }
            }
            // Before the line and landing checks: a slice in the way moves on, and they would plan round it.
            // Judged from the eye the server will have: a chained warp goes before he has moved.
            if (warpLanding != null && com.killer560.hub.crushers.CrusherField.warpBlocked(
                    feet(player).add(0, TeleportUtils.eyeHeight(true), 0), warpLanding)) {
                if (goRound(player, node)) {
                    return tickWarp(client, player, node);
                }
                if (holdDue("crusher:", traceIndex(node))) {
                    logHold("crusher:", traceIndex(node), "Etherwarp ({}): held - a crusher is in the line or at the landing", what);
                }
                return false;
            }
            boolean gate = !warpForced && warpLanding != null && warpTarget != null
                    && com.killer560.hub.livemap.autoclear.LevelEtherGrid.gateUp()
                    && com.killer560.hub.livemap.autoclear.LevelEtherGrid.gateLeft(feet(player).add(0, TeleportUtils.eyeHeight(true), 0),
                    warpLanding, warpTarget) > 0;
            if (gate && gateWay(player, node, Math.max(hopIndex, 0))) {
                return activeNode == node && tickWarp(client, player, node);
            }
            // A block that was not there when the node was placed, standing in its line: his rule is to wait for it to
            // move (newBlockInLine), not to aim round it - so this goes before the landing check below.
            if (hopIndex < 0 && !warpForced && newBlockInLine(client, player, node)) {
                if (activeNode != node) {
                    return false; // a breaker node runs again first (rerunBreakerFor); the warp is stacked after it
                }
                if (!takeSkipClick(client)) {
                    return false; // no time limit (his rule): only his click sends it past the block
                }
                forceWarpPastHold(node, "block " + (lineWaitBlock == null ? "?" : lineWaitBlock.toShortString())
                        + " in its line", lineWaitTicks, true);
            }
            if (!warpForced && !aimLandsOnTarget(client, player, node, what)) {
                // killer560, 2026-10-19: "No node may ever Etherwarp wrong." The look about to go does not land on the
                // planned block from where he stands, and none that does could be found: nothing is sent (sneak held). The
                // same test runs every tick, so it goes the tick a look lands (he settles, a block moves); his left click
                // sends it as it is. Before turnFirst, so a look replaced here is the one the server is told.
                // A gate falling in the line is waited for or passed by gateWay above, never planned round unpriced.
                if (!running || activeNode != node || !gate && replanHops(player, node, "no look from here lands on "
                        + warpTarget.toShortString(), warpAimHoldTicks,
                        warpHopeless(player) || fellBelowSpot(player) || RoutePathPlanner.knownDead(node) ? 1 : REPLAN_AFTER,
                        node.type != RouteNode.Type.PATH) || !takeSkipClick(client)) {
                    return false;
                }
                forceWarpPastHold(node, "no look from here lands on " + warpTarget.toShortString(), warpAimHoldTicks, true);
            }
            // The sneak went out within the last two ticks (the use is in a tick-start packet, so it needs the extra tick: a one-tick
            // window still cast standing in 1 of 4 runs): Hypixel may cast this warp from his standing eye (1.62, not 1.27) and land
            // a block or two further. The look goes where both eyes land on the block, no tick spent; with no such look the warp
            // waits one tick for the sneak to age (standeye-ar-1123; the same helper Auto Clear's hops use).
            if (plain == null && !plainAsked && !warpForced && opensChain() && com.killer560.hub.modules.Modules.installed("playerstats")
                    && com.killer560.hub.playerstats.PlayerStatsFeature.manaLow()
                    && plainLook(player, node, hopIndex, feet(player), warpTarget) != null) {
                // The bar runs dry soon: a tick to let the sneak go buys this warp for a quarter of the mana.
                plainAsked = true;
                wantSneak = false;
                sneakUpAt = execTicks;
                return false;
            }
            if (plain != null) {
                warpYaw = plain[0];
                warpPitch = plain[1];
                warpAimFrom = feet(player);
            } else if (!warpForced && warpTarget != null && !AutoRoutesConfig.getInstance().isLegitMode()
                    && com.killer560.hub.zpew.ZeroPingEtherwarp.sneakUnheard()) {
                Vec3 at = feet(player);
                float[] both = com.killer560.hub.util.RightClick.aimForBothEyes(client, player, zpFeet, at, warpTarget,
                        com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0,
                        player.getYRot() + Mth.wrapDegrees(warpYaw - player.getYRot()), Mth.clamp(warpPitch, -90f, 90f));
                if (both == null && com.killer560.hub.zpew.ZeroPingEtherwarp.sneakFresh(2)) {
                    if (holdDue("freshsneak:", traceIndex(node))) {
                        logHold("freshsneak:", traceIndex(node), "Etherwarp ({}): no look lands on {} from both the standing and "
                                + "the crouched eye - waiting a tick for the sneak to reach the server", what, warpTarget.toShortString());
                    }
                    return false;
                }
                if (both != null && (both[0] != warpYaw || both[1] != warpPitch)) {
                    LOGGER.info("[AutoRoutes] Etherwarp ({}): sneak still fresh - re-aimed {} / {} -> {} / {} so the standing eye "
                                    + "lands on {} too", what, String.format(Locale.ROOT, "%.2f", warpYaw),
                            String.format(Locale.ROOT, "%.2f", warpPitch), String.format(Locale.ROOT, "%.2f", both[0]),
                            String.format(Locale.ROOT, "%.2f", both[1]), warpTarget.toShortString());
                    warpYaw = both[0];
                    warpPitch = both[1];
                    warpAimFrom = at;
                    standingReaims++;
                }
            }
            if (turnFirst(player, warpYaw, warpPitch, "[AutoRoutes] Etherwarp")) {
                warpTurnFirstTicks++;
                if (holdDue("turnfirst:", traceIndex(node))) {
                    logHold("turnfirst:", traceIndex(node), "Etherwarp ({}): waiting for the server to hear the look first "
                            + "(a block click is unpaired), {} tick(s) so far", what, warpTurnFirstTicks);
                }
                return false;
            }
            if (com.killer560.hub.modules.Modules.installed("playerstats")
                    && com.killer560.hub.playerstats.ManaWaits.note("route warp",
                    com.killer560.hub.playerstats.ManaHand.waits(client, player, plain == null))) {
                wantSneak = plain == null;
                sneakUpAt = plain == null ? -1 : execTicks;
                if (holdDue("mana:", traceIndex(node))) {
                    logHold("mana:", traceIndex(node), "Etherwarp ({}): held - not enough mana for Aspect of the Void (the "
                            + "action bar says so); the use goes once mana is back", what);
                }
                return false;
            }
            if (clickGapHolds(player, node, what)) {
                return false;
            }
            // Before the breaker use too: sent now it queues behind the close and goes out next tick, with the warp item in hand.
            if (useWaitsForHeldClose(node, "Etherwarp (" + what + ")")) {
                return false;
            }
            if (spendStaleClickFirst(client, player)) {
                warpTurnFirstTicks++;
                return false;
            }
            notePacedWarp();
            actionOrigin = feet(player);
            teleportPacketSeen = false;
            warpResend = false;
            int eatenBefore = com.killer560.hub.util.RightClick.barePairedUses();
            int seqBefore = com.killer560.hub.util.RightClick.lastUseSequence();
            useHeldItem(client, player, warpYaw, warpPitch, false);
            if (replanPending == 1) {
                // A look came back while the way on was being planned again: that plan is for a warp that has gone now.
                LOGGER.info("[AutoRoutes] Etherwarp ({}): it went after all - the plan being made is dropped", what);
                replanStamp++;
                replanPending = 0;
            }
            warpEaten = com.killer560.hub.util.RightClick.barePairedUses() > eatenBefore;
            int seqAfter = com.killer560.hub.util.RightClick.lastUseSequence();
            warpUseSeq = seqAfter != seqBefore ? seqAfter : -1;
            warpPlain = plain != null;
            if (warpPlain) {
                plainHops++;
                warpLanding = landingOn(warpTarget);
            }
            noteWarpSent(node);
            wantSneak = true;
            LOGGER.info("[AutoRoutes] Etherwarp use sent ({}{}) at tick {}: from {} look {} / {} | seq {} | taken as a click's "
                            + "second half {} | retry {} of {} | refusal called past {} tick(s) | server lag {}{}",
                    nodeTag(node), hopIndex >= 0 ? " hop " + (hopIndex + 1) : "", execTicks, fmt(actionOrigin),
                    String.format(Locale.ROOT, "%.2f", warpYaw), String.format(Locale.ROOT, "%.2f", warpPitch), warpUseSeq,
                    warpEaten, warpRetries + ackRetries, 2 * MAX_REFUSED_RETRIES, WarpPace.refusedRetryTicks(), serverLagTicks(),
                    warpPlain ? " | plain teleport, no sneak" : "");
            RouteTrace.sent(traceIndex(node), traceWhat(node), actionOrigin, warpTarget, blockName(warpTarget), warpYaw,
                    warpPitch);
            logActed(node, (hopIndex >= 0 ? " (path warp " + (hopIndex + 1) + "/" + hops(node).size() + ")" : "")
                    + (warpPacedTicks > 0 ? " (paced " + warpPacedTicks + " tick(s) by Etherwarps Per Second)" : "")
                    + (warpTurnFirstTicks > 0 ? " (waited " + warpTurnFirstTicks + " tick(s) for the server to hear its "
                    + "look - a block click was unpaired)" : "")
                    + (warpClickGapTicks > 0 ? " (click-gap hold " + warpClickGapTicks + " tick(s))" : "")
                    + " (sneak " + (hopIndex > 0 ? "held from the last warp" : sneakReadyAge == awaitDoneAge ? "already held"
                    : "went out in the firing tick's input packet") + ", "
                    + ItemIdentity.skyblockId(player.getMainHandItem()) + ")");
            step = Step.CONFIRM;
            stepTicks = 0;
            warpSlowSaid = false;
            cameraGraceTicks = LANDING_TIMEOUT + 5;
            return false;
        }
        if (step == Step.CONFIRM) {
            wantSneak = true;
            // A block click is unpaired on the server (util/RightClick): while this hop is in flight the body already turns
            // to the NEXT hop's look - its use has gone and its own look was reported last tick - so the server has heard
            // that look by the time he lands and the next hop goes on the landing tick, not one later.
            // Zero Ping Chain: a warp is never taken as landed while an earlier one is still in flight (its packet would
            // read as this one's), and the warp before the next etherwarp node is taken as landed on its prediction.
            // After a broken chain only its very tile is this warp's landing: the use was cast from a spot he never reached.
            boolean landedNow = inFlight.isEmpty() && (chainRefire.isEmpty() || teleportPacketSeen && warpLanding != null
                    && onTile(player.position(), warpLanding)) && landed(player, warpLanding);
            if (!landedNow && zeroPingChainNow(player, node)) {
                return true;
            }
            if (!landedNow && stepTicks >= 1 && hopIndex >= 0 && hopIndex + 1 < hops(node).size()
                    && !AutoRoutesConfig.getInstance().isLegitMode() && com.killer560.hub.util.RightClick.unpaired()) {
                RouteNode.PathHop next = hops(node).get(hopIndex + 1);
                float nextYaw = RouteCoords.toRealYaw(frame, next.yaw());
                if (!com.killer560.hub.util.RightClick.heard(player, nextYaw, next.pitch())) {
                    if (holdDue("prehop:", traceIndex(node))) {
                        logHold("prehop:", traceIndex(node), "path hop {} in flight - body turned to hop {}'s look early "
                                + "(a block click is unpaired)", hopIndex + 1, hopIndex + 2);
                    }
                    turnBody(player, player.getYRot() + Mth.wrapDegrees(nextYaw - player.getYRot()),
                            Mth.clamp(next.pitch(), -90f, 90f));
                }
            }
            if (landedNow) {
                LOGGER.info("[AutoRoutes] Etherwarp: landed at {} {} tick(s) after the use ({} from firing)",
                        fmt(player.position()), stepTicks, actionAge);
                if (teleportPacketSeen) {
                    WarpPace.noteLandingTicks(stepTicks, stepLag);
                    lastLandingAt = execTicks;
                    if (burstWarps > 1) { // the last warp of a chain that left in one tick: all of it landed
                        com.killer560.hub.zpew.ZeroPingEtherwarp.cleanBurst(burstWarps);
                    }
                }
                noteSecretGap((hopIndex >= 0 ? "hop " + (hopIndex + 1) + " " : "") + "landed " + stepTicks
                        + " tick(s) after its use");
                boolean onTarget = checkLandingBlock(client, player, node);
                RouteTrace.landed(traceIndex(node), traceWhat(node), actionOrigin, player.position(), warpTarget, onTarget,
                        teleportPacketSeen, stepTicks);
                landingConfirmed = teleportPacketSeen;
                // Whether the sneak stays held for what comes next is planSneak's call, from finishAction.
                RouteRotation.rebase();
                cameraGraceTicks = 3;
                rejoinPathAfterTeleport(player, node);
                return true;
            } else if (!teleportPacketSeen && stepTicks > warpRoundTripTicks() && takeSkipClick(client)) {
                // killer560, 2026-10-19: a left click on a node that is waiting makes it go off. A round trip on with no
                // teleport this warp is waiting, not flying: his click sends it again now, as his own second right
                // click would, instead of sitting out the 60-tick timeout below.
                LOGGER.info("[AutoRoutes] Left click on node #{} {}: released its wait for the landing ({} tick(s), no "
                        + "teleport, ack {}) - sending the warp again", route.indexOf(node) + 1, node.type, stepTicks,
                        com.killer560.hub.util.ChestWindows.acked(warpUseSeq) ? "in" : "not in");
                noteSecretGap("no landing " + stepTicks + " tick(s) after the use - your left click sent it again");
                warpEaten = false;
                warpResend = true;
                step = Step.AIM;
                stepTicks = 0;
                return false;
            } else if (warpEaten && !teleportPacketSeen && (com.killer560.hub.util.ChestWindows.ran(warpUseSeq)
                    || stepTicks > com.killer560.hub.util.RightClick.eatenRetryTicks() + serverLagTicks())) {
                // The use went out as the second half of an unpaired block click (util/RightClick: the server's ray met a
                // block this client could not click, and no other look landed with rays that agree). That use cleared the
                // server's stored click whatever became of it, so the same warp sent again is an ordinary right click and
                // fires - one round trip lost, where the 61-tick timeout below left him off every node's ring until Route
                // Stall stopped the route (fullclear-1016: Crypt #5, Cathedral #15).
                LOGGER.info("[AutoRoutes] Etherwarp: no landing {} tick(s) after a use the server took as the block "
                        + "click's second half - the click is paired now, sending the warp again", stepTicks);
                noteSecretGap("no landing " + stepTicks + " tick(s) after a use taken as the click's second half - sent again");
                warpEaten = false;
                eatenResends++;
                warpResend = true;
                step = Step.AIM;
                stepTicks = 0;
                return false;
            } else if (chainRefire.isEmpty() && !teleportPacketSeen && actionOrigin != null
                    && player.position().distanceTo(actionOrigin) < 0.3 && (refusedAtAck() || refusedByTime())
                    && (stepBackRetry(player, node) || retryAim(player))) {
                // The server refused the warp (its ray stopped short - his Doors #13 hop 3 on a jungle log, fullclear-1016
                // run 019) and he has not moved. Aimed again from where he stands with a look that holds, it goes once
                // more; the 61-tick wait below then let the node go off every ring and the route stood until Route Stall.
                if (refusedByTime()) {
                    warpRetries++;
                } else {
                    ackRetries++;
                }
                plainMissed();
                wantSneak = true;
                warpResend = true;
                step = Step.AIM;
                stepTicks = 0;
                return false;
            } else if (stepTicks > LANDING_TIMEOUT + serverLagTicks()) {
                LOGGER.info("[AutoRoutes] Etherwarp: no landing after {} ticks - player {} (moved {} from {}), "
                        + "recorded landing {}", stepTicks, fmt(player.position()),
                        String.format(Locale.US, "%.2f", actionOrigin == null ? 0.0 : player.position().distanceTo(actionOrigin)),
                        fmt(actionOrigin), fmt(warpLanding));
                noteSecretGap("no landing after " + stepTicks + " tick(s) - landing timeout, node let go");
                RouteTrace.timeout(traceIndex(node), traceWhat(node), "no landing at the recorded spot (server teleport "
                        + (teleportPacketSeen ? "came, elsewhere" : "never came") + "; target "
                        + (warpTarget == null ? "none" : warpTarget.toShortString()) + ")", stepTicks, player.position());
                // Not a stop (killer560's correction rule, 2026-10-06, applied here at the coordinator's request: the
                // server not putting him on the landing is treated like a correction): chat line + alarm, the node is
                // let go uncounted, and the route carries on - in its ring still, it fires again from where he is.
                ServerCorrections.reportEvent("Auto Routes", String.format(Locale.US, "etherwarp #%d did not land where"
                        + " it was recorded (%.1f blocks from the landing after %d ticks) - carrying on from here",
                        route.indexOf(node) + 1, warpLanding == null ? 0.0 : player.position().distanceTo(warpLanding),
                        stepTicks));
                boolean unmoved = !teleportPacketSeen && actionOrigin != null
                        && player.position().distanceTo(actionOrigin) < 0.3;
                letGoAfterCorrection(client, player);
                if (unmoved) {
                    // The server never moved him: firing the same stack again from the same spot re-ran its booms and
                    // crypt and sent the same refused warp, every 6 s (Slime #5, 2026-10-19). The node waits for him.
                    refireHoldAt = player.position();
                    refireHoldSaid = false;
                    LOGGER.info("[AutoRoutes] Etherwarp ({}): never moved after {} retry(ies) - the node he stands in is "
                            + "held at {} until a left click or he moves off it", nodeTag(node), warpRetries + ackRetries,
                            fmt(refireHoldAt));
                }
            } else if (replanRefused(player, node)) {
                return false;
            } else if (!warpSlowSaid && !teleportPacketSeen && stepTicks > warpRoundTripTicks() * NO_ACK_ROUND_TRIPS) {
                warpSlowSaid = true;
                noteSecretGap("still no landing " + stepTicks + " tick(s) after the use");
                LOGGER.info("[AutoRoutes] Node #{} {}: still no landing {} tick(s) after the use (ack {}, moved {}) - "
                                + "waiting; a left click sends it again", route.indexOf(node) + 1, node.type, stepTicks,
                        com.killer560.hub.util.ChestWindows.acked(warpUseSeq) ? "in" : "not in",
                        String.format(Locale.US, "%.2f", actionOrigin == null ? 0.0
                                : player.position().distanceTo(actionOrigin)));
            } else if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("[AutoRoutes] Etherwarp ({}): in flight {} tick(s) after the use, teleport seen {}, {} from the "
                                + "landing", nodeTag(node), stepTicks, teleportPacketSeen,
                        warpLanding == null ? "?" : String.format(Locale.ROOT, "%.2f",
                                player.position().distanceTo(warpLanding)));
            }
        }
        return false;
    }

    /** The server ran the use of the warp under way and sent no teleport: refused, known a round trip after the use. */
    private static boolean refusedAtAck() {
        return ackRetries < MAX_REFUSED_RETRIES && com.killer560.hub.util.ChestWindows.ran(warpUseSeq);
    }

    /** No landing past twice the slowest recent one: how a use the server never acks, or a refusal that outlasts the resends at
     *  the ack, is judged. A shorter limit took a landing 5 ticks late for a refusal and sent the warp twice. */
    private static boolean refusedByTime() {
        return warpRetries < MAX_REFUSED_RETRIES && stepTicks > WarpPace.refusedRetryTicks() + serverLagTicks();
    }

    /**
     * Ticks between a block click made with the item a warp uses and that warp's use: at least this many (3 = the click at
     * tick N, the use at N+3). Measured on Hypixel (2026-10-19, every warp with an unpaired AOTV click before it): one tick
     * after the click 45 of 69 warps got no teleport at all. Two ticks looked safe then (1 of 7) but is not: his 2026-11-18
     * routes (arwrong-1118) had 15 of 74 refused two ticks after a Secret Aura click with the same AOTV, and every November log
     * together 25 of 143, while three or more ticks after landed 30 of 30 that day (9 of 9 in the older logs, 0 of about 250
     * on 10-19). A refusal costs the refused-warp wait (8-12 ticks) and the resend, so the third tick is cheaper on average.
     * After a click made with a different item (Dungeon Breaker, Superboom) 3 of 3 landed one tick on.
     */
    static final long CLICK_TO_WARP_TICKS = ClickGap.CLICK_TO_WARP_TICKS;
    /** Warps held for {@link #CLICK_TO_WARP_TICKS} since launch, and the ticks they spent - read by the testkit. */
    private static int clickGapHolds;
    private static int clickGapHeldTicks;
    /** The warp under way has already logged its click-gap hold, and the ticks it was held. */
    private static boolean clickGapSaid;
    private static int warpClickGapTicks;

    public static int clickGapHolds() {
        return clickGapHolds;
    }

    public static int clickGapHeldTicks() {
        return clickGapHeldTicks;
    }

    /**
     * True (send nothing this tick) while the unpaired block click before this warp was made with the same item the warp
     * uses less than {@link #CLICK_TO_WARP_TICKS} ago, or is not acked in time. Sneak and body turn carry on meanwhile, so the hold costs only the
     * tick itself. Obvious and legit mode alike: the server's answer does not depend on the camera.
     */
    private static boolean clickGapHolds(LocalPlayer player, RouteNode node, String what) {
        if (!ClickGap.pending(player)) {
            return false;
        }
        long since = ClickGap.sinceClick();
        String held = heldItemKey(player);
        clickGapHeldTicks++;
        warpClickGapTicks++;
        if (!clickGapSaid) {
            clickGapSaid = true;
            clickGapHolds++;
            LOGGER.info("[AutoRoutes] Etherwarp ({}): held {} tick(s) - a block click with {} went {} tick(s) ago, and on "
                            + "Hypixel a warp one or two ticks after a click with the same item often gets no teleport (45 "
                            + "of 69 and 25 of 143); the use goes {} ticks after the click (click-gap hold)", what,
                    Math.max(1, CLICK_TO_WARP_TICKS - since), held, since, CLICK_TO_WARP_TICKS);
        }
        noteSecretGap("click-gap hold: " + since + " tick(s) since a click with " + held);
        return true;
    }

    /**
     * He stands on the warp's spot and its line crosses a chunk the server never sent this client, which every ray reads as
     * "lands nowhere". Supertall #16 (arstall-1202, his 2026-12-01 run) stood over such a chunk, its floor missing here too, so
     * he dipped and was put back every few ticks: 41 ticks stepping back, 44 held. Height is let be up to half a block for
     * that dip. Asked only once no ray lands, so a normal warp never walks the line.
     */
    private static boolean lineUnseen(LocalPlayer player) {
        if (warpTarget == null || warpSpot == null) {
            return false;
        }
        Vec3 at = feet(player);
        if (Math.hypot(warpSpot.x - at.x, warpSpot.z - at.z) > CENTRE_TOLERANCE || Math.abs(warpSpot.y - at.y) > 0.5) {
            return false;
        }
        double dx = warpTarget.getX() + 0.5 - at.x;
        double dz = warpTarget.getZ() + 0.5 - at.z;
        int n = Math.max(1, Mth.ceil(Math.hypot(dx, dz)));
        for (int i = 0; i <= n; i++) {
            if (!com.killer560.hub.util.ClientChunks.isLoadedAt(player.level(), Mth.floor(at.x + dx * i / n),
                    Mth.floor(at.z + dz * i / n))) {
                return true;
            }
        }
        return false;
    }

    /** Ticks the warp under way has been held because no look from his spot lands on its block; warps so held, ever. */
    private static int warpAimHoldTicks;

    public static int aimHoldTicks() {
        return warpAimHoldTicks;
    }
    private static int aimHolds;
    /** Looks replaced at the send because the chosen one would have landed elsewhere - read by the testkit. */
    private static int aimFixes;

    public static int aimHolds() {
        return aimHolds;
    }

    public static int aimFixes() {
        return aimFixes;
    }

    /**
     * The last check before an etherwarp's use (obvious mode, where the look is the packet's own): the client's own
     * etherwarp trace ({@code TeleportUtils.getEtherPos}, the one the planner proves hops with) from his sneaking eye along
     * {@link #warpYaw}/{@link #warpPitch} must stop on {@link #warpTarget}. If it does not - the saved look fired after
     * {@link #stepOntoWarpSpot} gave up, a legit look, a resend after he moved - a look from here that lands (and holds
     * within the planner's margin, else lands exactly) replaces it; with none, false: the warp is held. A warp with no
     * planned block, legit mode, or a target in a chunk the client does not have is not judged here (true).
     */
    private static boolean aimLandsOnTarget(Minecraft client, LocalPlayer player, RouteNode node, String what) {
        if (warpTarget == null || client.level == null || AutoRoutesConfig.getInstance().isLegitMode()
                || !client.level.isLoaded(warpTarget)) {
            return true;
        }
        Vec3 at = feet(player);
        Vec3 eye = new Vec3(at.x, at.y + TeleportUtils.eyeHeight(true), at.z);
        double range = com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0;
        TeleportUtils.RaycastResult shot = TeleportUtils.getEtherPos(eye, warpYaw, Mth.clamp(warpPitch, -90f, 90f), range);
        if (landsOnPlanned(shot)) {
            if (warpAimHoldTicks > 0) {
                LOGGER.info("[AutoRoutes] Etherwarp ({}): a look from {} lands on {} again after {} tick(s) held - warping",
                        what, fmt(at), warpTarget.toShortString(), warpAimHoldTicks);
            }
            warpAimHoldTicks = 0;
            return true;
        }
        TeleportUtils.Rotation rot = TeleportUtils.reaim(eye, warpTarget, range, warpYaw, Mth.clamp(warpPitch, -90f, 90f));
        if (rot != null) {
            TeleportUtils.RaycastResult check = TeleportUtils.getEtherPos(eye, rot.yaw(), rot.pitch(), range);
            if (landsOnPlanned(check)) {
                LOGGER.warn("[AutoRoutes] Etherwarp ({}): the look {} / {} from {} would land {} - not on {}; sending {} / {} "
                                + "instead, which does", what, String.format(Locale.US, "%.2f", Mth.wrapDegrees(warpYaw)),
                        String.format(Locale.US, "%.2f", warpPitch), fmt(at),
                        shot.pos() == null ? "nowhere" : "on " + shot.pos().toShortString(), warpTarget.toShortString(),
                        String.format(Locale.US, "%.2f", rot.yaw()), String.format(Locale.US, "%.2f", rot.pitch()));
                warpYaw = player.getYRot() + Mth.wrapDegrees(rot.yaw() - player.getYRot());
                warpPitch = rot.pitch();
                warpAimFrom = at;
                aimFixes++;
                warpAimHoldTicks = 0;
                return true;
            }
        }
        if (warpYaw == warpSavedYaw && warpPitch == warpSavedPitch && lineUnseen(player)) {
            return true;   // no client ray can judge it; the saved look from its own spot is what the server has
        }
        if (warpAimHoldTicks++ == 0) {
            aimHolds++;
            String on = standingOnTarget(client);
            LOGGER.warn("[AutoRoutes] Etherwarp ({}): no look from {} lands on {} ({}) - held, "
                            + "sneak down, until one does; a left click sends it as it is", what, fmt(at),
                    warpTarget.toShortString(), on != null ? on + " stands on it" : "the planned one would land "
                            + (shot.pos() == null ? "nowhere" : "on " + shot.pos().toShortString()));
            AutoRoutesFeature.note(ModChat.text("Etherwarp held: "), ModChat.dim("no look from here lands on "
                    + warpTarget.toShortString() + (on != null ? ", " + on + " stands on it" : "") + ". Left click to send it anyway."));
        }
        noteSecretGap("held: no look from here lands on the planned block");
        return false;
    }

    /** The block that keeps him from standing on {@link #warpTarget} (a head, a chest), or null when he fits there. */
    private static String standingOnTarget(Minecraft client) {
        if (TeleportUtils.etherwarpable(warpTarget)) {
            return null;
        }
        BlockPos feet = warpTarget.above();
        return client.level.getBlockState(feet).isAir() ? client.level.getBlockState(feet.above()).isAir() ? null
                : blockName(feet.above()) : blockName(feet);
    }

    /** The client's etherwarp trace stops on the planned block - or on the block standing in it (a carpet, snow, a slab
     *  half: the recorded feet put {@link #warpTarget} under it), which lands him on the same spot. */
    private static boolean landsOnPlanned(TeleportUtils.RaycastResult shot) {
        BlockPos p = shot == null || !shot.succeeded() ? null : shot.pos();
        if (p == null || p.getX() != warpTarget.getX() || p.getZ() != warpTarget.getZ()) {
            return false;
        }
        if (p.getY() == warpTarget.getY()) {
            return true;
        }
        var level = Minecraft.getInstance().level;
        return p.getY() == warpTarget.getY() + 1 && level != null
                && !level.getBlockState(p).isCollisionShapeFullBlock(level, p);
    }

    /** What {@code util/RightClick} names the held item by (its Skyblock id, else the vanilla item, else empty hand). */
    private static String heldItemKey(LocalPlayer player) {
        return ClickGap.itemKey(player.getMainHandItem());
    }

    /** Landings (path hops and etherwarp nodes) that put him on a block other than the planned one - read by the testkit. */
    private static int offBlockLandings;
    /** Off-block landings of the path pair flying now, for its "all N warp(s) landed" line. */
    private static int pathOffBlock;

    public static int offBlockLandings() {
        return offBlockLandings;
    }

    /**
     * A landing within {@link #LANDING_TOLERANCE} of the planned feet counts as landed - that is what lets the route
     * carry on - but two blocks is room for the block next to the plan's (killer560, 2026-10-15: "sometimes the path nodes
     * are still taking me to the wrong block"). Here the landing is judged by its BLOCK: the feet over {@link #warpTarget}
     * (its column, at its standing height). A miss is logged with the planned and the actual block and counted; the route
     * goes on from where he is, as before (the next warp is aimed from here).
     */
    private static boolean checkLandingBlock(Minecraft client, LocalPlayer player, RouteNode node) {
        if (warpTarget == null || client.level == null) {
            return true;
        }
        Vec3 at = player.position();
        double standY = com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.standYOn(client.level, warpTarget);
        boolean on = Mth.floor(at.x) == warpTarget.getX() && Mth.floor(at.z) == warpTarget.getZ()
                && Math.abs(at.y - (standY + 0.05)) < 0.3;
        if (on) {
            return true;
        }
        offBlockLandings++;
        if (hopIndex >= 0) {
            pathOffBlock++;
        }
        BlockPos under = BlockPos.containing(at.x, at.y - 0.05 - 1e-3, at.z);
        if (client.level.getBlockState(under).getCollisionShape(client.level, under).isEmpty()) {
            under = under.below();
        }
        String what = hopIndex >= 0 ? "path #" + (route.indexOf(node) + 1) + " warp " + (hopIndex + 1) + "/"
                + hops(node).size() : "etherwarp #" + (route.indexOf(node) + 1);
        LOGGER.warn("[AutoRoutes] Etherwarp ({}): landed OFF its planned block - planned {} ({}, feet {}), landed at {} on {}"
                        + " ({}), {} blocks from the planned feet; aimed {} / {} from {}", what, warpTarget.toShortString(),
                client.level.getBlockState(warpTarget).getBlock().getName().getString(),
                fmt(new Vec3(warpTarget.getX() + 0.5, standY + 0.05, warpTarget.getZ() + 0.5)), fmt(at),
                under.toShortString(), client.level.getBlockState(under).getBlock().getName().getString(),
                String.format(Locale.US, "%.2f", at.distanceTo(new Vec3(warpTarget.getX() + 0.5, standY + 0.05,
                        warpTarget.getZ() + 0.5))), String.format(Locale.US, "%.4f", Mth.wrapDegrees(warpYaw)),
                String.format(Locale.US, "%.4f", warpPitch), warpAimFrom == null ? "?" : fmt(warpAimFrom));
        return false;
    }

    /** "ETHERWARP", or "PATH hop 2/5" while hops fly. */
    private static String traceWhat(RouteNode node) {
        return node.type.name() + (hopIndex >= 0 ? " hop " + (hopIndex + 1) + "/" + hops(node).size() : "");
    }

    /** Ticks an etherwarp node has waited on a block standing in its line ({@link #newBlockInLine}); 0 when not. */
    private static int lineWaitTicks;
    /** The block it waits on, said once in chat per block. */
    private static BlockPos lineWaitBlock;
    /** Ticks spent waiting on a new block in an etherwarp's line since launch - read by the testkit (96-ar-659). */
    private static int lineWaitTicksTotal;

    public static int lineWaitTicksTotal() {
        return lineWaitTicksTotal;
    }

    /**
     * killer560, 2026-10-09: "if it needs to etherwarp somewhere but a block is in the way, have it just wait until that
     * block moves, if it is part of a route where the block wasn't there when the node was placed." The shot about to go
     * - this eye, sneaking, along {@link #warpYaw}/{@link #warpPitch} - is traced as the warp traces it
     * ({@code TeleportUtils.getEtherPos}). When the first block it meets is not the landing block, and that block stands on
     * the line the landing was seen along when the node was PLACED ({@link RouteNode#hasPlaceEye}: that line was clear
     * then, by construction), it is a block that was not there: nothing is sent this tick - no use, no stop, sneak held -
     * and the same test runs again next tick, so the warp goes on the first tick the block is gone. A block in the shot
     * that is NOT on the placed line (it was there, or the shot was re-aimed elsewhere) changes nothing: the warp goes as
     * it always did. A node saved before {@code placeEye} existed never waits.
     *
     * @return true while waiting (send nothing)
     */
    /** The warp {@link #rerunBreakerFor} last ran a breaker node again for, and how often (bounded per warp). */
    private static RouteNode breakerRerunWarp;
    private static int breakerReruns;
    private static final int BREAKER_RERUNS_MAX = 3;

    /**
     * ar-breaker-linger-stall-1129: Hypixel puts a Dungeon Breaker's blocks back about 10 s after they broke, one a tick
     * in the order they went. On his Spider run 9 node #14 found a slab air, finished, and the slab grew back in node
     * #15's warp line: the warp then waited 148 ticks, with no limit, for a block of its own route ("was not there when
     * the node was placed" is his rule for a block that is not the route's). A block in the line that belongs to a
     * breaker node that already fired this run and is in the breaker's reach is that node's to break: it runs again,
     * then the warp (stacked first). At most {@link #BREAKER_RERUNS_MAX} times per warp, so a block that will not
     * break leaves the old wait.
     */
    private static boolean rerunBreakerFor(LocalPlayer player, RouteNode warp, BlockPos in) {
        if (route == null || frame == null) {
            return false;
        }
        if (breakerRerunWarp != warp) {
            breakerRerunWarp = warp;
            breakerReruns = 0;
        }
        if (breakerReruns >= BREAKER_RERUNS_MAX
                || com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), in) > BREAKER_RANGE_SQ) {
            return false;
        }
        for (RouteNode n : route.nodes()) {
            if (n.type != RouteNode.Type.DUNGEON_BREAKER || !firedInRun.contains(n)) {
                continue;
            }
            for (BlockPos rel : n.breakerBlocks) {
                if (in.equals(RouteCoords.toRealBlock(frame, rel))) {
                    breakerReruns++;
                    LOGGER.info("[AutoRoutes] Etherwarp node #{}: {} in its line is breaker node #{}'s block, grown back -"
                            + " node #{} runs again first ({} of {})", route.indexOf(warp) + 1, in.toShortString(),
                            route.indexOf(n) + 1, route.indexOf(n) + 1, breakerReruns, BREAKER_RERUNS_MAX);
                    stackQueue.addFirst(warp);
                    beginAction(n);
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A boom that changed nothing is read as "nothing left to blow", but Hypixel also drops one sent a few ticks after
     * another (twoautos-1202: Spider's #5 went 5 ticks after #4, its blocks stood and etherwarp #7 waited out the 20 s
     * stall; the same boom 20 s later blew 16 blocks). When the block in the warp's line stands in that boom's blast it goes
     * once more, then the warp: from the same block, and no sooner than a block change already on its way would have come.
     */
    private static boolean rerunBoomFor(LocalPlayer player, RouteNode warp, BlockPos in) {
        RouteNode boom = boomUnblown;
        if (boom == null || route == null || !route.nodes().contains(boom) || !player.blockPosition().equals(boomUnblownFrom)
                || in.distChessboard(boomUnblownAt) > BOOM_WATCH_RADIUS
                || execTicks - boomSentAt < Math.max(BOOM_RETRY_GAP_TICKS, 2 * boomSettleTicks())
                + com.killer560.hub.util.ServerLag.ticksSince(boomSentLag)) {
            return false;
        }
        boomUnblown = null;
        boomRerun = boom;
        LOGGER.info("[AutoRoutes] Etherwarp node #{}: {} in its line stands in the blast of boom node #{}, which changed nothing"
                + " {} tick(s) ago - sent once more first", route.indexOf(warp) + 1, in.toShortString(),
                route.indexOf(boom) + 1, execTicks - boomSentAt);
        stackQueue.addFirst(warp);
        beginAction(boom);
        return true;
    }

    private static boolean newBlockInLine(Minecraft client, LocalPlayer player, RouteNode node) {
        if (node.type != RouteNode.Type.ETHERWARP || !node.hasPlaceEye || warpTarget == null || client.level == null) {
            return false;
        }
        Vec3 eye = feet(player).add(0, TeleportUtils.eyeHeight(true), 0);
        double range = Math.max(1.0, com.killer560.hub.livemap.autoclear.TeleportUtils.etherRange());
        TeleportUtils.RaycastResult shot = TeleportUtils.getEtherPos(eye, warpYaw, warpPitch, range);
        BlockPos in = shot.pos();
        boolean blocked = false;
        if (in != null && !in.equals(warpTarget)) {
            // The placed line: the recorded eye, along the recorded look, up to where it entered the landing block.
            Vec3 placeEye = RouteCoords.toReal(frame, node.placeEyeX, node.placeEyeY, node.placeEyeZ);
            Vec3 far = placeEye.add(TeleportUtils.getLook(RouteCoords.toRealYaw(frame, node.yaw), node.pitch).scale(range));
            AABB targetBox = new AABB(warpTarget.getX(), warpTarget.getY(), warpTarget.getZ(), warpTarget.getX() + 1,
                    warpTarget.getY() + 1, warpTarget.getZ() + 1);
            Vec3 end = targetBox.clip(placeEye, far).orElse(Vec3.atCenterOf(warpTarget));
            AABB inBox = new AABB(in.getX(), in.getY(), in.getZ(), in.getX() + 1, in.getY() + 1, in.getZ() + 1);
            blocked = inBox.clip(placeEye, end).isPresent() || inBox.contains(placeEye);
        }
        if (!blocked) {
            if (lineWaitTicks > 0) {
                LOGGER.info("[AutoRoutes] Etherwarp: the line to {} is clear again after {} tick(s) - warping",
                        warpTarget.toShortString(), lineWaitTicks);
            }
            lineWaitTicks = 0;
            lineWaitBlock = null;
            return false;
        }
        if (rerunBreakerFor(player, node, in) || rerunBoomFor(player, node, in)) {
            return true;
        }
        lineWaitTicks++;
        lineWaitTicksTotal++;
        if (lineWaitTicks == IDLE_SAY_TICKS * 4) {
            // No time limit on this wait (killer560's rule), so it is said once it has held the warp 12 s.
            RouteTrace.timeout(traceIndex(node), traceWhat(node), "still waiting for " + in.toShortString() + " ("
                    + client.level.getBlockState(in).getBlock().getName().getString() + ") to leave the line to "
                    + warpTarget.toShortString() + " - the warp is held, not given up", lineWaitTicks, player.position());
        }
        if (!in.equals(lineWaitBlock)) {
            lineWaitBlock = in.immutable();
            LOGGER.info("[AutoRoutes] Etherwarp node #{}: {} ({}) stands in the line to {} and was not there when the node "
                    + "was placed - waiting for it to move", route.indexOf(node) + 1, in.toShortString(),
                    client.level.getBlockState(in), warpTarget.toShortString());
            AutoRoutesFeature.note(ModChat.text("Waiting for the block at "), ModChat.value(in.toShortString()),
                    ModChat.text(" to move - it is in etherwarp #" + (route.indexOf(node) + 1) + "'s way."));
        }
        return true;
    }

    /** The Breaker Aura pick a path hop is waiting on, said once in chat per block; null when not waiting. */
    private static BlockPos pickWaitBlock;
    /** Ticks the current hop has waited on standing picks in a row (bounded by PICK_FORCE_AFTER). */
    private static int pickHeldTicks;
    /** Ticks path hops have waited on a standing pick since launch - read by the testkit (637). */
    private static int pickWaitTicksTotal;

    public static int pickWaitTicksTotal() {
        return pickWaitTicksTotal;
    }

    /**
     * killer560 (2026-10-11): "Have it wait on the path." A path pair is planned with Breaker Aura's picks as already
     * broken (RoutePathPlanner), so a hop can go THROUGH one, or land under one. While such a pick still stands - in
     * the shot's line before it reaches the landing block, or in the landing's two blocks of standing room - nothing is
     * sent: no use, sneak held, the same test again next tick, so the warp goes on the first tick the block is gone.
     * Bounded (acrev-trap-1122): after {@link #PICK_REPLAN_AFTER} ticks the rest of the pair is planned round the standing
     * pick, and after {@link #PICK_FORCE_AFTER} the warp goes as his left click would send it. Chat names the block once. Only path hops,
     * and only while the shot would not land as planned: a pick that stands somewhere this hop does not need changes
     * nothing.
     *
     * @return true while waiting (send nothing)
     */
    private static boolean pickStillStanding(Minecraft client, LocalPlayer player, RouteNode node) {
        BlockPos target = warpTarget;
        if (hopIndex < 0 || target == null || client.level == null) {
            return false;
        }
        Vec3 eye = feet(player).add(0, TeleportUtils.eyeHeight(true), 0);
        double range = Math.max(1.0, com.killer560.hub.livemap.autoclear.TeleportUtils.etherRange());
        TeleportUtils.RaycastResult shot = TeleportUtils.getEtherPos(eye, warpYaw, warpPitch, range);
        BlockPos waitOn = null;
        if (!(shot.succeeded() && target.equals(shot.pos()))) {
            Vec3 far = eye.add(TeleportUtils.getLook(warpYaw, warpPitch).scale(range));
            AABB targetBox = new AABB(target.getX(), target.getY(), target.getZ(), target.getX() + 1, target.getY() + 1,
                    target.getZ() + 1);
            Vec3 end = targetBox.clip(eye, far).orElse(Vec3.atCenterOf(target));
            for (BlockPos p : RoutePathPlanner.breakerBlocksBefore(route, frame, node)) {
                if (client.level.getBlockState(p).isAir()) {
                    continue;   // already broken
                }
                AABB box = new AABB(p.getX(), p.getY(), p.getZ(), p.getX() + 1, p.getY() + 1, p.getZ() + 1);
                boolean inLine = box.clip(eye, end).isPresent() || box.contains(eye);
                boolean overLanding = p.equals(target.above()) || p.equals(target.above(2));
                if (inLine || overLanding) {
                    waitOn = p;
                    break;
                }
            }
        }
        if (waitOn == null) {
            if (pickWaitBlock != null) {
                LOGGER.info("[AutoRoutes] Path hop {}: the breaker block at {} is gone - warping", hopIndex + 1,
                        pickWaitBlock.toShortString());
            }
            pickWaitBlock = null;
            pickHeldTicks = 0;
            return false;
        }
        pickWaitTicksTotal++;
        pickHeldTicks++;
        if (!waitOn.equals(pickWaitBlock)) {
            pickWaitBlock = waitOn.immutable();
            LOGGER.info("[AutoRoutes] Path hop {}: waiting for the breaker block at {} ({}) - the warp to {} goes"
                    + " through it", hopIndex + 1, waitOn.toShortString(), client.level.getBlockState(waitOn),
                    target.toShortString());
            AutoRoutesFeature.note(ModChat.text("Waiting for the breaker block at "), ModChat.value(
                    waitOn.toShortString()), ModChat.text(" to go - path warp " + (hopIndex + 1) + " goes through it."));
        }
        digAgain(client, waitOn);
        return true;
    }

    /** Ticks between two digs of a block a path warp waits on: a second dig still goes before the warp is planned round it. */
    private static final int PICK_REDIG_TICKS = 5;

    /** The linger digs the block a path warp waits on: selecting the warp's item would withdraw that dig ({@link #startDig}). */
    private static boolean breakerHasHand(Minecraft client) {
        return pickWaitBlock != null && !warpForced && lingerBlocks.contains(pickWaitBlock)
                && !client.level.getBlockState(pickWaitBlock).isAir();
    }

    /** The server put a block its breaker node broke back (it had no charge left for it): the linger digs it again, since
     *  nothing else would before the warp goes into it. */
    private static void digAgain(Minecraft client, BlockPos pos) {
        if (lingerNode == null) {
            for (RouteNode n : route.nodes()) {
                if (n.type == RouteNode.Type.DUNGEON_BREAKER
                        && n.breakerBlocks.stream().anyMatch(rel -> pos.equals(RouteCoords.toRealBlock(frame, rel)))) {
                    lingerNode = n;
                    lingerLevel = client.level;
                    lingerTicks = 0;
                    lingerSentAt.clear();
                    lingerSaid = false;
                    break;
                }
            }
        }
        if (lingerNode != null && !lingerBlocks.contains(pos)) {
            lingerBlocks.add(pos.immutable());
        }
    }

    /**
     * Whether the block the warp lands on is there, from the client's own world. A warp with no known landing, or one
     * whose block is in a chunk the client does not have, is not held back. Says so in chat once per wait.
     */
    private static boolean landingBlockThere(Minecraft client) {
        BlockPos target = warpTarget;
        if (target == null || client.level == null) {
            return true;
        }
        int y = Math.max(client.level.getMinY(), Math.min(client.level.getMaxY(), target.getY()));
        // "Not there" is the block itself having nothing to stand on (air, a broken or not-yet-placed block) - not the
        // stricter etherwarpable(), whose standing-room test could disagree with the landing the node was saved with
        // and hold a good warp forever.
        if (!client.level.isLoaded(new BlockPos(target.getX(), y, target.getZ()))
                || !client.level.getBlockState(target).getCollisionShape(client.level, target).isEmpty()) {
            if (blockWaitTicks > 0) {
                LOGGER.info("[AutoRoutes] Etherwarp: landing block {} is back after {} tick(s) - warping",
                        target.toShortString(), blockWaitTicks);
            }
            blockWaitTicks = 0;
            blockWaitSaid = false;
            return true;
        }
        blockWaitTicks++;
        if (!blockWaitSaid) {
            blockWaitSaid = true;
            LOGGER.info("[AutoRoutes] Etherwarp: landing block {} is not there ({}) - waiting for it",
                    target.toShortString(), client.level.getBlockState(target));
            AutoRoutesFeature.note(ModChat.text("Waiting for the block at "), ModChat.value(target.toShortString()),
                    ModChat.text(" - the etherwarp lands there."));
        }
        if (blockWaitTicks > BLOCK_WAIT_TIMEOUT) {
            RouteNode n = activeNode;
            RouteTrace.timeout(traceIndex(n), n == null ? "?" : traceWhat(n), "landing block " + target.toShortString()
                    + " never there to stand on (" + client.level.getBlockState(target) + ")", blockWaitTicks,
                    client.player == null ? null : client.player.position());
            stop("the etherwarp's landing block at " + target.toShortString() + " never came back");
        }
        return false;
    }

    /**
     * {@code ActionGate.useWaitsForHisAttack} for a route use: the body faces his view for the click that goes first.
     * A node is never more than a tick late, whatever his clicking. True = send nothing this tick.
     */
    private static boolean useYieldsToHisAttack(Minecraft client, LocalPlayer player, RouteNode node) {
        if (!com.killer560.hub.util.ActionGate.useWaitsForHisAttack(client)) {
            return false;
        }
        BODY.giveBack(player);
        if (holdDue("useattack:", traceIndex(node))) {
            logHold("useattack:", traceIndex(node), "node {}: your attack goes out this tick - the use goes after",
                    nodeTag(node));
        }
        return true;
    }

    /** The look the USE_ITEM node being fired uses: its saved one, or {@link PearlAim}'s for an ender pearl. */
    private static float useYaw;
    private static float usePitch;

    /**
     * An ender pearl node throws with the look near its saved one that passes every block by the most of the server's
     * random throw spread ({@link PearlAim}). The landing it is judged by is the next node in order that is not on this
     * tile; with none, or no look that lands, the saved look stays.
     */
    private static void aimPearl(LocalPlayer player, RouteNode node) {
        int at = node.item == null || !node.item.toUpperCase(Locale.ROOT).contains("PEARL") ? -1 : ordered.indexOf(node);
        for (int k = at + 1; at >= 0 && k < ordered.size(); k++) {
            RouteNode n = ordered.get(k);
            Vec3 land = RouteCoords.toReal(frame, n.x, n.y, n.z);
            if (land.distanceToSqr(player.position()) > 9) {
                long t0 = System.nanoTime();
                float[] look = runLook != null ? runLook : PearlAim.pick(player, useYaw, usePitch, land);
                LOGGER.info("[AutoRoutes] Node {} pearl look {} / {}: lands on node {} clear of every block by {} deviation(s) "
                                + "of the throw spread (saved look {} / {}: {}) - {} throw(s) flown in {} ms", nodeTag(node),
                        String.format(Locale.ROOT, "%.2f", look[0]), String.format(Locale.ROOT, "%.2f", look[1]), nodeTag(n),
                        String.format(Locale.ROOT, "%.2f", look[2]), String.format(Locale.ROOT, "%.2f", useYaw),
                        String.format(Locale.ROOT, "%.2f", usePitch), String.format(Locale.ROOT, "%.2f", look[3]),
                        (int) look[4], (System.nanoTime() - t0) / 1_000_000);
                useYaw = look[0];
                usePitch = look[1];
                return;
            }
        }
    }

    /** The use node's item in hand; false when it is not in the hotbar and the route has stopped. */
    private static boolean takeUseItem(Minecraft client, LocalPlayer player, RouteNode node) {
        // No item: "click the aimed block by hand" - a chest, a lever, a skull. An empty slot if there is one, so the
        // click is the empty-hand click that was recorded; otherwise whatever is held.
        int slot = node.item == null ? ItemIdentity.findEmptyHotbarSlot(player) : ItemIdentity.findHotbarSlot(player, node.item);
        if (slot >= 0) {
            select(client, player, slot);
        } else if (node.item != null) {
            com.killer560.hub.autoroutes.KitInBag.note(player, node.item);
            stop(node.item + " is not in the hotbar");
            return false;
        } else if (step == Step.PREP) {
            LOGGER.info("[AutoRoutes] Node #{} USE_ITEM (empty hand): no empty hotbar slot - clicking with slot {} held",
                    route.indexOf(node) + 1, player.getInventory().getSelectedSlot() + 1);
        }
        return true;
    }

    private static void tickUseItem(Minecraft client, LocalPlayer player, RouteNode node) {
        if (step != Step.CONFIRM && useYieldsToHisAttack(client, player, node)) {
            return; // before PREP's hotbar swap too: his attack is made with his own item
        }
        if (step == Step.PREP) {
            if (!takeUseItem(client, player, node)) {
                return;
            }
            // A held etherwarp sneak lets go here: sneaking changes what a right click does (an AOTV etherwarps
            // instead of transmitting, a chest or lever is not opened with an item in hand).
            forceSneak = false;
            wantSneak = false;
            useYaw = RouteCoords.toRealYaw(frame, node.yaw);
            usePitch = node.pitch;
            aimPearl(player, node);
            aimAt(useYaw, usePitch, node);
            step = Step.AIM;
            stepTicks = 0;
        }
        if (step == Step.AIM) {
            // The mirror of the etherwarp's rule: the use goes out once the last input packet said shift UP. planSneak
            // releases before a use node, so this only waits when one was reached still sneaking (no settle ticks).
            if (player.getLastSentInput().shift() && stepTicks <= SNEAK_TIMEOUT) {
                if (holdDue("unsneak:", traceIndex(node))) {
                    logHold("unsneak:", traceIndex(node), "node {} USE_ITEM: waiting for the server to have shift up ({} of {} "
                            + "tick(s))", nodeTag(node), stepTicks, SNEAK_TIMEOUT);
                }
                return;
            }
            if (!aimReady()) {
                if (holdDue("aim:", traceIndex(node))) {
                    logHold("aim:", traceIndex(node), "node {} USE_ITEM: legit camera turn settling ({} tick(s))",
                            nodeTag(node), stepTicks);
                }
                return;
            }
            // Again on the tick it goes: his hotbar key while the camera turned or the sneak went up changed the item.
            if (!takeUseItem(client, player, node)) {
                return;
            }
            if (node.item == null) {
                clickBlockByHand(client, player, node);
                return;
            }
            // A block click may be unpaired on the server (util/RightClick): the use's look reaches it first.
            if (turnFirst(player, useYaw, usePitch, "[AutoRoutes] Use node")) {
                if (holdDue("useturn:", traceIndex(node))) {
                    logHold("useturn:", traceIndex(node), "node {} USE_ITEM: waiting for the server to hear the look first "
                            + "(a block click is unpaired)", nodeTag(node));
                }
                return;
            }
            if (useWaitsForHeldClose(node, "node " + nodeTag(node) + " USE_ITEM")) {
                return;
            }
            actionOrigin = player.position();
            teleportPacketSeen = false;
            useHeldItem(client, player, useYaw, usePitch, true);
            BlockPos useAt = traceTarget(node);
            RouteTrace.sent(traceIndex(node), "USE_ITEM " + node.item, actionOrigin, node.hasLanding ? useAt : null,
                    node.hasLanding ? blockName(useAt) : null, useYaw, usePitch);
            logActed(node, " (" + node.item + ")");
            step = Step.CONFIRM;
            stepTicks = 0;
            if (!node.hasLanding) {
                // Nothing generic to wait for from the server for an arbitrary item: the use call itself, with
                // the right item in hand, is the confirmation; the interact delay follows.
                if (node.item != null && node.item.toUpperCase(Locale.ROOT).contains("PEARL")) {
                    pearlUntil = execTicks + PEARL_FLIGHT_MAX;
                    pearlLag = com.killer560.hub.util.ServerLag.mark();
                    pearlThrown = node;
                }
                finishAction();
                return;
            }
            cameraGraceTicks = LANDING_TIMEOUT + 5;
            return;
        }
        if (step == Step.CONFIRM) {
            if (landed(player, node.hasLanding ? RouteCoords.toReal(frame, node.landingX, node.landingY, node.landingZ)
                    : null)) {
                LOGGER.info("[AutoRoutes] Use: landed {} tick(s) after the use", stepTicks);
                BlockPos useAt = traceTarget(node);
                Vec3 pos = player.position();
                double standY = com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.standYOn(client.level, useAt);
                RouteTrace.landed(traceIndex(node), "USE_ITEM " + node.item, actionOrigin, pos, useAt,
                        Mth.floor(pos.x) == useAt.getX() && Mth.floor(pos.z) == useAt.getZ()
                                && Math.abs(pos.y - (standY + 0.05)) < 0.3, teleportPacketSeen, stepTicks);
                landingConfirmed = teleportPacketSeen;
                RouteRotation.rebase();
                cameraGraceTicks = 3;
                rejoinPathAfterTeleport(player, node);
                finishAction();
                noteLanding(node);
            } else if (stepTicks > LANDING_TIMEOUT + serverLagTicks()) {
                LOGGER.info("[AutoRoutes] Use ({}): no landing after {} tick(s) (limit {} + lag {}) - player {} moved {} from {}",
                        node.item, stepTicks, LANDING_TIMEOUT, serverLagTicks(), fmt(player.position()),
                        String.format(Locale.ROOT, "%.2f", actionOrigin == null ? 0.0
                                : player.position().distanceTo(actionOrigin)), fmt(actionOrigin));
                RouteTrace.timeout(traceIndex(node), "USE_ITEM " + node.item, "no landing at the recorded spot (server "
                        + "teleport " + (teleportPacketSeen ? "came, elsewhere" : "never came") + ")", stepTicks,
                        player.position());
                stop(node.item + " didn't teleport where it was recorded");
            }
        }
    }

    /**
     * Whether Secret Aura may click a secret block now (killer560, 2026-10-16: "never have secret aura grab secrets while
     * it is auto routing unless it is on an await node"). True with no route running - between routes, an Interactive
     * Map trip, Auto Secret's last-node wait after the route completed - and, while one runs, only when the node being
     * performed is waiting on a SECRET await it has not met yet (a legacy AWAIT node included). False everywhere else
     * in a run: a node acting (a warp in flight included), the settle or stack between two nodes, a walk to the next
     * node, a DELAY await, a crypt or bat node (their await counts kills), and an await already met (its action goes
     * this tick, and a click beside the warp's use would be left unpaired - util/RightClick).
     * Read at the START of the tick, before the route's own tick: the state the route left last tick.
     */
    public static boolean secretAuraMayClick() {
        if (landingNode != null || !running) {
            return true;
        }
        RouteNode node = activeNode;
        if (node == null || awaitPhaseDone || node.awaitCondition == RouteNode.AwaitCondition.DELAY) {
            return false;
        }
        // Held: a met count keeps the aura clicking while the await holds for its click
        return awaitHeldTicks > 0 || awaitChestTicks > 0 || AwaitEvents.secrets() + awaitRemembered.size() < Math.max(1, node.awaitAmount);
    }

    /**
     * ar-confirm-1129: a node of the running route (obvious mode) stands on a secret await Secret Aura may click for now.
     * The aura's first click on a block then skips its in-range Click Cooldown, a fixed wait nothing answers: in his 16
     * runs of 2026-11-29, 330 of 436 await clicks went 3-4 ticks after the landing, 2 of them that wait. The cooldown
     * between two clicks, the body turn and the warp's click gap stay. Legit mode keeps the wait. After the route, the same
     * while Auto Secret holds the next trip for the room's last secrets.
     */
    public static boolean awaitsSecretClick() {
        return !AutoRoutesConfig.getInstance().isLegitMode() && (running || landingNode != null ? secretAuraMayClick()
                : com.killer560.hub.livemap.autoclear.ClearExecutor.heldAtStart());
    }

    /**
     * The stack whose use follows at once on a secret click sent now, or null. Hypixel drops a use up to two ticks after
     * a block click made with that item (util/ClickGap), so only that item is worth taking out of the click's way. With
     * no route running it is the held first warp of Auto Secret's next trip.
     */
    public static net.minecraft.world.item.ItemStack useBehindClick(LocalPlayer player) {
        RouteNode node = landingNode;
        if (node == null && running) {
            node = activeNode;
            if (node == null || awaitPhaseDone
                    || AwaitEvents.secrets() + awaitRemembered.size() + 1 < Math.max(1, node.awaitAmount)) {
                return null;   // this click does not meet the wait: another comes before the node acts
            }
            java.util.Iterator<RouteNode> rest = stackQueue.iterator();
            while (node != null && (node.type == RouteNode.Type.AWAIT || node.type == RouteNode.Type.ROTATE
                    || node.type == RouteNode.Type.UNSNEAK)) {
                node = rest.hasNext() ? rest.next() : null;
            }
            // A route that ends here hands on to Auto Secret's trip, which starts with a warp.
            if (node == null && !(stackTrigger != null && ordered.indexOf(stackTrigger) == ordered.size() - 1
                    && Activities.isRunning("autosecret"))) {
                return null;
            }
        }
        int slot = node == null || warpsFirst(node) ? ItemIdentity.findEtherwarpSlot(player)
                : node.type == RouteNode.Type.USE_ITEM && node.item != null
                ? ItemIdentity.findHotbarSlot(player, node.item) : -1;
        return slot < 0 ? null : player.getInventory().getItem(slot);
    }

    /** The etherwarp item's slot while a Dungeon Breaker use pairs the stored block click for one tick, else -1. */
    private static int warpSpentFromSlot = -1;

    /**
     * killer560's Bridges (2026-10-17, "after the second dungeon breaker I cannot get it to make that etherwarp ... if it
     * stalls out then it works"): Secret Aura flipped node #1's lever with the Aspect of the Void in hand, and #1's warp
     * went as a right click in the air, so that click stayed unpaired on the server. #2's breaker then opened the hole
     * the next warp drops through, and that warp's look passes 0.27 under the hole's rim (Stone Bricks one block over
     * the broken ones) from this client's 1.27 eye while the 1.8 server's 1.54 ray meets it: no block half could be sent,
     * no other look onto the landing had rays that agree ({@code RightClick.reaimIfUnpairable}), so the warp went out
     * to be taken as the lever click's second half and dropped - "no landing after 61 ticks", then the retry landed
     * (the drop had paired the click). The 2026-10-16 resend made that a round trip; this pairs the click first with a
     * use of the Dungeon Breaker (no right-click ability; a bare use is what a vanilla right click sends along a look
     * that reaches no block), and the warp goes the next tick with nothing stored. Only when the warp's look is the
     * one the server has heard and {@code RightClick.unpairable} holds; with no breaker in the hotbar the old send (and
     * its resend) stays. True when the use went (the caller waits one tick).
     */
    private static boolean spendStaleClickFirst(Minecraft client, LocalPlayer player) {
        boolean legit = AutoRoutesConfig.getInstance().isLegitMode();
        float yaw = legit ? player.getYRot() : player.getYRot() + Mth.wrapDegrees(warpYaw - player.getYRot());
        float pitch = legit ? player.getXRot() : Mth.clamp(warpPitch, -90f, 90f);
        if (!com.killer560.hub.util.RightClick.unpaired() || zpFeet != null) {
            return false; // warps in flight: turnFirst let this one go as a right click in the air, which pairs with nothing
        }
        // A block click left unpaired (Secret Aura's click on a Wither Essence skull with the Aspect of the Void in hand,
        // say) is taken by Hypixel as the first half of the warp's use: his Mod Only Test log 2026-10-19 15:47:15 - the
        // essence click at -61, 60, -78, the path warp 1 tick later moved him 1.00 toward the skull ("There are blocks in
        // the way!") and the route flew warp 1 again. Every reason the click is NOT spent first is logged, so the next log
        // says which one let a use pair with it.
        boolean heard = com.killer560.hub.util.RightClick.heard(player, yaw, pitch);
        boolean unpairable = heard && com.killer560.hub.util.RightClick.unpairable(client, player, null, yaw, pitch);
        int breaker = ItemIdentity.findHotbarSlotById(player, ItemIdentity.BREAKER_ID);
        if (!heard || !unpairable || breaker < 0) {
            LOGGER.info("[AutoRoutes] secret click unpaired before the warp's use, not spent first: {} - the use may be "
                            + "taken as that click's second half (look {} / {})",
                    !heard ? "the server has not heard the warp's look yet" : !unpairable
                            ? "the warp's look reaches a block from the client eye (a bare use cannot be sent)"
                            : "no Dungeon Breaker in the hotbar to spend it with",
                    String.format(Locale.US, "%.2f", yaw), String.format(Locale.US, "%.2f", pitch));
            return false;
        }
        int ether = player.getInventory().getSelectedSlot();
        select(client, player, breaker);
        if (!com.killer560.hub.util.RightClick.spendStoredClick(client, player, "[AutoRoutes] Etherwarp", yaw, pitch)) {
            LOGGER.info("[AutoRoutes] secret click unpaired: the Dungeon Breaker use to pair it was not sent - etherwarp "
                    + "item back (slot {}), the warp goes as it is", ether + 1);
            select(client, player, ether);
            return false;
        }
        LOGGER.info("[AutoRoutes] secret click unpaired: paired it with a Dungeon Breaker use (slot {}) at tick {} - the "
                + "warp goes next tick from slot {}", breaker + 1, execTicks, ether + 1);
        warpSpentFromSlot = ether;
        return true;
    }

    /** Kill Mimic may take the hands now: between nodes, or while a node only waits on its await. */
    static boolean mayYieldToMimic() {
        return !running || activeNode == null || !awaitPhaseDone;
    }

    /** The secret bats the room database lists for {@code route}'s room, or no limit when it does not know the room. */
    private static int roomBats(Route route) {
        com.killer560.hub.roomdatabase.RoomEntry e = route == null ? null
                : com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(route.roomName());
        return e == null || e.secretCoords == null || e.secretCoords.bat == null || e.secretCoords.bat.isEmpty()
                ? Integer.MAX_VALUE : e.secretCoords.bat.size();
    }

    /**
     * A CRYPT node (killer560, 2026-10-05: "it will do the same attacking thing till either a prince or crypt are
     * killed"): the Crypt Weapon setting's item, aimed straight down (it explodes, never teleports), with the use key HELD
     * (vanilla then uses it every 4 ticks, as for a held right click - {@link #holdUse}) until {@code await:N} (1 without
     * an await) crypt / prince kills of his have
     * been counted since the node before it finished ({@link AwaitEvents#crypts}) - never a secret. Crypt Attack Time
     * without a kill moves the route on to the next node. On a Dungeon Autopilot route with every scoring crypt counted
     * the node is passed over.
     */
    private static void tickCrypt(Minecraft client, LocalPlayer player, RouteNode node) {
        int goal = node.awaitEnabled && node.awaitCondition != RouteNode.AwaitCondition.DELAY
                ? Math.max(1, node.awaitAmount) : 1;
        // A BAT node is this same node for secret bats (killer560, 2026-10-13: "just like crypts ... but is for bats"):
        // the Bat Weapon setting, Bat Attack Time, and bat kills of his (AwaitEvents#bats) instead of crypt kills.
        boolean bat = node.type == RouteNode.Type.BAT;
        if (bat) {
            // Never more kills than the room has bats: Pirate's "await 2 secret" (its bat and the chest beside it) held
            // the node 1.5 s after its one bat died, three runs of three (acrun-1126-pm).
            goal = Math.min(goal, roomBats(route));
        }
        String kind = bat ? "bat" : "crypt";
        String KIND = bat ? "BAT" : "CRYPT";
        AutoRoutesConfig.CryptWeapon weapon = bat ? AutoRoutesConfig.getInstance().getBatWeapon()
                : AutoRoutesConfig.getInstance().getCryptWeapon();
        if (weapon == AutoRoutesConfig.CryptWeapon.BOTH) {
            // Chosen once when the node starts (ArWeaponChoice), kept for its whole run.
            if (step == Step.PREP) {
                bothPick = pickBoth(client, player, bat);
            }
            weapon = bothPick;
        }
        boolean quick = quickCrypt(weapon) && quickClickWaits < QUICK_CLICK_WAIT;
        // Not in the first ticks: this tomb's own mob may only be on its way (quickUseWaits).
        var past = !bat && quick && cryptHopAt == 0 && (step == Step.CONFIRM ? stepTicks >= BAT_USE_GAP && kills(false) < goal
                : stepTicks > 1) ? cryptPastBlast(client, player) : null;
        var hop = past == null ? null : cryptHop(client, player, node, past);
        if (step == Step.PREP && RouteRunMemory.givenUp(RouteRunMemory.nodeKey(route, node))) {
            LOGGER.info("[AutoRoutes] Node #{} {}: given up on earlier this run - not attacking", route.indexOf(node) + 1, KIND);
            leaveBat(bat, node);
            finishAction();
            return;
        }
        if (step == Step.PREP && RouteRunMemory.metThisRun(awaitNodeKey)) {
            // A crypt node too (acrun-1126-pm: Sarcophagus #3 held 36 ticks on the crypt it had killed 13 s before, when
            // Autopilot off and on started the route again; Deathmite #16 the same on the endgame's second visit).
            LOGGER.info("[AutoRoutes] Node #{} {}: its {} already killed earlier this run - not attacking",
                    route.indexOf(node) + 1, KIND, bat ? "bat was" : "crypts were");
            finishAction();
            return;
        }
        if (step == Step.PREP && bat) {
            // Killed with no route running (Auto Clear's Implosion, his own hit): Doors #7 and Lava Ravine #3 held 1.5 s
            // on a bat Auto Clear had killed 3 s and 48 s before (acrun-1126-pm).
            Vec3 at = RouteCoords.toReal(frame, node.relativePos());
            int dead = RouteRunMemory.deadBatsNear(at, AwaitEvents.BAT_SPAWN_RANGE);
            // A bat counted when it appeared (his route walked past it) and gone from the client now, none alive here:
            // someone took it (Pipes #23, 2026-11-29: map 7/7, then 1.5 s held on nothing and "given up").
            net.minecraft.world.entity.ambient.Bat liveBat = nearestSecretBat(client, player);
            if (dead < goal && (liveBat == null || liveBat.distanceTo(player) > AwaitEvents.BAT_SPAWN_RANGE)) {
                dead = RouteRunMemory.batsGotNear(at, AwaitEvents.BAT_SPAWN_RANGE);
            }
            if (dead >= goal) {
                LOGGER.info("[AutoRoutes] Node #{} BAT: {} secret bat(s) already died within {} blocks this run - not "
                        + "attacking", route.indexOf(node) + 1, dead, AwaitEvents.BAT_SPAWN_RANGE);
                RouteRunMemory.met(awaitNodeKey, List.of());
                finishAction();
                return;
            }
        }
        if (step == Step.PREP && !bat && com.killer560.hub.modules.Modules.installed("autoclear")
                && com.killer560.hub.autosecret.AutoSecretFeature.pilotNeedsNoCrypt()) {
            LOGGER.info("[AutoRoutes] Node #{} CRYPT: the tab counts every crypt that scores - no attack, moving on",
                    route.indexOf(node) + 1);
            finishAction();
            return;
        }
        if (step == Step.PREP && !bat && AutoRoutesConfig.getInstance().masterSkipNow()) {
            LOGGER.info("[AutoRoutes] Node #{} CRYPT: Master Mode, Skip Kills on - no attack, moving on", route.indexOf(node) + 1);
            RouteRunMemory.markGivenUp(route.roomName(), RouteRunMemory.nodeKey(route, node));
            finishAction();
            return;
        }
        if (step == Step.PREP && !bat && boomSpentAt != null) {
            boolean here = boomSpentAt.equals(player.blockPosition());
            boomSpentAt = null;
            if (here && CryptMobs.near(client, player, CRYPT_SEEK_RANGE).isEmpty()) {
                LOGGER.info("[AutoRoutes] Node #{} CRYPT: already done - the boom before it blew earlier this run and no "
                        + "crypt mob is left", route.indexOf(node) + 1);
                finishAction();
                return;
            }
        }
        if (step == Step.PREP && !bat && boomEmptyAt != null) {
            boolean here = boomEmptyAt.equals(player.blockPosition());
            boomEmptyAt = null;
            if (here && CryptMobs.near(client, player, CRYPT_SEEK_RANGE).isEmpty()) {
                // The boom(s) fired from this block changed nothing and no crypt mob is alive in reach: holding use for
                // the whole Crypt Attack Time kills nothing (his Pipes node, 32-35 ticks each of 3 runs).
                LOGGER.info("[AutoRoutes] Node #{} CRYPT: the boom before it opened nothing and no crypt mob is within {} "
                        + "blocks - nothing to kill, moving on", route.indexOf(node) + 1, (int) CRYPT_SEEK_RANGE);
                RouteRunMemory.markGivenUp(route.roomName(), RouteRunMemory.nodeKey(route, node));
                AutoRoutesFeature.chatBad("Crypt node: the boom opened no crypt - moving on.");
                finishAction();
                return;
            }
        }
        if (step == Step.PREP && quick && quickUseWaits(client, player, node, bat, hop)) {
            return;
        }
        if (step == Step.PREP) {
            int slot = ItemIdentity.findHotbarSlot(player, weapon.itemId());
            if (slot < 0) {
                LOGGER.info("[AutoRoutes] Node #{} {}: no {} ({}) in the hotbar - stopping", route.indexOf(node) + 1, KIND,
                        weapon.label(), weapon.itemId());
                stop("the " + kind + " node has no " + weapon.label() + " in the hotbar (" + (bat ? "Bat" : "Crypt")
                        + " Weapon setting)");
                return;
            }
            LOGGER.info("[AutoRoutes] Node #{} {} PREP: {} in slot {} (was slot {}), goal {} kill(s), {} kill(s) counted so "
                            + "far, aiming straight down, attack time {} tick(s)", route.indexOf(node) + 1, KIND,
                    weapon.label(), slot + 1, player.getInventory().getSelectedSlot() + 1, goal, kills(bat),
                    bat ? AutoRoutesConfig.getInstance().getBatAttackTicks()
                            : AutoRoutesConfig.getInstance().getCryptAttackTicks());
            CRYPT_HAND.mark(player);
            select(client, player, slot);
            forceSneak = quick && hop == null && unsneakAt != execTicks && warpsAtOnce(stackQueue.peek());
            wantSneak = forceSneak;
            // STRAIGHT DOWN, always (killer560, 2026-10-05: "looking straight down so that way it doesn't teleport
            // and just explodes"; 2026-10-11: "those nodes shouldn't matter my facing angle they should always be
            // straight down"). Pitch exactly 90.0 whatever the node recorded or the camera reads; HIS yaw, so nothing
            // turns sideways (the node's recorded yaw used to be turned to).
            aimAt(player.getYRot(), MimicKiller.STRAIGHT_DOWN, node);
            cryptDownTicks = 0;
            batSeeking = false;
            cryptShots.clear();
            cryptTarget = -1;
            cryptBats.clear();
            cryptBatsSeen.clear();
            cryptHandled = false;
            cryptManaTicks = 0;
            cryptHopAt = 0;
            cryptHopOut = false;
            batUseBase = AwaitEvents.weaponUses();
            step = Step.AIM;
            stepTicks = 0;
        }
        if (step == Step.AIM && quick) {
            // A bare use carries its own look, so it needs no look the server has already heard, and sneaking changes
            // nothing about Wither Impact: it goes in the tick the node starts. The held key takes over at its own pace.
            if (hop == null) {
                useHeldItem(client, player, player.getYRot(), MimicKiller.STRAIGHT_DOWN, false);
            } else {
                hopToCrypt(client, player, node, hop);
            }
            cryptActed(node, weapon, goal, bat);
            return;
        }
        if (step == Step.AIM) {
            if (player.getLastSentInput().shift() && stepTicks <= SNEAK_TIMEOUT) {
                if (holdDue("cryptunsneak:", traceIndex(node))) {
                    logHold("cryptunsneak:", traceIndex(node), "node {}: waiting for the server to have shift up ({} of {} "
                            + "tick(s))", nodeTag(node), stepTicks, SNEAK_TIMEOUT);
                }
                return;
            }
            if (AutoRoutesConfig.getInstance().isLegitMode() && player.getXRot() != MimicKiller.STRAIGHT_DOWN) {
                if (holdDue("cryptlegitaim:", traceIndex(node))) {
                    logHold("cryptlegitaim:", traceIndex(node), "node {}: legit camera turning straight down (pitch {}, {} of "
                            + "{} tick(s))", nodeTag(node), player.getXRot(), stepTicks, CRYPT_AIM_GIVE_UP);
                }
                // Legit: the camera must read exactly 90.0 before the first use - aimReady's timeout would fire it at
                // whatever it reads. Past CRYPT_AIM_GIVE_UP it moves on with nothing used.
                if (stepTicks > CRYPT_AIM_GIVE_UP) {
                    AutoRoutesFeature.chatBad((bat ? "Bat" : "Crypt") + " node: could not aim straight down - nothing used, moving on.");
                    LOGGER.info("[AutoRoutes] Node #{} {}: gave up aiming down (pitch {} after {} tick(s))",
                            route.indexOf(node) + 1, KIND, Float.toString(player.getXRot()), stepTicks);
                    restoreCryptSlot(client, player);
                    finishAction();
                    return;
                }
                if (!RouteRotation.isActive() || RouteRotation.settled(1.0f)) {
                    RouteRotation.beginApproach(player.getYRot(), MimicKiller.STRAIGHT_DOWN, false, 0f, 0f);
                }
                return;
            }
            if (!aimReady()) {
                if (holdDue("cryptaim:", traceIndex(node))) {
                    logHold("cryptaim:", traceIndex(node), "node {}: legit aim settling ({} tick(s))", nodeTag(node),
                            stepTicks);
                }
                return;
            }
            // THE SERVER MUST ALREADY HAVE 90.0. A held use on the floor is a use-on-block packet, which carries no
            // rotation: the server uses the one the last movement packet reported, and vanilla sends this tick's use
            // BEFORE this tick's movement packet. So the body (obvious) or camera (legit) has to have read 90.0 at the
            // end of a previous tick first - else the first use went out at the look he armed with (30.0 in 96-ar-653,
            // 89.85-89.96 in legit).
            if (!AutoRoutesConfig.getInstance().isLegitMode()) {
                turnBody(player, player.getYRot(), MimicKiller.STRAIGHT_DOWN);
            }
            if (player.getXRot() == MimicKiller.STRAIGHT_DOWN) {
                cryptDownTicks++;
            } else {
                cryptDownTicks = 0;
            }
            if (cryptDownTicks < 2) {
                if (holdDue("cryptdown:", traceIndex(node))) {
                    logHold("cryptdown:", traceIndex(node), "node {}: look at pitch 90.0 for {} of 2 tick(s) before holding "
                            + "use (pitch now {})", nodeTag(node), cryptDownTicks, player.getXRot());
                }
                return;
            }
            // HOLD the use key, as a player holding right click does (killer560, 2026-10-06: "only have the crypt node
            // hold right click for its equivalent of attacking do not have it spam click"). Vanilla's handleKeybinds
            // runs later in this same tick and turns a held use key into startUseItem whenever its rightClickDelay is
            // 0 - so the first use goes on the firing tick and then one every 4 ticks, packet for packet what a held
            // right click sends (javap, 26.1.2 and 26.2: keyUse.isDown && rightClickDelay == 0 && !isUsingItem).
            // Under one of the mod's own screens (the Interactive Map, the settings menu) handleKeybinds does not run;
            // HeldUsePickMixin takes that step instead.
            holdUse(client, player, node, weapon.itemId());
            cryptActed(node, weapon, goal, bat);
            return;
        }
        if (step == Step.CONFIRM) {
            if (takeSkipClick(client)) {
                // His left click skips the wait for kills too (killer560, 2026-10-06), consumed like the await's.
                LOGGER.info("[AutoRoutes] Node #{} {}: left click skipped the kill wait ({} of {} kill(s)) after "
                        + "holding use {} tick(s)", route.indexOf(node) + 1, KIND, kills(bat), goal, stepTicks);
                endCrypt(client, player);
                return;
            }
            // killer560, 2026-10-15: "make the crypt node follow the same logic as bat where it will try to look at a
            // crypt as well. If there are two or more that spawned have it do 2 bats at each before moving on." A Spirit
            // Sceptre crypt node goes on until every crypt mob it has seen is dead or has had its CRYPT_SHOTS_EACH aimed
            // uses (and their bats have landed) - not merely until the kill count, which would leave the others alive.
            // No cast goes off without the mana (his Sarcophagus node held 35 ticks on NOT ENOUGH MANA, the crypt alive).
            // The wait is bounded: a cast further off than CRYPT_MANA_WAIT is left for a later crypt.
            boolean noMana = kills(bat) < goal
                    && com.killer560.hub.modules.Modules.installed("playerstats")
                    && com.killer560.hub.playerstats.ManaWaits.note("route cast",
                    com.killer560.hub.playerstats.PlayerStatsFeature.manaTooLowForAotv(player.getMainHandItem(), false));
            if (noMana) {
                cryptManaTicks++;
                if (holdDue("cryptmana:", traceIndex(node))) {
                    logHold("cryptmana:", traceIndex(node), "node {} {}: not enough mana for the cast - its attack time waits",
                            nodeTag(node), KIND);
                }
                // A kill from a cast already paid for is seen first.
                int toPay = cryptManaTicks <= CRYPT_KILL_SEEN + serverLagTicks() ? 0
                        : com.killer560.hub.playerstats.PlayerStatsFeature.ticksToPay(player.getMainHandItem());
                if (cryptManaTicks > CRYPT_MANA_WAIT || toPay > CRYPT_MANA_WAIT - cryptManaTicks) {
                    LOGGER.info("[AutoRoutes] Node #{} {}: still no mana after {} tick(s) ({} more expected, limit {}) - moving on",
                            route.indexOf(node) + 1, KIND, cryptManaTicks, toPay, CRYPT_MANA_WAIT);
                    RouteRunMemory.markGivenUp(route.roomName(), RouteRunMemory.nodeKey(route, node));
                    AutoRoutesFeature.chatBad((bat ? "Bat" : "Crypt") + " node: not enough mana - moving on.");
                    leaveBat(bat, node);
                    endCrypt(client, player);
                    return;
                }
            }
            // Master Mode: One Try - the first use is out (it goes on the firing tick), the route goes on, dead or not.
            if (!bat && !noMana && AwaitEvents.weaponUses() - batUseBase >= 1 && AutoRoutesConfig.getInstance().masterOneTryNow()) {
                LOGGER.info("[AutoRoutes] Node #{} CRYPT: Master Mode, One Try - {} use(s) sent, {} kill(s) counted - moving on",
                        route.indexOf(node) + 1, AwaitEvents.weaponUses() - batUseBase, kills(false));
                RouteRunMemory.markGivenUp(route.roomName(), RouteRunMemory.nodeKey(route, node));
                endCrypt(client, player);
                return;
            }
            boolean sceptreCrypt = !bat && weapon == AutoRoutesConfig.CryptWeapon.SPIRIT_SCEPTRE;
            CryptSeek seek = sceptreCrypt ? cryptSeekState(client, player, goal) : CryptSeek.NONE;
            if (seek == CryptSeek.DONE) {
                int dead = 0;
                int shotOut = 0;
                for (Map.Entry<Integer, Integer> e : cryptShots.entrySet()) {
                    if (cryptMobGone(client, e.getKey())) {
                        dead++;
                    } else if (e.getValue() >= CRYPT_SHOTS_EACH) {
                        shotOut++;
                    }
                }
                LOGGER.info("[AutoRoutes] Node #{} CRYPT: every crypt mob dead or given its {} uses ({} seen, {} dead, {} "
                                + "alive after its uses, {} kill(s) counted) after holding use {} tick(s) - moving on",
                        route.indexOf(node) + 1, CRYPT_SHOTS_EACH, cryptShots.size(), dead, shotOut, kills(false),
                        stepTicks);
                if (dead >= goal || kills(false) >= goal) {
                    RouteRunMemory.met(awaitNodeKey, List.of()); // run again, its crypts are not attacked again
                }
                endCrypt(client, player);
                return;
            }
            int attackTicks = bat ? AutoRoutesConfig.getInstance().getBatAttackTicks()
                    : AutoRoutesConfig.getInstance().getCryptAttackTicks();
            boolean timeUp = stepTicks > attackTicks + serverLagTicks() + cryptManaTicks;
            if (kills(bat) >= goal && seek == CryptSeek.NONE
                    && (timeUp || bat || weapon != AutoRoutesConfig.CryptWeapon.HYPERION || !cryptInBlast(client, player))) {
                LOGGER.info("[AutoRoutes] Node #{} {}: {} kill(s) after holding use {} tick(s)", route.indexOf(node) + 1,
                        KIND, kills(bat), stepTicks);
                RouteRunMemory.met(awaitNodeKey, List.of());
                endCrypt(client, player);
                return;
            }
            if (timeUp) {
                // Moves ON rather than stopping the route (Crypt Attack Time slider): an undead that walked out of
                // reach must not strand the rest of the route.
                LOGGER.info("[AutoRoutes] Node #{} {}: {} of {} kill(s) after holding use {} tick(s) - attack "
                        + "time ({} tick(s)) up, moving on", route.indexOf(node) + 1, KIND, kills(bat), goal,
                        stepTicks, attackTicks);
                RouteRunMemory.markGivenUp(route.roomName(), RouteRunMemory.nodeKey(route, node));
                AutoRoutesFeature.chatBad(String.format(java.util.Locale.US,
                        "%s node: no kill in %.1f s - moving on.", bat ? "Bat" : "Crypt", attackTicks / 20.0));
                leaveBat(bat, node);
                endCrypt(client, player);
                return;
            }
            if (hop != null && !noMana) {
                if (!quickUseWaits(client, player, node, false, hop)) {
                    releaseUse(client);
                    hopToCrypt(client, player, node, hop);
                }
                return;
            }
            if (past != null && hop == null) {
                LOGGER.info("[AutoRoutes] Node #{} CRYPT: its mob stands {} blocks away, out of the blast, and the next node goes "
                        + "from here - moving on after {} tick(s)", route.indexOf(node) + 1,
                        String.format(Locale.ROOT, "%.1f", past.distanceTo(player)), stepTicks);
                RouteRunMemory.markGivenUp(route.roomName(), RouteRunMemory.nodeKey(route, node));
                AutoRoutesFeature.chatBad("Crypt node: its mob is out of the Hyperion's reach - moving on.");
                endCrypt(client, player);
                return;
            }
            // killer560, 2026-10-15: "If I have the spirit scepter set to bat mode have the first 2 bats go straight down
            // after that have it look right at the bat to use the rest of them till it times out. If using hype have it
            // keep looking down." The Hyperion (and a sceptre with no bat in sight) keeps the held right click down.
            if (bat && weapon == AutoRoutesConfig.CryptWeapon.SPIRIT_SCEPTRE
                    && AwaitEvents.weaponUses() - batUseBase >= BAT_DOWN_USES && tickBatSeek(client, player, node)) {
                return;
            }
            // The crypt node the same way: its first BAT_DOWN_USES go straight down (they blow up what is under him),
            // then the sceptre is used AT each crypt mob still alive, CRYPT_SHOTS_EACH apiece.
            if (seek == CryptSeek.PENDING && AwaitEvents.weaponUses() - batUseBase >= BAT_DOWN_USES
                    && tickCryptSeek(client, player, node)) {
                return;
            }
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("[AutoRoutes] Node #{} {}: holding use {} of {} tick(s), {} of {} kill(s), {} weapon use(s), "
                                + "seek {}", route.indexOf(node) + 1, KIND, stepTicks, attackTicks, kills(bat), goal,
                        AwaitEvents.weaponUses() - batUseBase, seek);
            }
            if (!quick || stepTicks - cryptHopAt >= BAT_USE_GAP) {
                holdUse(client, player, node, weapon.itemId());
            }
        }
    }

    private static void cryptActed(RouteNode node, AutoRoutesConfig.CryptWeapon weapon, int goal, boolean bat) {
        logActed(node, " (" + weapon.label() + ", holding use until " + goal + (bat ? " bat kill(s))"
                : " crypt/prince kill(s))"));
        step = Step.CONFIRM;
        stepTicks = 0;
    }

    /** A Hyperion in obvious mode: the first use of its crypt or bat node goes in the tick the node starts. */
    private static boolean quickCrypt(AutoRoutesConfig.CryptWeapon weapon) {
        return weapon == AutoRoutesConfig.CryptWeapon.HYPERION && !AutoRoutesConfig.getInstance().isLegitMode();
    }

    /**
     * Ticks this node's bare first use gave way to his own clicks. At {@link #QUICK_CLICK_WAIT} he is clicking tick after tick,
     * and the use key is held instead, as for the other weapons: that way he cannot keep the node waiting.
     */
    private static int quickClickWaits;
    private static final int QUICK_CLICK_WAIT = 3;

    /** Ticks a mob may have been in the client and still count as the one a crypt just let out (its tag comes later). */
    private static final int CRYPT_NEW_TICKS = 10;

    /**
     * Whether that first use must wait this tick: for a container's menu, for his own click (it goes first, with his item
     * and view), for the mob, whose spawn can come a tick after the crypt's blocks (never past the tick a held key would
     * have used in), or for the server to hear the look while a block click is unpaired (util/RightClick).
     */
    private static boolean quickUseWaits(Minecraft client, LocalPlayer player, RouteNode node, boolean bat,
                                         com.killer560.hub.autoclear.WeaponReach.Aim hop) {
        if (containerMenuOpen(player)) {
            wantSneak = false;
            return true;
        }
        if (useWaitsForHeldClose(node, "node " + nodeTag(node))) {
            return true;
        }
        if (useYieldsToHisAttack(client, player, node)
                || com.killer560.hub.util.ActionGate.hisClickQueued(client.options.keyUse)) {
            BODY.giveBack(player);
            quickClickWaits++;
            return true;
        }
        if (stepTicks <= 1) {
            Entity secretBat = bat ? nearestSecretBat(client, player) : null;
            if (bat ? secretBat == null || secretBat.distanceTo(player) > AwaitEvents.BAT_KILL_RANGE
                    : CryptMobs.outOfTomb(client, player.getBoundingBox().inflate(
                            com.killer560.hub.autoclear.WeaponReach.HYPERION_RADIUS), CRYPT_NEW_TICKS).isEmpty()) {
                turnBody(player, player.getYRot(), MimicKiller.STRAIGHT_DOWN);
                return true;
            }
        }
        return turnFirst(player, hop == null ? player.getYRot() : hop.yaw(), hop == null ? MimicKiller.STRAIGHT_DOWN : hop.pitch(),
                "[AutoRoutes] " + node.type + " node");
    }

    /** The tick of this crypt node its one hop went on, 0 before it. */
    private static int cryptHopAt;
    /** That hop's landing has not come yet. */
    private static boolean cryptHopOut;

    /** The nearest crypt mob new since this node began, when no crypt mob alive is in reach of a cast from here; else null. */
    private static net.minecraft.world.entity.LivingEntity cryptPastBlast(Minecraft client, LocalPlayer player) {
        net.minecraft.world.entity.LivingEntity past = null;
        for (var mob : CryptMobs.near(client, player, CRYPT_SEEK_RANGE)) {
            if (!com.killer560.hub.autoclear.WeaponReach.hyperionMisses(player.position(), mob.getBoundingBox())) {
                return null;
            }
            if (mob.tickCount <= CRYPT_NEW_TICKS + stepTicks && (past == null || mob.distanceToSqr(player) < past.distanceToSqr(player))) {
                past = mob;
            }
        }
        return past;
    }

    /**
     * The Wither Impact whose dash ends with {@code mob} in its blast, or null: none does, or what comes after this node goes
     * from its spot. A path does not (its way is planned again from where he stands), nor does the end of the route.
     */
    private static com.killer560.hub.autoclear.WeaponReach.Aim cryptHop(Minecraft client, LocalPlayer player, RouteNode node,
                                                                        net.minecraft.world.entity.LivingEntity mob) {
        RouteNode next = stackQueue.peek();
        if (next == null ? unfiredAfter(ordered.indexOf(stackTrigger == null ? node : stackTrigger)) < ordered.size()
                : next.type != RouteNode.Type.PATH || !route.isPathSource(next) || !warpsAtOnce(next)) {
            return null;
        }
        var hop = com.killer560.hub.autoclear.WeaponReach.hyperionHop(client.level, player, player.position(), mob.getBoundingBox());
        return hop != null && com.killer560.hub.autoclear.WeaponReach.hyperionHits(hop.expectFeet(), mob.getBoundingBox()) ? hop : null;
    }

    private static void hopToCrypt(Minecraft client, LocalPlayer player, RouteNode node, com.killer560.hub.autoclear.WeaponReach.Aim hop) {
        LOGGER.info("[AutoRoutes] Node #{} CRYPT: its mob is out of the blast from here - Wither Impact onto {} instead",
                route.indexOf(node) + 1, fmt(hop.expectFeet()));
        useHeldItem(client, player, player.getYRot() + Mth.wrapDegrees(hop.yaw() - player.getYRot()), hop.pitch(), false);
        cryptHopAt = Math.max(1, stepTicks);
        cryptHopOut = true;
    }

    /** A crypt mob still stands where his Wither Impact reaches: one crypt can let out two, and one may outlive the hit. */
    private static boolean cryptInBlast(Minecraft client, LocalPlayer player) {
        return CryptMobs.near(client, player, CRYPT_SEEK_RANGE).stream().anyMatch(m ->
                com.killer560.hub.autoclear.WeaponReach.hyperionHits(player.position(), m.getBoundingBox()));
    }

    /** {@code next} is a warp that will not wait when its turn comes: no await, or one the secrets he has already meet. */
    private static boolean warpsAtOnce(RouteNode next) {
        if (next == null || next.type != RouteNode.Type.ETHERWARP && (next.type != RouteNode.Type.PATH || inTrapRoom())) {
            return false;
        }
        return !next.awaitEnabled || RouteRunMemory.metThisRun(RouteRunMemory.nodeKey(route, next))
                || next.awaitCondition == RouteNode.AwaitCondition.SECRET
                && RouteRunMemory.unclaimedNearSince(RouteCoords.toReal(frame, next.relativePos()),
                        Math.min(AwaitEvents.windowStart(), nodeCarry), Set.of()).size() >= Math.max(1, next.awaitAmount);
    }

    /** What Both chose for the running crypt / bat node. */
    private static AutoRoutesConfig.CryptWeapon bothPick = AutoRoutesConfig.CryptWeapon.HYPERION;

    /**
     * Crypt / Bat Weapon Both: the Hyperion or the Spirit Sceptre for the mobs this node can see, by
     * {@link ArWeaponChoice#pick}. One line through ModChat.log, never chat.
     */
    private static AutoRoutesConfig.CryptWeapon pickBoth(Minecraft client, LocalPlayer player, boolean bat) {
        List<? extends net.minecraft.world.entity.LivingEntity> mobs;
        if (bat) {
            var b = nearestSecretBat(client, player);
            mobs = b == null ? List.of() : List.of(b);
        } else {
            mobs = CryptMobs.near(client, player, CRYPT_SEEK_RANGE);
        }
        int n = mobs.size();
        boolean[] hits = new boolean[n];
        boolean[] reaches = new boolean[n];
        int[] ticks = new int[n];
        Vec3 eye = player.getEyePosition();
        for (int i = 0; i < n; i++) {
            AABB box = mobs.get(i).getBoundingBox();
            hits[i] = com.killer560.hub.autoclear.WeaponReach.hyperionHits(player.position(), box);
            reaches[i] = sceptreReaches(client, player, mobs.get(i));
            ticks[i] = com.killer560.hub.autoclear.WeaponReach.BAT_LAUNCH_TICKS
                    + (int) Math.ceil(eye.distanceTo(box.getCenter()) / com.killer560.hub.autoclear.WeaponReach.BAT_BLOCKS_PER_TICK);
        }
        int hypeSlot = ItemIdentity.findHotbarSlot(player, "HYPERION");
        int sceptreSlot = ItemIdentity.findHotbarSlot(player, "BAT_WAND");
        int held = player.getInventory().getSelectedSlot();
        ArWeaponChoice.Pick pick = ArWeaponChoice.pick(hypeSlot >= 0, sceptreSlot >= 0, hypeSlot == held, sceptreSlot == held,
                hits, reaches, ticks,
                com.killer560.hub.modules.Modules.installed("playerstats") ? com.killer560.hub.playerstats.PlayerStatsFeature.manaNow() : -1,
                com.killer560.hub.modules.Modules.installed("playerstats") ? com.killer560.hub.playerstats.PlayerStatsFeature.manaMaxNow() : -1);
        ModChat.log("AutoRoutes", ModChat.dim((bat ? "Bat" : "Crypt") + " node, Both: " + pick.weapon().label() + " - "
                + pick.why() + " (" + n + " mob(s))"));
        return pick.weapon();
    }

    /** Where a Spirit Sceptre crypt node is with the crypt mobs it has seen. */
    private enum CryptSeek {
        /** None seen (or only ones its bats cannot reach, none handled): the node behaves as it always did. */
        NONE,
        /** One still needs a use, or its last bats are still flying. */
        PENDING,
        /** Every one seen is dead, or has had its uses and their bats have landed. */
        DONE
    }

    /** A crypt mob the node tracked is dead or no longer in his world. */
    private static boolean cryptMobGone(Minecraft client, int id) {
        Entity e = client.level == null ? null : client.level.getEntity(id);
        return !(e instanceof net.minecraft.world.entity.LivingEntity l) || l.isRemoved() || l.isDeadOrDying()
                || CryptMobs.heardDead(id) || CryptMobs.deadBody(e);
    }

    /** The tracked crypt mob still owed a use (alive, under its uses, its bat can reach it), else null. */
    private static net.minecraft.world.entity.LivingEntity cryptMobOwed(Minecraft client, LocalPlayer player, int id) {
        if (cryptMobGone(client, id) || cryptShots.getOrDefault(id, 0) >= CRYPT_SHOTS_EACH) {
            return null;
        }
        var mob = (net.minecraft.world.entity.LivingEntity) client.level.getEntity(id);
        if (mob.distanceTo(player) > CRYPT_SEEK_RANGE) {
            return null;
        }
        // Reach and line of sight in the sceptre's own terms: the bat flown from his eye at the mob's center explodes on
        // the first block or mob it meets, and the 6-block blast must take in the mob's box (com.killer560.hub.autoclear
        // .WeaponReach, the numbers Auto Clear plans with). A crypt mob behind a wall the blast cannot reach is skipped.
        // Blocks only: WeaponReach.batImpact also stops at any living entity on the line, and the node's own sceptre bat
        // in flight is one - it made the mob read "out of reach" for a tick and the node turned to the next mob between
        // a mob's two uses (crypt-aim-2-1016, 96-ar-1015-cryptaim "2 mobs": 14, 13, 14).
        return sceptreReaches(client, player, mob) ? mob : null;
    }

    /**
     * Whether a Spirit Sceptre bat flown from his eye at {@code mob}'s center takes it in: the bat explodes on the first
     * block it meets (blocks only - see {@link #cryptMobOwed}) and its blast must reach the mob's box
     * ({@link com.killer560.hub.autoclear.WeaponReach}). Shared by the crypt node and Kill Mimic's aimed uses.
     */
    static boolean sceptreReaches(Minecraft client, LocalPlayer player, net.minecraft.world.entity.LivingEntity mob) {
        Vec3 eye = player.getEyePosition();
        AABB box = mob.getBoundingBox();
        Vec3 end = eye.add(box.getCenter().subtract(eye).normalize().scale(com.killer560.hub.autoclear.WeaponReach.SCEPTRE_PLAN_RANGE));
        BlockHitResult wall = client.level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player));
        Vec3 impact = wall.getType() == HitResult.Type.MISS ? end : wall.getLocation();
        java.util.Optional<Vec3> onMob = box.clip(eye, impact);
        return onMob.isPresent() || com.killer560.hub.autoclear.WeaponReach.sceptreHits(impact, box);
    }

    /**
     * One tick of a Spirit Sceptre crypt node's bookkeeping: takes in every crypt mob near him (one that spawns a tick
     * late is taken the tick it is seen), notes its own sceptre bats in flight, and says where the node stands.
     */
    private static CryptSeek cryptSeekState(Minecraft client, LocalPlayer player, int goal) {
        if (client.level == null) {
            return CryptSeek.NONE;
        }
        for (var mob : CryptMobs.near(client, player, CRYPT_SEEK_RANGE)) {
            cryptShots.putIfAbsent(mob.getId(), 0);
        }
        // Its own bats: a non-secret bat first seen by his eye once the node holds use. Gone (exploded) = landed.
        Vec3 eye = player.getEyePosition();
        for (Entity e : client.level.entitiesForRendering()) {
            if (e instanceof net.minecraft.world.entity.ambient.Bat b && !AwaitEvents.isSecretBat(b)
                    && cryptBatsSeen.add(b.getId()) && b.position().distanceTo(eye) <= 4.0) {
                cryptBats.add(b.getId());
            }
        }
        cryptBats.removeIf(id -> {
            Entity e = client.level.getEntity(id);
            // A secret bat whose health arrived after the bat is not one of the sceptre's.
            return e == null || e.isRemoved() || !e.isAlive()
                    || e instanceof net.minecraft.world.entity.ambient.Bat b && AwaitEvents.isSecretBat(b);
        });
        if (cryptShots.isEmpty()) {
            return CryptSeek.NONE;
        }
        boolean allGone = true;
        int dead = 0;
        for (int id : cryptShots.keySet()) {
            if (cryptMobGone(client, id)) {
                cryptHandled = true;
                dead++;
            } else {
                allGone = false;
            }
        }
        if (allGone) {
            // Every one it saw is dead: done the tick it sees it, without the tab list's count a second later - unless
            // its await asks for more kills than it saw die, when it goes on as it always did (down, for the rest).
            return dead >= goal ? CryptSeek.DONE : CryptSeek.NONE;
        }
        for (int id : cryptShots.keySet()) {
            if (cryptMobOwed(client, player, id) != null) {
                return CryptSeek.PENDING;
            }
        }
        if (!cryptHandled) {
            return CryptSeek.NONE;
        }
        return cryptBats.isEmpty() ? CryptSeek.DONE : CryptSeek.PENDING;
    }

    /**
     * A Spirit Sceptre CRYPT node past its {@link #BAT_DOWN_USES} downward uses: the sceptre is used AT one crypt mob at a
     * time, {@link #CRYPT_SHOTS_EACH} uses apiece one {@link #BAT_USE_GAP} apart (the held key's pace), the nearest owed
     * one first, exactly as {@link #tickBatSeek} aims at a bat. With nothing owed it waits, key up, for its bats to land.
     * Always true: the caller only comes here while {@link CryptSeek#PENDING}.
     */
    private static boolean tickCryptSeek(Minecraft client, LocalPlayer player, RouteNode node) {
        releaseUse(client);
        net.minecraft.world.entity.LivingEntity target = cryptTarget >= 0 ? cryptMobOwed(client, player, cryptTarget) : null;
        if (target == null && cryptTarget >= 0 && !cryptBats.isEmpty() && !cryptMobGone(client, cryptTarget)) {
            // A sceptre bat steers toward where he looks, so turning to the next mob sends the last one's bats after it
            // (96-ar-1015-cryptaim "2 mobs": the first mob lived, its bats went off toward the second): the look stays
            // until they land.
            if (holdDue("cryptbats:", traceIndex(node))) {
                logHold("cryptbats:", traceIndex(node), "node {} CRYPT: keeping the look on mob {} until its {} bat(s) land",
                        nodeTag(node), cryptTarget, cryptBats.size());
            }
            return true;
        }
        if (target == null) {
            double best = Double.MAX_VALUE;
            for (int id : cryptShots.keySet()) {
                var mob = cryptMobOwed(client, player, id);
                if (mob != null && mob.distanceToSqr(player) < best) {
                    best = mob.distanceToSqr(player);
                    target = mob;
                }
            }
            if (target == null) {
                if (holdDue("cryptbats:", traceIndex(node))) {
                    logHold("cryptbats:", traceIndex(node), "node {} CRYPT: no crypt mob owed a use - waiting for {} bat(s) "
                            + "in flight to land ({} mob(s) seen)", nodeTag(node), cryptBats.size(), cryptShots.size());
                }
                return true; // its last bats are still flying
            }
        }
        if (!batSeeking) {
            batSeeking = true;
            batLastUse = stepTicks - 1;
            LOGGER.info("[AutoRoutes] Node #{} CRYPT: {} uses went down - now aiming the Spirit Sceptre at {} crypt mob(s)",
                    route.indexOf(node) + 1, BAT_DOWN_USES, cryptShots.size());
        }
        if (cryptTarget != target.getId()) {
            cryptTarget = target.getId();
            LOGGER.info("[AutoRoutes] Node #{} CRYPT: aiming at crypt mob {} ({}) at {}, {} blocks", route.indexOf(node) + 1,
                    target.getId(), target.getName().getString(), fmt(target.position()),
                    String.format(Locale.US, "%.1f", (double) target.distanceTo(player)));
        }
        if (sceptreUseAt(client, player, target.getBoundingBox().getCenter())) {
            int n = cryptShots.merge(target.getId(), 1, Integer::sum);
            cryptHandled = true;
            LOGGER.info("[AutoRoutes] Node #{} CRYPT: Spirit Sceptre use {}/{} at crypt mob {} (yaw {}, pitch {}, {} blocks)",
                    route.indexOf(node) + 1, n, CRYPT_SHOTS_EACH, target.getId(), Float.toString(lastSceptreYaw),
                    Float.toString(lastSceptrePitch), String.format(Locale.US, "%.1f", (double) target.distanceTo(player)));
        }
        return true;
    }

    /** The rotation of the last {@link #sceptreUseAt} use, for its caller's log line. */
    private static float lastSceptreYaw;
    private static float lastSceptrePitch;

    /**
     * The bat node's aimed Spirit Sceptre use, shared by the crypt node: the look from his eye to {@code at} (pitch within
     * +-90, yaw relative to his running value, never wrapped); obvious mode turns the body as every route use does
     * ({@link #useHeldItem}), legit mode eases the camera and goes once within {@link #BAT_AIM_TOLERANCE}. A use goes at
     * most every {@link #BAT_USE_GAP} ticks. True when one went this tick.
     */
    private static boolean sceptreUseAt(Minecraft client, LocalPlayer player, Vec3 at) {
        if (!ItemIdentity.matches(player.getMainHandItem(), AutoRoutesConfig.CryptWeapon.SPIRIT_SCEPTRE.itemId())) {
            return false; // he picked another slot
        }
        boolean legit = AutoRoutesConfig.getInstance().isLegitMode();
        TeleportUtils.Rotation r = TeleportUtils.getDirection(player.getEyePosition(), at);
        float dYaw = Mth.wrapDegrees(r.yaw() - player.getYRot());
        float pitch = Mth.clamp(r.pitch(), -90f, 90f);
        float yaw = player.getYRot() + dYaw;
        if (legit) {
            if (!RouteRotation.isActive() || RouteRotation.settled(1.0f)) {
                RouteRotation.beginApproach(yaw, pitch, false, 0f, 0f);
            }
        }
        float error = (float) Math.hypot(dYaw, pitch - player.getXRot());
        if (stepTicks - batLastUse >= BAT_USE_GAP && (!legit || error <= BAT_AIM_TOLERANCE)
                && !useWaitsForHeldClose(activeNode, "sceptre use") && !useYieldsToHisAttack(client, player, activeNode)) {
            batLastUse = stepTicks;
            lastSceptreYaw = yaw;
            lastSceptrePitch = pitch;
            useHeldItem(client, player, yaw, pitch, false);
            return true;
        }
        return false;
    }

    /** The secret bat nearest him (alive, Skyblock health), or null: what a sceptre BAT node aims at after its first uses. */
    private static net.minecraft.world.entity.ambient.Bat nearestSecretBat(Minecraft client, LocalPlayer player) {
        net.minecraft.world.entity.ambient.Bat best = null;
        double bestD = 40.0 * 40.0;
        for (Entity e : client.level.entitiesForRendering()) {
            if (e instanceof net.minecraft.world.entity.ambient.Bat b && !b.isRemoved() && !b.isDeadOrDying()
                    && AwaitEvents.isSecretBat(b)) {
                double d = b.distanceToSqr(player);
                if (d < bestD) {
                    bestD = d;
                    best = b;
                }
            }
        }
        return best;
    }

    /**
     * A Spirit Sceptre BAT node past its {@link #BAT_DOWN_USES} downward uses: the sceptre is used AT the nearest secret
     * bat, one use per {@link #BAT_USE_GAP} ticks (the held key's pace), until the kill or Bat Attack Time. The key is
     * let go - a held use acts on the block along the look, and a look at a bat can have a chest or lever on it - and each use is
     * a plain item use (no block) at the bat's center: obvious mode turns the body as every route use does
     * ({@link #useHeldItem}), legit mode eases the camera and goes once it is within {@link #BAT_AIM_TOLERANCE}.
     * Returns false when no secret bat is there, and the node falls back to looking down.
     */
    private static boolean tickBatSeek(Minecraft client, LocalPlayer player, RouteNode node) {
        net.minecraft.world.entity.ambient.Bat target = nearestSecretBat(client, player);
        if (target == null) {
            if (batSeeking) {
                LOGGER.info("[AutoRoutes] Node #{} BAT: no secret bat in sight any more - back to holding use straight "
                        + "down ({} tick(s) in)", route.indexOf(node) + 1, stepTicks);
            }
            batSeeking = false;
            return false;
        }
        releaseUse(client);
        if (!batSeeking) {
            batSeeking = true;
            batLastUse = stepTicks - 1;
            LOGGER.info("[AutoRoutes] Node #{} BAT: {} uses went down - now aiming the Spirit Sceptre at the secret bat",
                    route.indexOf(node) + 1, BAT_DOWN_USES);
        }
        if (sceptreUseAt(client, player, target.getBoundingBox().getCenter())) {
            LOGGER.info("[AutoRoutes] Node #{} BAT: Spirit Sceptre use at the bat (yaw {}, pitch {}, {} blocks)",
                    route.indexOf(node) + 1, Float.toString(lastSceptreYaw), Float.toString(lastSceptrePitch),
                    String.format(Locale.US, "%.1f", (double) target.distanceTo(player)));
        }
        return true;
    }

    /** The kills a crypt node (crypt / prince) or a bat node (secret bats) counts. */
    private static int kills(boolean bat) {
        return bat ? AwaitEvents.bats() : AwaitEvents.crypts();
    }

    /**
     * One tick of a crypt node's held right click: the use key down (re-asserted every tick, as a mouse release event
     * or a focus change could have lifted it) and, in obvious mode, the body kept straight down. Each tick held counts
     * as a use of ours for the kill attribution ({@link AwaitEvents#onLocalWeaponUse}): in the sim a Hyperion's held use
     * goes out as a use-on-block (the floor), which the useItem hook never sees. While he has picked another slot the key
     * is up: his own item is never used.
     */
    private static void holdUse(Minecraft client, LocalPlayer player, RouteNode node, String weapon) {
        if (!ItemIdentity.matches(player.getMainHandItem(), weapon)) {
            releaseUse(client);
            return;
        }
        if (!AutoRoutesConfig.getInstance().isLegitMode()) {
            // The body straight down at HIS yaw (the running value, untouched): pitch 90.0 in every packet.
            if (player.getXRot() != MimicKiller.STRAIGHT_DOWN) {
                com.killer560.hub.util.HandDigAim.modAims(); // as turnForCast in Auto Clear
            }
            turnBody(player, player.getYRot(), MimicKiller.STRAIGHT_DOWN);
        } else if (player.getXRot() != MimicKiller.STRAIGHT_DOWN) {
            // Legit: the key is only down while the camera reads exactly 90.0 - vanilla's held use fires at the
            // camera's rotation, so a drifted camera gets the key up and the aim back, never a use at another pitch.
            if (holdDue("usedrift:", traceIndex(node))) {
                logHold("usedrift:", traceIndex(node), "node {}: legit camera drifted off pitch 90.0 ({}) - use key up "
                        + "while it turns back", nodeTag(node), player.getXRot());
            }
            HeldKeys.press(client.options.keyUse, false);
            if (!RouteRotation.isActive() || RouteRotation.settled(1.0f)) {
                RouteRotation.beginApproach(player.getYRot(), MimicKiller.STRAIGHT_DOWN, false, 0f, 0f);
            }
            useHeld = true;
            return;
        }
        if (!useHeld || !client.options.keyUse.isDown()) {
            LOGGER.info("[AutoRoutes] node {}: use key held down at tick {} (slot {}, pitch {})", nodeTag(node), execTicks,
                    player.getInventory().getSelectedSlot() + 1, player.getXRot());
        }
        HeldKeys.press(client.options.keyUse, true);
        useHeld = true;
        AwaitEvents.onLocalWeaponUse();
    }

    /** Lets go of a crypt node's held use key. Safe when nothing is held. */
    private static void releaseUse(Minecraft client) {
        if (!useHeld) {
            return;
        }
        LOGGER.info("[AutoRoutes] use key released at tick {} (node {}, step {}, {} tick(s) in step)", execTicks,
                nodeTag(activeNode), step, stepTicks);
        useHeld = false;
        if (client != null) {
            HeldKeys.press(client.options.keyUse, false);
        }
    }

    /**
     * While a crypt node holds the use key in obvious mode, the block vanilla's held use acts on: the one along the BODY's
     * look (straight down), not the held camera's. {@code Minecraft.pick} reads the camera's view rotation
     * ({@code Ap3ViewYawMixin} returns the held view from {@code getViewYRot}/{@code getViewXRot}), so without this the held
     * use would right-click whatever he is looking at - a chest, a lever - from a body facing the floor, which GrimAC's
     * RotationPlace refuses. Null when nothing needs overriding (legit mode turns the real camera). From
     * {@code mixin/HeldUsePickMixin}, at the end of {@code Minecraft.pick}.
     */
    public static HitResult heldUsePick(Minecraft client) {
        if (!useHeld || !running || client.player == null || client.level == null
                || AutoRoutesConfig.getInstance().isLegitMode()) {
            return null;
        }
        LocalPlayer player = client.player;
        Vec3 eye = player.getEyePosition();
        Vec3 look = TeleportUtils.getLook(player.getYRot(), player.getXRot()).scale(player.blockInteractionRange());
        return com.killer560.hub.autoclear.HeldUseMiss.airOverAnsweringBlock(client, client.level.clip(
                new ClipContext(eye, eye.add(look), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player)));
    }


    /** A crypt or bat node is done: the use key up, and his slot back unless a node still in the stack picks its own item
     *  (that swap would keep it from starting in this same tick). */
    private static void endCrypt(Minecraft client, LocalPlayer player) {
        releaseUse(client);
        for (RouteNode n : stackQueue) {
            switch (n.type) {
                case ETHERWARP, PATH, BOOM, DUNGEON_BREAKER, CRYPT, BAT, USE_ITEM -> CRYPT_HAND.forget();
                default -> {
                }
            }
        }
        restoreCryptSlot(client, player);
        finishAction();
    }

    private static void restoreCryptSlot(Minecraft client, LocalPlayer player) {
        giveBack(client, player, CRYPT_HAND);
    }

    /** {@link SlotLoan#giveBack} through {@link #select}, which logs it. */
    static void giveBack(Minecraft client, LocalPlayer player, SlotLoan hand) {
        if (hand.owed(player)) {
            select(client, player, hand.slot(player));
        }
        hand.forget();
    }

    /**
     * An empty-hand use node: vanilla's right click on the block in sight - {@code gameMode.useItemOn} with the hit, the
     * call vanilla's {@code startUseItem} makes and every block click in the mod already uses (Secret Aura, the
     * triggerbot). No use-item packet into the air after it: vanilla sends none for an empty hand. The block is the one
     * the node looks at within 4.5 of the eye ({@link #blockInSight}: the live crosshair in legit mode, the recorded
     * look in obvious mode, where the camera does not turn). Done on the same tick, like any use with no landing.
     */
    private static void clickBlockByHand(Minecraft client, LocalPlayer player, RouteNode node) {
        BlockHitResult hit = blockInSight(client, player, node, 4.5);
        if (hit == null) {
            RouteTrace.timeout(traceIndex(node), "USE_ITEM click", "no block in sight within 4.5 along the recorded look",
                    stepTicks, player.position());
            stop("the empty-hand use node has nothing to click (no block in sight within 4.5)");
            return;
        }
        if (com.killer560.hub.util.ShadowAssassinLeap.refuses(client, hit.getBlockPos())) {
            // A Shadow Assassin's leap (util/ShadowAssassinLeap): vanilla would refuse this click before sending it, and
            // the node used to finish on the lost click. Held in AIM until the border lifts - the click goes on that
            // tick - with HOLD_MAX_MS as the ceiling, past which it clicks as before and moves on.
            long nowMs = System.currentTimeMillis();
            if (useBorderHoldSinceMs < 0) {
                useBorderHoldSinceMs = nowMs;
                LOGGER.info("[AutoRoutes] Node #{} USE_ITEM (empty hand): {} at {} is outside the world border ({}) - "
                                + "holding the click until it lifts", route.indexOf(node) + 1,
                        blockName(hit.getBlockPos()), hit.getBlockPos().toShortString(),
                        com.killer560.hub.util.ShadowAssassinLeap.describe(client));
            }
            if (nowMs - useBorderHoldSinceMs < com.killer560.hub.util.ShadowAssassinLeap.HOLD_MAX_MS) {
                return;
            }
            LOGGER.info("[AutoRoutes] Node #{} USE_ITEM (empty hand): the border still refuses the click after {} ms - "
                    + "clicking as usual", route.indexOf(node) + 1, nowMs - useBorderHoldSinceMs);
            AutoRoutesFeature.chatBad("Node #" + (route.indexOf(node) + 1) + ": its click is outside the world border ("
                    + com.killer560.hub.util.ShadowAssassinLeap.describe(client) + ") - it will not register; going on.");
        } else if (useBorderHoldSinceMs >= 0) {
            LOGGER.info("[AutoRoutes] Node #{} USE_ITEM (empty hand): the world border lifted after {} ms - clicking now",
                    route.indexOf(node) + 1, System.currentTimeMillis() - useBorderHoldSinceMs);
        }
        useBorderHoldSinceMs = -1;
        RouteTrace.sent(traceIndex(node), "USE_ITEM click", player.position(), hit.getBlockPos(),
                blockName(hit.getBlockPos()), RouteCoords.toRealYaw(frame, node.yaw), node.pitch);
        if (!AutoRoutesConfig.getInstance().isLegitMode()) {
            // Look along the ray the click is made from first (camera held): a block click reported from another
            // facing is what GrimAC RotationPlace flags.
            turnBody(player, player.getYRot() + Mth.wrapDegrees(RouteCoords.toRealYaw(frame, node.yaw)
                    - player.getYRot()), node.pitch);
        }
        int windowsBefore = com.killer560.hub.util.ChestWindows.count();
        com.killer560.hub.util.ActionGate.holdHisUse(client);
        client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        com.killer560.hub.util.ChestWindows.armAutomation(client, hit.getBlockPos(), windowsBefore);
        com.killer560.hub.compat.McCompat.swingUse(player);
        logActed(node, " (empty hand: clicked " + client.level.getBlockState(hit.getBlockPos()).getBlock().getName().getString()
                + " at " + hit.getBlockPos().toShortString() + ")");
        step = Step.CONFIRM;
        stepTicks = 0;
        finishAction();
    }

    /**
     * The route opens with a BOOM node and he carries no Superboom: it would end at once inside the trap room, where
     * nothing warps out (oldtrap-stop-1202), so Dungeon Autopilot must not take that trap.
     */
    public static boolean startBoomMissing(Route r) {
        RouteNode s = r.startNode();
        LocalPlayer p = Minecraft.getInstance().player;
        boolean missing = s != null && s.type == RouteNode.Type.BOOM && p != null && ItemIdentity.superboomSlot(p) < 0
                && !RouteRunMemory.boomedThisRun(RouteRunMemory.boomKey(r, s));
        if (missing) {
            com.killer560.hub.autoroutes.KitInBag.note(p, "SUPERBOOM_TNT");
        }
        return missing;
    }

    private static final String NO_BOOM_REST = "the rest needs a Superboom";

    /** Dungeon Autopilot drives this route, so its Superboom plan says which booms are made. */
    private static boolean pilotBooms() {
        return com.killer560.hub.modules.Modules.installed("autoclear") && com.killer560.hub.autosecret.AutoSecretFeature.pilotDrives();
    }

    /** {@code node} does nothing on this run for want of a Superboom: it stays to be run, and the run teaches nothing. */
    private static void leaveOut(RouteNode node) {
        LOGGER.info("[AutoRoutes] Node #{} {}: left out, no Superboom for it", route.indexOf(node) + 1, node.type);
        RouteRunMemory.notFired(RouteRunMemory.nodeKey(route, node));
        RouteTimes.unlearn();
        wholeRun = false;
        secretLeftThisRun = true;
    }

    private static void tickBoom(Minecraft client, LocalPlayer player, RouteNode node) {
        boolean blown = step == Step.PREP && RouteRunMemory.boomedThisRun(RouteRunMemory.boomKey(route, node));
        if (blown || step == Step.PREP && GoneWall.gone(client, frame, node)) {
            // It blew its wall earlier this run, and a blown crypt or wall stays open: sending it again only waited a
            // round trip (and, on a landing tick, a second one) to read "nothing changed" (his Mod Only Test 2026-10-20
            // 09:56:46 and 09:56:51: Slime's stack run twice more, 14-15 ticks for #6 each time).
            logActed(node, blown ? " (it blew its wall earlier this run - nothing left to blow, moving on)"
                    : " (its wall is already open - nothing left to blow, moving on)");
            boomSpentAt = player.blockPosition().equals(boomOpenedAt) ? null : player.blockPosition();
            boomEmptyAt = null;
            step = Step.CONFIRM;
            stepTicks = 0;
            finishAction();
            return;
        }
        if (step == Step.PREP) {
            int slot = ItemIdentity.superboomSlot(player);
            RouteBooms.Part without = pilotBooms() ? com.killer560.hub.autosecret.AutoSecretFeature.leavesBoom(route, frame, node, slot >= 0) : null;
            if (without != null) {
                leaveOut(node);
                if (slot < 0) {
                    KitInBag.note(player, "SUPERBOOM_TNT");
                }
                List<RouteNode> rest = new ArrayList<>(ordered.subList(ordered.indexOf(node) + 1, ordered.size()));
                rest.addAll(stackQueue);
                if (without.cut() != null && without.lost().containsAll(rest)) {
                    stop(NO_BOOM_REST);
                } else {
                    finishAction();
                }
                return;
            }
            if (slot < 0) {
                LOGGER.info("[AutoRoutes] Node #{} BOOM: no INFINITE_SUPERBOOM_TNT / SUPERBOOM_TNT in the hotbar - stopping",
                        route.indexOf(node) + 1);
                com.killer560.hub.autoroutes.KitInBag.note(player, "SUPERBOOM_TNT");
                stop("no Superboom in the hotbar");
                return;
            }
            LOGGER.info("[AutoRoutes] Node #{} BOOM PREP: {} in slot {}, look {} / {} ({} mode)", route.indexOf(node) + 1,
                    ItemIdentity.skyblockId(player.getInventory().getItem(slot)), slot + 1,
                    String.format(Locale.ROOT, "%.2f", RouteCoords.toRealYaw(frame, node.yaw)),
                    String.format(Locale.ROOT, "%.2f", node.pitch),
                    AutoRoutesConfig.getInstance().isLegitMode() ? "legit" : "obvious");
            select(client, player, slot);
            planBoom(client, player, node);
            if (boomHitFromHere(client, player, node) != null) {
                aimAt(boomAimYaw, boomAimPitch, node);
            } else {
                aimAt(node);
            }
            step = Step.AIM;
            stepTicks = 0;
        }
        if (step == Step.AIM) {
            if (!aimReady()) {
                if (holdDue("boomaim:", traceIndex(node))) {
                    logHold("boomaim:", traceIndex(node), "node {} BOOM: legit camera turn settling ({} tick(s))",
                            nodeTag(node), stepTicks);
                }
                return;
            }
            // A dig before his use_item or attack in one tick is GrimAC experimental PacketOrderI (type=place/use or attack,
            // digging=true): his click goes first, the boom the tick after.
            if (!AutoRoutesConfig.getInstance().isLegitMode() && (com.killer560.hub.util.ActionGate.hisUseGoesThisTick(client)
                    || com.killer560.hub.util.ActionGate.hisClickQueued(client.options.keyAttack))) {
                BODY.giveBack(player); // his click carries his view, not the body turned for the boom (RotationPlace)
                if (holdDue("boomuse:", traceIndex(node))) {
                    logHold("boomuse:", traceIndex(node),"node {} BOOM: your right click goes out this tick - the boom goes after",
                            nodeTag(node));
                }
                if (com.killer560.hub.util.ActionGate.hisUseGoesThisTick(client)) {
                    hisBoomAt = execTicks;
                }
                return;
            }
            // His click may be the one that blows the wall: a resend waits for the server's answer, or it digs at air
            // (GrimAC AirLiquidBreak, 62-argrim-1202-boomlid-same-use).
            if (node == boomRerun && execTicks - hisBoomAt <= boomSettleTicks() + serverLagTicks()) {
                return;
            }
            if (boomRetries > 0 && boomChanged(client)) { // a resend whose wall went while it waited (his own boom): nothing to dig, a dig at air flags (AirLiquidBreak)
                step = Step.CONFIRM;
                stepTicks = 0;
                return;
            }
            BlockHitResult hit = AutoRoutesConfig.getInstance().isLegitMode() ? blockInSight(client, player, node, 4.5)
                    : boomHitFromHere(client, player, node);
            if (hit != null && node == boomRerun && client.level.getBlockState(hit.getBlockPos()).isAir()) {
                hit = null; // his click opened it while the resend waited: the planned block is named even when it is gone
            }
            if (hit == null) {
                // Nothing in reach along the recorded look: on a stack of booms that is usually the wall an earlier
                // boom (or an earlier run) already blew. Nothing to blow is not a reason to strand the rest of the
                // stack (killer560, 2026-10-06: his Museum booms never got to the crypt node), so it completes.
                logActed(node, " (no block in sight within 4.5 - nothing left to blow, moving on)");
                step = Step.CONFIRM;
                stepTicks = 0;
                finishAction();
                return;
            }
            if (!com.killer560.hub.util.DigWindow.mayDigOrHold(hit.getBlockPos())) {
                // The tap is a dig: with another block dug this server tick (a breaker linger) it is GrimAC MultiBreak.
                if (holdDue("boomwindow:", traceIndex(node))) {
                    logHold("boomwindow:", traceIndex(node), "node {} BOOM: a dig already went this server tick - the tap goes"
                            + " next tick (GrimAC MultiBreak)", nodeTag(node));
                }
                return;
            }
            boolean legit = AutoRoutesConfig.getInstance().isLegitMode();
            int cooldown = BoomTap.cooldownLeft();
            if (cooldown > (legit ? 0 : 1)) {
                // The stack's boom before this one: a tap this close behind it is refused and costs a round trip.
                if (holdDue("boomcool:", traceIndex(node))) {
                    logHold("boomcool:", traceIndex(node), "node {} BOOM: too close behind the last Superboom - the tap goes in "
                            + "{} tick(s)", nodeTag(node), cooldown);
                }
                return;
            }
            if (!legit && (cooldown > 0 || !com.killer560.hub.util.DigAim.heardOrHoldUse(client, player, hit.getBlockPos()))) {
                // The tap is a dig: it goes only on a look the server has already processed (rbcause-1102, killer560
                // 2026-11-02 "Spend the extra tick"). Turn now; the tap goes next tick.
                if (cooldown > 0 || aimTurns(hit.getBlockPos()) <= AIM_TRIES) {
                    turnBody(player, player.getYRot() + Mth.wrapDegrees(boomAimYaw - player.getYRot()),
                            Mth.clamp(boomAimPitch, -90f, 90f));
                    if (holdDue("boomturn:", traceIndex(node))) {
                        logHold("boomturn:", traceIndex(node), "node {} BOOM: turning to the tap's look - it goes next tick",
                                nodeTag(node));
                    }
                    return;
                }
                LOGGER.info("[AutoRoutes] Node #{} BOOM: the look the server has never struck {} after {} turn(s) - "
                        + "tapping anyway", route.indexOf(node) + 1, hit.getBlockPos().toShortString(), AIM_TRIES);
            }
            // PREP's select can be ticks behind this (the turn, a cooldown, his click, a resend): his hotbar key since then
            // would send the tap with his own item.
            int superboom = ItemIdentity.superboomSlot(player);
            if (superboom < 0) {
                step = Step.PREP; // it says so and stops
                return;
            }
            select(client, player, superboom);
            if (com.killer560.hub.util.HotbarSelect.refused()) {
                return; // the tap goes next tick
            }
            boomTarget = hit.getBlockPos();
            boomBefore.clear();
            for (int dx = -BOOM_WATCH_RADIUS; dx <= BOOM_WATCH_RADIUS; dx++) {
                for (int dy = -BOOM_WATCH_RADIUS; dy <= BOOM_WATCH_RADIUS; dy++) {
                    for (int dz = -BOOM_WATCH_RADIUS; dz <= BOOM_WATCH_RADIUS; dz++) {
                        BlockPos p = boomTarget.offset(dx, dy, dz);
                        boomBefore.put(p, client.level.getBlockState(p));
                    }
                }
            }
            // The same in the dungeon sim: its integrated server answers these packets the way Hypixel's does.
            if (legit) {
                // A real left click: vanilla start + abort, the same packets a tap on an unbreakable block sends.
                BoomTap.note(boomTarget, hit.getDirection());
                client.gameMode.startDestroyBlock(boomTarget, hit.getDirection());
                client.gameMode.stopDestroyBlock();
                com.killer560.hub.compat.McCompat.swingAttack(player);
            } else {
                // Packet for packet what that tap sends, aimed by turning the body to the node's look (GrimAC
                // RotationBreak): START through the block-prediction sequence with the face the ray struck, then
                // ABORT with face DOWN - vanilla's stopDestroyBlock always says DOWN (javap, 26.1.2). The ABORT used
                // to carry the struck face, and GrimAC's PositionBreakB then flagged every later dig until one came
                // from that face (2026-10-05, 62-argrim: a boom's EAST abort, then six breaker digs flagged).
                // The tap is a dig, judged by GrimAC's RotationBreak along the look the server already has unless the
                // next movement packet comes within 15 ms: with that look striking the block it goes now; with the body
                // turned this tick it goes at the head of this tick's movement packet, as vanilla's dig does
                // (util/DigAim, util/BeforeMove).
                if (!com.killer560.hub.util.DigAim.heardLookStrikes(player, boomTarget)) {
                    turnBody(player, player.getYRot() + Mth.wrapDegrees(boomAimYaw - player.getYRot()),
                            Mth.clamp(boomAimPitch, -90f, 90f));
                }
                BoomTap.atMove(client, player, boomTarget, hit.getDirection());
            }
            boomSentAt = execTicks;
            boomSentLag = com.killer560.hub.util.ServerLag.mark();
            LOGGER.info("[AutoRoutes] Node #{} BOOM: START+ABORT dig sent at {} ({}) face {} from {} at tick {} - watching "
                            + "{} block(s) within {} for a change", route.indexOf(node) + 1, boomTarget.toShortString(),
                    client.level.getBlockState(boomTarget).getBlock().getName().getString(), hit.getDirection(),
                    fmt(player.getEyePosition()), execTicks, boomBefore.size(), BOOM_WATCH_RADIUS);
            logActed(node, "");
            step = Step.CONFIRM;
            stepTicks = 0;
            sneakAheadOfStackedWarp(player, List.of(boomTarget));
            runFromBoom(node, legit);
            return;
        }
        if (step == Step.CONFIRM) {
            boolean taken = BoomTap.taken(); // with nothing changed the blast found nothing to blow: no resend, no more waiting
            boolean settled = taken || stepTicks >= boomSettleTicks() + serverLagTicks();
            if (boomChanged(client)) {
                int changedCount = com.killer560.hub.util.BlockHits.changed(client.level, boomBefore, true);
                LOGGER.info("[AutoRoutes] Boom: blocks changed {} tick(s) after the click", stepTicks);
                LOGGER.info("[AutoRoutes] Boom ({}): {} of {} watched block(s) changed around {} (settle limit {} + lag {})",
                        nodeTag(node), changedCount, boomBefore.size(),
                        boomTarget == null ? "?" : boomTarget.toShortString(), boomSettleTicks(), serverLagTicks());
                RouteRunMemory.boomed(RouteRunMemory.boomKey(route, node));
                boomOpenedAt = player.blockPosition();
                boomEmptyAt = null;
                boomSpentAt = null;
                finishAction();
            } else if (BoomTap.refused()) { // no limit needed: this is over a few ticks behind the last boom it took
                boomRetries = Math.max(1, boomRetries);
                LOGGER.info("[AutoRoutes] Boom ({}): the server refused it as too close behind the last one, {} tick(s) after the "
                        + "click - sending it again", nodeTag(node), stepTicks);
                noteSecretGap("boom refused as too close behind the last one - sent again");
                step = Step.PREP;
                stepTicks = 0;
                tickBoom(client, player, node);
            } else if (settled && !taken && boomRetries == 0 && boomSentAt - lastLandingAt <= BOOM_LANDING_TICKS) {
                // Sent on (or right after) a landing tick, now that no settle holds a node after a landing: if the server
                // did not take it, "nothing changed" would read as "nothing left to blow" and the route would go on past a
                // shut wall. So once, it goes again from here before that is believed. 38 of 92 booms changed nothing in
                // his 2026-10-19 logs (earlier booms of a stack), so this is only for the landing-tick case.
                boomRetries++;
                LOGGER.info("[AutoRoutes] Boom ({}): nothing changed {} tick(s) after a boom sent {} tick(s) after a landing - "
                        + "sending it once more before calling the wall open", nodeTag(node), stepTicks,
                        boomSentAt - lastLandingAt);
                noteSecretGap("boom changed nothing - sent once more (it went on a landing tick)");
                step = Step.AIM;
                stepTicks = 0;
            } else if (settled && !taken && boomRetries < BOOM_MAX_RETRIES && crackedStandsInBlast(client)) {
                // The blast area still holds the cracked brick a boom is for, so the server did not take this one (or took
                // it as one too close behind another): that is not "nothing left to blow". It goes again once the gap
                // since the last send has passed, instead of the route moving on and stalling at the node that needs the
                // wall gone (his Sarcophagus #4 etherwarp, 7 s).
                if (execTicks - boomSentAt >= BOOM_RETRY_GAP_TICKS) {
                    boomRetries++;
                    LOGGER.info("[AutoRoutes] Boom ({}): nothing changed {} tick(s) after the click but cracked brick still "
                            + "stands within {} of {} - sending it again ({} of {})", nodeTag(node), stepTicks,
                            BOOM_WATCH_RADIUS, boomTarget.toShortString(), boomRetries, BOOM_MAX_RETRIES);
                    noteSecretGap("boom changed nothing with its wall standing - sent again");
                    step = Step.PREP; // the slot is checked again: the gap was long enough for his own hotbar swap
                    stepTicks = 0;
                }
            } else if (settled) {
                // Nothing within reach of the hit changed once the server had a round trip to answer: the crypt or
                // wall is already open (the stack's earlier boom, or an earlier run), so there was nothing left to
                // blow. It COMPLETES - stopping here is what kept his stacked booms from reaching their crypt node
                // (killer560, 2026-10-06). A route that really needed the wall gone fails at its next node instead.
                LOGGER.info("[AutoRoutes] Boom: nothing changed within {} tick(s) of the click - nothing left to blow, "
                        + "moving on", stepTicks);
                boomEmptyAt = player.blockPosition().equals(boomOpenedAt) ? null : player.blockPosition();
                boomUnblown = node == boomRerun || taken ? null : node; // sent again at most once (rerunBoomFor)
                boomUnblownAt = boomTarget;
                boomUnblownFrom = player.blockPosition();
                finishAction();
            }
        }
    }

    /** Old Trap's tap is out: he runs at the crypt it opens now, not once the server has answered. */
    private static void runFromBoom(RouteNode boom, boolean legit) {
        runLookTick = execTicks;
        if (legit || TrapRun.active() || !com.killer560.hub.autotrap.AutoTrap.plays(frame.roomName())
                || !com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().isSecretAuraEnabled()) {
            return;
        }
        RouteNode path = stackQueue.peek();
        RouteNode dest = path != null && route.isPathSource(path) ? route.pathDestination(path) : null;
        if (dest != null && route.stackOf(dest).stream().anyMatch(RouteExecutor::waitsForSecret)
                && TrapRun.beginOld(frame, boom, dest)) {
            runBack = path;
            LOGGER.info("[AutoRoutes] trap run: on to the chest behind node {} while the boom is answered", nodeTag(boom));
        }
    }

    /** Whether a block the boom watches is not what it was when it went. */
    private static boolean boomChanged(Minecraft client) {
        return com.killer560.hub.util.BlockHits.changed(client.level, boomBefore, false) > 0;
    }

    /** The block the boom hit is still part of a wall a Superboom opens: it did not go. A decorative brick never asks for a resend. */
    private static boolean crackedStandsInBlast(Minecraft client) {
        return boomTarget != null && com.killer560.hub.dungeon.BoomWalls.opens(client.level, boomTarget);
    }

    /**
     * The block a boom node was recorded on: its recorded look from the node's own STANDING eye (a node is added with
     * {@code /ar add boom}, typed with the chat open, so never sneaking). The superboom acts on the block the dig names,
     * and Hypixel blows what lies within 3 of THAT block, so the block must not depend on how he happens to stand.
     * Until 2026-10-20 the look was cast from the live eye: sneaking (the sneak held from the warp before, 0.35 lower)
     * or 0.05 up on a landing tick, a shallow look met the floor a block short. His Museum #11 (27 degrees down, killer560
     * Mod Only Test 2026-10-20 09:55:55): from the sneaking eye -167, 68, -163 and nothing blew; fired standing at 09:56:14,
     * -166, 68, -163 and 30 blocks went. The second boom of a stack is the one that fires with the warp's sneak still held.
     */
    private static void planBoom(Minecraft client, LocalPlayer player, RouteNode node) {
        boomPlanned = null;
        boomPlannedFace = null;
        boomPlannedHit = null;
        Vec3 at = RouteCoords.toReal(frame, node.relativePos());
        Vec3 eye = new Vec3(at.x, at.y + TeleportUtils.eyeHeight(false), at.z);
        BlockHitResult b = clipAlong(client, player, eye, RouteCoords.toRealYaw(frame, node.yaw), node.pitch);
        if (b != null) {
            boomPlanned = b.getBlockPos().immutable();
            boomPlannedFace = b.getDirection();
            boomPlannedHit = b.getLocation();
        }
        Vec3 live = player.getEyePosition();
        LOGGER.info("[AutoRoutes] Node #{} BOOM: recorded look from the node's standing eye {} meets {} - the live eye {} is "
                        + "{} above it", route.indexOf(node) + 1, fmt(eye),
                boomPlanned == null ? "nothing within 4.5" : boomPlanned.toShortString() + " ("
                        + client.level.getBlockState(boomPlanned).getBlock().getName().getString() + ", face "
                        + boomPlannedFace + ")", fmt(live), String.format(Locale.ROOT, "%.2f", live.y - eye.y));
    }

    /**
     * Where a boom goes from the eye he has now, and the look it goes along ({@link #boomAimYaw}/{@link #boomAimPitch}):
     * the recorded look when from here it still meets {@link #boomPlanned}; else a look from here onto that block (the
     * recorded hit point, then its face's center and corners); else, when nothing from here meets it, the dig still names
     * that block with the recorded face (a dig is not judged by line of sight: testkit 54). With no planned block it is
     * the recorded look from here, as before.
     */
    private static BlockHitResult boomHitFromHere(Minecraft client, LocalPlayer player, RouteNode node) {
        float recYaw = RouteCoords.toRealYaw(frame, node.yaw);
        boomAimYaw = recYaw;
        boomAimPitch = node.pitch;
        Vec3 eye = player.getEyePosition();
        BlockHitResult along = clipAlong(client, player, eye, recYaw, node.pitch);
        if (boomPlanned == null || (along != null && along.getBlockPos().equals(boomPlanned))) {
            return along;
        }
        List<Vec3> points = new ArrayList<>();
        if (boomPlannedHit != null) {
            points.add(boomPlannedHit);
        }
        Vec3 c = Vec3.atCenterOf(boomPlanned);
        Vec3 n = new Vec3(boomPlannedFace.getStepX(), boomPlannedFace.getStepY(), boomPlannedFace.getStepZ());
        Vec3 faceC = c.add(n.scale(0.5));
        points.add(faceC);
        for (double u : new double[]{-0.35, 0.35}) {
            for (double v : new double[]{-0.35, 0.35}) {
                Vec3 off = n.x != 0 ? new Vec3(0, u, v) : n.y != 0 ? new Vec3(u, 0, v) : new Vec3(u, v, 0);
                points.add(faceC.add(off));
            }
        }
        for (Vec3 p : points) {
            TeleportUtils.Rotation r = TeleportUtils.getDirection(eye, p.subtract(n.scale(0.01)));
            BlockHitResult h = clipAlong(client, player, eye, r.yaw(), r.pitch());
            if (h != null && h.getBlockPos().equals(boomPlanned)) {
                boomAimYaw = r.yaw();
                boomAimPitch = r.pitch();
                return h;
            }
        }
        TeleportUtils.Rotation r = TeleportUtils.getDirection(eye, faceC);
        boomAimYaw = r.yaw();
        boomAimPitch = r.pitch();
        return new BlockHitResult(faceC, boomPlannedFace, boomPlanned, false);
    }

    private static BlockHitResult clipAlong(Minecraft client, LocalPlayer player, Vec3 eye, float yaw, float pitch) {
        Vec3 look = TeleportUtils.getLook(yaw, pitch).scale(4.5);
        HitResult hit = client.level.clip(new ClipContext(eye, eye.add(look), ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE, player));
        return hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK ? b : null;
    }

    /** Ticks a boom that changed nothing waits: the measured round trip ({@link
     *  com.killer560.hub.util.PingTracker#automationMs}) rounded up, plus a margin, bounded - 5 at a local 1-50 ms, 8 at
     *  200 ms, 20 (a second) above 750 ms. Until 2026-10-11 the round trip was the tab-list latency, about 1 ms on
     *  Hypixel, so a boom on a real connection waited 5 ticks whatever the ping. */
    /** Ticks the server has stalled since this step began (util/ServerLag): added to every deadline that waits on it. */
    private static int serverLagTicks() {
        return com.killer560.hub.util.ServerLag.ticksSince(stepLag);
    }

    /** The block a breaker node's DO step would dig next (first in its queue that is standing, loaded, unguarded, in
     *  reach, not obsidian and not just dug), without changing the queue; null when none. */
    private static BlockPos nextBreakerTarget(Minecraft client, Vec3 eye) {
        for (BlockPos pos : breakerQueue) {
            if (client.level.isLoaded(pos) && !client.level.getBlockState(pos).isAir()
                    && !com.killer560.hub.dungeonbreaker.BreakerGuard.protects(client.level, pos)
                    && com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos) <= BREAKER_RANGE_SQ
                    && !com.killer560.hub.dungeonbreaker.ObsidianDig.isObsidian(client.level.getBlockState(pos))
                    && !dugRecently(client, pos)) {
                return pos;
            }
        }
        return null;
    }

    /** Was {@code pos} dug within {@link #DIG_SETTLE_TICKS} ticks? Then the dig is still on its way, not a block to send.
     *  A dig stamped LATER than now is from an earlier world whose clock ran further (each dungeon's clock starts near
     *  0): it read as "just dug" until this world's clock passed it, and the breaker node sent nothing (Painting, 11-27). */
    private static boolean dugRecently(Minecraft client, BlockPos pos) {
        Long t = lastDugAt.get(pos);
        long age = t == null ? -1 : client.level.getGameTime() - t;
        return age >= 0 && age < DIG_SETTLE_TICKS;
    }

    /** His left click goes out in this tick's handleKeybinds: on a block it is his own dig, a second block in one server
     *  tick (GrimAC MultiBreak), so the dig waits a tick, as Breaker Aura's does (62-argrim-1126-spendsame-attack). His
     *  right click needs no wait: every dig goes at the head of the movement packet, after his use (sendBreak). */
    private static boolean hisClickGoesThisTick(Minecraft client) {
        return com.killer560.hub.util.ActionGate.hisClickQueued(client.options.keyAttack);
    }

    /** {@link #hisClickGoesThisTick} for a breaker dig. Burst: the body turned to the blocks goes back to his view first, or
     *  his hit reports a look away from what he clicks (GrimAC Hitboxes, 62-argrim-1202-burstlooks-same-attack). */
    private static boolean breakerYieldsToClick(Minecraft client, LocalPlayer player) {
        if (!hisClickGoesThisTick(client)) {
            return false;
        }
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        if (!cfg.isLegitMode() && cfg.breakBurst()) {
            BODY.giveBack(player);
        }
        return true;
    }

    /** A queued block whose dig is already on its way (the linger's, a tick or two ago): the node waits for it in CONFIRM
     *  (re-dug there if the server never took it) instead of finishing with it standing under a stacked etherwarp. */
    private static void awaitInFlight(RouteNode node, BlockPos pos) {
        if (!nodeActed) {
            logActed(node, " (dig already on its way)");
        }
        if (breakerSent.add(pos.immutable())) {
            breakerSentAt.put(pos.immutable(), execTicks);
        }
    }

    /**
     * One dig a tick, with a node on this same spot to fire next: the blocks he stands over go last and the top one after
     * those below it, or he falls while the rest is dug and that node's look no longer holds. What is in reach only once he
     * falls goes after the top.
     */
    private static void ownFloorLast(LocalPlayer player) {
        if (stackQueue.isEmpty()) {
            return;
        }
        net.minecraft.world.phys.AABB box = player.getBoundingBox().deflate(1.0E-3);
        List<BlockPos> floor = new ArrayList<>(breakerQueue);
        floor.removeIf(p -> p.getY() >= box.minY || p.getX() + 1 <= box.minX || p.getX() >= box.maxX
                || p.getZ() + 1 <= box.minZ || p.getZ() >= box.maxZ);
        if (floor.isEmpty()) {
            return;
        }
        sneakAheadOfStackedWarp(player, breakerQueue); // crouched his eye reaches a block deeper
        Vec3 eye = player.position().add(0, TeleportUtils.eyeHeight(wantSneak), 0);
        floor.sort(java.util.Comparator.comparingInt(p ->
                com.killer560.hub.util.BlockHits.boxDistanceSq(eye, p) <= BREAKER_RANGE_SQ ? p.getY() : 10_000 - p.getY()));
        breakerQueue.removeAll(floor);
        breakerQueue.addAll(floor);
    }

    public static int boomSettleTicks() {
        int ping = 0;
        Minecraft client = Minecraft.getInstance();
        if (client.getConnection() != null && client.player != null) {
            ping = com.killer560.hub.util.PingTracker.automationMs();
        }
        return Mth.clamp(BOOM_SETTLE_MIN_TICKS + (ping + 49) / 50, BOOM_SETTLE_MIN_TICKS, BOOM_SETTLE_MAX_TICKS);
    }

    private static void tickBreaker(Minecraft client, LocalPlayer player, RouteNode node) {
        if (step == Step.PREP) {
            if (node.breakerBlocks.isEmpty()) {
                logActed(node, " (no blocks)");
                finishAction(); // nothing to break (a fresh node before /ar edit db)
                return;
            }
            breakerQueue = new ArrayList<>();
            for (BlockPos rel : node.breakerBlocks) {
                breakerQueue.add(RouteCoords.toRealBlock(frame, rel));
            }
            // Everything this node owns, for the linger after it finishes (tickBreakerLinger).
            lingerNode = node;
            lingerBlocks.clear();
            lingerBlocks.addAll(breakerQueue);
            lingerGone.clear();
            if (!AutoRoutesConfig.getInstance().breakBurst()) {
                ownFloorLast(player);
            }
            lingerLevel = client.level;
            lingerTicks = 0;
            lingerSentAt.clear();
            lingerSaid = false;
            if (breakerQueue.stream().allMatch(p -> client.level.isLoaded(p) && client.level.getBlockState(p).isAir())) {
                logActed(node, " (its blocks are already gone)"); // no swap and no wait for charges
                finishAction();
                return;
            }
            int slot = ItemIdentity.findHotbarSlotById(player, BREAKER_ID);
            if (slot < 0) {
                LOGGER.info("[AutoRoutes] Node #{} DUNGEON_BREAKER: no Dungeon Breaker in the hotbar - stopping ({} block(s) "
                        + "queued)", route.indexOf(node) + 1, breakerQueue.size());
                stop("no Dungeon Breaker in the hotbar");
                return;
            }
            // The item's lore, in the sim too: the sim's server keeps that line current as Hypixel's does. Read from
            // the hotbar slot, so a node that has to wait for charges sends nothing at all - not even the swap -
            // until it breaks.
            int[] charges = breakerCharges(player.getInventory().getItem(slot));
            LOGGER.info("[AutoRoutes] Breaker: {} block(s) queued, {} charge(s)", breakerQueue.size(),
                    charges == null ? "no" : String.valueOf(charges[0]));
            if (charges == null) {
                // No "Charges: N/M" line at all: not a breaker this can read. A low count is waited for (DO).
                stop("Dungeon Breaker has no charges");
                return;
            }
            breakerChargesLeft = charges[0];
            breakerReady = false;
            breakerWaitTicks = 0;
            breakerWaitSaid = false;
            breakerStandTicks = 0;
            step = Step.DO;
            stepTicks = 0;
        }
        if (step == Step.DO && !breakerReady) {
            // killer560, 2026-10-06: "if it steps on an ar breaker node and it doesn't have enough charges then it
            // should wait to break until it does." Needed = the picked blocks still standing (air needs no charge),
            // loaded and in reach - at most the breaker's maximum, or a node of more blocks than it can ever hold
            // would wait forever; it then breaks as many as it has, as before. Read every tick: Hypixel gives back
            // two a second (the sim the same). Sneak, position and look stay as the node holds them; nothing is sent.
            int slot = ItemIdentity.findHotbarSlotById(player, BREAKER_ID);
            if (slot < 0) {
                stop("no Dungeon Breaker in the hotbar");
                return;
            }
            int[] charges = breakerCharges(player.getInventory().getItem(slot));
            if (charges == null) {
                stop("Dungeon Breaker has no charges");
                return;
            }
            Vec3 eye = player.getEyePosition();
            int needed = 0;
            BlockPos onlyStanding = null;
            Vec3 standEye = player.position().add(0, STANDING_EYE, 0);
            Vec3 crouchEye = player.position().add(0, TeleportUtils.eyeHeight(true), 0);
            boolean onlyCrouched = false;
            for (BlockPos pos : breakerQueue) {
                if (client.level.isLoaded(pos) && !client.level.getBlockState(pos).isAir()
                        && !com.killer560.hub.dungeonbreaker.BreakerGuard.protects(client.level, pos)) {
                    if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos) <= BREAKER_RANGE_SQ) {
                        needed++;
                    } else if (onlyStanding == null
                            && com.killer560.hub.util.BlockHits.boxDistanceSq(standEye, pos) <= BREAKER_RANGE_SQ) {
                        onlyStanding = pos;
                    } else if (com.killer560.hub.util.BlockHits.boxDistanceSq(crouchEye, pos) <= BREAKER_RANGE_SQ) {
                        onlyCrouched = true;
                    }
                }
            }
            // His Wizard #1 (fullclear acplan-1020): the start-node warp's sneak was still at the server when the breaker
            // fired, so its third block (4.71 from the 1.27 crouched eye, 4.36 from the standing one) was "left to the
            // linger", #2's stacked etherwarp put the sneak back down, the linger never reached it, and #2's landing stayed
            // shut - 20 s held. A node that does not sneak breaks from his standing eye: while a block is in reach only
            // standing, it waits for the server to have shift up and the pose to stand (one or two ticks), as a use node
            // waits for shift up, at most SNEAK_TIMEOUT (a ceiling that keeps him crouched never lets him stand).
            if (onlyStanding != null && !wantSneak && (player.getLastSentInput().shift() || player.isCrouching())
                    && breakerStandTicks < SNEAK_TIMEOUT) {
                if (breakerStandTicks++ == 0) {
                    LOGGER.info("[AutoRoutes] Breaker: {} is in reach only from the standing eye ({} crouched) - waiting "
                                    + "for the stand to reach the server (shift at the server {}, crouching {})",
                            onlyStanding.toShortString(), String.format(Locale.ROOT, "%.2f",
                                    Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(eye, onlyStanding))),
                            player.getLastSentInput().shift(), player.isCrouching());
                }
                return;
            }
            // The other way round: the route holds the sneak (he landed on the node from a warp) but its await let go of it,
            // and a block at the reach's edge is in reach only crouched. Left standing, the path behind waited on it.
            if (onlyCrouched && onlyStanding == null && forceSneak && breakerStandTicks < SNEAK_TIMEOUT) {
                if (breakerStandTicks++ == 0) {
                    LOGGER.info("[AutoRoutes] Breaker: a block is in reach only from the crouched eye - sneaking first");
                }
                wantSneak = true;
                return;
            }
            if (breakerStandTicks > 0) {
                LOGGER.info("[AutoRoutes] Breaker: {} after {} tick(s) - breaking", wantSneak ? "crouched" : "standing",
                        breakerStandTicks);
                breakerStandTicks = 0;
            }
            int required = Math.min(needed, charges[1]);
            if (charges[0] < required) {
                if (holdDue("charges:", traceIndex(node))) {
                    logHold("charges:", traceIndex(node), "node {} DUNGEON_BREAKER: {} of {} charge(s) needed ({} standing in "
                                    + "reach, max {}), waited {} of {} tick(s)", nodeTag(node), charges[0], required, needed,
                            charges[1], breakerWaitTicks, BREAKER_WAIT_TIMEOUT);
                }
                breakerWaitTicks++;
                if (!breakerWaitSaid) {
                    breakerWaitSaid = true;
                    LOGGER.info("[AutoRoutes] Breaker: {} block(s) standing in reach, {} charge(s) - waiting for {}",
                            needed, charges[0], required);
                    AutoRoutesFeature.note(ModChat.text("Waiting for "), ModChat.value(String.valueOf(required)),
                            ModChat.text(" breaker charges (have "), ModChat.value(String.valueOf(charges[0])),
                            ModChat.text(")."));
                }
                if (breakerWaitTicks > BREAKER_WAIT_TIMEOUT) {
                    RouteTrace.timeout(traceIndex(node), "DUNGEON_BREAKER", "never " + required + " charges (has "
                            + charges[0] + ")", breakerWaitTicks, player.position());
                    stop("the Dungeon Breaker never had " + required + " charges (has " + charges[0] + " after "
                            + BREAKER_WAIT_TIMEOUT / 20 + " s)");
                }
                return;
            }
            if (breakerWaitTicks > 0) {
                LOGGER.info("[AutoRoutes] Breaker: {} charge(s) after waiting {} tick(s) - breaking {}", charges[0],
                        breakerWaitTicks, needed);
            }
            breakerWaitTicks = 0;
            breakerReady = true;
            breakerChargesLeft = charges[0];
            LOGGER.info("[AutoRoutes] Node #{} DUNGEON_BREAKER: ready - {} charge(s) of {}, {} block(s) standing in reach of "
                            + "{} queued, slot {}", route.indexOf(node) + 1, charges[0], charges[1], needed,
                    breakerQueue.size(), slot + 1);
            select(client, player, slot);
            stepTicks = 0; // the first block goes now, on the tick the charges are there
        }
        if (step == Step.DO) {
            // The DungeonBreakerAction: one block per tick, each a start-prediction START_DESTROY_BLOCK and a swing.
            // Obvious mode turns the body (camera held) to the block a tick AHEAD of its dig and every dig carries the
            // face the eye sees, because GrimAC checks both (RotationBreak, PositionBreakA; util/DigAim).
            // ONE block a tick at most (gridexp-1102, multibreak-1102): GrimAC's experimental MultiBreak flags a second
            // dig on another block (or face) before the server's next tick packet, and a client sends one tick packet a
            // tick (util/DigWindow). Breaker Aura's Multi Break (ON) breaks the node's blocks back to back, one every tick
            // in both modes (the pace, BreakerNode.kt / BreakNode.java); OFF, legit mode waits its
            // Interact Delay between blocks as before.
            boolean legitMode = AutoRoutesConfig.getInstance().isLegitMode();
            boolean multi = AutoRoutesConfig.getInstance().breakMulti();
            int delay = legitMode && !multi ? Math.max(1, AutoRoutesConfig.getInstance().getInteractDelayTicks()) : 1;
            if (stepTicks % delay != 0) {
                return;
            }
            if (breakerYieldsToClick(client, player)) {
                if (holdDue("breakeruse:", traceIndex(node))) {
                    logHold("breakeruse:", traceIndex(node), "node {} DUNGEON_BREAKER: his left click goes this tick - the"
                            + " dig goes next tick (GrimAC MultiBreak)", nodeTag(node));
                }
                return;
            }
            if (AutoRoutesConfig.getInstance().breakBurst()) {
                burstBreak(client, player, node, legitMode);
                return;
            }
            Vec3 eye = player.getEyePosition();
            int sentNow = 0;
            while (!breakerQueue.isEmpty()) {
                BlockPos pos = breakerQueue.get(0);
                if (!client.level.isLoaded(pos) || client.level.getBlockState(pos).isAir()) {
                    LOGGER.info("[AutoRoutes] Breaker block {} skipped: {}", pos.toShortString(),
                            client.level.isLoaded(pos) ? "already air" : "chunk not loaded");
                    breakerQueue.remove(0); // air needs no charge, so it never counts as "not sent"
                    continue;
                }
                if (com.killer560.hub.dungeonbreaker.BreakerGuard.protects(client.level, pos)) {
                    LOGGER.info("[AutoRoutes] Breaker block {} skipped: protected (Fairy room or a guarded secret)",
                            pos.toShortString());
                    breakerQueue.remove(0); // a Fairy room, or a secret with "Don't break secrets" on: never dug
                    continue;
                }
                if (breakerChargesLeft <= 0) {
                    LOGGER.info("[AutoRoutes] Breaker: out of charges - {} block(s) not sent", breakerQueue.size());
                    breakerQueue.clear();
                    break;
                }
                // To the BOX, not the center. The constant above was tightened to the real 4.5 and this
                // measure was left on distToCenterSqr, which reads up to sqrt(0.75) further - so the gate
                // its own javadoc describes was still off by that much, refusing blocks well inside reach.
                if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos) > BREAKER_RANGE_SQ) {
                    breakerQueue.remove(0);
                    LOGGER.info("[AutoRoutes] Breaker block {} out of range - skipped ({} to the box, reach {}; left to the "
                                    + "linger)", pos,
                            String.format(Locale.ROOT, "%.2f", Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos))),
                            String.format(Locale.ROOT, "%.2f", Math.sqrt(BREAKER_RANGE_SQ)));
                    continue;
                }
                if (com.killer560.hub.dungeonbreaker.ObsidianDig.isObsidian(client.level.getBlockState(pos))) {
                    // Obsidian takes time on the breaker (killer560, 2026-10-19), so it is not part of the run of
                    // digs: it is dug alone after the others, held until the server breaks it (CONFIRM, ObsidianDig).
                    // Its charge is set aside now so the others cannot spend it.
                    breakerQueue.remove(0);
                    breakerObsidian.add(pos);
                    breakerChargesLeft--;
                    LOGGER.info("[AutoRoutes] Breaker: obsidian {} queued - dug alone after the others, held until the"
                            + " server breaks it", pos.toShortString());
                    continue;
                }
                if (dugRecently(client, pos)) {
                    breakerQueue.remove(0);
                    awaitInFlight(node, pos); // the linger has it already; the client still shows it
                    continue;
                }
                // Aimed as GrimAC's RotationBreak judges it (util/DigAim): with the look the server already has striking
                // the block the dig goes now; otherwise the body turns now and the dig goes at the head of this tick's
                // movement packet, which carries that look (util/BeforeMove) - vanilla's own order.
                if (!com.killer560.hub.util.DigWindow.mayDigOrHold(pos)) {
                    // Another dig (the linger, Breaker Aura, his hand) already went this server tick: GrimAC MultiBreak.
                    if (holdDue("breakerwindow:", traceIndex(node))) {
                        logHold("breakerwindow:", traceIndex(node), "node {} DUNGEON_BREAKER: a dig already went this server"
                                + " tick - {} goes next tick (GrimAC MultiBreak)", nodeTag(node), pos.toShortString());
                    }
                    return;
                }
                // Dug only on a look the server has ALREADY processed (killer560, 2026-11-02: "Spend the extra tick").
                // A dig that rides the next movement packet's look is judged by it only when the server processes that
                // packet within 15 ms of the dig, which a loaded server did not do (rbcause-1102): turn now, dig next
                // tick. No tick is spent when the look is already on it, and each later block's turn rides a dig's tick.
                if (!legitMode && !com.killer560.hub.util.DigAim.heardOrHoldUse(client, player, pos)) {
                    if (aimTurns(pos) > AIM_TRIES) {
                        breakerQueue.remove(0);
                        LOGGER.info("[AutoRoutes] Breaker block {} skipped: no look the server had struck it after {} "
                                + "turn(s) (left to the linger)", pos.toShortString(), AIM_TRIES);
                        continue;
                    }
                    turnBodyToward(player, digPoint(player, pos));
                    if (holdDue("breakeraim:", traceIndex(node))) {
                        logHold("breakeraim:", traceIndex(node), "node {} DUNGEON_BREAKER: turning to {} - dug next tick on"
                                + " the look the server then has", nodeTag(node), pos.toShortString());
                    }
                    return;
                }
                // Again on the tick it goes: his hotbar key since the node was ready would send the dig with his own item.
                int breakerSlot = ItemIdentity.findHotbarSlotById(player, BREAKER_ID);
                if (breakerSlot < 0) {
                    stop("no Dungeon Breaker in the hotbar");
                    return;
                }
                select(client, player, breakerSlot);
                if (com.killer560.hub.util.HotbarSelect.refused()) {
                    return; // the dig goes next tick
                }
                breakerQueue.remove(0);
                sendBreak(client, player, pos);
                swingAfterDig(player);
                breakerChargesLeft--;
                sentNow++;
                if (!nodeActed) {
                    logActed(node, multi ? " (multi break)" : "");
                }
                breakerSent.add(pos);
                breakerSentAt.put(pos.immutable(), execTicks);
                if (multi) {
                    LOGGER.info("[AutoRoutes] Breaker: multi break block {} at {} ({} tick(s) after the first)",
                            breakerSent.size(), pos.toShortString(), stepTicks);
                }
                if (!legitMode) {
                    // The next block's turn goes in this tick's movement packet, so it is dug next tick with no turn tick
                    // between (Grim also tries the previous look for this dig, so turning now does not unaim it).
                    BlockPos next = nextBreakerTarget(client, eye);
                    if (next != null && !com.killer560.hub.util.DigAim.strikes(player.position(), player.getEyeHeight(),
                            player.getYRot(), player.getXRot(), next)) {
                        turnBodyToward(player, digPoint(player, next));
                    }
                }
                if (!breakerQueue.isEmpty()) {
                    return; // next block on the next delay tick
                }
                break;
            }
            step = Step.CONFIRM;
            stepTicks = 0;
            if (breakerQueue.isEmpty() && breakerObsidian.isEmpty()) {
                sneakAheadOfStackedWarp(player, breakerSent);
            }
            return;
        }
        if (step == Step.CONFIRM) {
            // Obsidian: one dig at a time, held until the server's block update (ObsidianDig). The node moves on the
            // tick the server breaks it - no fixed wait - and the confirm timeout below only counts from the dig's end.
            if (OBSIDIAN.active()) {
                com.killer560.hub.dungeonbreaker.ObsidianDig.Result r = OBSIDIAN.tick(client, player, BREAKER_RANGE_SQ,
                        () -> true, obsidianAim(player));
                if (r == com.killer560.hub.dungeonbreaker.ObsidianDig.Result.RUNNING) {
                    if (holdDue("obsidian:", traceIndex(node))) {
                        logHold("obsidian:", traceIndex(node), "node {} DUNGEON_BREAKER: obsidian dig at {} running ({} tick(s) "
                                        + "in CONFIRM)", nodeTag(node),
                                obsidianDigPos == null ? "?" : obsidianDigPos.toShortString(), stepTicks);
                    }
                    return;
                }
                LOGGER.info("[AutoRoutes] Node #{} DUNGEON_BREAKER: obsidian dig at {} ended: {} ({} tick(s))",
                        route.indexOf(node) + 1, obsidianDigPos == null ? "?" : obsidianDigPos.toShortString(), r, stepTicks);
                if (r == com.killer560.hub.dungeonbreaker.ObsidianDig.Result.ABANDONED && obsidianDigPos != null) {
                    // Left to the linger (still one of this node's blocks), which digs it again once it is in reach.
                    breakerSent.remove(obsidianDigPos);
                }
                obsidianDigPos = null;
                stepTicks = 0;
            }
            while (!breakerObsidian.isEmpty()) {
                BlockPos pos = breakerObsidian.remove(0);
                if (!client.level.isLoaded(pos) || client.level.getBlockState(pos).isAir()
                        || !com.killer560.hub.dungeonbreaker.ObsidianDig.isObsidian(client.level.getBlockState(pos))) {
                    continue;
                }
                if (com.killer560.hub.util.BlockHits.boxDistanceSq(player.getEyePosition(), pos) > BREAKER_RANGE_SQ) {
                    LOGGER.info("[AutoRoutes] Breaker: obsidian {} out of range by its turn - left to the linger",
                            pos.toShortString());
                    continue;
                }
                int slot = ItemIdentity.findHotbarSlotById(player, BREAKER_ID);
                if (slot < 0) {
                    LOGGER.info("[AutoRoutes] Breaker: obsidian {} not dug - no Dungeon Breaker in the hotbar",
                            pos.toShortString());
                    breakerObsidian.clear();
                    break;
                }
                if (!com.killer560.hub.util.DigWindow.mayDigOrHold(pos)) {
                    breakerObsidian.add(0, pos); // a dig already went this server tick (GrimAC MultiBreak): next tick
                    return;
                }
                if (!AutoRoutesConfig.getInstance().isLegitMode()
                        && !com.killer560.hub.util.DigAim.heardOrHoldUse(client, player, pos) && aimTurns(pos) <= AIM_TRIES) {
                    // Started only on a look the server has already processed (rbcause-1102): turn now, start next tick.
                    breakerObsidian.add(0, pos);
                    turnBodyToward(player, digPoint(player, pos));
                    return;
                }
                select(client, player, slot);
                Direction face = com.killer560.hub.util.BlockHits.surfaceOrCentre(client.level, pos,
                        player.getEyePosition()).getDirection();
                LOGGER.info("[AutoRoutes] Node #{} DUNGEON_BREAKER: obsidian dig starts at {} face {} at tick {} ({} more "
                        + "obsidian queued)", route.indexOf(node) + 1, pos.toShortString(), face, execTicks,
                        breakerObsidian.size());
                OBSIDIAN.start(client, player, pos, face, obsidianAim(player));
                com.killer560.hub.compat.McCompat.swingAttack(player);
                if (!nodeActed) {
                    logActed(node, " (obsidian)");
                }
                breakerSent.add(pos);
                obsidianDigPos = pos;
                return;
            }
            if (breakerSent.isEmpty()) {
                logActed(node, " (nothing in range to break)");
                finishAction();
                return;
            }
            int gone = 0;
            int awayNow = 0;
            Vec3 confirmEye = player.getEyePosition();
            for (BlockPos pos : breakerSent) {
                if (client.level.getBlockState(pos).isAir()) {
                    gone++;
                } else if (com.killer560.hub.util.BlockHits.boxDistanceSq(confirmEye, pos) > BREAKER_RANGE_SQ) {
                    awayNow++; // he moved out of its reach (a fall): the linger digs it as it comes back into reach
                }
            }
            if (gone + awayNow == breakerSent.size()) {
                LOGGER.info("[AutoRoutes] Breaker: all {} block(s) gone {} tick(s) after the last break{}", gone, stepTicks,
                        awayNow == 0 ? "" : " (" + awayNow + " more out of reach now - left to the linger)");
                finishAction();
            } else if (redigStanding(client, player, node)) {
                // A dig the server did not take (a block still standing a round trip after its dig): sent again. The
                // route never moves on past a standing block (killer560, 2026-10-19: "No Dungeon Breaker block may ever
                // be left unbroken"); the BreakNode re-mines whatever still stands every tick (BreakNode.java:100).
                if (holdDue("breakredig:", traceIndex(node))) {
                    logHold("breakredig:", traceIndex(node), "node {} DUNGEON_BREAKER: re-dug a block still standing a round "
                            + "trip after its dig ({} of {} gone, {} tick(s))", nodeTag(node), gone, breakerSent.size(), stepTicks);
                }
            } else if (stepTicks > BREAKER_TIMEOUT + serverLagTicks()) {
                StringBuilder standing = new StringBuilder();
                for (BlockPos pos : breakerSent) {
                    if (!client.level.getBlockState(pos).isAir()) {
                        standing.append(standing.length() == 0 ? "" : ", ").append(pos.toShortString());
                    }
                }
                LOGGER.info("[AutoRoutes] Breaker: {} of {} sent block(s) gone after {} tick(s) (limit {} + lag {}); still "
                        + "standing: {}", gone, breakerSent.size(), stepTicks, BREAKER_TIMEOUT, serverLagTicks(), standing);
                RouteTrace.timeout(traceIndex(node), "DUNGEON_BREAKER", gone + " of " + breakerSent.size()
                        + " sent block(s) gone", stepTicks, player.position());
                // Never moves on with a block of its own still standing in reach (it used to "continue" once one had
                // broken): a stop names the block, so the route can be fixed, where carrying on left it in the way.
                stop(gone == 0 ? "dungeon breaker didn't break the blocks"
                        : "dungeon breaker left " + (breakerSent.size() - gone - awayNow) + " block(s) standing: " + standing);
            } else {
                if (holdDue("breakconfirm:", traceIndex(node))) {
                    logHold("breakconfirm:", traceIndex(node), "node {} DUNGEON_BREAKER: {} of {} sent block(s) gone, {} of {} "
                            + "tick(s)", nodeTag(node), gone, breakerSent.size(), stepTicks, BREAKER_TIMEOUT);
                }
            }
        }
    }

    /**
     * The node's clicks are out and it only waits: a warp stacked behind it gets its sneak now, so the server has it when
     * the warp fires. Only while every clicked block is in reach crouched too, so a click sent again still reaches.
     */
    private static void sneakAheadOfStackedWarp(LocalPlayer player, java.util.Collection<BlockPos> clicked) {
        RouteNode next = stackQueue.peek();
        if (next == null || !warpsFirst(next) || next.type == RouteNode.Type.PATH && inTrapRoom() || unsneakAt == execTicks) {
            return;
        }
        Vec3 eye = player.position().add(0.0, TeleportUtils.eyeHeight(true), 0.0);
        for (BlockPos pos : clicked) {
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos) > BREAKER_RANGE_SQ) {
                return;
            }
        }
        forceSneak = true;
        unsneakAt = -1;
        wantSneak = true;
    }

    /** {@link #execTicks} of the last server-confirmed landing and of the boom node's last send; the boom node has sent
     *  its one retry. */
    private static long lastLandingAt = Long.MIN_VALUE / 2;
    private static long boomSentAt = Long.MIN_VALUE / 2;
    /** execTicks of his last right click a boom waited for. */
    private static long hisBoomAt = Long.MIN_VALUE / 2;
    private static long boomSentLag;
    private static int boomRetries;
    /** A boom that changed nothing while cracked brick still stands in its blast is sent again (at most this often), no
     *  sooner than this many ticks after the last send: his 2026-11-26 Sarcophagus #2 BOOM went 5 ticks after #1 and
     *  changed nothing; 16 ticks is the smallest gap between two sends that both blew in that log. */
    private static final int BOOM_MAX_RETRIES = 2;
    private static final int BOOM_RETRY_GAP_TICKS = 16;
    /** Where the last boom ended having changed no block, unless a boom from this same block opened something (a stack's
     *  earlier boom, or one remembered from earlier this run); a crypt node there with no crypt mob in sight has nothing
     *  to kill. Pipes' crypt boom opens nothing in one room rotation, 3 runs of 3 (reledger-1127pm item 8). */
    private static BlockPos boomEmptyAt;
    private static BlockPos boomOpenedAt;
    /** Where he stood when a boom was left out because it blew earlier this run; the crypt node after it may be done. */
    private static BlockPos boomSpentAt;
    /** The last boom that changed nothing, the block it hit and his block then; {@link #rerunBoomFor}'s one resend. */
    private static RouteNode boomUnblown;
    private static BlockPos boomUnblownAt;
    private static BlockPos boomUnblownFrom;
    private static RouteNode boomRerun;
    /** A boom sent within this many ticks of a landing is sent once more if it changed nothing. */
    private static final int BOOM_LANDING_TICKS = 2;

    /** When each block of the breaker node was last dug ({@link #execTicks}), for {@link #redigStanding}. */
    private static final Map<BlockPos, Long> breakerSentAt = new HashMap<>();
    /** The block-prediction sequence of each breaker block's last dig: it is dug again only once the server has acked
     *  it (a block still standing then was really refused), as Breaker Aura does (multibreak-1102). */
    private static final Map<BlockPos, Integer> breakerSentSeq = new HashMap<>();
    /** A re-dig with no ack (a server that never sends one) still goes this many ticks after the dig. */
    private static final int REDIG_NO_ACK_TICKS = 30;
    /** Digs sent again because the block still stood a round trip on - read by the testkit. */
    private static int breakerRedigs;

    public static int breakerRedigs() {
        return breakerRedigs;
    }

    /**
     * The breaker node's sent blocks that still stand, in reach, a round trip after their dig: dug again (the server's
     * answer is the broken block, not a timer - a dig it never took leaves the block there, as a dig sent on a landing tick
     * did on the dedicated server in 2026-10-06's 62-argrim-play). The wait is the eaten-use round trip
     * ({@code RightClick.eatenRetryTicks}: 1.5 measured round trips + 2) plus any server stall, so a dig the server is
     * still answering is never sent twice. Obsidian is left to its own dig ({@code ObsidianDig}).
     *
     * @return true when a dig went this tick
     */
    private static boolean redigStanding(Minecraft client, LocalPlayer player, RouteNode node) {
        if (breakerYieldsToClick(client, player)) {
            return false; // the re-dig waits a tick for his click
        }
        long wait = com.killer560.hub.util.RightClick.eatenRetryTicks() + serverLagTicks();
        Vec3 eye = player.getEyePosition();
        List<BlockPos> again = new ArrayList<>();
        for (BlockPos pos : breakerSent) {
            Long at = breakerSentAt.get(pos);
            Integer seq = breakerSentSeq.get(pos);
            // Never before the server has answered the dig (arbreakstyle-rm-1119-fx): on a busy server its block update
            // came after the round-trip guess, and the re-dig hit air - GrimAC AirLiquidBreak (burst same-swap case).
            if (at == null || execTicks - at <= wait || !client.level.isLoaded(pos)
                    || (seq != null && !com.killer560.hub.util.ChestWindows.acked(seq) && execTicks - at <= REDIG_NO_ACK_TICKS)
                    || client.level.getBlockState(pos).isAir()
                    || com.killer560.hub.dungeonbreaker.BreakerGuard.protects(client.level, pos)
                    || com.killer560.hub.dungeonbreaker.ObsidianDig.isObsidian(client.level.getBlockState(pos))
                    || com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos) > BREAKER_RANGE_SQ) {
                continue;
            }
            again.add(pos);
        }
        if (again.isEmpty()) {
            return false;
        }
        int slot = ItemIdentity.findHotbarSlotById(player, BREAKER_ID);
        int[] charges = slot < 0 ? null : breakerCharges(player.getInventory().getItem(slot));
        if (charges == null || charges[0] <= 0) {
            if (holdDue("redigcharges:", traceIndex(node))) {
                logHold("redigcharges:", traceIndex(node), "node {} DUNGEON_BREAKER: {} block(s) still standing but {} - "
                        + "waiting", nodeTag(node), again.size(), slot < 0 ? "no Dungeon Breaker in the hotbar" : "no charges");
            }
            return false;
        }
        select(client, player, slot);
        if (com.killer560.hub.util.HotbarSelect.refused()) {
            return false;
        }
        int sent = 0;
        boolean burst = AutoRoutesConfig.getInstance().breakBurst();
        List<BlockPos> burstTurn = new ArrayList<>();
        for (BlockPos pos : again) {
            // One dig a tick (GrimAC MultiBreak), aimed by the look the server already has (util/DigAim, RotationBreak);
            // Burst Multi Break (owner exception, MultiBreak only): every one the heard look strikes, as many as there
            // are charges; the rest after a turn (an unaimed burst re-dig drew RotationBreak, arbreakstyle-rm-1119-fx).
            if (burst) {
                if (sent >= charges[0]) {
                    break;
                }
                if (!AutoRoutesConfig.getInstance().isLegitMode() && !AutoRoutesConfig.getInstance().breakAnyLook()
                        && !com.killer560.hub.util.DigAim.heardLookStrikesAnyEye(player, pos)) {
                    com.killer560.hub.util.ActionGate.holdHisUse(client);
                    burstTurn.add(pos);
                    continue;
                }
                sendBreak(client, player, pos);
                breakerSentAt.put(pos, execTicks);
                breakerRedigs++;
                sent++;
                continue;
            }
            if (sent > 0) {
                break;
            }
            if (!com.killer560.hub.util.DigWindow.mayDigOrHold(pos)) {
                return false; // a dig already went this server tick (GrimAC MultiBreak): next tick
            }
            if (!AutoRoutesConfig.getInstance().isLegitMode()
                    && !com.killer560.hub.util.DigAim.heardOrHoldUse(client, player, pos)) {
                // Dug next tick on the look the server then has (rbcause-1102: never on a look still in flight).
                turnBodyToward(player, digPoint(player, pos));
                return true;
            }
            LOGGER.info("[AutoRoutes] Breaker: {} ({}) still standing {} tick(s) after its dig (round trip {}) - digging it "
                            + "again", pos.toShortString(), client.level.getBlockState(pos).getBlock().getName().getString(),
                    execTicks - breakerSentAt.get(pos), wait);
            sendBreak(client, player, pos);
            swingAfterDig(player);
            breakerSentAt.put(pos, execTicks);
            breakerRedigs++;
            sent++;
        }
        if (burst && sent > 0) {
            swingAfterDig(player);
        }
        if (!burstTurn.isEmpty()) {
            turnForMost(player, burstTurn); // rides this tick's movement packet, so they go next tick
            if (sent == 0) {
                return true;
            }
        }
        noteSecretGap("re-dug " + sent + " breaker block(s) the server had not broken");
        return true;
    }

    /** Legit mode: humanized camera turn toward the node's recorded look (with the next node as the feint hint).
     *  Obvious mode: no camera movement at all - the rotation goes into the packet instead. */
    private static void aimAt(RouteNode node) {
        aimAt(RouteCoords.toRealYaw(frame, node.yaw), node.pitch, node);
    }

    /** {@link #aimAt(RouteNode)} at an explicit real-world look - a path hop's. */
    private static void aimAt(float yaw, float pitch, RouteNode node) {
        if (!AutoRoutesConfig.getInstance().isLegitMode()) {
            RouteRotation.clear();
            return;
        }
        RouteNode next = !stackQueue.isEmpty() ? stackQueue.peek()
                : nextNode + 1 < ordered.size() ? ordered.get(nextNode + 1) : null;
        boolean hasNext = next != null && next.isDiscreteAction();
        if (!RouteRotation.isActive()) {
            LOGGER.info("[AutoRoutes] legit camera turn starts for node {}: to {} / {} from {} / {} (feint toward {})",
                    nodeTag(node), String.format(Locale.ROOT, "%.2f", yaw), String.format(Locale.ROOT, "%.2f", pitch),
                    String.format(Locale.ROOT, "%.2f", Minecraft.getInstance().player == null ? 0f
                            : Minecraft.getInstance().player.getYRot()),
                    String.format(Locale.ROOT, "%.2f", Minecraft.getInstance().player == null ? 0f
                            : Minecraft.getInstance().player.getXRot()), hasNext ? nodeTag(next) : "nothing");
        } else if (LOGGER.isDebugEnabled()) {
            LOGGER.debug("[AutoRoutes] legit camera turn re-targeted for node {}: {} / {}", nodeTag(node), yaw, pitch);
        }
        RouteRotation.beginApproach(yaw, pitch, hasNext, hasNext ? RouteCoords.toRealYaw(frame, next.yaw) : 0f,
                hasNext ? next.pitch : 0f);
    }

    /** Aim is ready when settled (legit) or immediately (obvious); a turn that never settles times out into the
     *  click anyway rather than freezing - the click's own confirmation catches a bad aim. */
    private static boolean aimReady() {
        if (!AutoRoutesConfig.getInstance().isLegitMode()) {
            return true;
        }
        return (RouteRotation.settled(1.0f) && stepTicks >= AutoRoutesConfig.getInstance().getInteractDelayTicks())
                || stepTicks > AIM_TIMEOUT;
    }

    /** How close legit mode turns the camera before an etherwarp goes: the planner's own aim tolerance. */
    private static final float WARP_AIM_EXACT = com.killer560.hub.livemap.autoclear.EtherSearch.AIM_MARGIN;
    /** Ticks a legit warp's turn may take to settle that exactly before it goes on the old 1-degree rule. */
    private static final int WARP_AIM_GIVE_UP = AIM_TIMEOUT * 3;

    /**
     * {@link #aimReady} for an etherwarp. Legit mode clicks at the LIVE camera, and {@link #aimReady} let it go once the
     * camera was within 1 degree of the node's look - more than a warp's margin often is: 96-ar-644/651's warp seven
     * blocks out along the floor has 0.7 degrees, so about one legit warp in three landed a block short (2026-10-11).
     * Now the turn keeps easing in until it is within {@link #WARP_AIM_EXACT} of the look (the tolerance the planner
     * itself proves its aims to) - a few more frames of the same smooth approach, never a snap - so a legit warp lands
     * where the same node lands in obvious mode. Only a turn that has not got there after {@link #WARP_AIM_GIVE_UP}
     * ticks still goes, as before, and says so in the log.
     */
    private static boolean warpAimReady(LocalPlayer player) {
        if (!AutoRoutesConfig.getInstance().isLegitMode() || RouteRotation.settled(WARP_AIM_EXACT) && stepTicks >= AutoRoutesConfig.getInstance().getInteractDelayTicks()) {
            return true;
        }
        if (stepTicks > WARP_AIM_GIVE_UP) {
            LOGGER.info("[AutoRoutes] Etherwarp: the legit turn did not settle within {} degrees in {} ticks ({} off) -"
                    + " warping anyway", WARP_AIM_EXACT, stepTicks, RouteRotation.error());
            if (activeNode != null) {
                RouteTrace.timeout(traceIndex(activeNode), traceWhat(activeNode), "legit turn never within " + WARP_AIM_EXACT
                        + " degrees (" + RouteRotation.error() + " off) - warping anyway, may land elsewhere", stepTicks,
                        player.position());
            }
            return true;
        }
        return false;
    }

    /**
     * Selects the hotbar slot and tells the server NOW, through vanilla's own
     * {@code MultiPlayerGameMode.ensureHasSentCarriedItem}, so its {@code carriedIndex} agrees and its
     * {@code tick()} does not send the same slot again. (The old code sent the packet by hand and left
     * {@code carriedIndex} stale, so every route swap went out twice - a same-slot repeat a vanilla client never
     * sends.) The server handles the held-item packet before anything sent after it, so the use / click that follows
     * in the same tick is made with the new item: a swap costs no tick. Called outside a tick (a stop from an END
     * handler restoring his slot) it only sets the slot and vanilla sends it next tick: util/HotbarSelect.
     */
    static void select(Minecraft client, LocalPlayer player, int slot) {
        if (player.getInventory().getSelectedSlot() == slot) {
            return;
        }
        LOGGER.info("[AutoRoutes] hotbar swap: slot {} ({}) -> {} ({}) at tick {} (node {})",
                player.getInventory().getSelectedSlot() + 1, ItemIdentity.skyblockId(player.getMainHandItem()), slot + 1,
                slot >= 0 && slot <= 8 ? ItemIdentity.skyblockId(player.getInventory().getItem(slot)) : "?", execTicks,
                nodeTag(activeNode));
        nodeSwapped = true;
        com.killer560.hub.util.HotbarSelect.select(client, player, slot);
    }

    /**
     * killer560 (2026-10-13): "if i step on a dungeon breaker node until another node fires it should still be able to
     * mine so for instance if it mines the blocks out from under its feet and starts falling then it should keep mining
     * as it falls." A breaker node's blocks that were out of reach when it fired (or that it had no charges for) stay
     * its own after it finishes: every tick, any of them that is standing, loaded and now in reach goes out exactly as
     * the node's own break does - until all are gone, another node fires ({@link #beginAction}), the room or world
     * changes, or {@link #LINGER_MAX_TICKS} pass. Nothing is sent while a screen holds Auto Routes back.
     */
    private static RouteNode lingerNode;
    private static final List<BlockPos> lingerBlocks = new ArrayList<>();
    /** Its dug blocks that are gone here, with the lag mark of that tick: one the server refused (no charge left there) comes
     *  back within its answer time. One that comes back later regrew or was placed, and is not the linger's. */
    private static final java.util.Map<BlockPos, Long> lingerGone = new java.util.HashMap<>();
    private static final java.util.Map<BlockPos, Integer> lingerSentAt = new java.util.HashMap<>();
    /** The game tick each block's last dig went out, from either the node or the linger. A block the client still shows
     *  for a few ticks after a dig would otherwise get a second START on the server's air (GrimAC AirLiquidBreak, 62-argrim-1013). */
    private static final java.util.Map<BlockPos, Long> lastDugAt = new java.util.HashMap<>();
    /** Ticks after a dig before the same block is dug again by anyone (the dig itself takes a few ticks to show). */
    private static final int DIG_SETTLE_TICKS = 4;
    private static net.minecraft.client.multiplayer.ClientLevel lingerLevel;
    private static int lingerTicks;
    private static boolean lingerSaid;
    /** Longest a finished breaker node keeps mining what comes into reach: 10 s, longer than any fall in a room. */
    static final int LINGER_MAX_TICKS = 200;
    /** A block sent and still standing after this many ticks is sent again (the server refused it, or regrew it). */
    private static final int LINGER_RESEND_TICKS = 20;
    /** Blocks a breaker node broke after it had finished (read by the testkit, 96-ar-1013-breakerfall). */
    private static int lingerBroken;

    public static int lingerBroken() {
        return lingerBroken;
    }

    /** Whether a finished breaker node is still mining its blocks as they come into reach. */
    static boolean breakerLingering() {
        return lingerNode != null && !lingerBlocks.isEmpty() && !(running && activeNode == lingerNode);
    }

    /** A finished breaker node still has a block to dig in his reach: what he waits for is that dig, not a walk. */
    public static boolean lingerDigsInReach() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !breakerLingering()) {
            return false;
        }
        Vec3 eye = player.getEyePosition();
        for (BlockPos p : lingerBlocks) {
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, p) <= BREAKER_RANGE_SQ) {
                return true;
            }
        }
        return false;
    }

    static void clearBreakerLinger(String why) {
        if (lingerNode != null && !lingerBlocks.isEmpty() && lingerSaid) {
            LOGGER.info("[AutoRoutes] Breaker linger ended ({}): {} block(s) left", why, lingerBlocks.size());
        }
        // An obsidian dig, the node's or the linger's, belongs to this breaker node: it lets go with it.
        OBSIDIAN.abandon(Minecraft.getInstance(), "breaker node over: " + why);
        obsidianDigPos = null;
        lingerNode = null;
        lingerBlocks.clear();
        lingerGone.clear();
        lingerSentAt.clear();
        lingerLevel = null;
    }

    /** The last game tick he was falling while a breaker node's blocks still stood (newtrap-fall-no-alert-1127). */
    private static long breakerFallTick = Long.MIN_VALUE;
    /** Ticks past a round trip after the fall in which its last correction (the landing) still counts as the fall's. */
    private static final int FALL_QUIET_TAIL_TICKS = 4;

    /**
     * A correction now is the breaker fall's (killer560, 2026-11-27, the New Trap fall: "Just don't have it alert me of a
     * flag"): he fell through a breaker node's blocks this tick, or within a round trip and {@link #FALL_QUIET_TAIL_TICKS}
     * of it (landing on a block the server had already broken is corrected one round trip later). Nowhere else.
     */
    private static boolean breakerFallQuiet() {
        net.minecraft.client.multiplayer.ClientLevel level = Minecraft.getInstance().level;
        if (level == null || breakerFallTick == Long.MIN_VALUE) {
            return false;
        }
        long since = level.getGameTime() - breakerFallTick;
        return since >= 0 && since <= (com.killer560.hub.util.PingTracker.automationMs() + 49) / 50 + FALL_QUIET_TAIL_TICKS;
    }

    /** Every client tick from the feature, whether a route runs or not. See the fields above. */
    static void tickBreakerLinger(Minecraft client) {
        if (com.killer560.hub.util.HotbarSelect.handClaimed()) return;
        if (lingerNode == null) {
            return;
        }
        LocalPlayer player = client.player;
        if (player == null || client.level == null || client.level != lingerLevel) {
            clearBreakerLinger("world change");
            return;
        }
        if (!lingerBlocks.isEmpty() && !player.onGround() && player.getDeltaMovement().y < 0) {
            breakerFallTick = client.level.getGameTime();
        }
        if (running && activeNode == lingerNode) {
            return; // the node itself is still breaking
        }
        for (var it = lingerGone.entrySet().iterator(); it.hasNext(); ) {
            var gone = it.next();
            BlockPos p = gone.getKey();
            if (client.level.getGameTime() - lastDugAt.getOrDefault(p, 0L) > com.killer560.hub.util.PingTracker.answerTicks(
                    LINGER_RESEND_TICKS) + com.killer560.hub.util.ServerLag.ticksSince(gone.getValue())) {
                it.remove();
            } else if (client.level.isLoaded(p) && !client.level.getBlockState(p).isAir()) {
                LOGGER.info("[AutoRoutes] Breaker linger: {} is back - the server did not take its dig, mining it again",
                        p.toShortString());
                it.remove();
                lingerSentAt.remove(p);
                lingerBlocks.add(p);
            }
        }
        lingerBlocks.removeIf(p -> {
            if (client.level.isLoaded(p) && client.level.getBlockState(p).isAir()) {
                if (lastDugAt.containsKey(p)) {
                    lingerGone.put(p, com.killer560.hub.util.ServerLag.mark());
                }
                return true;
            }
            return !client.level.isLoaded(p) || com.killer560.hub.dungeonbreaker.BreakerGuard.protects(client.level, p);
        });
        if (lingerBlocks.isEmpty()) {
            if (lingerSaid) {
                lingerSaid = false;
                LOGGER.info("[AutoRoutes] Breaker linger: every block gone after {} tick(s)", lingerTicks);
            }
            if (lingerGone.isEmpty()) {
                clearBreakerLinger("done");
            }
            return;
        }
        if (!lingerSaid) {
            lingerSaid = true;
            LOGGER.info("[AutoRoutes] Breaker linger: {} block(s) still standing - mining them as they come into reach"
                    + " until another node fires", lingerBlocks.size());
        }
        // A running obsidian dig is let finish on the server's answer; the linger's own limit applies between digs.
        if (++lingerTicks > LINGER_MAX_TICKS && !OBSIDIAN.active()) {
            LOGGER.info("[AutoRoutes] Breaker linger: {} tick(s) up with {} block(s) still standing", LINGER_MAX_TICKS,
                    lingerBlocks.size());
            clearBreakerLinger("timed out");
            return;
        }
        if (AutoRoutesFeature.screenBlocks(client)) {
            LOGGER.debug("[AutoRoutes] Breaker linger: a screen holds it ({} tick(s) in)", lingerTicks);
            return;
        }
        if (OBSIDIAN.active()) {
            // Held every tick until the server breaks it; nothing else is dug meanwhile (ObsidianDig).
            if (OBSIDIAN.tick(client, player, BREAKER_RANGE_SQ, () -> true, obsidianAim(player))
                    == com.killer560.hub.dungeonbreaker.ObsidianDig.Result.RUNNING) {
                return;
            }
        }
        // One dig a tick at most (GrimAC MultiBreak, util/DigWindow): back to back with Multi Break on or in obvious mode,
        // one per Interact Delay in legit mode with Multi Break off.
        boolean legitMode = AutoRoutesConfig.getInstance().isLegitMode();
        boolean multi = AutoRoutesConfig.getInstance().breakMulti();
        int delay = legitMode && !multi ? Math.max(1, AutoRoutesConfig.getInstance().getInteractDelayTicks()) : 1;
        if (lingerTicks % delay != 0 || breakerYieldsToClick(client, player)) {
            return; // his click goes first
        }
        Vec3 eye = player.getEyePosition();
        List<BlockPos> inReach = new ArrayList<>();
        for (BlockPos pos : lingerBlocks) {
            Integer sent = lingerSentAt.get(pos);
            if (sent != null && lingerTicks - sent < (pos.equals(pickWaitBlock) ? PICK_REDIG_TICKS : LINGER_RESEND_TICKS)) {
                continue;
            }
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos) <= BREAKER_RANGE_SQ && !dugRecently(client, pos)) {
                inReach.add(pos);
            }
        }
        if (inReach.isEmpty()) {
            LOGGER.debug("[AutoRoutes] Breaker linger: none of {} block(s) in reach yet ({} tick(s) in)",
                    lingerBlocks.size(), lingerTicks);
            if (lookFree()) aimAhead(player);
            return;
        }
        // Nearest first, whatever order the node lists them (newtrap-fall-1127): falling through a column listed bottom-up,
        // the block he lands on came last, after he stood on it while the server had already broken it (ground over its
        // air, which Hypixel corrects). The nearest is the one he reaches first and gets the most lead.
        if (inReach.size() > 1) {
            inReach.sort(java.util.Comparator.comparingDouble(p -> com.killer560.hub.util.BlockHits.boxDistanceSq(eye, p)));
        }
        int slot = ItemIdentity.findHotbarSlotById(player, BREAKER_ID);
        int[] charges = slot < 0 ? null : breakerCharges(player.getInventory().getItem(slot));
        if (charges == null || charges[0] <= 0) {
            if (lingerTicks % 20 == 0) {
                LOGGER.info("[AutoRoutes] Breaker linger: {} block(s) in reach but {} - waiting ({} tick(s) in)",
                        inReach.size(), slot < 0 ? "no Dungeon Breaker in the hotbar" : "no charges", lingerTicks);
            }
            return; // no breaker, or no charges yet: the blocks wait (Hypixel gives two back a second)
        }
        // The linger runs outside the route tick's PacketOrderE hold: a swap after this server tick's use or click flags.
        if (player.getInventory().getSelectedSlot() != slot && com.killer560.hub.util.HotbarSelect.swapWouldFlag()
                && !Activities.isRunning("blinkcharge")) {
            if (holdDue("lingerOrderE", 0)) {
                logHold("lingerOrderE", 0, "Breaker linger: a {} already went out this server tick - swapping next tick "
                        + "(GrimAC PacketOrderE)", com.killer560.hub.util.HotbarSelect.orderConflict());
            }
            return;
        }
        select(client, player, slot);
        if (com.killer560.hub.util.HotbarSelect.refused()) {
            return;
        }
        int sentNow = 0;
        boolean burst = AutoRoutesConfig.getInstance().breakBurst();
        List<BlockPos> lingerTurn = new ArrayList<>();
        for (BlockPos pos : inReach) {
            if (burst && !com.killer560.hub.dungeonbreaker.ObsidianDig.isObsidian(client.level.getBlockState(pos))) {
                // Burst Multi Break (owner exception, MultiBreak only): every block in reach the heard look strikes this
                // tick, charges the only limit (RotationBreak, util/DigAim); the rest after a turn to the look for most.
                if (sentNow >= charges[0]) {
                    break;
                }
                if (!legitMode && !AutoRoutesConfig.getInstance().breakAnyLook()
                        && !com.killer560.hub.util.DigAim.heardLookStrikesAnyEye(player, pos)) {
                    com.killer560.hub.util.ActionGate.holdHisUse(client);
                    lingerTurn.add(pos);
                    continue;
                }
                sendBreak(client, player, pos);
                lingerSentAt.put(pos, lingerTicks);
                lingerBroken++;
                sentNow++;
                continue;
            }
            if (sentNow > 0) {
                break;
            }
            if (!com.killer560.hub.util.DigWindow.mayDigOrHold(pos)) {
                LOGGER.debug("[AutoRoutes] Breaker linger: a dig already went this server tick - {} waits (GrimAC MultiBreak)",
                        pos.toShortString());
                return;
            }
            // Aimed as GrimAC's RotationBreak judges it (util/DigAim): only on a look the server has already processed;
            // otherwise turn now and dig it next tick (rbcause-1102).
            if (!legitMode && !com.killer560.hub.util.DigAim.heardOrHoldUse(client, player, pos)) {
                if (lookFree()) turnBodyToward(player, digPoint(player, pos));
                return;
            }
            if (com.killer560.hub.dungeonbreaker.ObsidianDig.isObsidian(client.level.getBlockState(pos))) {
                // Obsidian is dug alone and held until the server breaks it - never re-STARTed on a timer, which
                // restarts the server's dig.
                Direction face = com.killer560.hub.util.BlockHits.surfaceOrCentre(client.level, pos, eye).getDirection();
                LOGGER.info("[AutoRoutes] Breaker linger: obsidian dig starts at {} face {} ({} tick(s) after the node)",
                        pos.toShortString(), face, lingerTicks);
                OBSIDIAN.start(client, player, pos, face, obsidianAim(player));
                lingerSentAt.put(pos, lingerTicks);
                lingerBroken++;
                sentNow++;
                break;
            }
            sendBreak(client, player, pos);
            lingerSentAt.put(pos, lingerTicks);
            lingerBroken++;
            sentNow++;
            if (!legitMode && inReach.size() > 1) {
                // The next block's turn rides this tick's movement packet: dug next tick with no turn tick between.
                BlockPos next = inReach.get(inReach.indexOf(pos) + 1 < inReach.size() ? inReach.indexOf(pos) + 1 : 0);
                if (!next.equals(pos) && lookFree() && !com.killer560.hub.util.DigAim.strikes(player.position(),
                        player.getEyeHeight(), player.getYRot(), player.getXRot(), next)) {
                    turnBodyToward(player, digPoint(player, next));
                }
            }
        }
        if (!lingerTurn.isEmpty()) {
            if (lookFree()) turnForMost(player, lingerTurn); // rides this tick's movement packet, so they go next tick
            if (sentNow == 0) {
                return;
            }
        }
        swingAfterDig(player);
        LOGGER.info("[AutoRoutes] Breaker linger: {} block(s) broken {} tick(s) after the node, eye y {}", sentNow,
                lingerTicks, String.format(java.util.Locale.US, "%.2f", eye.y));
    }

    /** False once a use went out this server tick: the tick's movement packet must report its look, so the linger turns
     *  next tick (GrimAC BadPacketsJ). */
    private static boolean lookFree() {
        return com.killer560.hub.util.HotbarSelect.usesInWireTick() == 0;
    }

    /** How far past the reach a block below him in a fall is already looked at. */
    private static final double AIM_AHEAD = 4;

    /**
     * Falling toward blocks still out of reach: the look for the nearest goes out now, so its dig goes the first tick it is
     * in reach and it is gone before he lands on it. A look a tick or two later stops his fall on every block.
     */
    private static void aimAhead(LocalPlayer player) {
        if (player.onGround() || player.getDeltaMovement().y > -0.3 || AutoRoutesConfig.getInstance().isLegitMode()) {
            return;
        }
        Vec3 eye = player.getEyePosition();
        BlockPos next = null;
        double best = Mth.square(Math.sqrt(BREAKER_RANGE_SQ) + AIM_AHEAD);
        for (BlockPos pos : lingerBlocks) {
            double d = com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos);
            if (pos.getY() < player.getY() && !lingerSentAt.containsKey(pos) && d < best) {
                best = d;
                next = pos;
            }
        }
        if (next != null && !com.killer560.hub.util.DigAim.strikes(player.position(), player.getEyeHeight(), player.getYRot(),
                player.getXRot(), next)) {
            turnBodyToward(player, digPoint(player, next));
        }
    }

    /**
     * Burst Multi Break (owner exception, killer560 2026-11-02, default OFF, labeled "flags newest Grim"): the breaker
     * node's DO step as it was before d2da5856 - every queued block that is loaded, standing and in reach goes out on
     * this tick, as many as the breaker has charges, then ONE swing; the body turned (camera held) to the first block in
     * obvious mode. GrimAC 2.3.74's experimental MultiBreak flags the second and later digs; the owner accepts that.
     * Digs nothing util/DigWindow would hold: the burst is the point.
     */
    private static void burstBreak(Minecraft client, LocalPlayer player, RouteNode node, boolean legitMode) {
        Vec3 eye = player.getEyePosition();
        // One Tick Breaker (killer560, 2026-12-02): no aim check and no turn, as Breaker Aura's Burst; flags RotationBreak too.
        boolean aimed = !legitMode && !AutoRoutesConfig.getInstance().breakAnyLook();
        int sentNow = 0;
        List<BlockPos> unaimed = new ArrayList<>();
        List<BlockPos> burst = new ArrayList<>();
        java.util.Iterator<BlockPos> it = breakerQueue.iterator();
        while (it.hasNext()) {
            BlockPos pos = it.next();
            if (!client.level.isLoaded(pos) || client.level.getBlockState(pos).isAir()
                    || com.killer560.hub.dungeonbreaker.BreakerGuard.protects(client.level, pos)) {
                it.remove();
                continue;
            }
            if (dugRecently(client, pos)) {
                it.remove();
                awaitInFlight(node, pos);
                continue;
            }
            if (breakerChargesLeft <= 0) {
                LOGGER.info("[AutoRoutes] Breaker: out of charges - {} block(s) not sent", breakerQueue.size());
                breakerQueue.clear();
                break;
            }
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos) > BREAKER_RANGE_SQ) {
                it.remove();
                continue; // left to the linger
            }
            if (com.killer560.hub.dungeonbreaker.ObsidianDig.isObsidian(client.level.getBlockState(pos))) {
                it.remove();
                breakerObsidian.add(pos);
                breakerChargesLeft--;
                continue; // dug alone after the others (CONFIRM)
            }
            if (aimed && !com.killer560.hub.util.DigAim.heardLookStrikesAnyEye(player, pos)) {
                // Burst digs are aimed too (killer560, 2026-11-02): only blocks the look the server has already
                // processed strikes go in this tick's burst; the rest wait for the turn below and go next tick.
                com.killer560.hub.util.ActionGate.holdHisUse(client);
                unaimed.add(pos);
                continue;
            }
            it.remove();
            burst.add(pos);
            breakerChargesLeft--;
            sentNow++;
            if (!nodeActed) {
                logActed(node, " (burst multi break)");
            }
            breakerSent.add(pos);
            breakerSentAt.put(pos.immutable(), execTicks);
        }
        if (sentNow > 0) {
            for (BlockPos p : burst) {
                sendBreak(client, player, p);
            }
            swingAfterDig(player);
            LOGGER.info("[AutoRoutes] Breaker: {} block(s) on one tick (burst multi break)", sentNow);
        }
        if (!unaimed.isEmpty() && !breakerQueue.isEmpty() && breakerChargesLeft > 0) {
            BlockPos pendingTurn = unaimed.get(0);
            if (aimTurns(pendingTurn) <= AIM_TRIES) {
                // The rest of the burst goes next tick on the look this tick's movement packet carries.
                turnForMost(player, unaimed);
                return;
            }
            // Only the block the turns never struck is given up: clearing the whole queue here left every block queued
            // behind it standing too (ar-breaker-linger-stall-1129, his Spider #14).
            LOGGER.info("[AutoRoutes] Breaker: burst block {} never on the look the server had - left to the linger",
                    pendingTurn.toShortString());
            breakerQueue.remove(pendingTurn);
            if (!breakerQueue.isEmpty()) {
                return;
            }
        }
        if (aimed && sentNow > 0 && breakerObsidian.isEmpty() && com.killer560.hub.util.RightClick.unpaired()) {
            turnToStackedWarp(player);
        }
        step = Step.CONFIRM;
        stepTicks = 0;
        if (breakerQueue.isEmpty() && breakerObsidian.isEmpty()) {
            sneakAheadOfStackedWarp(player, breakerSent);
        }
    }

    /** The body turned to the look that strikes the most of {@code blocks} from where this tick's movement packet puts him
     *  (util/DigAim, breakerburst-1202), else to the first of them. */
    private static void turnForMost(LocalPlayer player, List<BlockPos> blocks) {
        Vec3 feet = player.position();
        if (!player.onGround() && player.level().noCollision(player, player.getBoundingBox().move(player.getDeltaMovement()))) {
            feet = feet.add(player.getDeltaMovement());
        }
        float[] look = com.killer560.hub.util.DigAim.lookForMost(feet, blocks);
        if (look == null || aimTurnCount == AIM_TRIES && blocks.get(0).equals(aimTurnPos)) {
            turnBodyToward(player, digPoint(player, blocks.get(0)));
            return;
        }
        turnBody(player, player.getYRot() + Mth.wrapDegrees(look[0] - player.getYRot()), look[1]);
    }

    /** The burst's last digs go on the look already heard, so this tick's movement packet can carry the look of the warp
     *  stacked after the node: with a block click unpaired its use waited a tick for the server to hear it. */
    private static void turnToStackedWarp(LocalPlayer player) {
        RouteNode next = stackQueue.peek();
        if (next == null || next.awaitEnabled) {
            return;
        }
        if (next.type == RouteNode.Type.ETHERWARP) {
            turnBody(player, player.getYRot() + Mth.wrapDegrees(RouteCoords.toRealYaw(frame, next.yaw) - player.getYRot()), next.pitch);
        } else if (next.type == RouteNode.Type.PATH && next.pathHops != null && !next.pathHops.isEmpty() && !inTrapRoom()) {
            List<RouteNode.PathHop> repaired = RoutePathPlanner.repaired(route, frame, next);
            RouteNode.PathHop h = (repaired != null ? repaired : next.pathHops).get(0);
            turnBody(player, player.getYRot() + Mth.wrapDegrees(RouteCoords.toRealYaw(frame, h.yaw()) - player.getYRot()), h.pitch());
        }
    }

    /** Burst nodes whose first look went out inside the landing's own teleport answer - read by the testkit. */
    private static int breakerAnswerTurns;

    public static int breakerAnswerTurns() {
        return breakerAnswerTurns;
    }

    /** Superboom nodes whose look went out inside the landing's own teleport answer - read by the testkit. */
    private static int boomAnswerTurns;

    public static int boomAnswerTurns() {
        return boomAnswerTurns;
    }

    /** The nodes a landing at {@code target} fires at once, in order, and their room's frame; null for none, or a warp still
     *  to fly. */
    private static Map.Entry<List<RouteNode>, RouteCoords.Frame> firedByLanding(LocalPlayer player, Vec3 target) {
        double height = AutoRoutesConfig.getInstance().getHeight();
        net.minecraft.world.phys.AABB box = player.getBoundingBox().move(target.subtract(player.position()));
        if (!running) {
            AutoRoutesFeature.RoomRoute to = AutoRoutesFeature.warpingToStart();
            return to == null || !to.start().containsIn(to.frame(), height, box) ? null
                    : Map.entry(to.route().stackOf(to.start()), to.frame());
        }
        RouteNode node = activeNode;
        if (route == null || ordered.isEmpty() || !inFlight.isEmpty() || zpFeet != null || !stackQueue.isEmpty()
                || node != null && (step != Step.CONFIRM || node.type == RouteNode.Type.DUNGEON_BREAKER
                || hopIndex >= 0 && hopIndex + 1 < hops(node).size())) {
            return null;
        }
        int n = node == null ? nextNode : (stackTrigger == null ? ordered.indexOf(node) : ordered.indexOf(stackTrigger)) + 1;
        while (n < ordered.size() && firedInRun.contains(ordered.get(n))) {
            n++;
        }
        return n >= ordered.size() || !ordered.get(n).contains(frame,
                RouteCoords.toReal(frame, ordered.get(n).relativePos()), height, box) ? null
                : Map.entry(stackFor(ordered.get(n)), frame);
    }

    /** Await nodes whose click's look went out inside the landing's own teleport answer - read by the testkit. */
    private static int secretAnswerTurns;

    public static int secretAnswerTurns() {
        return secretAnswerTurns;
    }

    /** The await node the landing being answered fires at once, while {@link #secretLookInAnswer} asks Secret Aura; else null. */
    private static RouteNode landingNode;

    public static boolean onLandingAnswer() {
        return landingNode != null;
    }

    /**
     * He is on a landing the server has not been answered for yet, and it fires a node that awaits a secret: Secret Aura
     * turns the body now, so the answer carries the look and its click goes on this landing's own tick ({@link #tickAwait})
     * instead of a turn tick later.
     */
    public static void secretLookInAnswer(Minecraft client) {
        LocalPlayer player = client.player;
        if (AutoRoutesConfig.getInstance().isLegitMode() || Activities.isRunning("blinkcharge")
                || com.killer560.hub.util.HotbarSelect.swapWouldFlag() || com.killer560.hub.util.HotbarSelect.usesInWireTick() > 0) {
            return;
        }
        Map.Entry<List<RouteNode>, RouteCoords.Frame> fired = firedByLanding(player, player.position());
        RouteNode first = null;
        for (RouteNode n : fired == null ? List.<RouteNode>of() : fired.getKey()) {
            first = n;
            if (n.awaitEnabled || n.type != RouteNode.Type.START
                    && !(n.type == RouteNode.Type.PATH && (n.pathHops == null || n.pathHops.isEmpty()))) {
                break;   // a start or a path's end sends nothing: the node after it acts on the same tick
            }
        }
        if (first == null || !waitsForSecret(first) || running && (!RouteRunMemory.allClaimed(AwaitEvents.windowSecrets())
                || RouteRunMemory.metThisRun(RouteRunMemory.nodeKey(route, first)))) {
            return;
        }
        landingNode = first;
        try {
            com.killer560.hub.cheatutils.SecretAuraFeature.turnAhead(client);
        } finally {
            landingNode = null;
        }
        RouteRotation.rebase();
        if (com.killer560.hub.cheatutils.SecretAuraFeature.turnOut()) {
            secretAnswerTurns++;
            LOGGER.info("[AutoRoutes] Secret click's look ({} / {}) inside the teleport answer", String.format(Locale.US, "%.2f",
                    Mth.wrapDegrees(player.getYRot())), String.format(Locale.US, "%.2f", player.getXRot()));
        }
    }

    /** Only where the node would have had to turn: the look the answer carries anyway misses its block from the landed
     *  eye, and the saved look strikes it from there. Anywhere else the node's own aim is no slower, so it keeps it. */
    private static boolean boomLookGains(LocalPlayer player, Vec3 target, RouteNode node, RouteCoords.Frame in, float yaw) {
        Minecraft client = Minecraft.getInstance();
        Vec3 at = RouteCoords.toReal(in, node.relativePos());
        BlockHitResult planned = clipAlong(client, player, at.add(0, TeleportUtils.eyeHeight(false), 0), yaw, node.pitch);
        if (planned == null) {
            return false;
        }
        Vec3 eye = target.add(0, player.getEyeHeight(), 0);
        BlockHitResult now = clipAlong(client, player, eye, player.getYRot(), player.getXRot());
        BlockHitResult saved = clipAlong(client, player, eye, yaw, node.pitch);
        return (now == null || !now.getBlockPos().equals(planned.getBlockPos()))
                && saved != null && saved.getBlockPos().equals(planned.getBlockPos());
    }

    /** {@link #beforeTeleportAnswer} for a landing that fires a Superboom or a Burst breaker node: the answer carries the
     *  Superboom's saved look, or the one that strikes the most of the breaker's blocks, so the dig goes on the landing
     *  tick. A saved look that misses its block is turned again by the node itself, as before. */
    private static void digLookInAnswer(LocalPlayer player, Vec3 target) {
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        if (player == null || target == null || cfg.isLegitMode()) {
            return;
        }
        Map.Entry<List<RouteNode>, RouteCoords.Frame> fired = firedByLanding(player, target);
        if (fired == null || fired.getKey().get(0).awaitEnabled) {
            return;
        }
        RouteNode first = fired.getKey().get(0);
        RouteCoords.Frame in = fired.getValue();
        if (first.type == RouteNode.Type.BOOM) {
            float yaw = RouteCoords.toRealYaw(in, first.yaw);
            if (ItemIdentity.superboomSlot(player) >= 0 && BoomTap.cooldownLeft() <= 1
                    && !(running && RouteRunMemory.boomedThisRun(RouteRunMemory.boomKey(route, first)))
                    && fired.getKey().stream().filter(n -> n.type == RouteNode.Type.BOOM).count() == 1 // a second would go too soon
                    && boomLookGains(player, target, first, in, yaw)) {
                turnBody(player, player.getYRot() + Mth.wrapDegrees(yaw - player.getYRot()), first.pitch);
                boomAnswerTurns++;
                LOGGER.info("[AutoRoutes] Superboom look ({} / {}) inside the teleport answer",
                        String.format(Locale.US, "%.2f", Mth.wrapDegrees(yaw)), String.format(Locale.US, "%.2f", first.pitch));
            }
            return;
        }
        if (first.type != RouteNode.Type.DUNGEON_BREAKER || !cfg.breakBurst() || cfg.breakAnyLook()) {
            return;
        }
        List<BlockPos> blocks = new ArrayList<>();
        Vec3 eye = target.add(0, player.getEyeHeight(), 0);
        for (BlockPos rel : first.breakerBlocks) {
            BlockPos pos = RouteCoords.toRealBlock(in, rel);
            if (player.level().isLoaded(pos) && !player.level().getBlockState(pos).isAir()
                    && com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos) <= BREAKER_RANGE_SQ
                    && !com.killer560.hub.dungeonbreaker.ObsidianDig.isObsidian(player.level().getBlockState(pos))) {
                blocks.add(pos);
            }
        }
        float[] look = com.killer560.hub.util.DigAim.lookForMost(target, blocks);
        if (look != null) {
            turnBody(player, player.getYRot() + Mth.wrapDegrees(look[0] - player.getYRot()), look[1]);
            breakerAnswerTurns++;
            LOGGER.info("[AutoRoutes] Breaker look ({} / {}) inside the teleport answer for {} block(s)",
                    String.format(Locale.US, "%.2f", look[0]), String.format(Locale.US, "%.2f", look[1]), blocks.size());
        }
    }

    /** Turns made toward one dig target in a row (reset when the target changes); a dig whose look the server never
     *  confirms after {@link #AIM_TRIES} turns is given up (a moving player, an unreachable face). */
    private static final int AIM_TRIES = 3;
    private static BlockPos aimTurnPos;
    private static int aimTurnCount;
    private static long aimTurnTick;

    /** Consecutive-tick turns only: a target last turned to more than 2 ticks ago (an earlier node, an earlier run on the
     *  same block - 62-argrim-1102-multibreak's repeats skipped their first block on a stale count) starts again at 1. */
    private static int aimTurns(BlockPos pos) {
        if (!pos.equals(aimTurnPos) || (aimTurnTick != Long.MIN_VALUE && (execTicks - aimTurnTick > 2 || execTicks < aimTurnTick))) {
            aimTurnPos = pos.immutable();
            aimTurnCount = 0;
            aimTurnTick = Long.MIN_VALUE;
        }
        // One count per tick: the step runs more than once in a tick (a node chained on the same tick), and counting
        // each call skipped a node's first block before it had been turned to once (62-argrim-1102-multibreak #2/#4/#5).
        if (execTicks != aimTurnTick) {
            aimTurnTick = execTicks;
            aimTurnCount++;
        }
        return aimTurnCount;
    }

    /**
     * One START_DESTROY_BLOCK through vanilla's own block-prediction sequence ({@code startPrediction}) - Breaker Aura's
     * {@code breakBlock} without its zero-ping - so the packet carries the sequence number a vanilla dig does.
     */
    private static void sendBreak(Minecraft client, LocalPlayer player, BlockPos pos) {
        if (com.killer560.hub.dungeonbreaker.BreakerGuard.protects(client.level, pos)) {
            LOGGER.info("[AutoRoutes] Breaker dig refused at {}: protected (Fairy room or a guarded secret)",
                    pos.toShortString());
            return; // the one place a breaker node's dig goes out: never a Fairy room or a guarded secret
        }
        long digNow = client.level.getGameTime();
        if (lastDugAt.size() > 256) {
            // Only a dig a linger may still have an answer to means anything; older entries (and ones from a world whose clock ran
            // later) were never removed, so a long session of breaker nodes grew this map for good.
            lastDugAt.values().removeIf(t -> digNow - t >= LINGER_MAX_TICKS || t > digNow);
        }
        lastDugAt.put(pos, digNow);
        aimTurnPos = null; // a dig went: the next target's turns count from 1
        if (AutoRoutesConfig.getInstance().breakBurst()) {
            com.killer560.hub.util.DigWindow.burst(); // the owner's Burst: a second block this tick is not a fault
        }
        // The face the eye actually sees (Breaker Aura's clip, BlockHits). It was always UP, which no dig from below
        // a block's top can carry: GrimAC PositionBreakA flagged and canceled every breaker block above the feet
        // (2026-10-05, 62-argrim), so those blocks never broke.
        Direction face = com.killer560.hub.util.BlockHits.surfaceOrCentre(client.level, pos, player.getEyePosition())
                .getDirection();
        LOGGER.info("[AutoRoutes] Breaker dig sent: START_DESTROY_BLOCK {} ({}) face {} at tick {}, {} charge(s) left",
                pos.toShortString(), client.level.getBlockState(pos).getBlock().getName().getString(), face, execTicks,
                breakerChargesLeft);
        // At the head of this tick's movement packet (util/BeforeMove), never at START_CLIENT_TICK: GrimAC's experimental
        // PacketOrderI flags a use_item or a block click that follows, in one server tick, a START on a block vanilla
        // would not break at once (a STOP or an ABORT makes it worse; only the movement packet clears it), and his right
        // click goes in handleKeybinds, after START_CLIENT_TICK (newtrap-sametick-fix-1127). Sent behind it, the dig keeps
        // its server tick and nothing of his follows it, as no vanilla dig is followed by a use.
        BlockPos at = pos.immutable();
        int held = player.getInventory().getSelectedSlot();
        com.killer560.hub.util.DigWindow.reserve(at);
        // A one-hit break on a look already heard goes ahead of this tick's travel instead, still behind his own clicks: the
        // move that follows must be made without the block (BeforeMove.beforeTravel, digspeed-1201).
        if (client.level.getBlockState(at).getDestroyProgress(player, client.level, at) >= 1.0f
                && com.killer560.hub.util.DigAim.heardLookStrikesAnyEye(player, at)) {
            com.killer560.hub.util.BeforeMove.beforeTravel(() -> startDig(client, player, at, face, held));
        } else {
            com.killer560.hub.util.BeforeMove.atMove(() -> startDig(client, player, at, face, held));
        }
    }

    /** One Dungeon Breaker dig on {@code pos} for a caller outside a route (Auto Secret's pocket break-out): {@link #sendBreak}
     *  and its swing, the caller holds the breaker and has turned the body to the block. */
    public static void digBlock(Minecraft client, LocalPlayer player, BlockPos pos) {
        sendBreak(client, player, pos);
        swingAfterDig(player);
    }

    /** The block {@link #digOut} digs, gone from his world with the dig. */
    private static BlockPos goneWithDig;

    /** {@link #digBlock} for a block a warp goes through next tick: the server takes it out on the dig however long vanilla
     *  would need, so it is predicted gone as a one-hit break is. Never for a block he stands on. */
    public static void digOut(Minecraft client, LocalPlayer player, BlockPos pos) {
        goneWithDig = pos.immutable();
        digBlock(client, player, pos);
    }

    /** The swing that goes with {@link #sendBreak}'s digs, behind them. */
    private static void swingAfterDig(LocalPlayer player) {
        com.killer560.hub.util.BeforeMove.afterDigs(() -> com.killer560.hub.compat.McCompat.swingAttack(player));
    }

    /** {@link #sendBreak}'s packet. Not sent when his hotbar key moved off the breaker since (his use in that tick
     *  carried his own slot to the server; selecting back after it is GrimAC PacketOrderE): the block is dug again. */
    private static void startDig(Minecraft client, LocalPlayer player, BlockPos pos, Direction face, int held) {
        if (player.getInventory().getSelectedSlot() != held || client.player != player) {
            lastDugAt.remove(pos);
            lingerSentAt.remove(pos);
            LOGGER.info("[AutoRoutes] Breaker dig at {} not sent: his hotbar moved off the breaker this tick",
                    pos.toShortString());
            return;
        }
        if (client.gameMode instanceof MultiPlayerGameModeInvoker invoker) {
            invoker.killer560smod$invokeStartPrediction(client.level, sequence -> {
                breakerSentSeq.put(pos.immutable(), sequence);
                // A break vanilla makes in one hit (the Dungeonbreaker in a dungeon) leaves his world with the dig, as his
                // own click's does (startDestroyBlock -> destroyBlock) and as GrimAC assumes (handleDigging, instant). Kept
                // standing until the server's update, a mine-down fall landed on each column block a round trip
                // (digspeed-1201: 34 ticks for New Trap's fall against his 23 by hand). Never for a slower break: GrimAC
                // applies that only after the server's update (newtrap-fall-1127). Nor in a tick his own block click went out:
                // a server that cancels that click acknowledges its sequence at once, ahead of the dig, and vanilla then
                // puts the block back and him up where he dug it.
                if (ClickGap.sinceClick() != 0 && (pos.equals(goneWithDig)
                        || client.level.getBlockState(pos).getDestroyProgress(player, client.level, pos) >= 1.0f)) {
                    // The charge count is taken from the packet tap, which would see air here and count nothing.
                    com.killer560.hub.dungeonbreaker.BreakerCharges.noteDig(pos, client.level.getBlockState(pos));
                    client.gameMode.destroyBlock(pos);
                }
                goneWithDig = null;
                return new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, face,
                        sequence);
            });
        } else {
            player.connection.send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, face));
        }
    }

    /** The per-node timing line: how many ticks the node's action took from firing (after any await), 0 = the
     *  firing tick itself. */
    private static void logActed(RouteNode node, String detail) {
        nodeActed = true;
        LOGGER.info("[AutoRoutes] Node #{} {} acted {} tick(s) after firing{}{}", route == null ? "?" : route.indexOf(node) + 1,
                node.type, actionAge - awaitDoneAge, nodeSwapped ? " (hotbar swap, same tick)" : "", detail);
        noteSecretGap("#" + (route == null ? "?" : String.valueOf(route.indexOf(node) + 1)) + " " + node.type + " acted"
                + detail);
    }

    /** Legit: a real right click at the live (already turned) rotation - for a use-item node the block in the
     *  crosshair first like vanilla (a recorded lever/chest click replays as one), then the item; an etherwarp is
     *  the plain {@code gameMode.useItem}. Obvious: the body turned to the target (camera held, see
     *  {@link #turnBody}) and the use packet sent with that same rotation. */
    static void useHeldItem(Minecraft client, LocalPlayer player, float targetYaw, float targetPitch,
                            boolean blockInteraction) {
        // The route's own use: the send tap must not take it for his right click (onUseSent), even with his button down.
        routeUsing = true;
        // Zero Ping Etherwarp's Works For: this use is Auto Routes'.
        com.killer560.hub.zpew.ZpewSource zpew = com.killer560.hub.zpew.ZeroPingEtherwarp.sending(com.killer560.hub.zpew.ZpewSource.AUTO_ROUTES);
        try {
            com.killer560.hub.util.RightClick.sendFrom(zpFeet,
                    () -> sendHeldItemUse(client, player, targetYaw, targetPitch, blockInteraction));
        } finally {
            routeUsing = false;
            com.killer560.hub.zpew.ZeroPingEtherwarp.done(zpew);
        }
    }

    private static void sendHeldItemUse(Minecraft client, LocalPlayer player, float targetYaw, float targetPitch,
                                        boolean blockInteraction) {
        boolean legit = AutoRoutesConfig.getInstance().isLegitMode();
        // A use of ours: what a crypt / prince kill is attributed to (legit's gameMode.useItem is seen by the mixin too).
        AwaitEvents.onLocalWeaponUse();
        // No sim branch: the dungeon sim's integrated server answers this exact packet as Hypixel's does
        // (roomsim.SimAbilities), so a route runs the same code in both.
        if (legit) {
            InteractionResult result = InteractionResult.PASS;
            if (blockInteraction) {
                HitResult hit = player.pick(4.5, 1f, false);
                if (hit instanceof BlockHitResult blockHit && hit.getType() == HitResult.Type.BLOCK) {
                    result = client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, blockHit);
                }
            }
            if (!result.consumesAction()) {
                if (!blockInteraction) {
                    // An etherwarp: the block half of a vanilla right click first when the server needs it (util/RightClick).
                    com.killer560.hub.util.RightClick.beforeUse(client, player, player.getYRot(), player.getXRot(),
                            "[AutoRoutes] Use");
                }
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
            }
            com.killer560.hub.compat.McCompat.swingUse(player);
            LOGGER.info("[AutoRoutes] use sent (legit) at tick {}: {} at the live look {} / {} (target {} / {}), block click "
                            + "{} -> {}, item use {}", execTicks, ItemIdentity.skyblockId(player.getMainHandItem()),
                    String.format(Locale.ROOT, "%.2f", player.getYRot()), String.format(Locale.ROOT, "%.2f", player.getXRot()),
                    String.format(Locale.ROOT, "%.2f", targetYaw), String.format(Locale.ROOT, "%.2f", targetPitch),
                    blockInteraction, result, !result.consumesAction());
            return;
        }
        // Same direction as the target, expressed relative to the running (unwrapped) yaw - never a wrapped absolute.
        float pitch = Mth.clamp(targetPitch, -90f, 90f);
        float yaw = steeredUseYaw(player, com.killer560.hub.util.PlaceRotationGuard.shortWay(
                player.getYRot() + Mth.wrapDegrees(targetYaw - player.getYRot())), pitch);
        // The BODY turns to the use's rotation and stays there for this tick's movement packet; only the camera is
        // held still (ViewFreeze). A use packet whose rotation the client never reports is not something a vanilla
        // client can send: GrimAC's BadPacketsJ flagged every obvious-mode etherwarp and path warp for exactly that
        // (2026-10-05, 62-argrim), the same flag Auto Puzzles drew and fixed this way on 2026-09-27
        // (AutoPuzzleUtil.useItemRotated). The body is put back to the held view a tick after the last use
        // (tickView), so the camera ends where he left it.
        turnBody(player, yaw, pitch);
        // When a block click is unpaired on the server and this look (which the server already has - turnFirst) meets a
        // block within reach, the click on that block goes first, as a vanilla right click sends it (util/RightClick).
        com.killer560.hub.util.RightClick.beforeUse(client, player, yaw, pitch, "[AutoRoutes] Use");
        if (client.gameMode instanceof MultiPlayerGameModeInvoker invoker) {
            // His slot change still pending from between ticks goes first, as vanilla useItem sends it (else the use
            // is made with his old item and the swap after it is GrimAC PacketOrderE, 62-argrim-1105-same-chain-swap).
            invoker.killer560smod$invokeEnsureHasSentCarriedItem();
            invoker.killer560smod$invokeStartPrediction(client.level,
                    sequence -> new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, sequence, yaw, pitch));
        } else {
            client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
        }
        com.killer560.hub.compat.McCompat.swingUse(player);
        LOGGER.info("[AutoRoutes] use sent (obvious) at tick {}: {} with body look {} / {} from {}, prediction {}", execTicks,
                ItemIdentity.skyblockId(player.getMainHandItem()), String.format(Locale.ROOT, "%.2f", yaw),
                String.format(Locale.ROOT, "%.2f", pitch), fmt(player.position()),
                client.gameMode instanceof MultiPlayerGameModeInvoker ? "sequenced" : "vanilla useItem");
    }

    /** Uses whose aim was moved off a turn that would repeat a block click's - read by the testkit. */
    private static int useSteers;

    public static int useSteers() {
        return useSteers;
    }

    /**
     * The yaw the use goes at: {@code yaw}, moved a few hundredths when the turn to it would repeat a recent block click's
     * (GrimAC DuplicateRotPlace). The use carries its look and its movement packet must report the same (BadPacketsJ), so
     * nothing can move it after the send. A warp keeps {@code yaw} when the moved look would leave its block.
     */
    private static float steeredUseYaw(LocalPlayer player, float yaw, float pitch) {
        float steered = com.killer560.hub.util.PlaceRotationGuard.steer(yaw);
        if (steered == yaw) {
            return yaw;
        }
        Minecraft client = Minecraft.getInstance();
        if (warpTarget != null && client.level != null && client.level.isLoaded(warpTarget)) {
            Vec3 at = feet(player);
            Vec3 eye = new Vec3(at.x, at.y + TeleportUtils.eyeHeight(true), at.z);
            double range = com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0;
            if (landsOnPlanned(TeleportUtils.getEtherPos(eye, yaw, pitch, range))
                    && !landsOnPlanned(TeleportUtils.getEtherPos(eye, steered, pitch, range))) {
                return yaw;
            }
        }
        useSteers++;
        LOGGER.info("[AutoRoutes] use aim {} would repeat a turn before a recent block click - sent {}", yaw, steered);
        return steered;
    }

    /**
     * {@link com.killer560.hub.util.RightClick#mustTurnFirst} for a use at {@code yaw}/{@code pitch}: true = send nothing this
     * tick. Obvious mode turns the body to the look now, so this tick's movement packet tells the server; legit mode uses
     * at the live camera, which it reports itself, so it only waits for that.
     */
    static boolean turnFirst(LocalPlayer player, float yaw, float pitch, String who) {
        boolean legit = AutoRoutesConfig.getInstance().isLegitMode();
        if (!com.killer560.hub.util.RightClick.mustTurnFirst(player, zpFeet, legit ? player.getYRot() : yaw,
                legit ? player.getXRot() : pitch, who)) {
            return false;
        }
        if (!legit) {
            turnBody(player, player.getYRot() + Mth.wrapDegrees(yaw - player.getYRot()), Mth.clamp(pitch, -90f, 90f));
        }
        return true;
    }

    /** Secret Aura is about to turn for the click this node waits on: gives the body back now, as {@link #tickView} does later
     *  in the same tick. Never in a tick that carried a use or click (its look must be the one the next move reports). */
    public static void handBackForAwait(Minecraft client) {
        if (landingNode != null) {
            BODY.giveBack(client.player);
            com.killer560.hub.livemap.autoclear.ClearExecutor.handBack(client.player);
            return;
        }
        if ((awaitHeld || !running) && !TrapRun.active() && BODY.isHeld() && awaitsSecretClick() && !com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
            tickView(client);
        }
    }

    /** The route's body turns, camera held ({@link com.killer560.hub.util.BodyAim}, shared with the Interactive Map's
     *  executor). Every write it makes is our own, not his mouse, so the camera-turn detector is rebased after it. */
    private static final com.killer560.hub.util.BodyAim BODY = new com.killer560.hub.util.BodyAim(RouteRotation::rebase);

    /** How long after a chest click its window may still arrive and be waited under (2 s: a round trip, generously). */
    private static final int LATE_CHEST_WINDOW_TICKS = 40;
    /** The clicked chest's late window the route is waiting under, or null (see tick's screen branch). */
    private static net.minecraft.client.gui.screens.Screen lateChestWindow;

    /**
     * Obvious mode: turns the BODY (the rotation every packet reports) to {@code yaw}/{@code pitch} - a delta on the
     * running yaw, pitch within +-90 - while the camera stays where he had it. The next movement packet then carries
     * the rotation the action used, as it would after a real flick.
     */
    private static void turnBody(LocalPlayer player, float yaw, float pitch) {
        if (LOGGER.isDebugEnabled()) {
            LOGGER.debug("[AutoRoutes] body turn to {} / {} (from {} / {}), camera held", yaw, pitch, player.getYRot(),
                    player.getXRot());
        }
        BODY.turn(player, yaw, pitch);
    }

    /** {@link #turnBody} for Kill Mimic's aimed uses: the body turned, camera held, no packet sent. */
    static void aimBody(LocalPlayer player, float yaw, float pitch) {
        turnBody(player, yaw, pitch);
    }

    /** Where the body turns for a dig on {@code pos}: {@link com.killer560.hub.util.DigAim#aimPoint}. */
    private static Vec3 digPoint(LocalPlayer player, BlockPos pos) {
        return com.killer560.hub.util.DigAim.aimPoint(player.getEyePosition(), pos);
    }

    /** {@link #turnBody} toward a point (the center of a block a breaker or boom node acts on). */
    private static void turnBodyToward(LocalPlayer player, Vec3 point) {
        TeleportUtils.Rotation r = TeleportUtils.getDirection(player.getEyePosition(), point);
        turnBody(player, player.getYRot() + Mth.wrapDegrees(r.yaw() - player.getYRot()), r.pitch());
    }

    /**
     * Every client tick, from the feature, before anything else: keeps the camera held while the route has turned his
     * body, and gives it back - the body turned back to the held view, his mouse movement included - once the route
     * is no longer acting (it stopped, or a walk node took over the facing) and at least one movement packet has
     * reported the last action's rotation.
     */
    static void tickView(Minecraft client) {
        // Held through a node, a stack, the settle between nodes and a pending landing re-fire (a ping-pong turns once
        // per warp, not there and back); given back the moment the route waits for HIM - he walks with his body's
        // yaw, so it must be the way he is looking.
        // A node waiting on its await is waiting for HIM too: he is clicking the secrets, and while the view is held the
        // crosshair follows the held view but every packet reports the body, so his own clicks would go out aimed one
        // way and reported another.
        boolean acting = MimicKiller.isBusy() || breakerLingering() || (running && walkHoldYaw == null && !(activeNode != null && awaitHeld)
                && (activeNode != null || !stackQueue.isEmpty() || settleTicks > 0 || landedFrom != null))
                // A trap room's held walk keeps the body on the walk and the camera held for as long as it lasts. So does a gap
                // walk: given back every tick, a turn of more than one tick's step never got anywhere.
                || (running && (walkHoldYaw != null && walkHoldBody || walkAlignNode != null || TrapRun.active()));
        BODY.tick(client.player, acting && !com.killer560.hub.util.ActionGate.heldAttackGoesNow());
    }

    /**
     * Real confirmation of a teleport: at the recorded landing, or (no landing recorded) clearly moved.
     * <p>
     * Being within {@link #LANDING_TOLERANCE} of the landing is not enough on its own: a node whose landing is close
     * to where it stands (a short warp, or one aimed down) read as "landed" the tick the use was sent, whether or not
     * anything teleported him - which is how his third 2026-10-04 attempt "completed" in the same second it started
     * without warping. So something must also show a teleport happened: the server's position packet since the use
     * (Hypixel and the sim both teleport with one, so a real warp of any length passes, including one onto the spot
     * he stands on), or - should that hook not have applied - having moved half a block, or the use having been sent
     * from the landing itself (the old behavior for a warp in place).
     */
    /**
     * The chain, in a warp's CONFIRM: take this warp as landed on its PREDICTED landing, now, so the next warp fires this
     * tick from there - one warp a tick, no round trip per landing. Always (killer560, 2026-11-27: "the etherwarp shoudnt
     * rely on zero ping it should always be 1 tick"; until then only with Zero Ping Etherwarp working for Auto Routes, and
     * never for a path's hops: 144 ticks over 73 pairs in his run that night). Only the aim uses the prediction: he is
     * never moved, his position stays the server's. Obvious mode, a path-less route, at least a tick after its own use
     * (one use per tick, BadPacketsJ), the predicted ray lands on the planned block, and what fires next is this path's next hop, or (an etherwarp node, nothing stacked) a bare etherwarp node
     * (no await, nothing stacked on it) whose ring holds the predicted landing. A pair's last hop and a chain's last node
     * wait for the server. The warp goes on the in-flight list; {@link #zeroPingPacket} checks it when the teleport comes.
     * <p>A block click unpaired on the server does not stop the chain (arwarp20-1202: 206 of the 208 ticks his 12-02 paths lost
     * between hops): the next hop's own {@link #turnFirst}, asked from the predicted landing, holds it only when the server's
     * look meets a block there - a tick for the turn, or the landing when only a block half could pair the use.
     */
    private static boolean zeroPingChainNow(LocalPlayer player, RouteNode node) {
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        boolean hop = node.type == RouteNode.Type.PATH && hopIndex >= 0 && hopIndex + 1 < hops(node).size();
        boolean lastHop = node.type == RouteNode.Type.PATH && hopIndex >= 0 && !hop && stackQueue.isEmpty();
        if (cfg.isLegitMode() || stepTicks < 1 || landedShort || chainHeld() || afterRefusal()
                || !(hop || lastHop || hopIndex < 0 && node.type == RouteNode.Type.ETHERWARP && stackQueue.isEmpty())
                || route == null || !route.path().isEmpty() || warpTarget == null
                || actionOrigin == null || warpEaten) {
            return false;
        }
        if (com.killer560.hub.util.HotbarSelect.usesInWireTick() >= com.killer560.hub.zpew.ZeroPingEtherwarpConfig.MAX_WARPS_PER_TICK) {
            if (holdDue("zpcap", 0)) {
                logHold("zpcap", 0, "Zero Ping Chain ({}): this tick already carries the mode's cap of warps - the next goes next tick", nodeTag(node));
            }
            return false;
        }
        if (inFlight.size() >= MAX_IN_FLIGHT) {
            if (holdDue("zpmax:", traceIndex(node))) {
                logHold("zpmax:", traceIndex(node), "Zero Ping Chain ({}): {} warps in flight - waiting for the server's "
                        + "landings", nodeTag(node), inFlight.size());
            }
            return false;
        }
        Vec3 eye = new Vec3(actionOrigin.x, actionOrigin.y + TeleportUtils.eyeHeight(true), actionOrigin.z);
        double range = com.killer560.hub.livemap.autoclear.ClearExecutor.hopRange() + 1.0;
        TeleportUtils.RaycastResult shot = TeleportUtils.getEtherPos(eye, warpYaw, Mth.clamp(warpPitch, -90f, 90f), range);
        if (!landsOnPlanned(shot) || Minecraft.getInstance().level == null) {
            if (holdDue("zpnoray:", traceIndex(node))) {
                logHold("zpnoray:", traceIndex(node), "Zero Ping Chain ({}): the sent look does not land on {} from {} - "
                        + "waiting for the server's landing", nodeTag(node), warpTarget.toShortString(), fmt(actionOrigin));
            }
            return false;
        }
        Vec3 predicted = landingOn(warpTarget);
        if (hop) {
            inFlight.addLast(new InFlight(node, predicted, warpTarget,
                    com.killer560.hub.livemap.autoclear.ClearExecutor.clientTick(), warpUseSeq));
            zpFeet = predicted;
            zpChained++;
            LOGGER.info("[AutoRoutes] Chain: {} hop {}/{} taken as landed on its prediction {} (block {}) {} tick(s) after "
                            + "its use - the next hop fires now from there; {} warp(s) in flight", nodeTag(node), hopIndex + 1,
                    hops(node).size(), fmt(predicted), warpTarget.toShortString(), stepTicks, inFlight.size());
            return true; // tickPath loads the next hop, aimed from feet()
        }
        RouteNode next = chainNext(node);
        if (next == null) {
            return false; // the last node, or one that needs the server's landing first
        }
        if (lastHop) {
            RouteNode end = route.pathDestination(node);
            if (predicted.distanceTo(RouteCoords.toReal(frame, end.relativePos())) > LANDING_TOLERANCE) {
                return false;
            }
        }
        net.minecraft.world.phys.AABB box = player.getBoundingBox().move(predicted.subtract(player.position()));
        if (!next.contains(frame, RouteCoords.toReal(frame, next.relativePos()), cfg.getHeight(), box)) {
            if (holdDue("zpring:", traceIndex(node))) {
                logHold("zpring:", traceIndex(node), "Zero Ping Chain ({}): predicted landing {} is outside node #{}'s ring - "
                        + "waiting for the server's landing", nodeTag(node), fmt(predicted), route.indexOf(next) + 1);
            }
            return false;
        }
        inFlight.addLast(new InFlight(node, predicted, warpTarget,
                com.killer560.hub.livemap.autoclear.ClearExecutor.clientTick(), warpUseSeq));
        zpFeet = predicted;
        zpChained++;
        LOGGER.info("[AutoRoutes] Zero Ping Chain: {} taken as landed on its prediction {} (block {}) {} tick(s) after its "
                        + "use - node #{} fires now from there; {} warp(s) in flight", nodeTag(node), fmt(predicted),
                warpTarget.toShortString(), stepTicks, route.indexOf(next) + 1, inFlight.size());
        landingConfirmed = true; // the chain goes on this tick (settleAfter), as after a server-confirmed landing
        RouteRotation.rebase();
        cameraGraceTicks = 3;
        return true;
    }

    /**
     * A server position packet while warps are in flight (from {@link #checkCorrections}). He is now at the landing of one
     * of them: it and every older one are confirmed. He is at the active warp's own landing: every one in flight is
     * confirmed and the active warp's CONFIRM sees its own packet. Anywhere else: a correction - reported, the chain
     * dropped, the node let go, the route carries on from where the server put him (never fought).
     *
     * @return true when the packet was handled here
     */
    private static boolean zeroPingPacket(Minecraft client, LocalPlayer player) {
        Vec3 pos = player.position();
        int idx = 0;
        int match = -1;
        boolean exact = false;
        // The server answers in order: the OLDEST warp he stands exactly on is the one answered (hops under two blocks
        // apart, a ping-pong). Near a later one's landing he is not on it: a use cast from where a refused one left him can
        // end a block from it, and the warps between would count as landed. The oldest alone may be off by the tolerance.
        // Many answers can come in one client tick and only the last spot is seen here: on a route that crosses its own
        // spots, the newest warp there the server has run is the one.
        for (InFlight f : inFlight) {
            double d = pos.distanceTo(f.landing());
            if (onTile(pos, f.landing()) && (!exact || com.killer560.hub.util.ChestWindows.ran(f.seq()))) {
                match = idx;
                exact = true;
            } else if (idx == 0 && d <= LANDING_TOLERANCE) {
                match = 0;
            }
            idx++;
        }
        if (match >= 0) {
            for (int i = 0; i <= match; i++) {
                InFlight f = inFlight.pollFirst();
                if (answered == null || f.sentAt() != answered.sentAt()) {
                    answered = f;
                    answeredRun = 0;
                }
                answeredRun++;
                zpConfirmed++;
                if (i == match) {
                    if (!onTile(pos, f.landing())
                            && Math.max(Math.abs(pos.x - f.landing().x), Math.abs(pos.z - f.landing().z)) > 0.5) {
                        landedShort = true;
                        if (f.landing().y == Math.floor(f.landing().y)) {
                            plainPausedUntil = execTicks + PLAIN_PAUSE_TICKS;
                        }
                    }
                    InFlight nxt = inFlight.peekFirst();
                    if (answeredRun > 1 && (nxt == null || nxt.sentAt() != f.sentAt())) {
                        com.killer560.hub.zpew.ZeroPingEtherwarp.cleanBurst(answeredRun);
                    }
                    WarpPace.noteLandingTicks(warpAge(f), f.lag());
                    lastLandingAt = execTicks;
                }
                LOGGER.info("[AutoRoutes] Zero Ping Chain: {}'s landing confirmed by the server at {} ({} off the prediction, "
                                + "{} tick(s) after its use); {} still in flight", nodeTag(f.node()), fmt(pos),
                        String.format(Locale.US, "%.2f", pos.distanceTo(f.landing())), warpAge(f), inFlight.size());
            }
            if (inFlight.isEmpty()) {
                zpFeet = null;
                if (step == Step.CONFIRM && actionOrigin != null && onTile(actionOrigin, answered.landing())
                        && !onTile(pos, answered.landing())) {
                    // The warp under way was cast from that prediction: refused, it is judged and aimed again from here.
                    LOGGER.info("[AutoRoutes] Zero Ping Chain: {} went from {}, {} off the predicted spot", nodeTag(activeNode),
                            fmt(pos), String.format(Locale.US, "%.2f", pos.distanceTo(answered.landing())));
                    actionOrigin = feet(player);
                }
            }
            // That packet was an earlier warp's, not the active one's.
            teleportPacketSeen = false;
            return true;
        }
        if (activeNode != null && step == Step.CONFIRM && warpLanding != null && onTile(pos, warpLanding)) {
            zpConfirmed += inFlight.size();
            LOGGER.info("[AutoRoutes] Zero Ping Chain: the server put him on {}'s own landing {} - the {} warp(s) in flight "
                    + "before it are taken as landed", nodeTag(activeNode), fmt(pos), inFlight.size());
            inFlight.clear();
            zpFeet = null;
            return true;
        }
        InFlight head = inFlight.peekFirst();
        zpBroken++;
        plainMissed();
        reportCorrection(String.format(Locale.US, "during an etherwarp chain: %s was predicted to land at %s, the server put "
                        + "you %.1f blocks from it - carrying on from here", nodeTag(head.node()), fmt(head.landing()),
                pos.distanceTo(head.landing())));
        clearZeroPing("server put him off the predicted landing");
        chainBroken(client, player, head);
        return true;
    }

    /** The nodes a broken chain fired, from the one whose warp never landed on: the run goes on from them ({@link #refireLost})
     *  once the answers are in. Empty when no node was fired behind the lost warp's own. */
    private static List<RouteNode> chainRefire = List.of();
    /** The node {@link #refireLost} is beginning again: its await is behind it, and a path pair goes on from the hop nearest
     *  him, not from its start. */
    private static RouteNode refired;

    /** Route tick until which nothing chains and no path hop is sent: the warps of a broken chain are still being answered. */
    private static long chainHoldFrom = Long.MIN_VALUE / 2;
    private static long chainHoldLag;
    /** The last use sent before the break, or -1: the hold ends once the server has run it. */
    private static int chainHoldSeq = -1;
    /** The newest warp sent, and the one a broken chain still has out. */
    private static InFlight newestWarp;
    private static InFlight chainHoldWarp;
    /** The warp a route that stopped or ended had sent and the server had not answered ({@link #stoppedWarpLanding}). */
    private static InFlight stoppedWarp;

    /** Where that warp is taking him, or null once it is answered (or he stands there): what a trip starts from. */
    public static Vec3 stoppedWarpLanding(Vec3 at) {
        InFlight f = stoppedWarp;
        if (f != null && (!warpOut(f) || onTile(at, f.landing()))) {
            f = stoppedWarp = null;
        }
        return f == null ? null : f.landing();
    }

    /** {@link #execTicks} a chain's warp was last refused at. */
    private static long chainRefusedAt = -1;

    /** No warp has landed since the server refused one of a chain: they go one by one until one does, so none is cast from a spot
     *  he never reached, and one refused every time runs into {@link #MAX_REFUSED_RETRIES}. */
    private static boolean afterRefusal() {
        return chainRefusedAt >= lastLandingAt;
    }

    /** For a last use the server never acks: one round trip from the break, or the last answer after it, plus the server stall since the BREAK
     *  (evestalls-1202: the stall already waited out before the break was added again, a 58-tick hold after his 2 s stall). */
    private static int chainHoldTicks() {
        return com.killer560.hub.util.RightClick.eatenRetryTicks() + com.killer560.hub.util.ServerLag.ticksSince(chainHoldLag);
    }

    private static boolean chainHeld() {
        return execTicks - chainHoldFrom < chainHoldTicks() || chainHoldWarp != null && warpOut(chainHoldWarp);
    }

    /** Sent and not yet run by the server, for as long as {@link #zeroPingTimeout} gives a warp: the measured ping can be
     *  under the flight of a warp already out, and a use sent before its teleport leaves from the wrong spot. */
    private static boolean warpOut(InFlight f) {
        return !com.killer560.hub.util.ChestWindows.ran(f.seq()) && warpDue(f);
    }

    /** Its teleport may still come. A stall since the WARP counts, not only since the step: the chain has moved on. */
    private static boolean warpDue(InFlight f) {
        return warpAge(f) <= WarpPace.refusedRetryTicks() + com.killer560.hub.util.ServerLag.ticksSince(f.lag());
    }

    /**
     * A chain broke at {@code lost} (a correction, or a warp the server never answered): he is where the server has him,
     * honored. The server may still answer warps sent before it knew, so nothing is sent until it has run them all; then the pair
     * being flown goes on from the hop whose origin is nearest him ({@link #tickWarp}'s AIM), or, when the chain had run on
     * past the lost warp's node, that node fires again ({@link #refireLost}). Never a stop.
     */
    private static void chainBroken(Minecraft client, LocalPlayer player, InFlight lost) {
        chainHoldFrom = execTicks;
        chainHoldLag = com.killer560.hub.util.ServerLag.mark();
        chainHoldSeq = com.killer560.hub.util.RightClick.lastUseSequence();
        chainHoldWarp = newestWarp;
        lateLanded = null;
        lateWarps.clear();
        RouteNode node = activeNode;
        List<RouteNode> fired = new ArrayList<>(firedInRun);
        int from = fired.indexOf(lost.node());
        if (lost.node() != node && lost.target() != null && from >= 0) {
            // Every node fired after it went from a landing he never reached: they are not done.
            chainRefire = fired.subList(from, fired.size());
            chainRefire.forEach(firedInRun::remove);
        }
        if (node != null && node == lost.node() && node.type == RouteNode.Type.PATH && hopIndex >= 0
                && !hops(node).isEmpty()) {
            loadHop(node, nearestHopOrigin(player, node));
        } else if (node != null && node.type == RouteNode.Type.ETHERWARP && step == Step.CONFIRM && warpTarget != null
                && warpRetries < MAX_REFUSED_RETRIES) {
            // Its use is waited for from here, as after any early correction: let go, he stood off every ring and the
            // route sat until the stall (rcrypt-1203, testkit 62-argrim-1202-pushwarp with the chain in flight). If no
            // landing comes, tickWarp's refused-warp retry aims again from here.
            LOGGER.info("[AutoRoutes] chain broken during {}: waiting for its use from {}", nodeTag(node), fmt(player.position()));
            actionOrigin = feet(player);
            teleportPacketSeen = false;
        } else {
            letGoAfterCorrection(client, player);
        }
    }

    /** The warps of a chain given up on by the time limit, oldest first: a ping that just jumped answers them after all. */
    private static final java.util.ArrayDeque<InFlight> lateWarps = new java.util.ArrayDeque<>();
    /** The node the chain goes on from after the newest of them that landed, or null: none did. */
    private static RouteNode lateLanded;

    /** A landing after the break: it and the warps before it are done, each with a packet of its own. One that is nobody's
     *  was cast from a spot a refused warp left him on, and so is every one behind it. */
    private static void lateLanding(Vec3 pos, int arrived) {
        int idx = 0;
        for (InFlight f : lateWarps) {
            if (++idx > arrived) {
                break;
            }
            if (onTile(pos, f.landing())) {
                WarpPace.noteLandingTicks(warpAge(f), f.lag());
                while (idx-- > 0) {
                    lateWarps.pollFirst();
                }
                InFlight next = lateWarps.peekFirst();
                int i = chainRefire.indexOf(f.node());
                lateLanded = next != null ? next.node() : i >= 0 && i + 1 < chainRefire.size() ? chainRefire.get(i + 1) : f.node();
                LOGGER.info("[AutoRoutes] {}'s landing came after all ({} tick(s) after its use) - it does not go again",
                        nodeTag(f.node()), warpAge(f));
                return;
            }
        }
        lateWarps.clear();
    }

    /** The block a fired node's last warp was to land on. */
    private static BlockPos warpsOnto(RouteNode node) {
        List<RouteNode.PathHop> hs = hops(node);
        return node.type == RouteNode.Type.PATH && !hs.isEmpty()
                ? RouteCoords.toRealBlock(frame, hs.get(hs.size() - 1).target()) : traceTarget(node);
    }

    /**
     * A broken chain's answers are in: the run goes on from the first of its nodes he stands at (an answer that came late
     * may have moved him past the lost one), else from the lost warp's own node, aimed from here. The node alone: what is
     * stacked on its tile has run.
     */
    private static void refireLost(Minecraft client, LocalPlayer player) {
        if (activeNode != null) {
            letGoAfterCorrection(client, player); // its use went from a spot he never reached
        }
        liveHops = null;
        int from = lateLanded == null ? 0 : Math.max(0, chainRefire.indexOf(lateLanded));
        int at = from;
        for (int i = from; i < chainRefire.size(); i++) {
            RouteNode n = chainRefire.get(i);
            Vec3 spot = RouteCoords.toReal(frame, n.relativePos());
            if (route.isPathSource(n) && n.pathHops != null && !n.pathHops.isEmpty()) {
                liveHops = RoutePathPlanner.repaired(route, frame, n);
                RouteNode.PathHop h = hops(n).get(nearestHopOrigin(player, n));
                spot = RouteCoords.toReal(frame, h.ox(), h.oy(), h.oz());
            }
            liveHops = null;
            // On it, not near it; a node may stand a little beside where the warp before it lands.
            if (onTile(player.position(), spot)
                    || i > 0 && landingBlock(player.position()).equals(warpsOnto(chainRefire.get(i - 1)))) {
                at = i;
                break;
            }
        }
        firedInRun.addAll(chainRefire.subList(0, at)); // their warps landed after all
        RouteNode again = chainRefire.get(at);
        chainRefire = List.of();
        settleTicks = 0;
        stackQueue.clear();
        stackTrigger = again;
        landedFrom = null;
        nextNode = ordered.indexOf(again);
        LOGGER.info("[AutoRoutes] chain broke before {} landed - it fires again from {}", nodeTag(again), fmt(player.position()));
        refired = again;
        beginAction(again);
        refired = null;
    }

    /**
     * Charged Chain: a warp of a chain is in flight and the next warp is a PATH node's next hop (mwnoblink-remove-1201: PATH
     * hops never went in one tick, 501 of them in his 12-01 log, none burst) or a bare etherwarp node, so one more executor
     * tick fires it from the predicted landing (Zero Ping Chain). AutoRoutesFeature then spends a banked Blink tick on it.
     */
    public static boolean chargedChainReady() {
        if (!running || route == null || step != Step.CONFIRM || activeNode == null || !route.path().isEmpty()
                || !AutoRoutesConfig.getInstance().isChargedChain() || afterRefusal()) {
            return false;
        }
        if (activeNode.type == RouteNode.Type.PATH) {
            return hopIndex >= 0 && (hopIndex + 1 < hops(activeNode).size()
                    || stackQueue.isEmpty() && chainNext(activeNode) != null);
        }
        return hopIndex < 0 && activeNode.type == RouteNode.Type.ETHERWARP && stackQueue.isEmpty()
                && chainNext(activeNode) != null;
    }

    /** The next node in order after {@code node} when it is a bare etherwarp (no await, nothing stacked), else null. */
    private static RouteNode bareEtherwarpNext(RouteNode node) {
        if (route == null || ordered.isEmpty()) {
            return null;
        }
        int at = stackTrigger == null ? ordered.indexOf(node) : ordered.indexOf(stackTrigger);
        int n = (at >= 0 ? at : nextNode) + 1;
        while (n < ordered.size() && firedInRun.contains(ordered.get(n))) {
            n++;
        }
        if (n >= ordered.size()) {
            return null;
        }
        RouteNode next = ordered.get(n);
        return bareEtherwarp(next) ? next : null;
    }

    /** An etherwarp with nothing stacked and no await left to wait for: an await already met this run (secrets met from
     *  memory, mwsplit2-1203) leaves it bare; his 12-03 log split 2 of 99 chained pairs there. */
    /**
     * The warp a chain fires after {@code node}'s (an etherwarp node, or a path pair's last hop), as finishAction will pick
     * it, or null: a {@link #bareWarp} next in order; after a pair's last hop its end node is only an arrival, so the warp
     * stacked on the end's tile, or the one next after it (mwgaps-1204).
     */
    private static RouteNode chainNext(RouteNode node) {
        if (route == null || ordered.isEmpty()) {
            return null;
        }
        int at = stackTrigger == null ? ordered.indexOf(node) : ordered.indexOf(stackTrigger);
        int n = unfiredAfter(at >= 0 ? at : nextNode);
        if (n >= ordered.size()) {
            return null;
        }
        RouteNode next = ordered.get(n);
        if (node.type == RouteNode.Type.PATH) {
            RouteNode end = route.pathDestination(node);
            if (end == null || end != next || end.awaitEnabled && !RouteRunMemory.metThisRun(RouteRunMemory.nodeKey(route, end))) {
                return null;
            }
            List<RouteNode> tile = stackFor(end);
            if (tile.size() == 2 && tile.get(0) == end) {
                return warpReady(tile.get(1)) ? tile.get(1) : null;
            }
            n = unfiredAfter(n);
            if (tile.size() != 1 || n >= ordered.size()) {
                return null;
            }
            next = ordered.get(n);
        }
        return bareWarp(next) ? next : null;
    }

    private static int unfiredAfter(int at) {
        int n = at + 1;
        while (n < ordered.size() && firedInRun.contains(ordered.get(n))) {
            n++;
        }
        return n;
    }

    /** A node a chain may fire from a predicted landing: a {@link #bareEtherwarp}, or a path pair's start whose saved warps
     *  are valid and ready (mwgaps-1204: his 12-04 run waited a round trip before 32 such path nodes). */
    private static boolean bareWarp(RouteNode node) {
        return warpReady(node) && route.stackOf(node).size() == 1;
    }

    /** {@link #bareWarp} without the tile test: an etherwarp, or a path pair's start with valid saved warps, no await left. */
    private static boolean warpReady(RouteNode node) {
        if (node.awaitEnabled && !RouteRunMemory.metThisRun(RouteRunMemory.nodeKey(route, node))) {
            return false;
        }
        return node.type == RouteNode.Type.ETHERWARP || route.isPathSource(node) && !inTrapRoom()
                && !RoutePathPlanner.isProving(node) && RoutePathPlanner.valid(route, node);
    }

    private static boolean bareEtherwarp(RouteNode node) {
        return node.type == RouteNode.Type.ETHERWARP && (!node.awaitEnabled || RouteRunMemory.metThisRun(RouteRunMemory.nodeKey(route, node)))
                && route.stackOf(node).size() == 1;
    }

    /** Every tick: a warp in flight the server never answered is a correction (reported, chain dropped, never fought). */
    private static void zeroPingTimeout(Minecraft client, LocalPlayer player) {
        InFlight head = inFlight.peekFirst();
        // Called as soon as a refused warp is: at its ack, or past twice the slowest recent landing.
        boolean ran = head != null && com.killer560.hub.util.ChestWindows.ran(head.seq());
        if (head == null || !ran && warpDue(head)) {
            return;
        }
        zpBroken++;
        if (com.killer560.hub.modules.Modules.installed("playerstats")
                && com.killer560.hub.playerstats.PlayerStatsFeature.warpUnpaid(player.getMainHandItem())) {
            LOGGER.info("[AutoRoutes] etherwarp chain: {} was not paid for (mana) - carrying on from here", nodeTag(head.node()));
        } else {
            plainMissed();
            if (answered != null && head.sentAt() == answered.sentAt()) {
                int uses = answeredRun;
                for (InFlight f : inFlight) {
                    if (f.sentAt() == head.sentAt()) uses++;
                }
                com.killer560.hub.zpew.ZeroPingEtherwarp.partialGrant(uses);
            }
            ServerCorrections.reportEvent("Auto Routes", String.format(Locale.US, "etherwarp chain: %s never landed (%d ticks) - "
                    + "carrying on from here", nodeTag(head.node()), warpAge(head)));
        }
        if (ran) {
            chainRefusedAt = execTicks;
        }
        List<InFlight> late = ran ? List.of() : List.copyOf(inFlight);
        clearZeroPing("a warp in flight never landed");
        chainBroken(client, player, head);
        lateWarps.addAll(late);
    }

    /** On the block of {@code landing}, not only near it; a slab or a carpet may put him a little higher or lower. */
    private static boolean onTile(Vec3 pos, Vec3 landing) {
        return Math.hypot(pos.x - landing.x, pos.z - landing.z) <= 0.3 && Math.abs(pos.y - landing.y) <= 0.6;
    }

    private static boolean landed(LocalPlayer player, Vec3 landing) {
        Vec3 pos = player.position();
        if (landing != null) {
            if (pos.distanceTo(landing) > LANDING_TOLERANCE) {
                return false;
            }
            boolean moved = actionOrigin == null || pos.distanceTo(actionOrigin) > 0.5;
            boolean originWasLanding = actionOrigin != null && actionOrigin.distanceTo(landing) <= 0.5;
            if (!teleportPacketSeen && !moved && originWasLanding) {
                expectStillAnswer();
            }
            return teleportPacketSeen || moved || originWasLanding;
        }
        return actionOrigin != null && pos.distanceTo(actionOrigin) > 3.0;
    }

    /** A teleport node just finished: arm the arrival re-fire, but only on a path-less route and only when the server's
     *  position packet proved the teleport - a landing judged from the client's own position alone never re-fires. */
    private static void noteLanding(RouteNode node) {
        landedFrom = route != null && route.path().isEmpty() && teleportPacketSeen ? node : null;
    }

    private static String fmt(Vec3 v) {
        return v == null ? "null" : String.format(Locale.US, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z);
    }

    /** After a teleport the player is somewhere past the node's sample: continue from the nearest one there. */
    private static void rejoinPathAfterTeleport(LocalPlayer player, RouteNode node) {
        RoutePath path = route.path();
        if (path.isEmpty()) {
            return;
        }
        Vec3 rel = RouteCoords.toRelative(frame, player.position());
        int from = Math.max(cursor, node.pathIndex);
        cursor = Math.max(cursor, path.nearest(from, from + SEEK_WINDOW * 2, rel.x, rel.y, rel.z));
        bestTargetDistance = Double.MAX_VALUE;
        noProgressTicks = 0;
    }

    /** The block a superboom or empty-hand click lands on: the live crosshair in legit mode (the camera was turned), the recorded
     *  look direction in obvious mode. */
    private static BlockHitResult blockInSight(Minecraft client, LocalPlayer player, RouteNode node, double reach) {
        if (AutoRoutesConfig.getInstance().isLegitMode()) {
            HitResult hit = player.pick(reach, 1f, false);
            return hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK ? b : null;
        }
        Vec3 eye = player.getEyePosition();
        Vec3 look = TeleportUtils.getLook(RouteCoords.toRealYaw(frame, node.yaw), node.pitch).scale(reach);
        HitResult hit = client.level.clip(new ClipContext(eye, eye.add(look), ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE, player));
        return hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK ? b : null;
    }

    /** {charges, maximum} of the tracked count ({@code dungeonbreaker/BreakerCharges}), or null when the stack is not a
     *  breaker or its lore has no "Charges: N/M" line. */
    private static int[] breakerCharges(ItemStack stack) {
        int c = com.killer560.hub.dungeonbreaker.BreakerCharges.charges(stack);
        return com.killer560.hub.dungeonbreaker.BreakerCharges.hasCharges(stack)
                ? new int[]{c, com.killer560.hub.dungeonbreaker.BreakerCharges.max()} : null;
    }
}
