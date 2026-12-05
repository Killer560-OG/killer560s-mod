package com.killer560.hub.autoroutes;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

/**
 * The clicking half of {@code /ar edit db}: while {@link AutoRoutesFeature#isEditMode()} is on AND the Dungeon Breaker is in
 * his main hand, a right-click on a block goes to {@link AutoRoutesFeature#onEditRightClick} and the real interaction is
 * suppressed (a {@link UseBlockCallback} FAIL sends no use packet); other items keep both mouse buttons.
 */
public final class AutoRoutesEditInput {

    private static final Logger LOGGER = ModLog.get("killer560smod/autoroutes");

    /** Vanilla repeats a held right-click every 4 ticks (200 ms); a faster click on the same block and shift state is that repeat. */
    private static final long HOLD_REPEAT_MS = 350;

    private static final net.minecraft.resources.Identifier EDIT_PHASE =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "autoroutes_edit");

    private static BlockPos lastPos;
    private static boolean lastShift;
    private static long lastAtMs;

    private AutoRoutesEditInput() {
    }

    /** Call once from {@code Killer560ModClient#onInitializeClient} (see INTEGRATION.md). */
    public static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        // A phase AHEAD of every other listener: the first non-PASS result wins, and an earlier ability hook (the sim's
        // Superboom) would take the click and fire the item. Left clicks are NOT touched, so he digs as usual.
        UseBlockCallback.EVENT.addPhaseOrdering(EDIT_PHASE, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
        UseBlockCallback.EVENT.register(EDIT_PHASE, (player, level, hand, hit) -> {
            try {
                if (hit == null || level == null || !level.isClientSide() || !AutoRoutesFeature.isEditMode() || !AutoRoutesConfig.getInstance().isEnabledRaw()) {
                    return InteractionResult.PASS;
                }
                // Only with the Dungeon Breaker in hand; any other item is a normal click (AOTV etherwarps, etc.).
                if (!ItemIdentity.isDungeonBreaker(player.getMainHandItem())) {
                    return InteractionResult.PASS;
                }
                // The main-hand FAIL ends startUseItem before the off-hand pass, but the off-hand must not slip through if that order changes.
                if (hand != InteractionHand.MAIN_HAND) {
                    return InteractionResult.FAIL;
                }
                BlockPos pos = hit.getBlockPos();
                boolean shift = player.isShiftKeyDown();
                long now = System.currentTimeMillis();
                boolean autoRepeat = pos.equals(lastPos) && shift == lastShift && now - lastAtMs < HOLD_REPEAT_MS;
                lastPos = pos;
                lastShift = shift;
                lastAtMs = now;
                if (!autoRepeat) {
                    AutoRoutesFeature.onEditRightClick(pos, shift);
                }
                return InteractionResult.FAIL;
            } catch (Exception e) {
                // Never let an edit-mode bug crash every right-click: log once per click and let it through.
                LOGGER.warn("[AutoRoutes] edit click failed", e);
                return InteractionResult.PASS;
            }
        });
    }

    /** Forget the hold-repeat state - call when edit mode is turned off so the next click is always fresh. */
    public static void reset() {
        lastPos = null;
        lastAtMs = 0L;
    }
}
