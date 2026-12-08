package com.killer560.hub.privacy.mixin;

import com.killer560.hub.privacy.Fingerprint;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Fingerprint Scramble: during a readback a key binding reads as its vanilla default (keybind components resolve here). */
@Mixin(KeyMapping.class)
public abstract class FingerprintKeyMixin {

    @ModifyReturnValue(method = "getTranslatedKeyMessage", at = @At("RETURN"))
    private Component killer560smod$defaultKey(Component shown) {
        return Fingerprint.readingBack() ? Component.literal(Fingerprint.keyText((KeyMapping) (Object) this)) : shown;
    }
}
