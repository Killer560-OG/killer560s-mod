package com.killer560.hub.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;

/**
 * GrimAC's experimental DuplicateRotPlace: a block click ({@code use_item_on}) flags when the yaw turn the server last
 * heard before it is over 2 degrees and equal, to 0.0001, to the turn heard before the previous block click. A mouse
 * never repeats a turn to four decimals; automation snapping to recorded angles does.
 *
 * <p>So the last yaw turn and the turn before each block click are tracked from the send tap, and right before
 * {@code LocalPlayer.sendPosition} builds a packet whose yaw turn would repeat one, the yaw moves by {@link #NUDGE}
 * degrees. Every feature's turns go through here, and his own mouse never needs it.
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
     * against the last one it did NOT drop (it drops one that arrives while a teleport of its own is unanswered, or one a
     * place check cancelled), so a turn must miss every click that may still be the last one judged.
     */
    private static final float[] CLICK_TURN = new float[8];
    private static final long[] CLICK_AT = new long[8];
    private static final boolean[] CLICK_DROPPABLE = new boolean[8];
    /** A bare item use, which GrimAC never judges as a place (kept so a feature's own use turns still differ). */
    private static final boolean[] CLICK_USE = new boolean[8];
    /**
     * The turn of the movement packet that followed the click within {@link #LEND_NS}: GrimAC lends the click that
     * packet's look, so the click may be judged by this turn instead of {@link #CLICK_TURN}. NaN when none followed.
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
            acceptSinceMove = false;
        }
        if (p instanceof ServerboundMovePlayerPacket move && move.hasRotation()) {
            heard(move.getYRot(sentYaw));
            // Every click just before this packet (his click is followed by an off-hand one; Grim may judge either).
            long now = System.nanoTime();
            for (int c = clicks - 1; c >= Math.max(0, clicks - CLICK_AT.length) && now - CLICK_AT[c % CLICK_AT.length] < LEND_NS; c--) {
                CLICK_ALT[c % CLICK_AT.length] = lastTurn;
            }
        } else if (p instanceof ServerboundUseItemOnPacket || p instanceof net.minecraft.network.protocol.game.ServerboundUseItemPacket) {
            boolean use = !(p instanceof ServerboundUseItemOnPacket);
            // Uses in a row share one slot: his use every tick must not push the last judged block click out.
            if (use && clicks > 0 && CLICK_USE[(clicks - 1) % CLICK_TURN.length]) clicks--;
            int i = clicks++ % CLICK_TURN.length;
            CLICK_USE[i] = use;
            CLICK_TURN[i] = lastTurn; // a click with no turn since the last one leaves GrimAC's count where it was: the same turn
            CLICK_AT[i] = System.nanoTime();
            CLICK_DROPPABLE[i] = false;
            CLICK_ALT[i] = Float.NaN;
        }
    }

    /**
     * From {@code RightClick.onTeleportAnswered}: the teleport answer told the server this yaw. Vanilla sends it on the
     * Connection itself, so the send tap never sees it.
     */
    static void onTeleportAnswered(float yaw) {
        acceptSinceMove = true;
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
     * The same look at most half a turn from the one on the wire, for a body a feature turns: a hand-back and the next turn
     * in one tick can add up to nearly a whole turn the long way round (GrimAC AimModulo360, over 320).
     */
    public static float shortWay(float yaw) {
        float[] heard = RightClick.heardLook();
        return heard == null ? yaw : yaw - 360f * Math.round((yaw - heard[0]) / 360f);
    }

    /** {@link #shortWay} for the look about to go out; with no view held it is his own mouse's, which stays as it is. */
    private static void turnShortWay(LocalPlayer self) {
        if (!useSinceMove && ViewFreeze.isHeld() && shortWay(self.getYRot()) != self.getYRot()) {
            self.setYRot(shortWay(self.getYRot()));
        }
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
            if (k >= 3 && !CLICK_USE[i] && !CLICK_DROPPABLE[i] && now - CLICK_AT[i] > TELEPORT_WINDOW_NS) return false;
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
            // beforeUse already moved this tick's yaw ahead of an item use: put it back after.
            float yaw = useUnNudged;
            useUnNudged = Float.NaN;
            return yaw;
        }
        turnShortWay(self);
        if (clicks == 0 || useSinceMove) {
            // An item use carries this tick's look and BadPacketsJ wants the movement packet to report exactly it.
            return Float.NaN;
        }
        return nudge(self, yRotLast);
    }

    /** The yaw {@link #beforeUse} moved for this tick's item use, put back after the tick's sendPosition; NaN when none. */
    private static float useUnNudged = Float.NaN;

    /**
     * From the head of {@code MultiPlayerGameMode.useItem}: the {@code use_item} carries this tick's look and the movement
     * packet after it must report the same (BadPacketsJ), so a repeating turn is moved here, before the use, and kept
     * through this tick's sendPosition.
     */
    public static void beforeUse(LocalPlayer self) {
        turnShortWay(self);
        if (useSinceMove || !Float.isNaN(useUnNudged) || clicks == 0
                || !(self instanceof com.killer560.hub.util.mixin.BlinkReminderAccessor a)) {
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
     * A feature turned the body from {@code from} for the teleport answer about to be built, which passes neither
     * {@link #beforeSend} nor {@link #beforeUse}: a repeating turn is moved here. It stays moved, so the click on this
     * tick is made from exactly the look the server heard.
     */
    public static void beforeAnswer(LocalPlayer self, float from) {
        if (self.getYRot() != from) nudge(self, from);
    }

    /**
     * The yaw to aim at instead of {@code yaw} when the turn to it would repeat a click turn, else {@code yaw}. For a
     * feature that sends its own {@code use_item} with an aim (a map hop, a route warp, an Aimed Warp): nothing can move it afterwards
     * (BadPacketsJ), and equal aim turns of two hops flag when Grim drops the clicks between them.
     */
    public static float steer(float yaw, float from) {
        float turn = Math.abs(yaw - from);
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || turn <= MIN_TURN || !repeats(turn)) return yaw; // legit: never touch what his own mouse sends
        float step = yaw >= from ? NUDGE : -NUDGE;
        float nudged = yaw + step;
        // Nearest first, either side (+1, -1, +2, ...): a chain of equal turns must not walk the aim away.
        for (int k = 2; k <= 2 * CLICK_TURN.length + 1 && repeats(Math.abs(nudged - from)); k++) {
            nudged = yaw + (k % 2 == 0 ? -(k / 2) : (k + 1) / 2) * step;
        }
        return nudged;
    }

    /** {@link #steer(float, float)} from the yaw the server last heard. */
    public static float steer(float yaw) {
        return sentKnown ? steer(yaw, sentYaw) : yaw;
    }

    /** An item use went out since the last movement packet or tick end: this tick's movement packet must report its look. */
    public static boolean useSinceMove() { return useSinceMove; }

    private static boolean acceptSinceMove;

    /** A teleport accept (26.3: it carries a look, a turn to GrimAC) went since the last movement packet / tick end. */
    public static boolean acceptSinceMove() { return acceptSinceMove; }

    private static long lastUseTick = Long.MIN_VALUE / 2;

    /** An item use went out this client tick or the one before (a player using every tick will likely use again). */
    public static boolean usedLately() { return ActionGate.currentTick() - lastUseTick <= 1; }

    /** Turns moved so far (only goes up) - read by the testkit. */
    public static int nudges() { return nudges; }
}
