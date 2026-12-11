package com.killer560.hub.modusers.mixin;

import com.killer560.hub.modusers.ModUserConfig;
import com.killer560.hub.modusers.ModUsers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Mod User Tag: {@code ModUserTag} (a bold K, orange for legit, red for cheat) before the name of a player who shows as a
 * mod user, when you chose to see them. Only the name tag changes; nothing else is drawn or sent.
 * {@code EntityRenderer.getNameTag(Entity)} is the same hook the supporter names use; priority 1100 runs this after
 * them, so the K goes in front of a supporter name.
 */
@Mixin(value = EntityRenderer.class, priority = 1100)
public abstract class ModUserNameTagMixin {

    @ModifyReturnValue(method = "getNameTag(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/network/chat/Component;",
            at = @At("RETURN"), require = 0)
    private Component killer560smod$modUserTag(Component shown, Entity entity) {
        if (!(entity instanceof Player)) return shown;
        ModUserConfig cfg = ModUserConfig.getInstance();
        if (!cfg.isShare() && !cfg.isSeeOthers()) {
            return shown; // both off (the default): skip the name lookup for every player on every frame
        }
        String name = entity.getName().getString();
        Minecraft client = Minecraft.getInstance();
        String variant;
        if (client.player != null && name.equals(client.player.getGameProfile().name())) {
            // Your own name tag (My Name in F5): your symbol shows there only while you show yourself as a mod user.
            if (!cfg.isShare()) return shown;
            variant = cfg.getShareAs();
        } else {
            if (!cfg.isSeeOthers()) return shown;
            variant = ModUsers.variantOf(name);
        }
        if (variant == null) return shown;
        return com.killer560.hub.modusers.ModUserTag.tag(variant, shown != null ? shown : entity.getDisplayName());
    }
}
