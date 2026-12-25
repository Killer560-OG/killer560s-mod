package com.killer560.hub.util.mixin;

import com.killer560.hub.util.MoveHold;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@link MoveHold}: blank input while held. Late priority, so no other input writer runs after it. */
@Mixin(value = KeyboardInput.class, priority = 1500)
public abstract class MoveHoldMixin extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"), require = 0)
    private void killer560smod$moveHold(CallbackInfo ci) {
        LocalPlayer player = Minecraft.getInstance().player;
        boolean keysUp = MoveHold.takeKeysUp();
        if (player != null && MoveHold.tick(player.position())) {
            this.keyPresses = Input.EMPTY;
            this.moveVector = Vec2.ZERO;
        } else if (keysUp) {
            this.keyPresses = new Input(false, false, false, false, false, this.keyPresses.shift(), false);
            this.moveVector = Vec2.ZERO;
        }
    }
}
