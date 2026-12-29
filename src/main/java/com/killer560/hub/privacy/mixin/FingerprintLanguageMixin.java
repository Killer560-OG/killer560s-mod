package com.killer560.hub.privacy.mixin;

import com.killer560.hub.privacy.Fingerprint;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.locale.Language;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Fingerprint Scramble: a readback resolves with vanilla en_us on its own thread only, never by swapping the global. */
@Mixin(Language.class)
public abstract class FingerprintLanguageMixin {

    @ModifyReturnValue(method = "getInstance", at = @At("RETURN"))
    private static Language killer560smod$readbackLanguage(Language current) {
        Language vanilla = Fingerprint.readbackLanguage();
        return vanilla != null ? vanilla : current;
    }
}
