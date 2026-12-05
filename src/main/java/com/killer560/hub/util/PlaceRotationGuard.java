package com.killer560.hub.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;

/**
 * GrimAC 2.3.74's experimental DuplicateRotPlace (gridexp-1102): a block click ({@code use_item_on}) flags when the yaw
 * turn the server last heard before it is over 2 degrees and equal, to 0.0001, to the turn heard before the previous block
 * click. A mouse never repeats a turn to four decimals; automation that snaps to recorded angles does (62-argrim-1017-
 * breakerwarp: two 45.0 turns, one before each click; 62-argrim-1020-acbat: two turns 0.000004 apart).
 *
 * <p>So the last movement packet's yaw turn and the turn that preceded the last block click are tracked from the send tap,
 * and right before {@code LocalPlayer.sendPosition} builds a packet whose yaw turn would repeat that one, the yaw moves
 * by {@link #NUDGE} degrees (a hundredth of a degree: nothing any aim can see, a hundred times Grim's tolerance). Every
 * feature's turns go through here, and his own mouse never needs it.
 */
public final class PlaceRotationGuard {

    /** Grim compares the two turns to this. */
    private static final float SAME = 0.0001f;
    /** What the yaw moves by when a turn would repeat. */
    public static final float NUDGE = 0.01f;
    /** Grim only compares turns over this many degrees. */
    private static final float MIN_TURN = 2f;

    private static boolean sentKnown;
    /** The yaw the server last heard: a movement packet's or (26.3) a teleport accept's, which GrimAC counts as a turn too. */
    private static float sentYaw;
    /** The yaw turn of the last look the server heard. */
    private static float lastTurn;
    /**
     * The turn the server last heard before each recent block click, newest at {@code clicks - 1}. GrimAC judges a click
     * against the last one it did NOT drop, and it drops a click that arrives while a teleport of its own is unanswered
     * (shouldBlockMovement) or one a place check cancelled (leverfreeze-tp-1117: a lever flick sent just before a teleport
     * accept was dropped, the guard steered the next turn off its 180.00 back onto the 180.01 of the click before, and
     * DuplicateRotPlace flagged). So a turn must miss every click that may still be the last one judged.
     */
    private static final float[] CLICK_TURN = new float[8];
    private static final long[] CLICK_AT = new long[8];
    private static final boolean[] CLICK_DROPPABLE = new boolean[8];
    /**
     * The turn of the movement packet that followed the click within {@link #LEND_NS}: GrimAC lends the click that packet's
     * look, so the click may be judged by this turn instead of {@link #CLICK_TURN} (62-argrim-1127-same-decide-use: two
     * clicks in a row both judged 180.01, the second nudged off the first's stale 180.00 onto it). NaN when none followed.
     */
    private static final float[] CLICK_ALT = new float[8];
    /** GrimAC lends a click the next movement packet's look within 15 ms; a margin on top for client versus server timing. */
    private static final long LEND_NS = 50_000_000L;
    private static int clicks;
    /** A click newer than this when a teleport accept leaves may have met that teleport unanswered at the server. */
    private static final long TELEPORT_WINDOW_NS = 1_000_000_000L;
    private static int nudges;
    /** An item use (which carries its own look) has left since the last movement packet or tick end. */
    private static boolean useSinceMove;

    private PlaceRotationGuard() {
    }

    /** From the send tap, client thread. */
    public static void onPacketSent(Packet<?> p) {
        if (p instanceof net.minecraft.network.protocol.game.ServerboundUseItemPacket) {
            useSinceMove = true;
            lastUseTick = ActionGate.currentTick();
        } else if (p instanceof ServerboundMovePlayerPacket || p instanceof net.minecraft.network.protocol.game.ServerboundClientTickEndPacket) {
            useSinceMove = false;
        }
        if (p instanceof ServerboundMovePlayerPacket move && move.hasRotation()) {
            heard(move.getYRot(sentYaw));
            // Every click just before this packet (his click is followed by an off-hand one, and GrimAC may judge either).
            long now = System.nanoTime();
            for (int c = clicks - 1; c >= Math.max(0, clicks - CLICK_AT.length) && now - CLICK_AT[c % CLICK_AT.length] < LEND_NS; c--) {
                CLICK_ALT[c % CLICK_AT.length] = lastTurn;
            }
        } else if (p instanceof ServerboundUseItemOnPacket || p instanceof net.minecraft.network.protocol.game.ServerboundUseItemPacket) {
            // GrimAC judges an item use as a place too (decide-use: two uses in a row, both turned 180.03, flagged x=0.0)
            int i = clicks++ % CLICK_TURN.length;
            CLICK_TURN[i] = lastTurn; // a click with no turn since the last one leaves GrimAC's count where it was: the same turn
            CLICK_AT[i] = System.nanoTime();
            CLICK_DROPPABLE[i] = false;
            CLICK_ALT[i] = Float.NaN;
        }
    }

    /**
     * From {@code RightClick.onTeleportAnswered}: the teleport answer (26.3's accept, 26.2's movement packet behind it) told the
     * server this yaw. Vanilla sends it on the Connection itself, so the send tap never sees it: until hopclick-flags-1203 a turn
     * after a nudged look and a teleport was counted from the nudged yaw (guard 179.99, GrimAC 180.00, DuplicateRotPlace).
     */
    static void onTeleportAnswered(float yaw) {
        long now = System.nanoTime();
        for (int i = Math.max(0, clicks - CLICK_AT.length); i < clicks; i++) {
            if (now - CLICK_AT[i % CLICK_AT.length] < TELEPORT_WINDOW_NS) CLICK_DROPPABLE[i % CLICK_AT.length] = true;
        }
        heard(yaw);
    }

