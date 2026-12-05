package com.killer560.hub.inventorytheme.mixin;

import com.killer560.hub.inventorytheme.InventoryThemeFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.killer560.hub.compat.McCompat;

/** Forces the recipe book's {@code isVisible()} false: a left-open panel on a narrow window makes vanilla skip drawing the
 *  real inventory slots. Companion to the button hide in {@link InventoryThemeFeature#register()}. {@code require = 0}
 *  so a changed target just leaves the recipe book alone. */
@Mixin(RecipeBookComponent.class)
public abstract class InventoryThemeRecipeBookVisibilityMixin {

    @Inject(method = "isVisible", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$forceHidden(CallbackInfoReturnable<Boolean> cir) {
        Screen screen = McCompat.screen(Minecraft.getInstance());
        if (InventoryThemeFeature.shouldTheme(screen)) {
            cir.setReturnValue(false);
        }
    }
}
