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

    private static volatile int tickEndsSent;
    private static volatile int clickAt = Integer.MIN_VALUE / 2;
    private static volatile String clickKey;

    private ClickGap() {
    }

    public static void onTickEndSent() {
        tickEndsSent++;
    }

    /** Client tick-end packets handed to the connection so far: what the server counts a "tick" of our packets by. */
    public static int tickEndsSent() {
        return tickEndsSent;
    }

    public static void onBlockClickSent(LocalPlayer player, InteractionHand hand) {
        if (player == null) {
            return;
        }
        ItemStack stack = player.getItemInHand(hand);
        clickKey = stack.isEmpty() ? null : itemKey(stack);
        clickAt = tickEndsSent;
    }

    public static void onItemUseSent(LocalPlayer player, InteractionHand hand) {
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

    /** True while the unpaired block click before a warp was made with the held item, too few tick ends ago. */
    public static boolean pending(LocalPlayer player) {
        String clicked = clickKey;
        return clicked != null && sinceClick() < CLICK_TO_WARP_TICKS && clicked.equals(itemKey(player.getMainHandItem()));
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
