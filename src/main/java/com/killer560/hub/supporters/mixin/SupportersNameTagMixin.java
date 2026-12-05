package com.killer560.hub.supporters.mixin;

import com.killer560.hub.supporters.PlayerNameDisplay;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Nametag half of supporter names, via {@link PlayerNameDisplay} so a local Name Changer rename still wins.
 * {@code getNameTag(Entity)} is declared once on {@code EntityRenderer} and not overridden by {@code AvatarRenderer}.
 * Keyed on the entity's account UUID, never the shown text. {@code require = 0}.
 */
@Mixin(EntityRenderer.class)
public abstract class SupportersNameTagMixin {

    @Inject(method = "getNameTag(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/network/chat/Component;",
            at = @At("RETURN"), cancellable = true, require = 0)
    private void killer560smod$supportersNameTag(Entity entity, CallbackInfoReturnable<Component> cir) {
        if (!(entity instanceof Player)) return;
        Component replaced = PlayerNameDisplay.displayNameFor(entity.getUUID());
        if (replaced != null) {
            cir.setReturnValue(replaced);
        }
    }
}
