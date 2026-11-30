package com.killer560.hub.dungeonbreaker;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * The Dungeon Breaker's guard hook: a click on a block {@link BreakerGuard} protects never starts a dig. The charges
 * are the tracked count of {@link BreakerCharges}. The old client-side zero ping was removed 2026-11-11: vanilla's
 * startDestroyBlock already removes a block the held tool breaks in one hit, so it never acted.
 */
public final class DungeonBreakerFeature {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-dungeonbreaker");
    private static String lastLogKey;
    private static long lastLogTick;

    private DungeonBreakerFeature() {
    }

    /** Rate-limited (same key at most once per 20 ticks): holding attack on one block calls startDestroyBlock every tick. */
    private static void logOnce(String key, String fmt, Object... args) {
        long now = com.killer560.hub.util.SessionRecorderSink.tick();
        if (key.equals(lastLogKey) && now - lastLogTick < 20) {
            return;
        }
        lastLogKey = key;
        lastLogTick = now;
        LOGGER.info(fmt, args);
    }

    /** Called from {@code DungeonBreakerMixin} at the HEAD of {@code startDestroyBlock}: true when the click must
     *  not start a dig at all (nothing sent, nothing predicted) because a Dungeon Breaker with charges is in hand and
     *  {@link BreakerGuard} protects the block (a Fairy room, or a secret with "Don't break secrets" on). */
    public static boolean shouldBlockStart(BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || client.player == null || client.level == null) {
            return false;
        }
        int charges = BreakerCharges.charges(client.player.getMainHandItem());
        if (charges <= 0) {
            return false;
        }
        // A sim wither/blood door is protected from digging but a punch OPENS it (SimDoors.punch): let that START go through.
        boolean blocked = BreakerGuard.protects(client.level, pos)
                && !(com.killer560.hub.roomsim.SimState.isActive() && com.killer560.hub.roomsim.SimDoors.isLockedDoorBlock(pos));
        if (blocked) {
            logOnce("guard " + pos.toShortString(),
                    "[Breaker] click canceled at startDestroyBlock HEAD: pos={} block={} charges={} fairyRoom={} tick={}"
                            + " - BreakerGuard protects it, nothing sent", pos.toShortString(),
                    client.level.getBlockState(pos).getBlock().getName().getString(), charges,
                    BreakerGuard.inFairyRoom(pos), com.killer560.hub.util.SessionRecorderSink.tick());
        }
        return blocked;
    }
}
