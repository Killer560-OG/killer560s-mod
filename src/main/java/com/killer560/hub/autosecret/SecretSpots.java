package com.killer560.hub.autosecret;

import net.minecraft.client.Minecraft;

/** Auto Secret's waits for a secret spot that Auto Routes shares: owned by legacy so Auto Routes keeps them without the module. */
public final class SecretSpots {

    /** An item secret is due when his body is this close to its block (the sim's spawn range). */
    public static final double ITEM_DUE_RANGE = 3.0;
    /** Ticks an item secret by his feet is waited for before it has appeared (it appears after 5 in range). */
    public static final int ITEM_APPEAR_TICKS = 15;
    /** Ticks an essence in reach is waited for before its skull is there (Hypixel places it 0 to 4 ticks after he comes in reach),
     *  and a bat by him before it is seen. */
    private static final int ESSENCE_APPEAR_TICKS = 8;

    /** {@link #ITEM_APPEAR_TICKS}, longer where the server hearing of him and its answer take longer. */
    public static int itemAppearTicks() {
        return com.killer560.hub.util.PingTracker.answerTicks(ITEM_APPEAR_TICKS);
    }

    /** For the testkit: the room database's chest spots (a sim arena has none); null reads the real ones. */
    static java.util.List<net.minecraft.core.BlockPos> chestSpotsForTest;
    /** {@link #chestSpotsForTest} for its essences. */
    static java.util.List<net.minecraft.core.BlockPos> essenceSpotsForTest;
    /** {@link #chestSpotsForTest} for its bats. */
    static java.util.List<net.minecraft.core.BlockPos> batSpotsForTest;

    private SecretSpots() {
    }

    /**
     * A database chest in Secret Aura's reach that is still air, while {@code waited} is under {@link #ITEM_APPEAR_TICKS}, or
     * null: a secret chest spawns in once he has been near it a moment, as a bat does, so right after a landing the aura
     * has nothing to see.
     */
    public static String chestNotThereYet(Minecraft client, long waited) {
        com.killer560.hub.cheatutils.CheatUtilsConfig cfg = com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance();
        if (waited >= itemAppearTicks() || !cfg.isSecretAuraEnabled() || !cfg.isAuraChests() || client.level == null) {
            return null;
        }
        double reachSq = cfg.getAuraRange() * cfg.getAuraRange();
        for (net.minecraft.core.BlockPos at : chestSpots()) {
            if (com.killer560.hub.cheatutils.SecretAuraFeature.reachSq(client.player, client.player.position(), at) > reachSq
                    || !client.level.isLoaded(at)) {
                continue;
            }
            net.minecraft.world.level.block.Block b = client.level.getBlockState(at).getBlock();
            if (b != net.minecraft.world.level.block.Blocks.CHEST && b != net.minecraft.world.level.block.Blocks.TRAPPED_CHEST) {
                return "the chest at " + at.toShortString() + " (not there yet)";
            }
        }
        return null;
    }

    /** The room's chest secrets, as world blocks. */
    public static java.util.List<net.minecraft.core.BlockPos> chestSpots() {
        return chestSpotsForTest != null ? chestSpotsForTest
                : com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomChestSecrets();
    }

    /** {@link #chestNotThereYet} for an essence Secret Aura takes from here: its skull, too, is placed only once he is near, and
     *  its skin comes a tick or more after the block: until then it reads as any head. */
    public static String essenceNotThereYet(Minecraft client, long waited) {
        if (waited >= com.killer560.hub.util.PingTracker.answerTicks(ESSENCE_APPEAR_TICKS) || client.level == null) {
            return null;
        }
        net.minecraft.core.BlockPos at = essenceFrom(client, client.player.position(), pos -> {
            net.minecraft.world.level.block.state.BlockState b = client.level.getBlockState(pos);
            return b.isAir() || b.getBlock() instanceof net.minecraft.world.level.block.AbstractSkullBlock
                    && !com.killer560.hub.secrets.SecretSkulls.isWitherEssence(client.level, pos);
        });
        return at == null ? null : "the essence at " + at.toShortString() + " (not there yet)";
    }

    /** {@link #chestNotThereYet} for a bat within {@code range} of him that no bat of this run came from. */
    public static String batNotThereYet(Minecraft client, long waited, double range) {
        if (waited >= com.killer560.hub.util.PingTracker.answerTicks(ESSENCE_APPEAR_TICKS)) {
            return null;
        }
        for (net.minecraft.core.BlockPos at : batSpotsForTest != null ? batSpotsForTest
                : com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomBatSecrets()) {
            net.minecraft.world.phys.Vec3 spot = net.minecraft.world.phys.Vec3.atCenterOf(at);
            if (client.player.position().distanceTo(spot) <= range
                    && !com.killer560.hub.autoroutes.RouteRunMemory.gotNear("bat", spot, range)) {
                return "the bat at " + at.toShortString() + " (not there yet)";
            }
        }
        return null;
    }

    /** An essence not yet taken that Secret Aura reaches from a landing at {@code land}, as the wait's text; null when none. */
    static String essenceInReachOf(Minecraft client, net.minecraft.world.phys.Vec3 land) {
        net.minecraft.core.BlockPos at = essenceFrom(client, land, pos -> true);
        return at == null ? null : "the essence at " + at.toShortString() + " (in reach of the landing)";
    }

    /** The room's first essence Secret Aura takes with his feet at {@code feet} and he has not clicked this run (a taken skull is gone for good). */
    private static net.minecraft.core.BlockPos essenceFrom(Minecraft client, net.minecraft.world.phys.Vec3 feet,
                                                           java.util.function.Predicate<net.minecraft.core.BlockPos> which) {
        com.killer560.hub.cheatutils.CheatUtilsConfig cfg = com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance();
        if (!cfg.isSecretAuraEnabled() || !cfg.isAuraEssence()) {
            return null;
        }
        for (net.minecraft.core.BlockPos at : essenceSpotsForTest != null ? essenceSpotsForTest
                : com.killer560.hub.secretwaypoints.SecretWaypointsFeature.currentRoomEssenceSecrets()) {
            if (com.killer560.hub.cheatutils.SecretAuraFeature.essenceInReach(client.player, feet, at) && which.test(at)
                    && !(com.killer560.hub.modules.Modules.installed("autoroutes")
                    && com.killer560.hub.autoroutes.RouteRunMemory.gotNear("block", net.minecraft.world.phys.Vec3.atCenterOf(at), 0.5))) {
                return at;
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
