package com.killer560.hub.zpew;

import com.killer560.hub.compat.McPackets;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.pathfinding.MoveHooks;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.RightClick;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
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
 * dropped - the camera is where he really is on the next frame. A prediction with no answer after the timeout is dropped
 * the same way.
 *
 * <p><b>Works For</b> (2026-10-27): every sender of an etherwarp marks its use with {@link #sending} around the send, and
 * a use is predicted only when its {@link ZpewSource.Group}'s switch is on (an unmarked use is {@link ZpewSource#MANUAL};
 * AP3's are never predicted). The master switch still turns all of it off.
 *
 * <p><b>Warps Per Tick</b> (cheat build only, 2026-10-27; killer560: "did you find a way to get multiple ether warps done in a
 * single tick?"): the one thing here that SENDS. Part of Multi Warps, which works with the camera off (zpewunify-1111):
 * then each use is still cast here, without moving the camera, so the extras chain from it. With it above 1, each of his own predicted warps (right click or Left
 * Click Etherwarp) is followed in the same tick by N - 1 more use packets at the same look, each cast by the server from
 * the last one's landing ({@link #flushExtraWarps}). Default 1: nothing extra, and in a legit build always 1.
 *
 * <p>Everything is logged (logger killer560smod-zpew): every use seen and why it was or was not predicted, every
 * prediction, every server answer with its error and latency, every drop.
 */
public final class ZeroPingEtherwarp {

    private static final Logger LOGGER = ModLog.get("killer560smod-zpew");

    /** A server teleport within this of the predicted landing is the warp we predicted. */
    public static final double MATCH_BLOCKS = 1.0;

    /** {@code camera}: Zero Ping Etherwarp draws from it. A prediction without it is kept only so Multi Warps can cast its
     *  extra warps from the landing before (Zero Ping Etherwarp off, or not working for that source). */
    private record Prediction(long sentMs, long sentTick, Vec3 from, Vec3 landing, BlockPos block, float yaw, float pitch,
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

    /** The landing a server packet was just matched to, so Smooth Teleport (whose hook may run first or after) can ask. */
    private static volatile Vec3 lastMatchedLanding;
    private static volatile long lastMatchedNanos;

    // counters, for the testkit and the log
    private static long usesSeen;
    private static long predictions;
    private static long hits;
    private static long misses;
    private static long timeouts;
    private static long noLanding;
    private static long takenByBlock;
    private static long cameraFrames;
    private static double lastErrorBlocks = -1;
    private static long lastLatencyMs = -1;
    private static int maxChained;

    // ---- Warps Per Tick (cheat build) ----
    /** Extra warps the last predicted use of his owes, sent when its {@code useItem} returns (same tick only). */
    private static int owed;
    private static InteractionHand owedHand;
    private static float owedYaw;
    private static float owedPitch;
    private static long owedTick = -1;
    /** True while {@link #flushExtraWarps} sends: the tap chains them from the last landing and owes nothing for them. */
    private static boolean extraSending;
    /** True inside {@code Minecraft.startUseItem} (ZpewStartUseMixin): his click's extras wait for its end. */
    public static boolean inClick;
    /** The client tick whose extras left a use_item open (its tick end is the real tick's own). */
    private static long openUseTick = -1;
    /** His clicks held back a tick by {@link #beforeClick}, and true while {@link #replayClicks} sends them. */
    private static int deferredClicks;
    private static boolean replaying;
    private static long extraSent;
    private static long extraStopped;
    /** Tick Split bursts whose bank ran out, so the rest went as Burst (testkit). */
    private static long splitShort;
    /** The "Tick Split fell back" chat line was said and no covered split tick has run since (once per stretch, not per warp). */
    private static boolean fallbackSaid;
    private static long fallbackLines;
    /** Etherwarp uses seen in the current client tick, and the most ever seen in one tick. */
    private static long usesTick = -1;
    private static int usesThisTick;
    private static int maxUsesInOneTick;

    // ---- Aimed Warps (cheat build) ----
    /** A press of the use key waiting for this tick, with the look he had when it was pressed. */
    private record ClickLook(float yaw, float pitch) {
    }
    /** One per waiting press of the use key (its clickCount), oldest first. Render thread. */
    private static final java.util.ArrayList<ClickLook> CLICKS = new java.util.ArrayList<>();
    /** The body turns of a burst, the camera held still meanwhile (one owner, like Auto Routes' own). */
    private static final com.killer560.hub.util.BodyAim BODY = new com.killer560.hub.util.BodyAim(() -> {
    });
    private static long aimedBursts;
    private static long aimedWarpsSent;
    private static long aimedDropped;
    private static long aimedUnfunded;
    private static int lastAimedBurst;

    private ZeroPingEtherwarp() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) return;
            try {
                BODY.tick(client.player, false);
                replayClicks(client);
                pollClicks();
                aimedPending(client);
                if (pendingLooks == null) {
                    aimedBurst(client);
                }
            } catch (RuntimeException e) {
                LOGGER.error("[ZPEW] Aimed Warps threw - the clicks go to vanilla", e);
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            pollClicks();
            clientTick++;
            owed = 0; // owed warps never go in a later tick
            expire();
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            net.minecraft.client.multiplayer.ServerData server = client.getCurrentServer();
            if (server != null && server.ip != null
                    && !com.killer560.hub.util.PerTickServerClock.isLocal(handler.getConnection().getRemoteAddress())) {
                joined(server.ip);
            }
        });
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> {
            oneUsePerTick = oneUseServer;
            sameTickStrikes = 0;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            deferredClicks = 0;
            fallbackSaid = false;
            oneUsePerTick = false;
            oneUseServer = false;
            oneUseSaid = false;
            chainsLand = false;
            ceiling = Integer.MAX_VALUE;
            cleanBursts = 0;
            sameTickStrikes = 0;
            shiftSent = false;
            synchronized (PENDING) {
                PENDING.clear();
            }
        });
        // The Emergency Cancel Key (macrostop/MacroStop): the warps this sends by itself - Warps Per Tick's extras and an
        // Aimed Warps burst - stop at once and stay off while the hold is on. His own click still goes (it is his input).
        com.killer560.hub.macrostop.MacroStop.onEmergency(() -> {
            owed = 0;
            java.util.List<ClickLook> waiting = pendingLooks;
            if (waiting != null) {
                pendingLooks = null;
                aimedDropped += waiting.size();
                LOGGER.info("[ZPEW] Aimed Warps: {} waiting press(es) dropped (Emergency Cancel Key)", waiting.size());
            }
        });
    }

    /** True while the Emergency Cancel Key's hold is on: ZPEW sends nothing of its own (testkit 1102-zpew-ecancel). */
    private static boolean held(String what) {
        // Streamer Mode's Disable cheats too: ActionGate refuses every automated action under it, and these sends never
        // pass ActionGate (the same gap as the hold).
        boolean streamer = com.killer560.hub.util.AutoHooks.cheatsDisabled.getAsBoolean();
        if (!streamer && !com.killer560.hub.macrostop.MacroStop.emergencyHeld()) return false;
        heldRefused++;
        LOGGER.info("[ZPEW] {} not sent: {}", what, streamer ? "Streamer Mode disables cheats" : "Emergency Cancel Key hold");
        return true;
    }

    /** Extra or aimed warps refused by the Emergency Cancel Key's hold. */
    private static long heldRefused;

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
        return prev;
    }

    public static void done(ZpewSource previous) { current = previous; }


    /** {@code mixin/ZpewSendMixin}: every packet this client makes, read-only, render thread. */
    public static void onPacketSent(Packet<?> packet) {
        if (packet instanceof net.minecraft.network.protocol.game.ServerboundPlayerInputPacket in) {
            if (in.input().shift() && !shiftSent) {
                sneakSentTick = clientTick;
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
            if (etherwarpRange(held) > 0) {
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
        // Multi Warps casts its extras from this landing, with or without the camera (Zero Ping Etherwarp may be off).
        boolean multi = extraSending || source.group() == ZpewSource.Group.MANUAL && zc.effectiveWarpsPerTick() > 1;
        if (!camera && !multi) {
            SKIPPED[source.ordinal()]++;
            LOGGER.info("[ZPEW] etherwarp use by {} - not predicted ({})", source.label(), source.group() == null
                    ? "no Works For switch covers it" : poor ? "Mana Gate: not enough mana left" : on() ? "Works For: " + source.group().label() + " is off"
                    : "Zero Ping Etherwarp is off");
            return;
        }
        boolean sneaking = player.getLastSentInput().shift();
        if (!sneaking) {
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
        // An extra warp of Warps Per Tick is always cast from the one before it: that is where the server will cast it from.
        boolean chained = last != null && (ZeroPingEtherwarpConfig.getInstance().isChain() || extraSending);
        Vec3 from = chained ? last.landing() : player.position();
        float yaw = McPackets.useItemYRot(use);
        float pitch = Mth.clamp(McPackets.useItemXRot(use), -90f, 90f);
        TeleportUtils.RaycastResult shot = cast(from, TeleportUtils.eyeHeight(true), yaw, pitch, range);
        if (shot == null) {
            noLanding++;
            LOGGER.info(String.format(Locale.ROOT, "[ZPEW] use from %s%s yaw %.2f pitch %.2f range %.0f: no landing - not predicted",
                    fmt(from), chained ? " (chained)" : "", Mth.wrapDegrees(yaw), pitch, range));
            return;
        }
        Vec3 landing = landingOn(shot.pos());
        // A sneak sent the tick before (or this tick): the server may still cast from the standing eye (STANDING_EYE).
        Vec3 standing = null;
        if (!chained && sneakFresh()) {
            TeleportUtils.RaycastResult up = cast(from, STANDING_EYE, yaw, pitch, range);
            standing = up == null || up.pos().equals(shot.pos()) ? null : landingOn(up.pos());
        }
        int depth;
        synchronized (PENDING) {
            PENDING.addLast(new Prediction(System.currentTimeMillis(), clientTick, from, landing, shot.pos(), yaw, pitch, source,
                    camera, range, standing));
            depth = PENDING.size();
        }
        predictions++;
        if (camera) {
            PREDICTED[source.ordinal()]++;
        }
        maxChained = Math.max(maxChained, depth);
        LOGGER.info(String.format(Locale.ROOT, "[ZPEW] predicted #%d (%s%s): from %s%s yaw %.2f pitch %.2f -> block %s, land %s "
                        + "(%.1f blocks)%s; %d pending, tick %d", predictions, source.label(), camera ? "" : ", no camera", fmt(from), chained ? " (chained)" : "",
                Mth.wrapDegrees(yaw), pitch, shot.pos().toShortString(), fmt(landing), from.distanceTo(landing),
                standing == null ? "" : ", standing eye " + fmt(standing), depth, clientTick));
        // Warps Per Tick: his own warp (a right click or Left Click Etherwarp) owes N - 1 more, this tick, at this look.
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && !extraSending
                && source.group() == ZpewSource.Group.MANUAL) {
            int n = zc.effectiveWarpsPerTick();
            if (n > 1) {
                owed = n - 1;
                owedHand = McPackets.useItemHand(use);
                owedYaw = McPackets.useItemYRot(use);
                owedPitch = McPackets.useItemXRot(use);
                owedTick = clientTick;
            }
        }
    }

    /** Mana Gate: whether {@code mana} (-1 = no figure seen yet) pays {@code cost} (0 = no lore cost) once more behind {@code pending} unanswered warps. */
    static boolean affordable(long mana, boolean barSaysShort, long cost, int pending) {
        return !barSaysShort && (mana < 0 || mana >= (cost > 0 ? cost : MoveHooks.AOTV_MANA) * (pending + 1L));
    }

    /** Camera Delay: the view stays on the player until {@code delayMs} after the (last) use. */
    static boolean cameraHeld(long sentMs, long nowMs, int delayMs) {
        return delayMs > 0 && nowMs - sentMs < delayMs;
    }

    /**
     * How many warps an Auto Routes / Interactive Map chain may send in one real tick (Multi Warps): Warps Per Tick, or
     * Blink Charge's covered bank when that is more (banked ticks are real time, so they cost no GrimAC Timer).
     */
    public static int chainMax() {
        int bank = Activities.isRunning("blinkcharge") && com.killer560.hub.blink.BlinkCharge.shotCovered()
                ? com.killer560.hub.blink.BlinkCharge.banked() : 0;
        // No Blink (multiwarp-1130): a chain goes as far as the mode's cap (10), one use each, no bank needed.
        ZeroPingEtherwarpConfig zc = ZeroPingEtherwarpConfig.getInstance();
        if (zc.effectiveNoBlink()) {
            if (oneUsePerTick) {
                return 1;
            }
            bank = ZeroPingEtherwarpConfig.NO_BLINK_MAX_WARPS;
        }
        return burstCap(Math.max(zc.cappedWarpsPerTick(), bank));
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

    /** {@link #cleanBurst(int)}, with whether its warps went at different looks: under No Blink that proves {@link #chainsLand}. */
    public static void cleanBurst(int width, boolean looks) {
        chainsLand |= looks && ZeroPingEtherwarpConfig.getInstance().effectiveNoBlink();
        cleanBurst(width);
    }

    public static int ceiling() { return ceiling; }

    /** This server runs only the first etherwarp use of a tick, so No Blink chains go one warp a tick: Hypixel main until he
     *  disconnects ({@link #joined}); any other server that lost a chain ({@link #sameTickLost}) until the next world. */
    private static boolean oneUsePerTick;
    private static boolean oneUseServer;
    private static boolean oneUseSaid;
    /** A No Blink chain landed in full on this connection (alpha runs them all): one lost later is not the server's rule. */
    private static boolean chainsLand;
    private static int sameTickStrikes;

    public static boolean oneUsePerTick() { return oneUsePerTick; }

    /** Hypixel main is known by its address, so no chain is lost finding out. */
    public static void joined(String address) {
        oneUseServer |= address.toLowerCase(Locale.ROOT).contains("hypixel.net")
                && !com.killer560.hub.util.AttackCooldown.isAlpha(address);
        oneUsePerTick |= oneUseServer;
    }

    /**
     * A No Blink chain of {@code uses} warps left in one tick and the server answered only the first. Three or more is
     * proof at once (a refused second warp still lets a third land); a pair counts the second time.
     */
    public static void sameTickLost(int uses) {
        if (chainsLand || oneUsePerTick || uses < 3 && ++sameTickStrikes < 2) return;
        oneUsePerTick = true;
        sayOneATick("this server ran only the first of " + uses + " warps sent in one tick", " until the next world");
    }

    private static void sayOneATick(String why, String until) {
        com.killer560.hub.util.ModChat.send("ZPEW", com.killer560.hub.util.ModChat.text("Multi Warps: " + why
                + ", so No Blink chains go one warp a tick" + until + "."));
    }

    /**
     * At the head of his click: extras earlier in this tick left a use_item open, and this click's block use would follow it
     * in one tick (experimental GrimAC 2.3.74 PacketOrderN: every use_item clears {@code placing}, so a use_item_on after
     * the extras flags). A covered Blink bank closes that tick first; with none the click waits for the next tick.
     *
     * @return true when the click must not run now (ZpewStartUseMixin cancels it; {@link #replayClicks} sends it)
     */
    public static boolean beforeClick() {
        if (openUseTick != clientTick || replaying) {
            return false;
        }
        openUseTick = -1;
        // No Blink sends no tick of its own, so it cannot close the open use tick: the click waits (multiwarp-1130).
        if (!ZeroPingEtherwarpConfig.getInstance().effectiveNoBlink() && com.killer560.hub.blink.BlinkCharge.splitTick(() -> { })) {
            return false;
        }
        deferredClicks++;
        return true;
    }

    /**
     * Next tick's start: his clicks {@link #beforeClick} held back, each a whole click (with its own extras). The crosshair
     * still holds the block from before the warps, and the server has not seen him land yet, so the click goes without its
     * block use (GrimAC FarPlace / RotationPlace); an etherwarp is its use_item alone.
     */
    private static void replayClicks(Minecraft client) {
        int n = deferredClicks;
        deferredClicks = 0;
        if (n == 0 || client.player == null || com.killer560.hub.compat.McCompat.screen(client) != null) {
            return;
        }
        net.minecraft.world.phys.HitResult hit = client.hitResult;
        if (hit instanceof net.minecraft.world.phys.BlockHitResult bh && etherwarpRange(client.player.getMainHandItem()) > 0) {
            client.hitResult = net.minecraft.world.phys.BlockHitResult.miss(bh.getLocation(), bh.getDirection(), bh.getBlockPos());
        }
        replaying = true;
        try {
            for (int i = 0; i < n; i++) {
                com.killer560.hub.pathfinding.MoveHooks.startUseItem.accept(client);
            }
        } finally {
            replaying = false;
            client.hitResult = hit;
        }
    }

    /** A covered split tick ran: the next fallback is news again. */
    public static void splitRan() { fallbackSaid = false; }

    /** Blink mode is chosen but {@code what} went without a covered Blink Charge bank: one chat line says why (never a
     *  tick without the bank: GrimAC Timer). Nothing under No Blink. */
    public static void splitFellBack(String what) {
        if (fallbackSaid || !ZeroPingEtherwarpConfig.getInstance().effectiveBlinkMode()) return;
        fallbackSaid = true;
        fallbackLines++;
        com.killer560.hub.util.ModChat.send("ZPEW", com.killer560.hub.util.ModChat.text("Multi Warp Mode Blink needs Blink Charge on "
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
                + " chain, " + warps + " warp(s) sent in one tick (" + (ZeroPingEtherwarpConfig.getInstance().effectiveNoBlink()
                ? "No Blink" : "Blink Charge bank " + bankBefore + " -> " + com.killer560.hub.blink.BlinkCharge.banked()) + ")"));
    }

    /**
     * A chain was wanted but has no covered Blink Charge bank, so it goes one warp a tick: one log line with the reason per
     * chain (again only after 2 s without one, or when the source or the reason changes). Called every tick the chain waits.
     */
    public static void chainWentSingle(ZpewSource source) {
        if (oneUsePerTick && ZeroPingEtherwarpConfig.getInstance().effectiveNoBlink()) { // sameTickLost said why
            if (oneUseServer && !oneUseSaid) {
                oneUseSaid = true;
                sayOneATick("Hypixel main runs only one warp a tick", " here");
            }
            return;
        }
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


    /**
     * Warps Per Tick (cheat build; {@code mixin/ZpewUseItemMixin}, when his use's {@code useItem} returns): sends the extra
     * warps his last use owes, right now, in the same client tick - each a {@code use_item} with the SAME yaw and pitch as
     * his own, through vanilla's sequenced send. The server casts each from where the one before put him, so they walk on
     * along his look. Same look on purpose: GrimAC BadPacketsJ (javap 2.3.74) flags a second use in a tick whose rotation
     * differs from the first, and checks every use's rotation against the tick's one movement packet - which a vanilla
     * client also sends after two clicks in one tick ({@code Minecraft.handleKeybinds}: {@code while (keyUse.consumeClick())
     * startUseItem()}). Each extra is cast here first from the last predicted landing; one that would land nowhere is not
     * sent and ends the burst (the server would do nothing with it but spend his mana).
     * Multi Warp Mode Tick Split (mwtick-1111): each extra first closes the tick of the use before it ({@link #warpTick}:
     * his move at that look, the tick-end), so every warp sits in a tick of its own; the last one
     * goes with this real tick's own move and tick-end.
     */
    public static void flushExtraWarps() {
        try {
            sendExtraWarps();
        } catch (Throwable t) {
            LOGGER.error("[ZPEW] Warps Per Tick threw - the first warp still went", t);
        }
    }

    private static void sendExtraWarps() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || owed <= 0 || extraSending) return;
        int n = owed;
        owed = 0;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (owedTick != clientTick || !tracks() || player == null || mc.level == null || !mc.isSameThread()
                || !(mc.gameMode instanceof com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker invoker)) {
            return;
        }
        if (held("Warps Per Tick: " + n + " extra warp(s)")) return;
        boolean split = ZeroPingEtherwarpConfig.getInstance().effectiveBlinkMode();
        int sent = 0;
        String stop = null;
        extraSending = true;
        try {
            for (int i = 0; i < n; i++) {
                double range = etherwarpRange(player.getItemInHand(owedHand));
                if (range <= 0) {
                    stop = "the etherwarp item is no longer in hand";
                    break;
                }
                if (!player.getLastSentInput().shift()) {
                    stop = "the server no longer has him sneaking";
                    break;
                }
                Prediction last;
                synchronized (PENDING) {
                    last = PENDING.peekLast();
                }
                if (last == null) {
                    stop = "nothing pending to chain from";
                    break;
                }
                if (cast(last.landing(), TeleportUtils.eyeHeight(true), owedYaw, Mth.clamp(owedPitch, -90f, 90f), range) == null) {
                    stop = "the next warp from " + fmt(last.landing()) + " would land nowhere";
                    break;
                }
                long before = predictions;
                final InteractionHand hand = owedHand;
                final float yaw = owedYaw;
                final float pitch = owedPitch;
                if (split && !com.killer560.hub.blink.BlinkCharge.splitTick(() -> { })) {
                    split = false; // the bank ran out: the rest go as Burst, in this tick at his look
                    splitShort++;
                    splitFellBack("Warps Per Tick's extra warps");
                }
                invoker.killer560smod$invokeStartPrediction(mc.level,
                        sequence -> new ServerboundUseItemPacket(hand, sequence, yaw, pitch));
                sent++;
                extraSent++;
                if (predictions == before) {
                    stop = "the extra warp was not predicted";
                    break;
                }
            }
        } finally {
            extraSending = false;
        }
        if (stop != null) {
            extraStopped++;
        }
        if (sent > 0) {
            openUseTick = clientTick;
        }
        LOGGER.info(String.format(Locale.ROOT, "[ZPEW] Warps Per Tick: %d extra warp(s) sent in tick %d at yaw %.2f pitch %.2f "
                        + "(%d owed, %s)%s; %d etherwarp use(s) this tick", sent, clientTick, Mth.wrapDegrees(owedYaw), owedPitch, n,
                split ? "Blink" : "one look",
                stop == null ? "" : " - stopped: " + stop, usesThisTick));
    }

    /**
     * Aimed Warps: gives every press of the use key that has arrived since the last call the look he has now (the held
     * view while a burst holds the camera). Called every frame from the camera hook and at each tick's start and end, so
     * each press keeps the look of the frame it was made in. Cheat build only.
     */
    public static void pollClicks() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !((Object) mc.options.keyUse instanceof com.killer560.hub.util.mixin.ZpewKeyMappingAccessor key)) {
            CLICKS.clear();
            return;
        }
        int waiting = key.killer560smod$getClickCount();
        while (CLICKS.size() > waiting) {
            CLICKS.remove(0); // vanilla used the oldest
        }
        if (CLICKS.size() < waiting) {
            boolean held = com.killer560.hub.util.ViewFreeze.isHeld();
            float yaw = held ? com.killer560.hub.util.ViewFreeze.viewYaw() : player.getYRot();
            float pitch = held ? com.killer560.hub.util.ViewFreeze.viewPitch() : player.getXRot();
            while (CLICKS.size() < waiting) {
                CLICKS.add(new ClickLook(yaw, pitch));
            }
        }
    }

    /**
     * Aimed Warps (cheat build; killer560, 2026-10-27: "Can you make it etherwarp different directions during the same
     * tick?"). At a tick's start, two or more waiting presses of the use key with an etherwarp item, sneak on the server and
     * not all at one look go out NOW, each at its own look, all inside this one real tick - and each still its own tick
     * on the wire, because that is the only way GrimAC takes two looks: BadPacketsJ (javap 2.3.74) flags a use whose look
     * differs from the previous use's since the last tick packet, and checks the last use's look against the NEXT tick
     * packet's. So press i (all but the last) spends one banked Blink Charge tick ({@code BlinkCharge.spendTick}): the body
     * turns to its look, its use goes, then his own movement tick (whose move reports that look) and its tick-end; the last
     * press goes in this real tick with the body at its look, and this tick's own move reports it. The camera is held still
     * throughout (BodyAim) and given back a tick later. Every tick packet costs GrimAC 50 ms of Timer, which is what the
     * bank is: with no Charge bank the presses are left to vanilla (one look, as a vanilla client sends them), and presses
     * past the bank are dropped rather than sent at a look he did not click at.
     */
    static void aimedBurst(Minecraft mc) {
        if (CLICKS.size() < 2 || !tracks() || !ZeroPingEtherwarpConfig.getInstance().effectiveAimedWarps()) return;
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || com.killer560.hub.compat.McCompat.screen(mc) != null
                || !(mc.gameMode instanceof com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker invoker)
                || !((Object) mc.options.keyUse instanceof com.killer560.hub.util.mixin.ZpewKeyMappingAccessor key)) {
            return;
        }
        InteractionHand hand = InteractionHand.MAIN_HAND;
        if (etherwarpRange(player.getItemInHand(hand)) <= 0 || !player.getLastSentInput().shift()) {
            return;
        }
        boolean differ = false;
        for (ClickLook c : CLICKS) {
            differ |= c.yaw() != CLICKS.get(0).yaw() || c.pitch() != CLICKS.get(0).pitch();
        }
        if (!differ) {
            return; // one look: vanilla sends them (and Warps Per Tick adds to them)
        }
        if (held("Aimed Warps: a burst of " + CLICKS.size() + " press(es) (left to vanilla)")) return;
        int bank = Activities.isRunning("blinkcharge") ? com.killer560.hub.blink.BlinkCharge.banked() : 0;
        if (bank < 1) {
            aimedUnfunded++;
            LOGGER.info("[ZPEW] Aimed Warps: {} presses at different looks this tick but no Blink Charge bank - left to "
                    + "vanilla (all at the look he has now)", CLICKS.size());
            return;
        }
        java.util.List<ClickLook> looks = new java.util.ArrayList<>(CLICKS);
        key.killer560smod$setClickCount(0);
        CLICKS.clear();
        if ((Object) mc instanceof com.killer560.hub.util.mixin.ZpewMinecraftAccessor m) {
            m.killer560smod$setRightClickDelay(4); // as startUseItem does: a held button repeats only after 4 ticks
        }
        if (!com.killer560.hub.blink.BlinkCharge.shotCovered()) {
            // GrimAC does not back the kept bank yet (a teleport's confirm still held behind its ping answer, or ticks
            // unbacked since): spending it now draws TimerLimit (1027-zpewlk-0, n=5 after a burst). Wait for cover, as
            // Blink's own shot does.
            pendingLooks = looks;
            pendingAtMs = System.currentTimeMillis();
            aimedWaited++;
            LOGGER.info("[ZPEW] Aimed Warps: {} press(es) wait for Blink's bank to be covered (bank {})", looks.size(), bank);
            return;
        }
        fireAimed(mc, player, invoker, hand, looks);
    }

    /** The yaw of the last move with a look that really went on the wire ({@code mixin/ZpewWireMixin}), NaN before one. */
    private static volatile float wireYaw = Float.NaN;

    public static void onWireYaw(float yaw) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) return;
        wireYaw = yaw;
    }

    /** Presses waiting for Blink's bank to be covered, and since when. */
    private static java.util.List<ClickLook> pendingLooks;
    private static long pendingAtMs;
    private static long aimedWaited;
    /** The longest presses wait for cover; past it they are dropped (never sent where GrimAC would flag them). */
    private static final long AIMED_WAIT_MAX_MS = 3000L;

    /** At a tick's start: waiting presses fire once the bank is covered (conditions checked again), or go after 3 s. */
    static void aimedPending(Minecraft mc) {
        java.util.List<ClickLook> looks = pendingLooks;
        if (looks == null) return;
        // Presses made while these wait join them, in order (never fired by vanilla ahead of the ones before them).
        if (!CLICKS.isEmpty() && (Object) mc.options.keyUse instanceof com.killer560.hub.util.mixin.ZpewKeyMappingAccessor key) {
            looks.addAll(CLICKS);
            CLICKS.clear();
            key.killer560smod$setClickCount(0);
        }
        LocalPlayer player = mc.player;
        boolean stillOk = player != null && mc.level != null && tracks()
                && !com.killer560.hub.macrostop.MacroStop.emergencyHeld()
                && !com.killer560.hub.util.AutoHooks.cheatsDisabled.getAsBoolean()
                && ZeroPingEtherwarpConfig.getInstance().effectiveAimedWarps()
                && Activities.isRunning("blinkcharge") && com.killer560.hub.blink.BlinkCharge.banked() >= 1
                && etherwarpRange(player.getItemInHand(InteractionHand.MAIN_HAND)) > 0 && player.getLastSentInput().shift()
                && mc.gameMode instanceof com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker;
        if (!stillOk || System.currentTimeMillis() - pendingAtMs > AIMED_WAIT_MAX_MS) {
            pendingLooks = null;
            aimedDropped += looks.size();
            LOGGER.info("[ZPEW] Aimed Warps: {} waiting press(es) dropped ({})", looks.size(),
                    stillOk ? "the bank was not covered within " + AIMED_WAIT_MAX_MS + " ms"
                            : "sneak, item, Charge or bank gone, or the Emergency Cancel Key hold");
            return;
        }
        if (!com.killer560.hub.blink.BlinkCharge.shotCovered()) return;
        pendingLooks = null;
        LOGGER.info("[ZPEW] Aimed Warps: the bank is covered after {} ms - firing", System.currentTimeMillis() - pendingAtMs);
        fireAimed(mc, player, (com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker) mc.gameMode,
                InteractionHand.MAIN_HAND, looks);
    }

    private static long aimedSteers;

    /** Aimed Warps whose yaw was moved off a turn that would repeat a block click's - read by the testkit. */
    public static long aimedSteers() { return aimedSteers; }

    /**
     * {@code yaw}, moved a few hundredths when the turn to it from {@code from} would repeat a recent block click's (GrimAC
     * DuplicateRotPlace; nothing can move a use's look after the send), unless the moved look lands on another block.
     */
    private static float steeredAim(LocalPlayer player, InteractionHand hand, float yaw, float pitch, float from) {
        float steered = com.killer560.hub.util.PlaceRotationGuard.steer(yaw, from);
        if (steered == yaw) return yaw;
        Prediction last;
        synchronized (PENDING) {
            last = PENDING.peekLast();
        }
        Vec3 feet = last != null ? last.landing() : player.position();
        double range = etherwarpRange(player.getItemInHand(hand));
        TeleportUtils.RaycastResult aimed = cast(feet, TeleportUtils.eyeHeight(true), yaw, pitch, range);
        TeleportUtils.RaycastResult moved = cast(feet, TeleportUtils.eyeHeight(true), steered, pitch, range);
        if (aimed != null && (moved == null || !moved.pos().equals(aimed.pos()))) return yaw;
        aimedSteers++;
        LOGGER.info("[ZPEW] Aimed Warps: yaw {} would repeat a turn before a recent block click - sent {}", yaw, steered);
        return steered;
    }

    private static void fireAimed(Minecraft mc, LocalPlayer player,
                                  com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker invoker, InteractionHand hand,
                                  java.util.List<ClickLook> looks) {
        int bank = com.killer560.hub.blink.BlinkCharge.banked();
        int n = Math.min(looks.size(), bank + 1);
        int dropped = looks.size() - n;
        int sent = 0;
        ZpewSource prev = sending(ZpewSource.MANUAL);
        extraSending = true; // chained from the last landing, and owes no Warps Per Tick extras
        try {
            for (int i = 0; i < n; i++) {
                ClickLook l = looks.get(i);
                float pitch = Mth.clamp(l.pitch(), -90f, 90f);
                final boolean first = i == 0;
                Runnable use = () -> {
                    // The same direction as the press, as a turn of at most 180 from the yaw the SERVER has: the first
                    // from the yaw that last went on the wire (Blink Charge keeps turn-only ticks off it, so his running
                    // yaw can be a whole turn away - a 360 jump is GrimAC AimModulo360, 1027-zpewlk n=5), the rest from
                    // the one before (which went out in its spent tick).
                    float from = first && !Float.isNaN(wireYaw) ? wireYaw : player.getYRot();
                    float yaw = steeredAim(player, hand, from + Mth.wrapDegrees(l.yaw() - from), pitch, from);
                    LOGGER.info(String.format(Locale.ROOT, "[ZPEW] Aimed Warps: press at yaw %.2f pitch %.2f sent as yaw %.2f "
                            + "(turned from %.2f%s)", l.yaw(), pitch, yaw, from, first ? ", the yaw on the wire" : ""));
                    BODY.turn(player, yaw, pitch);
                    // His slot change still pending from between ticks goes first, as vanilla useItem sends it (else the use
                    // is made with his old item and the swap after it is GrimAC PacketOrderE, 62-argrim-1105-same-chain-swap).
                    invoker.killer560smod$invokeEnsureHasSentCarriedItem();
                    invoker.killer560smod$invokeStartPrediction(mc.level,
                            sequence -> new ServerboundUseItemPacket(hand, sequence, yaw, pitch));
                };
                if (i < n - 1) {
                    if (!com.killer560.hub.blink.BlinkCharge.splitTick(use)) {
                        dropped += n - i;
                        splitFellBack("Aimed Warps");
                        break;
                    }
                } else {
                    use.run(); // this real tick's own move reports it
                }
                sent++;
            }
        } finally {
            extraSending = false;
            done(prev);
            com.killer560.hub.blink.BlinkCharge.endSpend();
        }
        aimedBursts++;
        aimedWarpsSent += sent;
        aimedDropped += dropped;
        lastAimedBurst = sent;
        LOGGER.info("[ZPEW] Aimed Warps: {} warp(s), each at its own look, sent in tick {} ({} extra tick(s), {} banked left){}",
                sent, clientTick, Math.max(0, sent - 1), com.killer560.hub.blink.BlinkCharge.banked(),
                dropped > 0 ? "; " + dropped + " press(es) past the bank dropped" : "");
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


    /** {@code mixin/ZpewPositionMixin}: a server position packet, render thread, before vanilla applies it. */
    public static void onServerPosition(Vec3 from, Vec3 to) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) return;
        Prediction head;
        int left;
        synchronized (PENDING) {
            head = PENDING.peekFirst();
            if (head == null) return;
            double err = to == null ? Double.MAX_VALUE : head.landing().distanceTo(to);
            boolean standing = err > 0.01 && head.standing() != null && head.standing().distanceTo(to) <= 0.01;
            long latency = System.currentTimeMillis() - head.sentMs();
            if (err <= MATCH_BLOCKS || standing) {
                PENDING.removeFirst();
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
            double eye = standing && p.sentTick() == tick ? STANDING_EYE : TeleportUtils.eyeHeight(true);
            TeleportUtils.RaycastResult shot = cast(from, eye, p.yaw(), p.pitch(), p.range());
            if (shot == null) {
                return String.format(Locale.ROOT, "; %d recast from %s, then %d dropped (no landing)", PENDING.size(),
                        fmt(at), rest.length - PENDING.size());
            }
            Vec3 landing = landingOn(shot.pos());
            PENDING.addLast(new Prediction(p.sentMs(), p.sentTick(), from, landing, shot.pos(), p.yaw(), p.pitch(), p.source(),
                    p.camera(), p.range(), null));
            from = landing;
        }
        rebased += rest.length;
        return " (recast from " + fmt(at) + ", now ending at " + fmt(from) + ")";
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
            Prediction head = PENDING.peekFirst();
            if (head != null && head.camera() && (head.landing().distanceTo(to) <= MATCH_BLOCKS
                    || head.standing() != null && head.standing().distanceTo(to) <= 0.01)) return true;
        }
        Vec3 m = lastMatchedLanding;
        return m != null && System.nanoTime() - lastMatchedNanos < 200_000_000L && m.distanceTo(to) <= 0.01;
    }

    private static void expire() {
        long now = System.currentTimeMillis();
        int timeout = ZeroPingEtherwarpConfig.getInstance().getTimeoutMs();
        synchronized (PENDING) {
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
        pollClicks();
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

    /** Warps Per Tick, for the testkit: extra warps sent, bursts cut short, and the most etherwarp uses seen in one tick. */
    public static long extraWarpsSent() { return extraSent; }

    public static int maxUsesInOneTick() { return maxUsesInOneTick; }

    /** Aimed Warps, for the testkit: bursts, warps sent, presses dropped past the bank, bursts left to vanilla (no bank). */
    public static long aimedBursts() { return aimedBursts; }

    public static long aimedWarpsSent() { return aimedWarpsSent; }

    public static long aimedDropped() { return aimedDropped; }

    public static long aimedUnfunded() { return aimedUnfunded; }

    /** Bursts that waited for Blink's bank to be covered before firing (or being dropped). */
    public static long aimedWaited() { return aimedWaited; }

    public static int lastAimedBurst() { return lastAimedBurst; }

    /** Extra or aimed warps the Emergency Cancel Key's hold refused (testkit). */
    public static long heldRefused() { return heldRefused; }

    private static String fmt(Vec3 v) { return String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z); }
}
