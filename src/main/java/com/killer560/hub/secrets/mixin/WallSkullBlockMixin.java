package com.killer560.hub.secrets.mixin;

import com.killer560.hub.secrets.OriginalCollisionShapeProvider;
import com.killer560.hub.secrets.SecretsFeature;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.WallSkullBlock;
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

import java.util.Map;

/** Wall-mounted counterpart of {@link SkullBlockMixin}: same Essence toggle, same
 *  {@link SecretsFeature#isWitherEssence} check, same collision-shape provider. */
@Mixin(WallSkullBlock.class)
public abstract class WallSkullBlockMixin implements OriginalCollisionShapeProvider {

    @Shadow
    @Final
    private static Map<Direction, VoxelShape> SHAPES;

    @Inject(method = "getShape", at = @At("HEAD"), cancellable = true)
    private void killer560smod$expandShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        if (!SecretsFeature.shouldExpandEssence() || !SecretsFeature.isWitherEssence(level, pos)
                || com.killer560.hub.secrets.FullBlockIgnore.keepVanilla(com.killer560.hub.secrets.FullBlockIgnore.Kind.OTHER, pos)) return;
        com.killer560.hub.secrets.SecretsConfig cfg = com.killer560.hub.secrets.SecretsConfig.getInstance();
        if (cfg.getEssenceShape() == com.killer560.hub.secrets.SecretsConfig.Shape.CUSTOM) {
            cir.setReturnValue(SecretsFeature.SKULL_SIZER.attached(com.killer560.hub.secrets.HitboxSizer.Mount.WALL,
                    state.getValue(WallSkullBlock.FACING),
                    cfg.getEssenceWidthPct(), cfg.getEssenceHeightPct(), cfg.getEssenceLengthPct()));
            return;
        }
        cir.setReturnValue(Shapes.block());
    }

    @Override
    public VoxelShape killer560smod$getOriginalCollisionShape(BlockState state) {
        return SHAPES.get(state.getValue(WallSkullBlock.FACING));
    }
}
