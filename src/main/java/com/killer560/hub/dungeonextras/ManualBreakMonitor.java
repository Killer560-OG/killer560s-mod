package com.killer560.hub.dungeonextras;

import com.killer560.hub.secrets.DungeonState;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.HashSet;
import java.util.Set;

/**
 * What HE does when he breaks blocks by hand, counted the same way Breaker Aura counts itself (ticks held, blocks broken,
 * blocks a second, the 20 a second ceiling), so the two lines can be read against each other. Measures only: nothing here
 * sends a packet. Vanilla's own {@code startDestroyBlock} is the hook, so it counts exactly what his hand produced.
 */
public final class ManualBreakMonitor {

    private static final Logger LOGGER = ModLog.get("killer560smod-dungeonextras");
    private static final long WINDOW_MS = 5_000L;

    /** Distinct blocks broken in this window - the same thing the aura's "sent" counts. */
    private static final Set<BlockPos> broken = new HashSet<>();
    private static long windowFrom;
    private static int ticksHeld;
    private static int startCalls;
    private static int refused;

    private ManualBreakMonitor() {
    }

    /** Vanilla began a break. {@code took} is its own return value: true when the block actually went. */
    public static void onStartDestroyBlock(BlockPos pos, boolean took) {
        if (!counting()) {
            return;
        }
        startCalls++;
        if (took) {
            broken.add(pos.immutable());
        } else {
            refused++;
        }
        Minecraft mc = Minecraft.getInstance();
        LOGGER.debug("[ManualBreak] startDestroyBlock pos={} blockAfter={} took={} attackHeld={} tick={} window: {} call(s),"
                        + " {} broken, {} refused", pos.toShortString(),
                mc.level != null ? mc.level.getBlockState(pos).getBlock().getName().getString() : "?", took,
                mc.options != null && mc.options.keyAttack.isDown(), com.killer560.hub.util.SessionRecorderSink.tick(),
                startCalls, broken.size(), refused);
    }

    private static boolean counting() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.level != null && DungeonState.isInDungeon();
    }

    public static void onClientTick(Minecraft client) {
        if (client.player == null || client.level == null || !DungeonState.isInDungeon()) {
            return;
        }
        boolean held = client.options.keyAttack.isDown();
        if (held) {
            ticksHeld++;
        }
        long now = System.currentTimeMillis();
        if (windowFrom == 0) {
            windowFrom = now;
            return;
        }
        if (now - windowFrom < WINDOW_MS) {
            return;
        }
        double secs = (now - windowFrom) / 1000.0;
        // Only worth a line when he was actually breaking something by hand.
        if (ticksHeld > 0 && (startCalls > 0 || !broken.isEmpty())) {
            LOGGER.info("[DungeonExtras] BY HAND over {}s: {} block(s) broken ({} a second, ceiling 20)"
                            + " | attack held {} tick(s) | {} startDestroy call(s) | {} refused",
                    String.format("%.1f", secs), broken.size(),
                    String.format("%.1f", broken.size() / secs), ticksHeld, startCalls, refused);
        }
        windowFrom = now;
        ticksHeld = 0;
        startCalls = 0;
        refused = 0;
        broken.clear();
    }
}
