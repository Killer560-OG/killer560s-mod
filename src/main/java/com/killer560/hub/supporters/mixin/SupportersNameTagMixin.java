package com.killer560.hub.supporters.mixin;

import com.killer560.hub.supporters.PlayerNameDisplay;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Nametag half of supporter names, via {@link PlayerNameDisplay} so a local Name Changer rename still wins.
 * {@code getNameTag(Entity)} is declared once on {@code EntityRenderer} and not overridden by {@code AvatarRenderer}.
 * Keyed on the entity's account UUID, never the shown text. {@code require = 0}.
 */
@Mixin(EntityRenderer.class)
public abstract class SupportersNameTagMixin {

    @ModifyReturnValue(method = "getNameTag(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/network/chat/Component;",
            at = @At("RETURN"), require = 0)
    private Component killer560smod$supportersNameTag(Component shown, Entity entity) {
        if (!(entity instanceof Player)) return shown;
        Component replaced = PlayerNameDisplay.displayNameFor(entity.getUUID());
        return replaced != null ? replaced : shown;
    }
}
