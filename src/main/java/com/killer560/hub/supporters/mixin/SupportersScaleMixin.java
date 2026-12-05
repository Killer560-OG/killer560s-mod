package com.killer560.hub.supporters.mixin;

import com.killer560.hub.supporters.PlayerNameDisplay;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Scale half of supporter cosmetics: multiplies {@code state.scale} (the field vanilla's baby scaling uses) at the TAIL
 * of {@code extractRenderState}. A per-frame render-state number only; hitbox and collision are untouched.
 * {@code require = 0}.
 */
@Mixin(AvatarRenderer.class)
public abstract class SupportersScaleMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;"
            + "Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
            at = @At("TAIL"), require = 0)
    private void killer560smod$supportersScale(Avatar entity, AvatarRenderState state, float partialTick,
                                                CallbackInfo ci) {
        boolean local = entity == net.minecraft.client.Minecraft.getInstance().player;
        float factor = PlayerNameDisplay.modelScaleFor(entity.getUUID(), local);
        if (factor != 1.0f) {
            state.scale *= factor;
        }
        // The nametag follows the model, which scales from the feet: scale the attachment by the same factor (and your
        // own Height stretch). The tag's own unscaled 0.5-block lift is scaled by adding 0.25 per unit of size.
        float tagY = factor * (local ? com.killer560.hub.supporters.SupportersConfig.getInstance().getModelHeight() : 1.0f);
        net.minecraft.world.phys.Vec3 att = state.nameTagAttachment;
        if (att != null && (factor != 1.0f || tagY != 1.0f)) {
            state.nameTagAttachment = new net.minecraft.world.phys.Vec3(att.x * factor,
                    att.y * tagY + 0.25 * (tagY - 1.0f), att.z * factor);
        }
    }
}
