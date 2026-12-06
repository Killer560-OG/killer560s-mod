package com.killer560.hub.zpew.mixin;

import com.killer560.hub.zpew.ZeroPingEtherwarp;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Show Player At Landing: while a predicted warp waits for the server, the player's OWN model is drawn at the predicted
 * landing in third person. Render state only (rebuilt from the entity every frame): the entity, the camera and every packet
 * stay as they are. Same hook as {@code Ap3ThirdPersonMixin}; {@code require = 0} so a changed signature only loses the model.
 */
@Mixin(AvatarRenderer.class)
public abstract class ZpewModelMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;"
            + "Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
            at = @At("TAIL"), require = 0)
    private void killer560smod$zpewModel(Avatar entity, AvatarRenderState state, float partialTick, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (entity != mc.player || mc.options.getCameraType().isFirstPerson()) {
            return;
        }
        Vec3 at = ZeroPingEtherwarp.modelLanding();
        if (at != null) {
            state.x = at.x;
            state.y = at.y;
            state.z = at.z;
        }
    }
}
