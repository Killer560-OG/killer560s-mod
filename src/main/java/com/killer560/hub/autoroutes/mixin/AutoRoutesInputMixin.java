package com.killer560.hub.autoroutes.mixin;

import com.killer560.hub.autoroutes.RouteExecutor;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Auto Routes playback movement, as in {@code pathfinding/mixin/PathWalkInputMixin}: rewrites the {@code Input}
 * record {@code KeyboardInput#tick} just built, plus the {@code moveVector} derived from the keys.
 * <p>
 * The physical keys are never touched, so the {@code keyPresses} read at the top are the player's own
 * ({@code RouteExecutor#onInputTick} decides what that means). Without this mixin the executor falls back to holding
 * the key mappings, like {@code AutoWalker}.
 */
@Mixin(KeyboardInput.class)
public abstract class AutoRoutesInputMixin extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"), require = 0)
    private void killer560smod$autoRoutesInput(CallbackInfo ci) {
        if (!com.killer560.hub.modules.Modules.installed("autoroutes")) {
            return;
        }
        RouteExecutor.onMixinApplied();
        if (!RouteExecutor.isSessionActive()) {
            return;
        }
        Input keys = this.keyPresses;
        boolean userKeys = keys.forward() || keys.backward() || keys.left() || keys.right() || keys.jump();
        // The executor decides: keys held before it took over are overridden, a fresh press is a takeover.
        if (!RouteExecutor.onInputTick(userKeys)) {
            // His keys stand, but a sneak held for the next etherwarp stays down (only shift changes).
            if (RouteExecutor.holdsSneak() && !keys.shift()) {
                this.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(), keys.jump(),
                        true, keys.sprint());
            }
            return;
        }
        this.keyPresses = RouteExecutor.drivenInput();
        float x = RouteExecutor.moveVectorX();
        float y = RouteExecutor.moveVectorY();
        Vec2 move = new Vec2(x, y);
        this.moveVector = (x != 0f || y != 0f) ? move.normalized() : move;
    }
}
