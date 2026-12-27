package com.killer560.hub.util.mixin;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autopuzzles.AutoPuzzleUtil;
import com.killer560.hub.util.FirstMove;
import com.killer560.hub.util.RightClick;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@link FirstMove} on the finished input record, after every walking automation has written it (priority 1950, only
 * Inventory Walk later). Keys that are the ones his own hand holds are left as they are.
 */
@Mixin(value = KeyboardInput.class, priority = 1950)
public abstract class FirstMoveInputMixin extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"), require = 0)
    private void killer560smod$firstMove(CallbackInfo ci) {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED || !RightClick.firstMoveOwed()
                || !com.killer560.hub.modules.Modules.installed("lib-auto")) { // every walker's module; held() lives there
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        Input k = this.keyPresses;
        if (player == null || player.isPassenger()
                || !(k.forward() || k.backward() || k.left() || k.right())) {
            return;
        }
        Options o = client.options;
        if (k.forward() == AutoPuzzleUtil.held(client, o.keyUp) && k.backward() == AutoPuzzleUtil.held(client, o.keyDown)
                && k.left() == AutoPuzzleUtil.held(client, o.keyLeft) && k.right() == AutoPuzzleUtil.held(client, o.keyRight)) {
            return;
        }
        int[] keys = FirstMove.instead(player, (k.forward() ? 1 : 0) - (k.backward() ? 1 : 0),
                (k.left() ? 1 : 0) - (k.right() ? 1 : 0), k.jump(), k.shift());
        if (keys == null) {
            return;
        }
        this.keyPresses = new Input(keys[0] > 0, keys[0] < 0, keys[1] > 0, keys[1] < 0, false, k.shift(),
                k.sprint() && keys[0] > 0);
        this.moveVector = new Vec2(keys[1], keys[0]).normalized();
    }
}
