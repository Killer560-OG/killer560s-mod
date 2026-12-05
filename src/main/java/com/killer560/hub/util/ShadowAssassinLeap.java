package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.Locale;

/**
 * A Shadow Assassin's leap, as the CLIENT sees it: why a right click on a block goes nowhere while one leaps at him.
 * <p>
 * Hypixel shows the leap with a {@code ClientboundInitializeBorderPacket} (the red flash Shadow Assassin Alert reads)
 * whose border leaves him and the blocks round him outside it. Vanilla's {@code MultiPlayerGameMode.useItemOn} returns
 * {@code FAIL} before sending anything for a block outside the client's world border, so every chest, lever or skull
 * click is dropped client-side until Hypixel sends the border back. This mod does not bypass that, it waits for the
 * border to lift.
 * <p>
 * The border is the signal: the click can register again exactly when {@link #refuses} goes false. The assassin itself
 * (a player entity named "Shadow Assassin", Mob ESP's miniboss rule) is only named in the log lines.
 */
public final class ShadowAssassinLeap {

    /**
     * The longest a click is held for the border to lift (ms). A leap's flash lasts about 35 ticks; past this the border
     * is not a leap's, and the click goes as before.
     */
    public static final long HOLD_MAX_MS = 5000L;

    /** How far from him a Shadow Assassin is named as the leaper. */
    private static final double NEAR = 12.0;

    private ShadowAssassinLeap() {
    }

    /** True when vanilla would refuse a right click on {@code pos} client-side: it is outside the client's world border. */
    public static boolean refuses(Minecraft client, BlockPos pos) {
        return client != null && client.level != null && pos != null && !client.level.getWorldBorder().isWithinBounds(pos);
    }

    /** "a Shadow Assassin 1.8 blocks away", or "no Shadow Assassin in sight" - for log and chat lines. */
    public static String describe(Minecraft client) {
        if (client == null || client.level == null || client.player == null) return "no Shadow Assassin in sight";
        double best = Double.MAX_VALUE;
        for (Entity e : client.level.entitiesForRendering()) {
            if (e instanceof Player p && p != client.player && "Shadow Assassin".equals(p.getName().getString())) {
                best = Math.min(best, p.distanceTo(client.player));
            }
        }
        return best <= NEAR ? String.format(Locale.US, "a Shadow Assassin %.1f blocks away", best)
                : "no Shadow Assassin in sight";
    }
}
