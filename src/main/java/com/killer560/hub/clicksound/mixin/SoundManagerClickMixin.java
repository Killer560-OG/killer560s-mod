package com.killer560.hub.clicksound.mixin;

import com.killer560.hub.clicksound.ClickSounds;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hands every button click and Sound Effect sound to {@link ClickSounds#replace}: the same instance, another one
 * (the game's is canceled and that one played through this method) or null (canceled, silent).
 */
@Mixin(SoundManager.class)
public abstract class SoundManagerClickMixin {

    @Inject(method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
            at = @At("HEAD"), cancellable = true)
    private void killer560smod$clickSound(SoundInstance instance, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        SoundInstance out = ClickSounds.replace(instance);
        if (out == instance) {
            return;
        }
        cir.setReturnValue(out == null ? SoundEngine.PlayResult.NOT_STARTED : ((SoundManager) (Object) this).play(out));
    }

    @Inject(method = "playDelayed(Lnet/minecraft/client/resources/sounds/SoundInstance;I)V", at = @At("HEAD"),
            cancellable = true)
    private void killer560smod$delayedSound(SoundInstance instance, int delay, CallbackInfo ci) {
        SoundInstance out = ClickSounds.replace(instance, delay);
        if (out == instance) {
            return;
        }
        ci.cancel();
        if (out != null) {
            ((SoundManager) (Object) this).playDelayed(out, delay);
        }
    }
}
