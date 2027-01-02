package com.killer560.hub.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/**
 * The click-gap clock, in the server's own terms: client tick ends ({@code client_tick_end} packets) that have left this
 * client, and the count when the last block click made with an item in hand left, with that item. A click sent at the
 * start of tick N, or between N-1 and N, or from N-1's end handlers, all reach the server inside tick N; the use is
 * judged by the tick ends between them. The first use of the same item after the click clears it (that use is the one
 * the click could cost). Fed by the send tap ({@code RightClickSendMixin}), client thread.
 */
public final class ClickGap {

    /** Tick ends a warp waits after a block click made with the same item. */
    public static final long CLICK_TO_WARP_TICKS = 3;
    /** The same after a click made with another item or an empty hand: Hypixel takes a warp on the second, one on the first is not known. */
    private static final long OTHER_ITEM_TICKS = 2;

    /** A click's ack this much past the round trip is overdue: the click may still be on its way, and a warp would pair with it. */
    private static final long ACK_SLACK_MS = 60;
    /** A click never acked holds nothing past this. */
    private static final long ACK_WAIT_TICKS = 20;

    private static volatile int tickEndsSent;
    private static volatile int clickSeq = -1;
    private static volatile long clickNanos;
    private static volatile int clickAt = Integer.MIN_VALUE / 2;
    private static volatile String clickKey;
    /** No item use has gone since that click (a use in its own tick is its second half). */
    private static volatile boolean alone;

    private ClickGap() {
    }

    public static void onTickEndSent() {
        tickEndsSent++;
    }

    /** Client tick-end packets handed to the connection so far: what the server counts a "tick" of our packets by. */
    public static int tickEndsSent() {
        return tickEndsSent;
    }

    public static void onBlockClickSent(LocalPlayer player, InteractionHand hand, int sequence) {
        if (player == null) {
            return;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (hand == InteractionHand.OFF_HAND && stack.isEmpty()) {
            return; // the tail of a click of his own: its main hand went just before it, and decides
        }
        clickKey = stack.isEmpty() ? null : itemKey(stack);
        clickAt = tickEndsSent;
        clickSeq = sequence;
        clickNanos = System.nanoTime();
        alone = true;
    }

    public static void onItemUseSent(LocalPlayer player, InteractionHand hand) {
        alone = false;
        if (player != null && clickKey != null && clickKey.equals(itemKey(player.getItemInHand(hand)))) {
            clickKey = null;
        }
    }

    /** The item of the last unpaired block click, or null. */
    public static String clickedKey() {
        return clickKey;
    }

    /** Tick ends sent since the last block click made with an item. */
    public static long sinceClick() {
        return (long) tickEndsSent - clickAt;
    }

    private static boolean ackOverdue() {
        return sinceClick() < ACK_WAIT_TICKS && !ChestWindows.acked(clickSeq)
                && (System.nanoTime() - clickNanos) / 1_000_000L > PingTracker.automationMs() + ACK_SLACK_MS;
    }

    /** True while the unpaired block click before a warp was made with the held item, too few tick ends ago or not acked in time. */
    public static boolean pending(LocalPlayer player) {
        String clicked = clickKey;
        return clicked != null && (sinceClick() < CLICK_TO_WARP_TICKS || ackOverdue())
                && clicked.equals(itemKey(player.getMainHandItem()));
    }

    /** {@link #pending}, or a block click with nothing used since went under {@link #OTHER_ITEM_TICKS} ago, whatever it was made with. */
    public static boolean tooSoon(LocalPlayer player) {
        return pending(player) || alone && sinceClick() < OTHER_ITEM_TICKS;
    }

    /** What {@code util/RightClick} names an item by (its Skyblock id, else the vanilla item, else empty hand). */
    public static String itemKey(ItemStack stack) {
        if (stack.isEmpty()) {
            return "an empty hand";
        }
        String id = ItemNbt.skyblockId(stack);
        return id != null ? id : stack.getItem().toString();
    }
}
