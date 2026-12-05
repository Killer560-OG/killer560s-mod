package com.killer560.hub.secrets.mixin;

import com.killer560.hub.secrets.OriginalCollisionShapeProvider;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Keeps the real collision shape for blocks whose outline is expanded (chest, skulls): vanilla derives collision
 *  from the outline, so expanding {@code getShape} alone would make the block a solid cube. Only blocks whose
 *  mixin implements {@link OriginalCollisionShapeProvider} are touched. A {@code @ModifyReturnValue} so no
 *  callback object is allocated on every collision lookup. */
@Mixin(BlockBehaviour.class)
public abstract class BlockBehaviourMixin {

    @ModifyReturnValue(method = "getCollisionShape", at = @At("RETURN"))
    private VoxelShape killer560smod$restoreOriginalCollisionShape(VoxelShape original, BlockState state, BlockGetter level,
                                                                   BlockPos pos, CollisionContext context) {
        return (Object) this instanceof OriginalCollisionShapeProvider provider
                ? provider.killer560smod$getOriginalCollisionShape(state) : original;
    }
}
