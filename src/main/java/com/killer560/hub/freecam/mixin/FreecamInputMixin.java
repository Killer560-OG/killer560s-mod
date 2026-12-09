package com.killer560.hub.freecam.mixin;

import com.killer560.hub.freecam.FreecamFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Freecam: the keys the player pressed fly the camera, and the player gets an empty input (as if every key were let go). */
@Mixin(value = KeyboardInput.class, priority = 1500)
public abstract class FreecamInputMixin extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"))
    private void killer560smod$freecam(CallbackInfo ci) {
        if (FreecamFeature.isActive()) {
            FreecamFeature.move(Minecraft.getInstance(), keyPresses);
            keyPresses = Input.EMPTY;
            moveVector = Vec2.ZERO;
        }
    }
}
