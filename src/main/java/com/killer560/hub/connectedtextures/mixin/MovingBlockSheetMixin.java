package com.killer560.hub.connectedtextures.mixin;

import com.killer560.hub.connectedtextures.FallingSheet;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A falling block's one-block world also holds the blocks falling beside it. */
@Mixin(MovingBlockRenderState.class)
public abstract class MovingBlockSheetMixin implements FallingSheet.Masked {

    @Shadow
    public BlockPos blockPos;
    @Shadow
    public BlockState blockState;
    @Unique
    private int killer560smod$mask;

    @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$neighbor(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
        if (killer560smod$mask == 0) {
            return;
        }
        int dx = pos.getX() - blockPos.getX(), dy = pos.getY() - blockPos.getY(), dz = pos.getZ() - blockPos.getZ();
        if (Math.abs(dx) <= 1 && Math.abs(dy) <= 1 && Math.abs(dz) <= 1
                && (killer560smod$mask & FallingSheet.bit(dx, dy, dz)) != 0) {
            cir.setReturnValue(blockState);
        }
    }

    @Override
    public int killer560smod$mask() {
        return killer560smod$mask;
    }

    @Override
    public void killer560smod$mask(int mask) {
        killer560smod$mask = mask;
    }
}
