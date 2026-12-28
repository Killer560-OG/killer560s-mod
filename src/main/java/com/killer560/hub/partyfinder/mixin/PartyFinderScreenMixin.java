package com.killer560.hub.partyfinder.mixin;

import com.killer560.hub.partyfinder.PartyFinderOverlay;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Party Finder Overlay hooks: highlight fill before the item draws in {@code extractSlot}, member count at its end, and a tooltip rewrite on the list returned by {@code getTooltipFromContainerItem}. All {@code require = 0}. */
@Mixin(AbstractContainerScreen.class)
public abstract class PartyFinderScreenMixin {

    @Inject(
            method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;isFake()Z"),
            require = 0
    )
    private void killer560smod$partyFinderHighlight(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        try {
            PartyFinderOverlay.drawSlotBackground((AbstractContainerScreen<?>) (Object) this, graphics, slot);
        } catch (Throwable t) {
            com.killer560.hub.util.FeatureGuard.caught("Party Finder Overlay highlight", t);
        }
    }

    @Inject(
            method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
            at = @At("TAIL"),
            require = 0
    )
    private void killer560smod$partyFinderCount(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        try {
            PartyFinderOverlay.drawSlotForeground((AbstractContainerScreen<?>) (Object) this, graphics, slot);
        } catch (Throwable t) {
            com.killer560.hub.util.FeatureGuard.caught("Party Finder Overlay count", t);
        }
    }

    @ModifyReturnValue(method = "getTooltipFromContainerItem", at = @At("RETURN"), require = 0)
    private List<Component> killer560smod$partyFinderTooltip(List<Component> lines, ItemStack stack) {
        try {
            List<Component> out = PartyFinderOverlay.rewriteTooltip((AbstractContainerScreen<?>) (Object) this,
                    stack, lines);
            return out != null ? out : lines;
        } catch (Throwable ignored) {
            return lines; // visual only
        }
    }
}
