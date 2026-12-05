package com.killer560.hub.puzzlesolvers.mixin;

import com.killer560.hub.puzzlesolvers.IceFillSolverFeature;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Ice Fill Etherwarp Protection. Target: {@code Minecraft#startUseItem()}, vanilla's right click; cancelling it at HEAD sends nothing,
 * so a refused warp is never half sent. {@link IceFillSolverFeature#shouldBlockRightClick} decides.
 */
@Mixin(Minecraft.class)
public abstract class IceFillEtherwarpMixin {

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void killer560smod$iceFillEtherwarpProtection(CallbackInfo ci) {
        if (IceFillSolverFeature.shouldBlockRightClick((Minecraft) (Object) this)) {
            ci.cancel();
        }
    }
}
