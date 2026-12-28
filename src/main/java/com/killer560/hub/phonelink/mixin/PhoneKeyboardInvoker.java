package com.killer560.hub.phonelink.mixin;

import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Private on 26.2. */
@Mixin(KeyboardHandler.class)
public interface PhoneKeyboardInvoker {

    @Invoker("keyPress")
    void killer560smod$keyPress(long window, int action, KeyEvent event);

    @Invoker("charTyped")
    void killer560smod$charTyped(long window, CharacterEvent event);
}
