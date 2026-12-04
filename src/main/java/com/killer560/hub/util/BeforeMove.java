package com.killer560.hub.util;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.Event;
import com.killer560.hub.BuildVariant;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * Packets that must go right ahead of this tick's movement packet, as vanilla sends a dig or a click it aims with a look
 * turned in the same tick (gridexp-1102). Vanilla's order inside one tick is {@code handleKeybinds} (the dig) and then
 * {@code sendPosition} (the movement packet carrying the look that aimed it), nothing between; GrimAC's RotationBreak
 * (experimental) and RotationPlace lend a dig or place the next movement packet's look only when that packet arrives within
 * 15 ms of it. Automation acting at START_CLIENT_TICK leaves the whole tick between the two - a slow tick opened the gap
 * (AP3's places, 2026-10-18; Auto Routes' breaker digs, 62-argrim with experimental checks on). So a dig whose look is
 * turned in the same tick is queued here and sent at the head of {@code LocalPlayer.sendPosition}
 * ({@code Ap3RotationSendMixin}); one still queued when the next tick starts (no sendPosition ran) goes at that tick's
 * start, when the server has heard its look. Render thread only.
 */
public final class BeforeMove {

    private static final Identifier HEAD = Identifier.fromNamespaceAndPath("killer560smod", "before_move_head");
    private static final List<Runnable> QUEUE = new ArrayList<>();
    /** Sends for the head of {@code LocalPlayer.tick}: see {@link #beforeTravel}. */
    private static final List<Runnable> EARLY = new ArrayList<>();
    private static int sentAtMove;
    private static int sentLate;
    private static int sentBeforeTravel;

