package com.killer560.hub.pathfinding.mixin;

import com.killer560.hub.pathfinding.AutoWalker;
import com.killer560.hub.pathfinding.HeldBodyKeys;
import com.killer560.hub.pathfinding.ShortWalk;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Auto Walk Path's movement: rewrites the {@code Input} record {@code KeyboardInput#tick} built, and {@code moveVector}
 * too, since tick derives it before this runs. Physical keys are never touched; extends {@code ClientInput} for the
 * protected {@code moveVector}.
 */
@Mixin(KeyboardInput.class)
public abstract class PathWalkInputMixin extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"), require = 0)
    private void killer560smod$pathWalkInput(CallbackInfo ci) {
        AutoWalker.onMixinApplied();
        ShortWalk.onMixinApplied();
        int yield = ShortWalk.takeYield();
        if (ShortWalk.isDriving()) {
            net.minecraft.client.player.LocalPlayer p = net.minecraft.client.Minecraft.getInstance().player;
            if (yield != ShortWalk.YIELD_NONE && p != null) {
                // His menu packet: no keys and no sprint, or vanilla sends a second input this tick.
                Input in = yield == ShortWalk.YIELD_REPEAT ? p.getLastSentInput() : Input.EMPTY;
                this.keyPresses = new Input(in.forward(), in.backward(), in.left(), in.right(), in.jump(),
                        this.keyPresses.shift(), in.sprint());
                this.moveVector = new Vec2((in.left() ? 1f : 0f) - (in.right() ? 1f : 0f),
                        (in.forward() ? 1f : 0f) - (in.backward() ? 1f : 0f)).normalized();
                return;
            }
            // Auto Clear's short walks (ShortWalk): the same record rewrite, with his own sneak kept.
            boolean f = ShortWalk.wantForward();
            boolean b = ShortWalk.wantBack();
            boolean l = ShortWalk.wantLeft();
            boolean r = ShortWalk.wantRight();
            this.keyPresses = new Input(f, b, l, r, ShortWalk.wantJump(), this.keyPresses.shift() || ShortWalk.wantSneak(),
                    ShortWalk.wantSprint());
            this.moveVector = new Vec2((l ? 1f : 0f) - (r ? 1f : 0f), (f ? 1f : 0f) - (b ? 1f : 0f)).normalized();
            return;
        }
        Input turned = HeldBodyKeys.turned(net.minecraft.client.Minecraft.getInstance().player, this.keyPresses);
        if (turned != this.keyPresses) {
            this.keyPresses = turned;
            this.moveVector = new Vec2((turned.left() ? 1f : 0f) - (turned.right() ? 1f : 0f),
                    (turned.forward() ? 1f : 0f) - (turned.backward() ? 1f : 0f)).normalized();
            return;
        }
        if (!AutoWalker.isSessionActive()) return;
        Input keys = this.keyPresses;
        if (!AutoWalker.isDriving()) return;
        boolean f = AutoWalker.wantForward();
        boolean b = AutoWalker.wantBack();
        boolean l = AutoWalker.wantLeft();
        boolean r = AutoWalker.wantRight();
        // Sneak: his own, or the walker's (under a 1.5-high overhang, or stopping on a narrow spot by a drop).
        this.keyPresses = new Input(f, b, l, r, AutoWalker.wantJump(), keys.shift() || AutoWalker.wantSneak(),
                AutoWalker.wantSprint());
        // Exactly what vanilla's tick derives from those keys: each axis -1/0/1, then normalized.
        this.moveVector = new Vec2((l ? 1f : 0f) - (r ? 1f : 0f), (f ? 1f : 0f) - (b ? 1f : 0f)).normalized();
    }
}
