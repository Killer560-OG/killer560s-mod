package com.killer560.hub.dungeonalerts.mixin;

import com.killer560.hub.dungeonalerts.ClassColors;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.player.Player;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Class Colors draws its own class-colored nametag for a dungeon teammate, so the vanilla tag is dropped for that player. Same
 * hook as OwnNameTagF5Mixin: {@code AvatarRenderer.shouldShowName(Avatar, double)}. Only ever turns a tag off, and only while
 * {@link ClassColors#replacesVanillaNametag} says so.
 */
@Mixin(AvatarRenderer.class)
public abstract class DungeonAlertsNametagMixin {

    @ModifyReturnValue(method = "shouldShowName(Lnet/minecraft/world/entity/Avatar;D)Z", at = @At("RETURN"),
            require = 0)
    private boolean killer560smod$classColorHideVanillaTag(boolean original, Avatar entity, double distanceSq) {
        return original && !(entity instanceof Player p && com.killer560.hub.modules.Modules.installed("dungeonalerts")
                && ClassColors.replacesVanillaNametag(p));
    }
}
