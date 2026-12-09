package com.killer560.hub.autosecret;

import net.minecraft.client.Minecraft;

/** Auto Secret's waits for a secret spot that Auto Routes shares: owned by legacy so Auto Routes keeps them without the module. */
public final class SecretSpots {

    /** An item secret is due when his body is this close to its block (the sim's spawn range). */
    public static final double ITEM_DUE_RANGE = 3.0;
    /** Ticks an item secret by his feet is waited for before it has appeared (it appears after 5 in range). */
    public static final int ITEM_APPEAR_TICKS = 15;

    /** For the testkit: the room database's chest spots (a sim arena has none); null reads the real ones. */
    static java.util.List<net.minecraft.core.BlockPos> chestSpotsForTest;

    private SecretSpots() {
    }

    /**
     * A database chest in Secret Aura's reach that is still air, while {@code waited} is under {@link #ITEM_APPEAR_TICKS}, or
     * null: a secret chest spawns in once he has been near it a moment, as a bat does, so right after a landing the aura
     * has nothing to see.
     */
    public static String chestNotThereYet(Minecraft client, long waited) {
        com.killer560.hub.cheatutils.CheatUtilsConfig cfg = com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance();
        if (waited >= ITEM_APPEAR_TICKS || !cfg.isSecretAuraEnabled() || !cfg.isAuraChests() || client.level == null) {
            return null;
        }
        net.minecraft.world.phys.Vec3 eye = client.player.getEyePosition();
        double reachSq = cfg.getAuraRange() * cfg.getAuraRange();
        for (net.minecraft.core.BlockPos at : chestSpotsForTest != null ? chestSpotsForTest
                : com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomChestSecrets()) {
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, at) > reachSq || !client.level.isLoaded(at)) {
                continue;
            }
            net.minecraft.world.level.block.Block b = client.level.getBlockState(at).getBlock();
            if (b != net.minecraft.world.level.block.Blocks.CHEST && b != net.minecraft.world.level.block.Blocks.TRAPPED_CHEST) {
                return "the chest at " + at.toShortString() + " (not there yet)";
            }
        }
        return null;
    }

    /** Squared distance from his body box to a block (0 when they touch). */
    public static double bodyDistanceSq(net.minecraft.world.phys.AABB body, net.minecraft.core.BlockPos at) {
        double dx = Math.max(0, Math.max(at.getX() - body.maxX, body.minX - (at.getX() + 1)));
        double dy = Math.max(0, Math.max(at.getY() - body.maxY, body.minY - (at.getY() + 1)));
        double dz = Math.max(0, Math.max(at.getZ() - body.maxZ, body.minZ - (at.getZ() + 1)));
        return dx * dx + dy * dy + dz * dz;
    }
}
