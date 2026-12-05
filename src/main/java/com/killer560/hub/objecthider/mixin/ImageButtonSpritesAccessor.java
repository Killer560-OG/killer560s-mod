package com.killer560.hub.objecthider.mixin;

import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.WidgetSprites;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** {@code ImageButton.sprites} is protected; "Hide Recipe Book" reads it to tell the recipe-book button apart. */
@Mixin(ImageButton.class)
public interface ImageButtonSpritesAccessor {

    @Accessor("sprites")
    WidgetSprites killer560smod$getSprites();
}
