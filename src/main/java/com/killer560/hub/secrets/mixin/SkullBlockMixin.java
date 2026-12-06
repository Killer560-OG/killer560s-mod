package com.killer560.hub.secrets.mixin;

import com.killer560.hub.secrets.OriginalCollisionShapeProvider;
import com.killer560.hub.secrets.SecretsFeature;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.SkullBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Expands a floor-standing Wither Essence skull's hitbox ({@link WallSkullBlockMixin} is the wall case).
 *  Only the real essence skin is expanded ({@link SecretsFeature#isWitherEssence}), not decorative skulls.
 *  Implements {@link OriginalCollisionShapeProvider} like {@link ChestBlockMixin}; piglin heads have their
 *  own vanilla collision shape. */
@Mixin(SkullBlock.class)
public abstract class SkullBlockMixin implements OriginalCollisionShapeProvider {

    @Shadow
    @Final
    private static VoxelShape SHAPE;

    @Shadow
    @Final
    private static VoxelShape SHAPE_PIGLIN;

    @Inject(method = "getShape", at = @At("HEAD"), cancellable = true)
    private void killer560smod$expandShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        if (!SecretsFeature.shouldExpandEssence() || !SecretsFeature.isWitherEssence(level, pos)
                || com.killer560.hub.secrets.FullBlockIgnore.keepVanilla(com.killer560.hub.secrets.FullBlockIgnore.Kind.OTHER, pos)) return;
        com.killer560.hub.secrets.SecretsConfig cfg = com.killer560.hub.secrets.SecretsConfig.getInstance();
        if (cfg.getEssenceShape() == com.killer560.hub.secrets.SecretsConfig.Shape.CUSTOM) {
            cir.setReturnValue(SecretsFeature.SKULL_SIZER.standing(null, null,
                    cfg.getEssenceWidthPct(), cfg.getEssenceHeightPct(), cfg.getEssenceLengthPct()));
            return;
        }
        cir.setReturnValue(Shapes.block());
    }

    @Override
    public VoxelShape killer560smod$getOriginalCollisionShape(BlockState state) {
        SkullBlock self = (SkullBlock) (Object) this;
        return self.getType() == SkullBlock.Types.PIGLIN ? SHAPE_PIGLIN : SHAPE;
    }
}
