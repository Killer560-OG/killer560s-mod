package com.killer560.hub.secrets.mixin;

import com.killer560.hub.secrets.SecretsFeature;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Expands a lever's interaction hitbox. No collision preservation needed (unlike {@link ChestBlockMixin}):
 *  a lever's vanilla collision is empty regardless of outline. */
@Mixin(LeverBlock.class)
public abstract class LeverBlockMixin {

    @Inject(method = "getShape", at = @At("HEAD"), cancellable = true)
    private void killer560smod$expandShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        if (!SecretsFeature.shouldExpandLevers() || com.killer560.hub.secrets.FullBlockIgnore.keepVanilla(com.killer560.hub.secrets.FullBlockIgnore.Kind.LEVER, pos)) return;
        com.killer560.hub.secrets.SecretsConfig cfg = com.killer560.hub.secrets.SecretsConfig.getInstance();
        if (cfg.getLeverShape() == com.killer560.hub.secrets.SecretsConfig.Shape.V1_8_9) {
            cir.setReturnValue(SecretsFeature.lever189(state.getValue(net.minecraft.world.level.block.LeverBlock.FACE),
                    state.getValue(net.minecraft.world.level.block.LeverBlock.FACING)));
            return;
        }
        if (cfg.getLeverShape() == com.killer560.hub.secrets.SecretsConfig.Shape.CUSTOM) {
            cir.setReturnValue(SecretsFeature.LEVER_SIZER.attached(
                    SecretsFeature.mount(state.getValue(net.minecraft.world.level.block.LeverBlock.FACE)),
                    state.getValue(net.minecraft.world.level.block.LeverBlock.FACING),
                    cfg.getLeverWidthPct(), cfg.getLeverHeightPct(), cfg.getLeverLengthPct()));
            return;
        }
        cir.setReturnValue(Shapes.block());
    }
}
