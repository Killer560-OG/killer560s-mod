package com.killer560.hub.powdermining.mixin;

import com.killer560.hub.powdermining.TreasureChests;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hide Opened Chests: a chest the server confirmed opened gets no render state extracted. Visual only; the block is never changed.
 */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class TreasureChestHideMixin {

    @Inject(method = "tryExtractRenderState", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideOpenedChest(BlockEntity blockEntity, float partialTick,
                                               ModelFeatureRenderer.CrumblingOverlay crumbling, boolean flag,
                                               CallbackInfoReturnable<BlockEntityRenderState> cir) {
        try {
            if (com.killer560.hub.util.RemoveFor20.ACTIVE && TreasureChests.shouldHide(blockEntity.getBlockPos())) {
                cir.setReturnValue(null);
            }
        } catch (RuntimeException e) {
            // never break rendering
        }
    }
}
