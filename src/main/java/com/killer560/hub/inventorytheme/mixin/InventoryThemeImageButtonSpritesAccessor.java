package com.killer560.hub.inventorytheme.mixin;

import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.WidgetSprites;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only accessor for {@code ImageButton}'s protected {@code sprites} field, so
 *  {@link com.killer560.hub.inventorytheme.InventoryThemeFeature#register()} can tell the recipe-book toggle apart
 *  from other {@link ImageButton}s. Same trick as {@code com.killer560.hub.objecthider.mixin.ImageButtonSpritesAccessor}. */
@Mixin(ImageButton.class)
public interface InventoryThemeImageButtonSpritesAccessor {

    @Accessor("sprites")
    WidgetSprites killer560smod$getSprites();
}
