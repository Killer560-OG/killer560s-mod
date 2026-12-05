package com.killer560.hub.inventorytheme.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only accessor for the protected {@code AbstractContainerScreen} geometry fields ({@code leftPos},
 *  {@code topPos}, image size, label positions, {@code playerInventoryTitle}), so
 *  {@link com.killer560.hub.inventorytheme.InventoryThemeFeature} can place the themed panel, backdrops, highlight
 *  and labels where vanilla's layout put them. A separate copy per feature is the repo's accessor convention.
 *  <p>
 *  Mixed into {@code AbstractContainerScreen} only, though the InventoryScreen mixins target the subclass: an
 *  interface mixin on an ancestor is inherited by every subclass instance, so casting an {@code InventoryScreen}
 *  works the same, and no {@code @Shadow} of a superclass field is needed. */
@Mixin(AbstractContainerScreen.class)
public interface InventoryThemeGeometryAccessor {

    @Accessor("leftPos")
    int killer560smod$getLeftPos();

    @Accessor("topPos")
    int killer560smod$getTopPos();

    @Accessor("imageWidth")
    int killer560smod$getImageWidth();

    @Accessor("imageHeight")
    int killer560smod$getImageHeight();

    @Accessor("titleLabelX")
    int killer560smod$getTitleLabelX();

    @Accessor("titleLabelY")
    int killer560smod$getTitleLabelY();

    @Accessor("inventoryLabelX")
    int killer560smod$getInventoryLabelX();

    @Accessor("inventoryLabelY")
    int killer560smod$getInventoryLabelY();

    @Accessor("playerInventoryTitle")
    Component killer560smod$getPlayerInventoryTitle();
}
