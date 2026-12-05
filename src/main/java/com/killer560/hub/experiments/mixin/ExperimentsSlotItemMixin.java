package com.killer560.hub.experiments.mixin;

import com.killer560.hub.experiments.ExperimentsFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Substitutes the cached Superpairs item for a covering glass pane at the source: the first {@code Slot.getItem()} read in {@code AbstractContainerScreen.extractSlot}. Drawing a second item on top lost the depth test to the vanilla one.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class ExperimentsSlotItemMixin {

    @ModifyVariable(method = "extractSlot", at = @At("STORE"), ordinal = 0)
    private ItemStack killer560smod$substituteGhostIcon(ItemStack original, GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY) {
        ItemStack ghost = ExperimentsFeature.superpairsGhostIcon(slot.index);
        return ghost != null && !ghost.isEmpty() ? ghost : original;
    }
}
