package com.killer560.hub.itemprotect.mixin;

import com.killer560.hub.itemprotect.ItemProtect;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Item Protection's "Prevent Hotbar Drops" guard. {@code LocalPlayer#drop(boolean)} is the client-only drop path, called
 * only by the drop key, so canceling swallows that drop and nothing else. Returning {@code false} is vanilla's own
 * "nothing dropped" answer: no packet, no swing.
 */
@Mixin(LocalPlayer.class)
public abstract class ItemProtectDropMixin {

    @Inject(method = "drop(Z)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$blockProtectedDrop(boolean fullStack, CallbackInfoReturnable<Boolean> cir) {
        try {
            if (ItemProtect.shouldBlockHotbarDrop()) {
                cir.setReturnValue(false);
            }
        } catch (Throwable ignored) {
            // Never let an edge case in the protection check break dropping outright.
        }
    }
}
