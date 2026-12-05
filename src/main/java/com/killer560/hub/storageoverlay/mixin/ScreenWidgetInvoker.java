package com.killer560.hub.storageoverlay.mixin;

import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes {@code Screen}'s protected widget list management so a real {@link net.minecraft.client.gui.components.EditBox}
 *  can be added to the overlay's container screen (the rename box). */
@Mixin(Screen.class)
public interface ScreenWidgetInvoker {

    @Invoker("addRenderableWidget")
    GuiEventListener killer560smod$addRenderableWidget(GuiEventListener widget);

    @Invoker("removeWidget")
    void killer560smod$removeWidget(GuiEventListener widget);
}
