package com.killer560.hub.petwheel.mixin;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.petwheel.PetSummoner;
import com.killer560.hub.petwheel.PetWheelScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Pet Wheel: no walking while a summon is in flight. Rewrites the {@code Input} record and {@code moveVector}
 * (as {@code PathWalkInputMixin}); sneak is kept and the key mappings are never touched.
 */
@Mixin(KeyboardInput.class)
public abstract class PetWheelInputMixin extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"), require = 0)
    private void killer560smod$petWheelHoldStill(CallbackInfo ci) {
        // Also while the wheel itself is the open screen; checked live each tick.
        if (!PetSummoner.suppressesMovement() && !(McCompat.screen(Minecraft.getInstance()) instanceof PetWheelScreen)) return;
        Input k = this.keyPresses;
        this.keyPresses = new Input(false, false, false, false, false, k.shift(), false);
        this.moveVector = Vec2.ZERO;
    }
}
