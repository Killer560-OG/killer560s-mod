package com.killer560.hub.inventorytheme.mixin;

import com.killer560.hub.hideeffects.HideEffectsConfig;
import com.killer560.hub.hideeffects.HideEffectsFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.EffectsInInventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hides the active potion effects panel vanilla draws beside the inventory through {@link EffectsInInventory}, which
 *  only {@code InventoryScreen} and {@code CreativeModeInventoryScreen} use, so one mixin covers every screen that can
 *  show it. HEAD-cancel of {@code EffectsInInventory#extractRenderState(GuiGraphicsExtractor, int, int)}, the one
 *  place that draws the panel; purely visual.
 *  <p>
 *  It follows Hide Potion Effects ({@link HideEffectsConfig}, its own card) and nothing else. The class keeps its old
 *  name (it is listed in the Inventory Theme's mixin config). {@code require = 0} so a restructured MC just leaves
 *  the panel showing instead of crashing. */
@Mixin(EffectsInInventory.class)
public abstract class InventoryThemeHideEffectsMixin {

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideEffects(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (!com.killer560.hub.modules.Modules.installed("hideeffects")) {
            return;
        }
        if (HideEffectsConfig.getInstance().isHidePotionEffects()) {
            HideEffectsFeature.panelHiddenFrames++;
            ci.cancel();
        } else {
            HideEffectsFeature.panelShownFrames++;
        }
    }
}
