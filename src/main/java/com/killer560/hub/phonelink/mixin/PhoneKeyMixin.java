package com.killer560.hub.phonelink.mixin;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.phonelink.PhoneInput;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A key on the PC goes before the phone. High priority: ahead of the hooks that swallow a key. */
@Mixin(value = KeyboardHandler.class, priority = 2000)
public abstract class PhoneKeyMixin {

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void killer560smod$phoneKey(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (PhoneInput.watched() && PhoneInput.onRaw(McInput.key(event), action)) ci.cancel();
    }
}