    private static void heard(float yaw) {
        if (sentKnown) lastTurn = Math.abs(yaw - sentYaw);
        sentYaw = yaw;
        sentKnown = true;
    }

    /**
     * Whether {@code turn} could repeat the turn GrimAC compares the next click with: any click back to the newest one
     * that is surely judged (four back, older than the teleport window, met no teleport accept).
     */
    private static boolean repeats(float turn) {
        long now = System.nanoTime();
        for (int k = 0; k < Math.min(clicks, CLICK_TURN.length); k++) {
            int i = (clicks - 1 - k) % CLICK_TURN.length;
            if (Math.abs(turn - CLICK_TURN[i]) < 10 * SAME || Math.abs(turn - CLICK_ALT[i]) < 10 * SAME) return true;
            if (k >= 3 && !CLICK_DROPPABLE[i] && now - CLICK_AT[i] > TELEPORT_WINDOW_NS) return false;
        }
        return false;
    }

    /**
     * From {@code Ap3RotationSendMixin} at the head of {@code sendPosition}, after AP3's own rotation swaps: when the
     * yaw about to be sent ({@code getYRot()} against {@code yRotLast}) would repeat the turn before the last block click,
     * moves it by {@link #NUDGE} for this one send (a running value, never wrapped).
     *
     * @return the yaw to put back once {@code sendPosition} returns (so nothing that compares his yaw - the routes'
     *         camera-turn detectors - ever sees the nudge), or NaN when nothing was moved
     */
    public static float beforeSend(LocalPlayer self, float yRotLast) {
        if (!Float.isNaN(useUnNudged)) {
            // beforeUse already moved this tick's yaw ahead of an item use: the packet reports that look, put back after.
            float yaw = useUnNudged;
            useUnNudged = Float.NaN;
            return yaw;
        }
        if (clicks == 0 || useSinceMove) {
            // An item use went out since the last tick packet: it carries this tick's look, and GrimAC BadPacketsJ wants
            // the movement packet to report exactly that look - nothing may move it (62-argrim-1020-acbat, gridexp-1102).
            return Float.NaN;
        }
        return nudge(self, yRotLast);
    }

    /** The yaw {@link #beforeUse} moved for this tick's item use, put back after the tick's sendPosition; NaN when none. */
    private static float useUnNudged = Float.NaN;

    /**
     * From the head of {@code MultiPlayerGameMode.useItem} (his right click or a feature's): the {@code use_item} carries
     * this tick's look and the movement packet after it must report the same (BadPacketsJ), so a turn that would repeat
     * the one before the last block click is moved here, before the use, and kept through this tick's sendPosition
     * (grimsame-1105: the Lights Aura's turn plus his right click in one tick drew DuplicateRotPlace, 1105-same-lights-use).
     */
    public static void beforeUse(LocalPlayer self) {
        if (useSinceMove || !Float.isNaN(useUnNudged) || clicks == 0
                || !(self instanceof com.killer560.hub.blink.mixin.BlinkReminderAccessor a)) {
            return;
        }
        useUnNudged = nudge(self, a.killer560$yRotLast());
    }

    /**
     * Moves the yaw by a few {@link #NUDGE}s when its turn from the yaw the server last heard would repeat a click turn;
     * returns the yaw it had, or NaN. Only a yaw change vanilla sends anyway is moved: no look packet is added.
     */
    private static float nudge(LocalPlayer self, float yRotLast) {
        float yaw = self.getYRot();
        if (yaw == yRotLast) return Float.NaN;
        float nudged = steer(yaw, sentKnown ? sentYaw : yRotLast); // a teleport accept can have moved what the server heard
        if (nudged == yaw) return Float.NaN;
        self.setYRot(nudged);
        nudges++;
        if (nudges <= 20 || nudges % 100 == 0) {
            ModLog.get("killer560smod-rightclick").info("[PlaceRotationGuard] yaw {} would repeat a turn before a recent "
                    + "block click (GrimAC DuplicateRotPlace) - sent {} (nudge #{})", yaw, nudged, nudges);
        }
        return yaw;
    }

    /**
     * The yaw to aim at instead of {@code yaw} when the turn to it would repeat a click turn, else {@code yaw}. For a
     * feature that sends its own {@code use_item} with an aim (the Interactive Map's hop): that use is judged by its own
     * turn, nothing can move it afterwards (BadPacketsJ), and when GrimAC drops the clicks between two hops unjudged
     * (a click over 15 ms before its movement packet) the two hops' equal aim turns flag (flake-hopclick-use1-exp-1204).
     */
    public static float steer(float yaw, float from) {
        float turn = Math.abs(yaw - from);
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || turn <= MIN_TURN || !repeats(turn)) return yaw; // legit: never touch what his own mouse sends
        float step = yaw >= from ? NUDGE : -NUDGE;
        float nudged = yaw + step;
        for (int k = 2; k <= 2 * CLICK_TURN.length + 1 && repeats(Math.abs(nudged - from)); k++) nudged = yaw + k * step;
        return nudged;
    }

    /** {@link #steer(float, float)} from the yaw the server last heard. */
    public static float steer(float yaw) {
        return sentKnown ? steer(yaw, sentYaw) : yaw;
    }

    /** An item use went out since the last movement packet or tick end: this tick's movement packet must report its look. */
    public static boolean useSinceMove() { return useSinceMove; }

    private static long lastUseTick = Long.MIN_VALUE / 2;

    /** An item use went out this client tick or the one before (a player using every tick will likely use again). */
    public static boolean usedLately() { return ActionGate.currentTick() - lastUseTick <= 1; }

    /** Turns moved so far (only goes up) - read by the testkit. */
    public static int nudges() { return nudges; }
}
