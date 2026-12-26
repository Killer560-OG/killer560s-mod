package com.killer560.hub.secrets;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SkullBlockEntity;

import java.util.Set;
import java.util.UUID;

/** Hypixel's secret skulls (Wither Essence, the Redstone Key), told apart by their skin's profile id. */
public final class SecretSkulls {

    // Wither Essence is a vanilla skull with a custom skin; the profile id is the only way to tell it from decorative heads.
    private static final Set<UUID> WITHER_ESSENCE_PROFILE_IDS = Set.of(
            UUID.fromString("2865274b-3097-394e-8149-ec629c72d850"),
            UUID.fromString("e0f3e929-869e-3dca-9504-54c666ee6f23")
    );

    /** The Redstone Key's skin profile id. */
    private static final UUID REDSTONE_KEY_PROFILE_ID = UUID.fromString("fed95410-aba1-39df-9b95-1d4f361eb66e");

    /** A skull wearing the Redstone Key's skin - by profile id, like {@link #isWitherEssence}, so no decorative head counts. */
    public static boolean isRedstoneKey(BlockGetter level, BlockPos pos) {
        BlockEntity entity = level.getBlockEntity(pos);
        if (!(entity instanceof SkullBlockEntity skull)) return false;
        ResolvableProfile owner = skull.getOwnerProfile();
        GameProfile partial = owner == null ? null : owner.partialProfile();
        return partial != null && REDSTONE_KEY_PROFILE_ID.equals(partial.id());
    }

    public static boolean isWitherEssence(BlockGetter level, BlockPos pos) {
        BlockEntity entity = level.getBlockEntity(pos);
        if (!(entity instanceof SkullBlockEntity skull)) return false;
        ResolvableProfile owner = skull.getOwnerProfile();
        if (owner == null) return false;
        GameProfile partial = owner.partialProfile();
        return partial != null && partial.id() != null && WITHER_ESSENCE_PROFILE_IDS.contains(partial.id());
    }

    /** Hypixel takes an essence click only within this of his feet, measured to the skull's block corner (taken at 4.98, refused at 5.12). */
    private static final double ESSENCE_REACH = 5.0;

    /** Whether Hypixel takes a click on the essence at {@code pos} with his feet at {@code feet}. */
    public static boolean essenceTakesFrom(net.minecraft.world.phys.Vec3 feet, BlockPos pos) {
        return feet.distanceToSqr(pos.getX(), pos.getY(), pos.getZ()) <= ESSENCE_REACH * ESSENCE_REACH;
    }

    private SecretSkulls() {
    }
}
