package com.killer560.hub.itemprotect.mixin;

import com.killer560.hub.itemprotect.ItemProtect;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Item Protection's "Prevent Hotbar Drops" guard, 26.3 copy. Only the drop key runs {@code MultiPlayerGameMode#dropItem},
 * so canceling at HEAD swallows that drop and nothing else: the inventory is untouched and no packet is sent.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class ItemProtectDropMixin {

    @Inject(method = "dropItem", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$blockProtectedDrop(LocalPlayer player, boolean fullStack, CallbackInfo ci) {
        try {
            if (ItemProtect.shouldBlockHotbarDrop()) {
                ci.cancel();
            }
        } catch (Throwable ignored) {
            // Never let an edge case in the protection check break dropping outright.
        }
    }
}