    private BeforeMove() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(BeforeMove::flushIfOwed);
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear()); // a held write never outlives its connection
        ClientTickEvents.START_CLIENT_TICK.addPhaseOrdering(HEAD, Event.DEFAULT_PHASE);
        ClientTickEvents.START_CLIENT_TICK.register(HEAD, client -> {
            HandDigAim.tick(client);
            if (!EARLY.isEmpty() || !QUEUE.isEmpty()) {
                sentLate += EARLY.size() + QUEUE.size();
                flush(EARLY);
                flush(QUEUE);
            }
        });
    }

    private static int stranded;

    /**
     * END of every tick: a held write still owed its flush (no movement packet went this tick: a screen or a state that
     * skips sendPosition) goes out now, in the order it was written, never left for a later tick. True when it flushed.
     */
    public static boolean flushIfOwed(Minecraft client) {
        if (!flushOwed || holdFlush) return false;
        if (client.player == null) {
            flushOwed = false;
            return false;
        }
        stranded++;
        afterSendPosition(client.player);
        return true;
    }

    /** Held writes flushed at a tick's end because no movement packet carried them (only goes up) - read by the testkit. */
    public static int strandedFlushes() { return stranded; }

    /** Queues {@code send} for the head of this tick's {@code sendPosition}. */
    public static void queue(Runnable send) { QUEUE.add(send); }

    /**
     * From {@code Ap3RotationSendMixin} at the head of {@code sendPosition}. The queued packets are WRITTEN, not flushed
     * ({@code Ap3SendTogetherMixin} reads {@link #holdFlush}): the movement packet sendPosition sends next flushes them
     * with it in one write, so the server reads the dig and the packet carrying its look together (rbcause-1102). Sent
     * as two flushes they were two reads on the server, and under load GrimAC's 15 ms lending window
     * ({@code CheckManagerListener.handleQueuedBreaks}, server {@code currentTimeMillis} at each read) was missed though
     * the client wrote them 0.1-1.3 ms apart: RotationBreak post-flying, then pre-flying on every later dig.
     */
    public static void beforeSendPosition() {
        if (!QUEUE.isEmpty()) {
            sentAtMove += QUEUE.size();
            holdFlush = true;
            flushOwed = true;
            try {
                flush(QUEUE);
            } finally {
                holdFlush = false;
            }
        }
    }

    private static boolean holdFlush;
    private static volatile boolean flushOwed;

    /** {@link HandDigAim}: hold the flush of his dig's packets until this tick's movement packet carries their look. */
    static void holdUntilMove(boolean on) {
        holdFlush = on;
        flushOwed |= on;
    }
    private static boolean hisUseHeld;

    /**
     * HEAD of his own right click on a block (hopclick-1202): a hop turns the body for its use and gives it back the next
     * tick, so the look the server last heard is the hop's while his click lands the tick after; when that tick's movement
     * packet (the look that aims the click) was read over GrimAC's 15 ms lend later, RotationPlace judged the click by the
     * hop's look. Written without a flush, the click leaves in one write with the movement packet behind it, as vanilla's
     * order (handleKeybinds, then sendPosition) means. Nothing is delayed, queued or dropped; cheat builds only.
     */
    public static void holdHisUse(Minecraft mc) {
        var p = mc.player;
        boolean held = holdFlush;
        HandDigAim.beforeUse(mc); // his camera is held off the body: the body onto his block first
        hisUseHeld = !held && holdFlush;
        if (!BuildVariant.CHEAT_FEATURES_ENABLED || p == null || holdFlush || !(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult h)
                || h.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || RightClick.heard(p, p.getYRot(), p.getXRot())) return;
        hisUseHeld = true;
        holdUntilMove(true);
    }

    /** RETURN of his right click: the click's packets are written; this tick's movement packet flushes them. */
    public static void releaseHisUse() {
        if (!hisUseHeld) return;
        hisUseHeld = false;
        holdUntilMove(false);
    }

    private static int heldFlushes;

    /** For {@code Ap3SendTogetherMixin}: hold this send's flush (only BeforeMove's own sends, render thread). */
    public static boolean holdFlush() { return holdFlush && Minecraft.getInstance().isSameThread(); }

    /**
     * Hold this send's flush too: it goes behind a held write and ahead of the movement packet that carries its look (a
     * player_input, say), and one flush there would send the held write early, out of that packet's write. From any thread:
     * the network thread answers a keep-alive itself, in the middle of a slow tick (hopclick-flags-1203); that answer goes
     * with the same tick's movement packet.
     */
    public static boolean holdFlush(net.minecraft.network.protocol.Packet<?> packet) {
        return holdFlush() || flushOwed && !(packet instanceof net.minecraft.network.protocol.game.ServerboundMovePlayerPacket);
    }

    public static void noteHeldFlush() { heldFlushes++; }

    /** Packets whose flush was held to go with the movement packet (testkit: the mixin applied and acted). */
    public static int heldFlushes() { return heldFlushes; }

    /** From {@code Ap3RotationSendMixin} at the RETURN of {@code sendPosition}: a held flush goes now if no movement
     *  packet flushed it (no movement packet this tick). */
    public static void afterSendPosition(net.minecraft.client.player.LocalPlayer self) {
        if (!flushOwed) return;
        flushOwed = false;
        if (self.connection != null && self.connection.getConnection().isConnected()) {
            self.connection.getConnection().flushChannel();
        }
    }

    /**
     * {@code send} at the head of this tick's {@code LocalPlayer.tick}: behind his own clicks ({@code handleKeybinds}) and
     * ahead of this tick's travel, where a vanilla dig goes. For a block that breaks in one hit, aimed by a look the server
     * already heard: sent after travel, the move that follows was made with the block still standing and can claim ground
     * on it, while GrimAC took it out with the dig (GroundSpoof, Simulation; digspeed-1201).
     */
    public static void beforeTravel(Runnable send) {
        if (flushing) {
            send.run();
        } else {
            EARLY.add(send);
        }
    }

    /** {@code send} behind the digs queued this tick: before travel when one goes there and none at the movement packet. */
    public static void afterDigs(Runnable send) {
        if (!EARLY.isEmpty() && QUEUE.isEmpty()) {
            beforeTravel(send);
        } else {
            atMove(send);
        }
    }

    /** From {@code Ap3RotationSendMixin} at the head of {@code LocalPlayer.tick}. */
    public static void atPlayerTick() {
        if (!EARLY.isEmpty()) {
            sentBeforeTravel += EARLY.size();
            flush(EARLY);
        }
    }

    /** Sends that went ahead of the tick's travel (only goes up) - read by the testkit. */
    public static int sentBeforeTravel() { return sentBeforeTravel; }

    private static void flush(List<Runnable> queue) {
        if (queue.isEmpty() || !Minecraft.getInstance().isSameThread()) return;
        List<Runnable> now = new ArrayList<>(queue);
        queue.clear();
        flushing = true;
        try {
            for (Runnable r : now) {
                try {
                    r.run();
                } catch (RuntimeException e) {
                    ModLog.get("killer560smod-autoroutes").error("[BeforeMove] a queued send threw", e);
                }
            }
        } finally {
            flushing = false;
        }
        if (EARLY.isEmpty() && QUEUE.isEmpty()) DigWindow.clearPending(); // a queued dig that was refused never went
    }

    private static boolean flushing;

    /** True while the queue is being sent: a send made now is already at the movement packet's head. */
    public static boolean flushing() { return flushing; }

    /** {@code send} now when the queue is being sent, else queued for the head of this tick's {@code sendPosition}. */
    public static void atMove(Runnable send) {
        if (flushing) {
            send.run();
        } else {
            QUEUE.add(send);
        }
    }

    /** Sends that went at a movement packet's head / late at the next tick's start (only go up) - read by the testkit. */
    public static int sentAtMove() { return sentAtMove; }

    public static int sentLate() { return sentLate; }

    /** Drops anything queued (world change). */
    public static void clear() {
        holdFlush = false;
        flushOwed = false;
        hisUseHeld = false;
        EARLY.clear();
        QUEUE.clear();
        DigWindow.clearPending();
    }
}
