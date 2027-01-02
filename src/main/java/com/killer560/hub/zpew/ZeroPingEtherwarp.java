package com.killer560.hub.zpew;

import com.killer560.hub.compat.McPackets;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.pathfinding.MoveHooks;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.RightClick;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Zero Ping Etherwarp (both builds since 2026-10-26, being camera only; killer560, 2026-10-25: "0 ping etherwarping", and "I want 0 ping etherwarp to
 * work with multiple etherwarps per tick"). The moment an etherwarp is SENT, the camera is drawn from where it will land,
 * instead of waiting a round trip for the server's teleport. The 1.21 "Zpew" works the same way, camera only.
 *
 * <p><b>Purely visual.</b> Nothing here writes his position, velocity or rotation, and nothing is sent: the player stays
 * where the server has him until the server's own position packet moves him there (the mod's rule: never setPos). The
 * only write is the camera position at the end of {@code Camera.alignWithEntity} ({@code mixin/ZpewCameraMixin}), in
 * first person. Aiming is unaffected by where the camera is drawn (rotation is the same everywhere), and the server
 * casts the next warp from where it has already put him, so a warp aimed from the predicted landing lands where the
 * prediction says - which is what makes chaining work at zero ping.
 *
 * <p><b>Prediction.</b> Every {@code ServerboundUseItemPacket} with an etherwarp item (ethermerge or Etherwarp Conduit)
 * while the server has him sneaking (the last input packet sent) is predicted with the same voxel walk Auto Routes aims
 * with ({@link TeleportUtils#getEtherPos}), from the sneaking eye along the packet's own rotation, 57 + tuners blocks.
 * A use sent while earlier ones are still pending - in a later tick or the same one - is cast from the last pending
 * landing (Chain From Prediction). A use with no landing predicts nothing, and neither does the use half of a right click
 * on a block that takes the click (a chest, a lever: {@link RightClick#takenByBlock}): the server answers with the
 * block and no warp, so the camera would sit on a landing that never comes until the timeout.
 *
 * <p><b>The server's answer.</b> Each server position packet is matched against the oldest pending prediction: within
 * {@link #MATCH_BLOCKS} it is a hit (logged with the error and the round trip), and so is the standing-eye landing of a
 * use sent right after the sneak ({@link #STANDING_EYE}); a hit that is not exactly the predicted landing casts the rest
 * of the chain again from where he really is. Anything else is a miss or a correction, and every pending prediction is
 * dropped - the camera is where he really is on the next frame. The server also acks every use, after the teleport the use
 * made, so a warp whose ack came with no teleport was refused: a tick later it is dropped and the warps behind it are cast
 * again without it ({@link #dropRefused}). A use the server never acks ends at the timeout.
 *
 * <p><b>Works For</b> (2026-10-27): every sender of an etherwarp marks its use with {@link #sending} around the send, and
 * a use is predicted only when its {@link ZpewSource.Group}'s switch is on (an unmarked use is {@link ZpewSource#MANUAL};
 * AP3's are never predicted). The master switch still turns all of it off.
 *
 * <p>Everything is logged while it is on (logger killer560smod-zpew): every use seen and why it was or was not predicted, every
 * prediction, every server answer with its error and latency, every drop.
 */
public final class ZeroPingEtherwarp {

    private static final Logger LOGGER = ModLog.get("killer560smod-zpew");

    /** A server teleport within this of the predicted landing is the warp we predicted. */
    public static final double MATCH_BLOCKS = 1.0;

    /** {@code seq}: the use's block sequence, which the server acks. {@code feet}: where the server had him when it went out.
     *  {@code camera}: Zero Ping Etherwarp draws from it. A prediction without it is kept only so Multi Warps can cast its
     *  extra warps from the landing before (Zero Ping Etherwarp off, or not working for that source). */
    private record Prediction(int seq, long sentMs, long sentTick, Vec3 feet, Vec3 landing, boolean plain, float yaw, float pitch,
                              ZpewSource source, boolean camera, double range, Vec3 standing) {
    }

    /**
     * The eye Hypixel casts a warp from when the sneak reached it in the same server tick as the use: the standing 1.62.
     * Its etherwarp is armed by the shift input at once, but the ray starts at the server's POSE eye, which crouches only
     * on its next player tick. His 26.3 logs (11-15..11-22): with the sneak sent the tick before the use, 13 of 60 warps
     * landed one block further along the look, and the standing eye lands exactly there in every flat-floor case (21 of 21);
     * with the sneak older, about 1 in 100. {@code standing} in a {@link Prediction} is that landing when it differs.
     */
    static final double STANDING_EYE = 1.62;
    /** Client tick whose input packet first carried the sneak (the shift going down on the wire). */
    private static long sneakSentTick = Long.MIN_VALUE / 2;
    /** The server has shown him crouched since that sneak went out. */
    private static boolean crouchHeard;
    /** Client ticks a sneak counts as unheard at most: a server that never sends him his own pose. */
    private static final int UNHEARD_TICKS = 10;

    /**
     * The sneak went out this client tick or the one before, so a warp sent now may be cast from {@link #STANDING_EYE}.
     * The senders (Auto Clear, Auto Secret, Pathfinding) aim so both eyes land on the planned block while this holds
     * ({@code RightClick.aimForBothEyes}); tracked whether or not Zero Ping Etherwarp is on.
     */
    public static boolean sneakFresh() {
        return sneakFresh(1);
    }

    /** The sneak went out within {@code ticks} client ticks. */
    public static boolean sneakFresh(int ticks) {
        return clientTick - sneakSentTick <= ticks;
    }

    /**
     * A warp sent now may still be cast from {@link #STANDING_EYE}: the sneak is two ticks old or less, or older with the server not yet
     * showing him crouched (it stalled, and hears sneak and use in one tick). Only for moving the look, never for waiting.
     */
    public static boolean sneakUnheard() {
        return sneakFresh(2) || !crouchHeard && sneakFresh(UNHEARD_TICKS);
    }

    /** {@code mixin/ZpewPositionMixin}: the server's own word on his pose. */
    public static void onServerPose(boolean crouching) {
        if (crouching) {
            crouchHeard = true;
        }
    }

    private static boolean shiftSent;
    private static long standingHits;
    private static long rebased;

    /** The sender marking the use packets it sends right now (render thread only), or null: the player's own click. */
    private static ZpewSource current;
    /** Per source: uses seen with an etherwarp item, predictions made, server hits, and uses skipped by Works For. */
    private static final long[] SEEN = new long[ZpewSource.values().length];
    private static final long[] PREDICTED = new long[ZpewSource.values().length];
    private static final long[] HIT = new long[ZpewSource.values().length];
    private static final long[] SKIPPED = new long[ZpewSource.values().length];

    private static final ArrayDeque<Prediction> PENDING = new ArrayDeque<>();
    private static long clientTick;

    /** The newest use the server acked, and what that was at {@link #expire}'s last look at it. */
    private static int acked = -1;
    private static int ackedBefore = -1;
    private static long ackLookMs;
    /** Where the last warp that landed put him, and the client tick it came: a warp sent before it is cast from there. */
    private static Vec3 landed;
    private static long landedTick;

    /** The landing a server packet was just matched to, so Smooth Teleport (whose hook may run first or after) can ask. */
    private static volatile Vec3 lastMatchedLanding;
    private static volatile long lastMatchedNanos;

    // counters, for the testkit and the log
    private static long usesSeen;
    private static long predictions;
    private static long hits;
    private static long misses;
    private static long timeouts;
    private static long refused;
    private static long noLanding;
    private static long takenByBlock;
    private static long cameraFrames;
    private static double lastErrorBlocks = -1;
    private static long lastLatencyMs = -1;
    private static int maxChained;

    /** The "Tick Split fell back" chat line was said and no covered split tick has run since (once per stretch, not per warp). */
    private static boolean fallbackSaid;
    private static long fallbackLines;
    /** Etherwarp uses seen in the current client tick, and the most ever seen in one tick. */
    private static long usesTick = -1;
    private static int usesThisTick;
    private static int maxUsesInOneTick;

    private ZeroPingEtherwarp() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            clientTick++;
            expire();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            fallbackSaid = false;
            ceiling = Integer.MAX_VALUE;
            cleanBursts = 0;
            shiftSent = false;
            synchronized (PENDING) {
                PENDING.clear();
            }
        });
    }

    private static boolean on() {
        // Cheat-only since 2026-11-02: a legit jar folds every path behind this to nothing.
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && ZeroPingEtherwarpConfig.getInstance().isActiveHere();
    }

    /** Uses are watched at all: Zero Ping Etherwarp is on here, or Multi Warps is (which works without it, zpewunify-1111). */
    private static boolean tracks() {
        return on() || com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && ZeroPingEtherwarpConfig.getInstance().isMultiWarps();
    }

    /**
     * Marks every use packet sent until {@link #done} as {@code source}'s. Call it around the send, in a try/finally:
     * {@code ZpewSource prev = ZeroPingEtherwarp.sending(ZpewSource.AUTO_ROUTES); try { ...send... } finally {
     * ZeroPingEtherwarp.done(prev); }}. Nests (the previous marker comes back).
     */
    public static ZpewSource sending(ZpewSource source) {
        ZpewSource prev = current;
        current = source;
        RightClick.warpSend = source != null;
        return prev;
    }

    public static void done(ZpewSource previous) { sending(previous); }


    /** {@code mixin/ZpewSendMixin}: every packet this client makes, read-only, render thread. */
    public static void onPacketSent(Packet<?> packet) {
        if (packet instanceof net.minecraft.network.protocol.game.ServerboundPlayerInputPacket in) {
            if (in.input().shift() && !shiftSent) {
                sneakSentTick = clientTick;
                crouchHeard = false;
            }
            shiftSent = in.input().shift();
            return;
        }
        if (!tracks()) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || !mc.isSameThread()) return;
        if (packet instanceof ServerboundUseItemOnPacket useOn) {
            ItemStack held = player.getItemInHand(McPackets.useItemOnHand(useOn));
            if (on() && etherwarpRange(held) > 0) {
                BlockPos at = McPackets.useItemOnHitResult(useOn).getBlockPos();
                LOGGER.info("[ZPEW] use-on-block {} with an etherwarp item (not predicted: {})", at.toShortString(),
                        RightClick.takesClick(mc.level, at) ? "the block takes the click, so the use that follows is not either"
                                : "the use packet that follows is");
            }
            return;
        }
        if (!(packet instanceof ServerboundUseItemPacket use)) return;
        ItemStack held = player.getItemInHand(McPackets.useItemHand(use));
        double range = etherwarpRange(held);
        if (range <= 0) return;
        usesSeen++;
        if (usesTick != clientTick) {
            usesTick = clientTick;
            usesThisTick = 0;
        }
        usesThisTick++;
        maxUsesInOneTick = Math.max(maxUsesInOneTick, usesThisTick);
        ZpewSource source = current == null ? ZpewSource.MANUAL : current;
        SEEN[source.ordinal()]++;
        ZeroPingEtherwarpConfig zc = ZeroPingEtherwarpConfig.getInstance();
        boolean poor = on() && zc.isManaGate()
                && !affordable(MoveHooks.mana.now(), MoveHooks.mana.barSaysShort(),
                        MoveHooks.mana.cost(held), pending());
        boolean camera = on() && zc.worksFor(source) && !poor;
        if (!camera) {
            SKIPPED[source.ordinal()]++;
            if (on()) {
                LOGGER.info("[ZPEW] etherwarp use by {} - not predicted ({})", source.label(), source.group() == null
                        ? "no Works For switch covers it" : poor ? "Mana Gate: not enough mana left"
                        : "Works For: " + source.group().label() + " is off");
            }
            return;
        }
        // A trip's own short hop goes without sneak on purpose: the warp behind it is cast from its landing.
        boolean plain = !player.getLastSentInput().shift();
        if (plain && source.group() == ZpewSource.Group.MANUAL) {
            LOGGER.info("[ZPEW] etherwarp item used without the server having sneak (Instant Transmission) - not predicted");
            return;
        }
        if (RightClick.takenByBlock(player, use)) {
            takenByBlock++;
            LOGGER.info("[ZPEW] etherwarp use by {} - not predicted (its right click went to a block that takes the click: "
                    + "no warp comes of it)", source.label());
            return;
        }
        Prediction last;
        synchronized (PENDING) {
            last = PENDING.peekLast();
        }
        boolean chained = last != null && ZeroPingEtherwarpConfig.getInstance().isChain();
        Vec3 from = chained ? last.landing() : player.position();
        float[] look = RightClick.castLook(use, from);
        float yaw = look[0];
        float pitch = Mth.clamp(look[1], -90f, 90f);
        Vec3 landing = landingFrom(from, plain ? STANDING_EYE : TeleportUtils.eyeHeight(true), yaw, pitch, range, plain);
        if (landing == null) {
            noLanding++;
            LOGGER.info(String.format(Locale.ROOT, "[ZPEW] use from %s%s yaw %.2f pitch %.2f range %.0f: no landing - not predicted",
                    fmt(from), chained ? " (chained)" : "", Mth.wrapDegrees(yaw), pitch, range));
            return;
        }
        // A sneak sent the tick before (or this tick): the server may still cast from the standing eye (STANDING_EYE).
        Vec3 standing = null;
        if (!plain && !chained && sneakFresh()) {
            standing = landingFrom(from, STANDING_EYE, yaw, pitch, range, false);
            standing = landing.equals(standing) ? null : standing;
        }
        int seq = McPackets.useItemSequence(use);
        if (seq <= acked) {
            acked = ackedBefore = -1; // a new world counts its uses from 1 again
        }
        int depth;
        synchronized (PENDING) {
            PENDING.addLast(new Prediction(seq, System.currentTimeMillis(), clientTick, player.position(), landing, plain, yaw, pitch,
                    source, camera, range, standing));
            depth = PENDING.size();
        }
        predictions++;
        if (camera) {
            PREDICTED[source.ordinal()]++;
        }
        maxChained = Math.max(maxChained, depth);
        LOGGER.info(String.format(Locale.ROOT, "[ZPEW] predicted #%d (%s%s): from %s%s yaw %.2f pitch %.2f -> %s, land %s "
                        + "(%.1f blocks)%s; %d pending, tick %d", predictions, source.label(), camera ? "" : ", no camera", fmt(from), chained ? " (chained)" : "",
                Mth.wrapDegrees(yaw), pitch, plain ? "plain teleport" : "etherwarp", fmt(landing), from.distanceTo(landing),
                standing == null ? "" : ", standing eye " + fmt(standing), depth, clientTick));
    }

    /** Mana Gate: whether {@code mana} (-1 = no figure seen yet) pays {@code cost} (0 = no lore cost) once more behind {@code pending} unanswered warps. */
    static boolean affordable(long mana, boolean barSaysShort, long cost, int pending) {
        return !barSaysShort && (mana < 0 || mana >= (cost > 0 ? cost : MoveHooks.AOTV_MANA) * (pending + 1L));
    }

    /** Camera Delay: the view stays on the player until {@code delayMs} after the (last) use. */
    static boolean cameraHeld(long sentMs, long nowMs, int delayMs) {
        return delayMs > 0 && nowMs - sentMs < delayMs;
    }

    /** How many warps an automated chain may send in one real tick: Blink Charge's covered bank (real time, no GrimAC Timer), else 1. */
    public static int chainMax() {
        int bank = Activities.isRunning("blinkcharge") && com.killer560.hub.blink.BlinkCharge.shotCovered()
                ? com.killer560.hub.blink.BlinkCharge.banked() : 0;
        return burstCap(Math.max(1, bank));
    }

    /** Width ceiling: a partial grant backs it off one, 6 clean full-width bursts bring one back (it only trims bursts the server refused). */
    private static int ceiling = Integer.MAX_VALUE;
    private static int cleanBursts;

    public static int burstCap(int cap) { return Math.min(cap, ceiling); }

    /** {@code sent} warps left in one tick and the server answered fewer. */
    public static void partialGrant(int sent) {
        ceiling = Math.max(2, Math.min(ceiling, sent) - 1);
        cleanBursts = 0;
    }

    /** A burst of {@code width} warps was answered in full. */
    public static void cleanBurst(int width) {
        if (ceiling == Integer.MAX_VALUE || width < ceiling || ++cleanBursts < 6) return;
        cleanBursts = 0;
        if (++ceiling >= ZeroPingEtherwarpConfig.MAX_WARPS_PER_TICK) ceiling = Integer.MAX_VALUE;
    }

    public static int ceiling() { return ceiling; }

    /** A covered split tick ran: the next fallback is news again. */
    public static void splitRan() { fallbackSaid = false; }

    /** {@code what} went without a covered Blink Charge bank: one log line says why (never a tick without the bank:
     *  GrimAC Timer). */
    public static void splitFellBack(String what) {
        if (fallbackSaid || !com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) return;
        fallbackSaid = true;
        fallbackLines++;
        com.killer560.hub.util.ModChat.log("ZPEW", com.killer560.hub.util.ModChat.text("Multi Warps needs Blink Charge on "
                + "with a covered bank, " + what + " went without it (one warp per tick, or at one look)."));
    }

    private static ZpewSource singleSource;
    private static String singleWhy;
    private static long singleTick = Long.MIN_VALUE / 2;
    /** Chain log lines written (testkit). */
    public static long chainSentLines;
    public static long chainSingleLines;
    public static String lastChainSingleWhy;

    /** Multi Warps sent a chain in one tick: one log line (never chat, never behind Blink's Debug Log). */
    public static void chainSent(ZpewSource source, int warps, int bankBefore) {
        chainSentLines++;
        singleSource = null;
        com.killer560.hub.util.ModChat.log("ZPEW", com.killer560.hub.util.ModChat.text("Multi Warps: " + source.label()
                + " chain, " + warps + " warp(s) sent in one tick (Blink Charge bank " + bankBefore + " -> "
                + com.killer560.hub.blink.BlinkCharge.banked() + ")"));
    }

    /**
     * A chain was wanted but has no covered Blink Charge bank, so it goes one warp a tick: one log line with the reason per
     * chain (again only after 2 s without one, or when the source or the reason changes). Called every tick the chain waits.
     */
    public static void chainWentSingle(ZpewSource source) {
        String why = com.killer560.hub.blink.BlinkCharge.noBankReason();
        boolean news = source != singleSource || !why.equals(singleWhy) || clientTick - singleTick > 40;
        singleTick = clientTick;
        if (!news) return;
        singleSource = source;
        singleWhy = why;
        lastChainSingleWhy = why;
        chainSingleLines++;
        com.killer560.hub.util.ModChat.log("ZPEW", com.killer560.hub.util.ModChat.text("Multi Warps: " + source.label()
                + " chain went one warp a tick: " + why));
    }


    /** 57 + tuners for an etherwarp-capable item, 0 for anything else. */
    static double etherwarpRange(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return 0;
        }
        CompoundTag tag = com.killer560.hub.util.ItemNbt.view(data);
        String id = tag.getStringOr("id", "");
        if (tag.getIntOr("ethermerge", 0) != 1 && !"ETHERWARP_CONDUIT".equals(id)) return 0;
        int tuners = Math.max(0, Math.min(4, tag.getIntOr("tuned_transmission", 0)));
        return 57 + tuners;
    }


    /**
     * {@code mixin/ZpewPositionMixin}: the server has run every use up to {@code seq}. Not on p3sim: what answers for a 1.8
     * server may ack a use before the server has run it.
     */
    public static void onAck(int seq) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || pending() == 0
                || com.killer560.hub.fastleap.Floor7Tracker.isOnP3Sim()) return;
        acked = Math.max(acked, seq);
    }

    /**
     * Holds PENDING. Drops the warps acked up to {@code heard} (their teleport would have come before the ack) and casts
     * the rest again from where the server had him. Only the camera is put right: nothing is sent and he is not moved.
     */
    private static void dropRefused(int heard) {
        Prediction head = PENDING.peekFirst();
        if (head == null || head.seq() > heard) return;
        int n = 0;
        Prediction next = head;
        for (; next != null && next.seq() <= heard; next = PENDING.peekFirst()) {
            PENDING.removeFirst();
            n++;
        }
        refused += n;
        String again = next == null ? ", camera back on him"
                : rebase(landedTick > next.sentTick() ? landed : next.feet(), false, -1);
        LOGGER.info("[ZPEW] the server answered the use predicted to land at {} with no teleport ({} ms after it) - {} "
                + "prediction(s) dropped{}", fmt(head.landing()), System.currentTimeMillis() - head.sentMs(), n, again);
    }

    /** This teleport is the warp predicted: its landing, or the standing eye's. */
    private static boolean lands(Prediction p, Vec3 to) {
        return to != null && (p.landing().distanceTo(to) <= MATCH_BLOCKS
                || p.standing() != null && p.standing().distanceTo(to) <= 0.01);
    }

    /** Holds PENDING. The warp a server teleport answers: the oldest one, past those already acked that it does not fit. */
    private static Prediction answeredBy(Vec3 to) {
        Prediction head;
        while ((head = PENDING.peekFirst()) != null && head.seq() <= acked && !lands(head, to)) {
            dropRefused(head.seq());
        }
        return head;
    }

    /** {@code mixin/ZpewPositionMixin}: a server position packet, render thread, before vanilla applies it. */
    public static void onServerPosition(Vec3 from, Vec3 to) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) return;
        Prediction head;
        int left;
        synchronized (PENDING) {
            head = answeredBy(to);
            if (head == null) return;
            double err = to == null ? Double.MAX_VALUE : head.landing().distanceTo(to);
            boolean standing = err > 0.01 && head.standing() != null && head.standing().distanceTo(to) <= 0.01;
            long latency = System.currentTimeMillis() - head.sentMs();
            if (lands(head, to)) {
                PENDING.removeFirst();
                landed = to;
                landedTick = clientTick;
                hits++;
                HIT[head.source().ordinal()]++;
                lastErrorBlocks = standing ? 0 : err;
                lastLatencyMs = latency;
                if (head.camera()) { // only a camera warp is Smooth Teleport's to skip (claims)
                    lastMatchedLanding = to;
                    lastMatchedNanos = System.nanoTime();
                }
                if (standing) {
                    standingHits++;
                }
                // Not where predicted (the standing eye, or a neighbor within MATCH_BLOCKS): the server casts every later
                // warp from where it really put him, so the rest of the chain is cast again from there.
                String again = err > 0.01 && !PENDING.isEmpty() ? rebase(to, standing, head.sentTick()) : "";
                left = PENDING.size();
                LOGGER.info(String.format(Locale.ROOT, "[ZPEW] server landed him at %s, predicted %s: hit%s, %.3f blocks off, "
                        + "%d ms after the use, %d tick(s); %d still pending%s", fmt(to), fmt(head.landing()),
                        standing ? " (standing eye)" : "", err, latency, clientTick - head.sentTick(), left, again));
                return;
            }
            misses++;
            int dropped = PENDING.size();
            PENDING.clear();
            LOGGER.warn(String.format(Locale.ROOT, "[ZPEW] server put him at %s, predicted %s (%.2f blocks off, %d ms after the "
                            + "use): not the warp we predicted - %d prediction(s) dropped, camera back on him",
                    to == null ? "-" : fmt(to), fmt(head.landing()), err == Double.MAX_VALUE ? -1 : err, latency, dropped));
        }
    }

    /**
     * Casts every warp still pending again, in order, from {@code at} (where the server really put him), each with its own
     * look and range. Those sent in the matched warp's tick ({@code tick}) reach the server in its tick too, so after a
     * standing-eye hit they are cast from the standing eye as well. One with no landing drops it and the rest. Holds PENDING.
     */
    private static String rebase(Vec3 at, boolean standing, long tick) {
        Prediction[] rest = PENDING.toArray(new Prediction[0]);
        PENDING.clear();
        Vec3 from = at;
        for (Prediction p : rest) {
            double eye = p.plain() || standing && p.sentTick() == tick ? STANDING_EYE : TeleportUtils.eyeHeight(true);
            Vec3 landing = landingFrom(from, eye, p.yaw(), p.pitch(), p.range(), p.plain());
            if (landing == null) {
                return String.format(Locale.ROOT, "; %d recast from %s, then %d dropped (no landing)", PENDING.size(),
                        fmt(at), rest.length - PENDING.size());
            }
            PENDING.addLast(new Prediction(p.seq(), p.sentMs(), p.sentTick(), p.feet(), landing, p.plain(), p.yaw(), p.pitch(), p.source(),
                    p.camera(), p.range(), null));
            from = landing;
        }
        rebased += rest.length;
        return " (recast from " + fmt(at) + ", now ending at " + fmt(from) + ")";
    }

    /** Where a use from {@code feet} lands him: an etherwarp, or the plain teleport 49 blocks shorter; null for nowhere. */
    private static Vec3 landingFrom(Vec3 feet, double eye, float yaw, float pitch, double range, boolean plain) {
        if (plain) {
            return com.killer560.hub.dungeon.DashModel.plainLanding(Minecraft.getInstance().level, feet, eye,
                    TeleportUtils.getLook(yaw, pitch), range - 49.0);
        }
        TeleportUtils.RaycastResult shot = cast(feet, eye, yaw, pitch, range);
        return shot == null ? null : landingOn(shot.pos());
    }

    /** The etherwarp from {@code feet} at {@code eye} along a look, or null when it lands nowhere. */
    private static TeleportUtils.RaycastResult cast(Vec3 feet, double eye, float yaw, float pitch, double range) {
        TeleportUtils.RaycastResult shot = TeleportUtils.getEtherPos(new Vec3(feet.x, feet.y + eye, feet.z), yaw, pitch, range);
        return shot == null || !shot.succeeded() || shot.pos() == null ? null : shot;
    }

    /** Where the server puts his feet for a warp onto {@code block}. */
    private static Vec3 landingOn(BlockPos block) {
        double standY = TeleportUtils.standYOn(Minecraft.getInstance().level, block);
        return new Vec3(block.getX() + 0.5, standY + 0.05, block.getZ() + 0.5);
    }

    /** True when this server teleport is (or was just) a predicted warp, so Smooth Teleport does not glide it. */
    public static boolean claims(Vec3 to) {
        if (!on() || to == null) return false;
        synchronized (PENDING) {
            Prediction head = answeredBy(to);
            if (head != null && head.camera() && lands(head, to)) return true;
        }
        Vec3 m = lastMatchedLanding;
        return m != null && System.nanoTime() - lastMatchedNanos < 200_000_000L && m.distanceTo(to) <= 0.01;
    }

    private static void expire() {
        long now = System.currentTimeMillis();
        int timeout = ZeroPingEtherwarpConfig.getInstance().getTimeoutMs();
        synchronized (PENDING) {
            // An ack counts from the second look on, so a teleport right behind it is still that warp's. Ticks caught up
            // inside one frame are one look: no packet comes in between them.
            if (now - ackLookMs >= 40) {
                dropRefused(ackedBefore);
                ackedBefore = acked;
                ackLookMs = now;
            }
            Prediction head = PENDING.peekFirst();
            if (head != null && (now - head.sentMs() > timeout || !tracks())) {
                int dropped = PENDING.size();
                PENDING.clear();
                if (tracks()) {
                    timeouts++;
                    LOGGER.warn("[ZPEW] no teleport {} ms after the use predicted to land at {} - {} prediction(s) dropped, "
                            + "camera back on him", now - head.sentMs(), fmt(head.landing()), dropped);
                }
            }
        }
    }

    // ---- the camera (render thread, every frame) --------------------------------------------------------------

    /** {@code mixin/ZpewCameraMixin}: where to draw from this frame, or {@code vanilla} when nothing is pending. */
    public static Vec3 cameraPosition(Entity cameraEntity, boolean detached, Vec3 vanilla, float partialTicks) {
        if (!on() || detached) return vanilla;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || cameraEntity != player) return vanilla;
        Prediction last;
        synchronized (PENDING) {
            last = PENDING.peekLast();
        }
        if (last == null || !last.camera()) return vanilla;
        if (cameraHeld(last.sentMs(), System.currentTimeMillis(), ZeroPingEtherwarpConfig.getInstance().getCameraDelayMs())) {
            return vanilla;
        }
        cameraFrames++;
        // The eye at the predicted landing, at the eye height vanilla's camera draws this frame: it glides between sneaking
        // and standing, so the pose's instant height would jump on uncrouch and again when the warp lands.
        Vec3 landing = last.landing();
        return new Vec3(landing.x, landing.y + vanilla.y - player.getPosition(partialTicks).y, landing.z);
    }

    /** Show Player At Landing ({@code mixin/ZpewModelMixin}, render thread): where to draw the own model, or null. */
    public static Vec3 modelLanding() {
        if (!on() || !ZeroPingEtherwarpConfig.getInstance().isShowPlayerAtLanding()) return null;
        synchronized (PENDING) {
            Prediction last = PENDING.peekLast();
            return last == null || !last.camera() ? null : last.landing();
        }
    }

    /** Where the player will be once every pending warp lands, or null with nothing pending (for the overlay). */
    public static Vec3 predictedFeet() {
        if (!on() || !ZeroPingEtherwarpConfig.getInstance().isOverlayFromPrediction()) return null;
        synchronized (PENDING) {
            Prediction last = PENDING.peekLast();
            return last == null || !last.camera() ? null : last.landing();
        }
    }


    public static int pending() {
        synchronized (PENDING) {
            return PENDING.size();
        }
    }

    public static long usesSeen() { return usesSeen; }

    public static long predictions() { return predictions; }

    public static long hits() { return hits; }

    public static long misses() { return misses; }

    public static long timeouts() { return timeouts; }

    /** Warps the server answered with no teleport, dropped before Give Up After. */
    public static long refused() { return refused; }

    public static long noLanding() { return noLanding; }

    /** Etherwarp uses not predicted because their right click went to a block that takes it. */
    public static long takenByBlock() { return takenByBlock; }

    public static long cameraFrames() { return cameraFrames; }

    public static double lastErrorBlocks() { return lastErrorBlocks; }

    public static long lastLatencyMs() { return lastLatencyMs; }

    /** Per-source counters by {@link ZpewSource} name, for the testkit: uses seen, predicted, hit, skipped by Works For. */
    public static long seenBy(String source) { return SEEN[ZpewSource.valueOf(source).ordinal()]; }

    public static long predictedBy(String source) { return PREDICTED[ZpewSource.valueOf(source).ordinal()]; }

    public static long hitsBy(String source) { return HIT[ZpewSource.valueOf(source).ordinal()]; }

    public static long skippedBy(String source) { return SKIPPED[ZpewSource.valueOf(source).ordinal()]; }

    public static int maxChained() { return maxChained; }

    /** Server landings that matched the standing-eye cast, and pending warps cast again from a real landing (testkit). */
    public static long standingHits() { return standingHits; }

    public static long rebased() { return rebased; }


    public static int maxUsesInOneTick() { return maxUsesInOneTick; }







    private static String fmt(Vec3 v) { return String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z); }
}
