package com.killer560.hub.itemprotect.mixin;

import com.killer560.hub.itemprotect.ItemProtect;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Item Protection's container guard. {@code AbstractContainerScreen#slotClicked(Slot, int, int, ContainerInput)} is the
 * funnel every CLIENT-initiated container interaction goes through before the packet is built (click, shift-click,
 * number-key swap, middle-click clone, Q-throw, an outside click that drops the carried stack, each quick-craft drag
 * step). Canceling at HEAD sends no packet, so client and server never disagree. Nothing the server does passes through
 * here. Every cancel also sends a chat line and a note, see {@link ItemProtect#announceBlock}. {@code require = 0} so a
 * signature change just disables the guard.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class ItemProtectSlotClickMixin {

    @Inject(
            method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void killer560smod$blockProtectedSlotClick(Slot slot, int slotId, int button, ContainerInput type,
                                                       CallbackInfo ci) {
        try {
            if (ItemProtect.shouldBlockSlotClick((AbstractContainerScreen<?>) (Object) this, slot, slotId, button, type)) {
                ci.cancel();
            }
        } catch (Throwable ignored) {
            // Never let an edge case in the protection check break inventory interaction outright.
        }
    }
}
