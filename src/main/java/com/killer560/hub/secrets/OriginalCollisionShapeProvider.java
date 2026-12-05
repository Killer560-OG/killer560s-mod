package com.killer560.hub.secrets;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Implemented by any block-specific mixin (Chest/Skull/WallSkull) whose real vanilla {@code getCollisionShape} would otherwise follow {@code getShape} once that is expanded
 *  to a full block; see {@code BlockBehaviourMixin}. Lives outside {@code secrets.mixin}: Mixin reserves a config's whole package for {@code @Mixin} classes, so a plain
 *  interface there fails with {@code IllegalClassLoadError} on boot. */
public interface OriginalCollisionShapeProvider {
    VoxelShape killer560smod$getOriginalCollisionShape(BlockState state);
}
