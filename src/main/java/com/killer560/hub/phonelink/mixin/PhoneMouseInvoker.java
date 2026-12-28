package com.killer560.hub.phonelink.mixin;

import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Private on 26.2. */
@Mixin(MouseHandler.class)
public interface PhoneMouseInvoker {

    @Invoker("onButton")
    void killer560smod$onButton(long window, MouseButtonInfo info, int action);

    @Invoker("onScroll")
    void killer560smod$onScroll(long window, double x, double y);
}
