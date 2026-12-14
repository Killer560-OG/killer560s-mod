package com.killer560.hub.connectedtextures.mixin;

import com.killer560.hub.connectedtextures.FallingSheet;
import net.minecraft.client.renderer.entity.FallingBlockRenderer;
import net.minecraft.client.renderer.entity.state.FallingBlockRenderState;
import net.minecraft.world.entity.item.FallingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FallingBlockRenderer.class)
public abstract class FallingBlockRendererSheetMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/item/FallingBlockEntity;Lnet/minecraft/client/renderer/entity/state/FallingBlockRenderState;F)V",
            at = @At("TAIL"), require = 0)
    private void killer560smod$sheet(FallingBlockEntity e, FallingBlockRenderState state, float partial, CallbackInfo ci) {
        ((FallingSheet.Masked) state.movingBlockRenderState).killer560smod$mask(FallingSheet.mask(e));
    }
}
