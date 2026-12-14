package com.killer560.hub.util.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes the container GUI's protected top-left screen position, to convert slot x/y into screen coordinates for the highlights. */
@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccessor {

    @Accessor("leftPos")
    int killer560smod$getLeftPos();

    @Accessor("topPos")
    int killer560smod$getTopPos();

    @Accessor("imageWidth")
    int killer560smod$getImageWidth();

    @Accessor("imageHeight")
    int killer560smod$getImageHeight();

    @Accessor("hoveredSlot")
    Slot killer560smod$getHoveredSlot();

    /** Vanilla's slot hover test (the recipe book screen's override included), slot-local x/y. */
    @Invoker("isHovering")
    boolean killer560smod$isHovering(int x, int y, int w, int h, double mx, double my);
}
