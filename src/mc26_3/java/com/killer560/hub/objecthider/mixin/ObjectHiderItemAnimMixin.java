package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * "No eat animation" and "No shortbow swing" (both OFF by default, {@link ObjectHiderConfig}). 26.3 copy.
 *
 * <p>The eat handler takes only the callback info, which Mixin accepts for any descriptor; the swing progress
 * {@code attack} of {@code submitArmWithItem} is the third float ({@code ordinal = 2}).
 */
@Mixin(FirstPersonHandsAndItemsRenderer.class)
public abstract class ObjectHiderItemAnimMixin {

    @Inject(method = "applyEatTransform", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$objectHider$noEatAnimation(CallbackInfo ci) {
        if (ObjectHiderConfig.getInstance().isNoEatAnimation()) {
            ci.cancel();
        }
    }

    @ModifyVariable(method = "submitArmWithItem", at = @At("HEAD"), ordinal = 2, argsOnly = true, require = 0)
    private float killer560smod$objectHider$noShortbowSwing(float attack) {
        if (!ObjectHiderConfig.getInstance().isNoShortbowSwing()) {
            return attack;
        }
        Player player = Minecraft.getInstance().player;
        if (player != null && (com.killer560.hub.trajectories.Shortbows.isShortbowId(player.getMainHandItem())
                || com.killer560.hub.trajectories.Shortbows.isShortbowId(player.getOffhandItem()))) {
            return 0f;
        }
        return attack;
    }
}
