package com.killer560.hub.invwalk.mixin;

import com.killer560.hub.invwalk.InventoryWalkFeature;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Inventory Walk's still tick (Stop To Click): while a click or menu close is held back, this tick's input is all keys up
 * (the record vanilla builds with nothing pressed), whatever built it before; runs last, priority 2000. The server then
 * gets an input packet with no movement and a stop-sprint before the held packets go. Target: {@code KeyboardInput.tick}.
 */
@Mixin(value = KeyboardInput.class, priority = 2000)
public abstract class InventoryWalkInputMixin extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"))
    private void killer560smod$invWalkStill(CallbackInfo ci) {
        Input stoodUp = InventoryWalkFeature.takeStoodUp();
        if (stoodUp != null) {
            this.keyPresses = stoodUp;
        } else if (InventoryWalkFeature.wantsStillTick()) {
            this.keyPresses = Input.EMPTY;
            this.moveVector = Vec2.ZERO;
        }
    }
}
