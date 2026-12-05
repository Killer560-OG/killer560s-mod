package com.killer560.hub.peekchat.mixin;

import com.killer560.hub.peekchat.PeekChatFeature;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Peek Chat's keys while shown: Escape closes it, Page Up/Down/Home/End scroll ({@link PeekChatFeature#onKey}). */
@Mixin(KeyboardHandler.class)
public abstract class PeekChatKeyMixin {

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$peekKey(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (window == Minecraft.getInstance().getWindow().handle() && PeekChatFeature.onKey(event.key(), action)) {
            ci.cancel();
        }
    }
}
